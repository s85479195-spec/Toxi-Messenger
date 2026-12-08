// SPDX-FileCopyrightText: 2019-2022 aTox contributors
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.settings

import android.app.Activity
import android.content.ContentResolver
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.PowerManager
import android.util.Log
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.getSystemService
import androidx.core.net.toUri
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import im.toxi.app.db.DatabaseProtection
import im.toxi.app.db.DatabaseStartup
import im.toxi.app.db.DatabaseStatus
import im.toxi.app.lock.AppLock
import im.toxi.app.lock.AppLockTimeout
import im.toxi.app.lock.DeviceAuthentication
import im.toxi.app.lock.appLockBlocksScreenshots
import im.toxi.app.settings.BootstrapNodeSource
import im.toxi.app.settings.FtAutoAccept
import im.toxi.app.settings.NotificationContent
import im.toxi.app.settings.Settings
import im.toxi.app.settings.ToxiVariant
import im.toxi.app.tox.ToxStarter
import im.toxi.app.ui.NotificationHelper
import im.toxi.app.wake.WakeUpStore
import im.toxi.app.wake.WakeUpSwitch
import im.toxi.domain.tox.BootstrapNodeJsonParser
import im.toxi.domain.tox.BootstrapNodeRegistry
import im.toxi.domain.tox.ProxyType
import im.toxi.domain.tox.SaveOptions
import im.toxi.domain.tox.Tox
import im.toxi.domain.tox.ToxSaveStatus
import im.toxi.domain.tox.testToxSave
import java.io.File
import java.io.IOException
import javax.inject.Inject
import kotlin.math.max
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TOX_SHUTDOWN_POLL_DELAY_MS = 200L
private const val TAG = "SettingsViewModel"

enum class ProxyStatus {
    Good,
    BadPort,
    BadHost,
    BadType,
    NotFound,
}

class SettingsViewModel @Inject constructor(
    private val context: Context,
    private val resolver: ContentResolver,
    private val settings: Settings,
    private val toxStarter: ToxStarter,
    private val tox: Tox,
    private val nodeParser: BootstrapNodeJsonParser,
    private val nodeRegistry: BootstrapNodeRegistry,
    private val databaseStartup: DatabaseStartup,
    private val wakeUpSwitch: WakeUpSwitch,
    private val wakeUpStore: WakeUpStore,
    private val appLock: AppLock,
    private val deviceAuthentication: DeviceAuthentication,
    private val notificationHelper: NotificationHelper,
) : ViewModel() {
    private var restartNeeded = false
    private var committing = false

    private val _committed = MutableLiveData<Boolean>().apply { value = false }
    val committed: LiveData<Boolean> get() = _committed

    /**
     * What the screen shows. Everything is read once, here; after that each setter below changes the one
     * value it is about, so that a key press in a text field costs no round of preference, package
     * manager and toxcore calls on the main thread.
     */
    var state by mutableStateOf(readState())
        private set

    // The distributor's answers arrive in the background (PushEvents); the screen follows them.
    private val wakeUpListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> refreshWakeUp() }

    init {
        // All traffic is meant to go through the proxy, so UDP is off (and locked) while one is set.
        if (getProxyType() != ProxyType.None) setUdpEnabled(false)
        checkProxy()
        wakeUpStore.listen(wakeUpListener)
        // How the profile file is stored is known once Tox has written it, which can be after the screen opened.
        viewModelScope.launch {
            tox.protection.collect { if (it != state.profileProtection) state = state.copy(profileProtection = it) }
        }
    }

    override fun onCleared() {
        wakeUpStore.stopListening(wakeUpListener)
    }

    private fun readState() = SettingsState(
        theme = getTheme(),
        accent = getAccent(),
        appIcon = getAppIcon(),
        hasPassword = !isCurrentPassword(""),
        profileProtection = tox.protection.value,
        // The settings are only reachable with the database open, so its status is decided.
        databaseProtection = (databaseStartup.decided as? DatabaseStatus.Ready)?.protection
            ?: DatabaseProtection.NotEncrypted,
        nospam = if (nospamAvailable()) getNospam() else null,
        disableScreenshots = getDisableScreenshots(),
        appLock = readAppLock(),
        notificationContent = notificationHelper.content,
        removeMetadata = settings.removeMetadata,
        anonymiseFileNames = settings.anonymiseFileNames,
        sendTyping = settings.sendTypingNotifications,
        autoAwayEnabled = getAutoAwayEnabled(),
        autoAwaySeconds = getAutoAwaySeconds(),
        ftAutoAccept = getFtAutoAccept(),
        confirmCalling = getConfirmCalling(),
        runAtStartup = getRunAtStartup(),
        confirmQuitting = getConfirmQuitting(),
        batteryOptimization = readBatteryOptimization(),
        wakeUp = readWakeUp(),
        udpEnabled = getUdpEnabled(),
        proxyType = getProxyType(),
        proxyAddress = getProxyAddress(),
        proxyPort = getProxyPort(),
        bootstrapNodeSource = getBootstrapNodeSource(),
    )

    private fun readBatteryOptimization(): BatteryOptimization {
        val power = context.getSystemService<PowerManager>() ?: return BatteryOptimization.Unknown
        return if (power.isIgnoringBatteryOptimizations(context.packageName)) {
            BatteryOptimization.Off
        } else {
            BatteryOptimization.On
        }
    }

    /** Reads again whether battery optimisation applies to Toxi: the user may have changed it in Android's settings. */
    fun refreshBatteryOptimization() {
        val now = readBatteryOptimization()
        if (now != state.batteryOptimization) state = state.copy(batteryOptimization = now)
    }

    private fun readAppLock() = appLock.state.value.let { lock ->
        AppLockSettings(
            enabled = lock.enabled,
            timeout = lock.timeout,
            availability = deviceAuthentication.availability(),
            blocksScreenshots = appLockBlocksScreenshots(),
        )
    }

    /** Reads again whether the device has a screen lock: the user may have set or removed it in Android's settings. */
    fun refreshAppLock() {
        val now = readAppLock()
        if (now != state.appLock) state = state.copy(appLock = now)
    }

    /** Only after Android confirmed the screen lock or biometrics (SettingsFragment). */
    fun turnOnAppLock() {
        appLock.turnOn()
        refreshAppLock()
    }

    fun turnOffAppLock() {
        appLock.turnOff()
        refreshAppLock()
    }

    fun setAppLockTimeout(timeout: AppLockTimeout) {
        appLock.setTimeout(timeout)
        refreshAppLock()
    }

    private fun readWakeUp() = WakeUpState(
        reachability = wakeUpStore.reachability,
        distributorAvailable = wakeUpSwitch.distributorAvailable(),
        distributor = wakeUpSwitch.distributor()?.let(::appLabel),
        registration = wakeUpStore.registration,
        pushServer = wakeUpStore.endpoint?.toUri()?.host,
        failure = wakeUpStore.failure,
    )

    private fun appLabel(packageName: String): String? = try {
        val packages = context.packageManager
        packages.getApplicationLabel(packages.getApplicationInfo(packageName, 0)).toString()
    } catch (e: PackageManager.NameNotFoundException) {
        Log.w(TAG, "Distributor not found: $e")
        null
    }

    /** Reads again how Toxi is reachable: a distributor app may have been installed or removed meanwhile. */
    fun refreshWakeUp() {
        val now = readWakeUp()
        if (now != state.wakeUp) state = state.copy(wakeUp = now)
    }

    /**
     * Turns wake-up via UnifiedPush on, after the user confirmed what it means. [done] gets whether a
     * distributor was picked; the push address comes later.
     */
    fun turnOnWakeUp(activity: Activity, done: (Boolean) -> Unit) {
        wakeUpSwitch.turnOn(activity) { found ->
            refreshWakeUp()
            done(found)
        }
        refreshWakeUp()
    }

    /** Back to always online; contacts who may have the address are told to forget it. */
    fun turnOffWakeUp() {
        wakeUpSwitch.turnOff()
        refreshWakeUp()
    }

    fun nospamAvailable(): Boolean = tox.started
    fun getNospam(): Int = tox.nospam
    private val _nospamSaved = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Emits each time a new NoSpam has been written to the profile on disk. */
    val nospamSaved: SharedFlow<Unit> get() = _nospamSaved

    /** Does nothing while Tox is not running or is being restarted by [commit]. */
    fun setNospam(value: Int) {
        if (committing || !tox.started) return
        val written = tox.changeNospam(value)
        state = state.copy(nospam = value)
        viewModelScope.launch {
            written.join()
            // A save that failed ends cancelled; then nothing is claimed.
            if (!written.isCancelled) _nospamSaved.emit(Unit)
        }
    }

    // The trickery here is because the values in the dropdown are 0, 1, 2 for auto, no, yes;
    // while in Android, the values are -1, 1, 2 for auto, no, yes; so we map -1 to 0 when getting,
    // and 0 to -1 when setting.
    fun getTheme(): Int = max(0, settings.theme)
    fun setTheme(theme: Int) {
        settings.theme = when (theme) {
            0 -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            1 -> AppCompatDelegate.MODE_NIGHT_NO
            2 -> AppCompatDelegate.MODE_NIGHT_YES
            else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        }
        state = state.copy(theme = getTheme())
    }

    fun getAccent(): ToxiVariant = settings.accent

    /** Returns whether the accent changed, in which case the activity has to be recreated. */
    fun setAccent(accent: ToxiVariant): Boolean {
        if (settings.accent == accent) return false
        settings.accent = accent
        state = state.copy(accent = accent)
        return true
    }

    fun getAppIcon(): ToxiVariant = settings.appIcon

    /** Returns whether the launcher icon changed. */
    fun setAppIcon(icon: ToxiVariant): Boolean {
        if (settings.appIcon == icon) return false
        settings.appIcon = icon
        state = state.copy(appIcon = icon)
        return true
    }

    fun getFtAutoAccept(): FtAutoAccept = settings.ftAutoAccept
    fun setFtAutoAccept(autoAccept: FtAutoAccept) {
        settings.ftAutoAccept = autoAccept
        state = state.copy(ftAutoAccept = autoAccept)
    }

    fun getUdpEnabled(): Boolean = settings.udpEnabled
    fun setUdpEnabled(enabled: Boolean) {
        if (enabled == getUdpEnabled()) return
        settings.udpEnabled = enabled
        restartNeeded = true
        state = state.copy(udpEnabled = enabled)
    }

    fun getRunAtStartup(): Boolean = settings.runAtStartup
    fun setRunAtStartup(enabled: Boolean) {
        settings.runAtStartup = enabled
        state = state.copy(runAtStartup = enabled)
    }

    fun getAutoAwayEnabled() = settings.autoAwayEnabled
    fun setAutoAwayEnabled(enabled: Boolean) {
        settings.autoAwayEnabled = enabled
        state = state.copy(autoAwayEnabled = enabled)
    }

    fun getConfirmQuitting(): Boolean = settings.confirmQuitting
    fun setConfirmQuitting(enabled: Boolean) {
        settings.confirmQuitting = enabled
        state = state.copy(confirmQuitting = enabled)
    }

    fun getConfirmCalling(): Boolean = settings.confirmCalling
    fun setConfirmCalling(enabled: Boolean) {
        settings.confirmCalling = enabled
        state = state.copy(confirmCalling = enabled)
    }

    fun getAutoAwaySeconds() = settings.autoAwaySeconds
    fun setAutoAwaySeconds(seconds: Long) {
        settings.autoAwaySeconds = seconds
        state = state.copy(autoAwaySeconds = seconds)
    }

    fun commit() {
        if (!restartNeeded) {
            _committed.value = true
            return
        }

        // A second "back" while Tox restarts must not restart it again.
        if (committing) return
        committing = true
        state = state.copy(applying = true)

        viewModelScope.launch {
            // Tox is restarted with the password the profile has on disk: a change on its way is waited for.
            pendingPasswordChange?.join()
            val password = tox.password
            toxStarter.stopTox()
            while (tox.started) {
                delay(TOX_SHUTDOWN_POLL_DELAY_MS)
            }
            toxStarter.tryLoadTox(password)
            _committed.value = true
        }
    }

    private var checkProxyJob: Job? = null
    fun checkProxy() {
        checkProxyJob?.cancel(null)
        checkProxyJob = viewModelScope.launch(Dispatchers.IO) {
            val saveStatus = testToxSave(
                SaveOptions(saveData = null, getUdpEnabled(), getProxyType(), getProxyAddress(), getProxyPort()),
                null,
            )

            val proxyStatus = when (saveStatus) {
                ToxSaveStatus.BadProxyHost -> ProxyStatus.BadHost
                ToxSaveStatus.BadProxyPort -> ProxyStatus.BadPort
                ToxSaveStatus.BadProxyType -> ProxyStatus.BadType
                ToxSaveStatus.ProxyNotFound -> ProxyStatus.NotFound
                else -> ProxyStatus.Good
            }

            withContext(Dispatchers.Main) { state = state.copy(proxyStatus = proxyStatus) }
        }
    }

    fun getProxyType(): ProxyType = settings.proxyType
    fun setProxyType(type: ProxyType) {
        if (type != getProxyType()) {
            settings.proxyType = type
            restartNeeded = true
            // All traffic is meant to go through the proxy, so UDP is off (and locked) while one is set.
            if (type != ProxyType.None) setUdpEnabled(false)
            state = state.copy(proxyType = type)
            checkProxy()
        }
    }

    fun getProxyAddress(): String = settings.proxyAddress
    fun setProxyAddress(address: String) {
        if (address != getProxyAddress()) {
            settings.proxyAddress = address
            if (getProxyType() != ProxyType.None) {
                restartNeeded = true
            }
            state = state.copy(proxyAddress = address)
            checkProxy()
        }
    }

    fun getProxyPort(): Int = settings.proxyPort
    fun setProxyPort(port: Int) {
        if (port != getProxyPort()) {
            settings.proxyPort = port
            if (getProxyType() != ProxyType.None) {
                restartNeeded = true
            }
            state = state.copy(proxyPort = port)
            checkProxy()
        }
    }

    fun isCurrentPassword(maybeCurrentPassword: String) = tox.password == maybeCurrentPassword.ifEmpty { null }

    private var pendingPasswordChange: Deferred<Tox.PasswordChange>? = null
    private val _passwordChanged = MutableSharedFlow<Tox.PasswordChange>(extraBufferCapacity = 1)

    /** Emits the outcome of each [setPassword], once the profile is written with the new key, or is not. */
    val passwordChanged: SharedFlow<Tox.PasswordChange> get() = _passwordChanged

    /**
     * Sets, changes or removes the password; [passwordChanged] says how that went. Without a password the
     * profile is protected by this device, never stored in the clear. Returns false, and does nothing, while
     * Tox is being restarted by [commit] (the profile it would be written with is on its way out) or while
     * an earlier change is still being written.
     */
    fun setPassword(newPassword: String): Boolean {
        if (committing || !tox.started || pendingPasswordChange?.isActive == true) return false
        val change = tox.changePassword(newPassword.ifEmpty { null })
        pendingPasswordChange = change
        viewModelScope.launch {
            val result = change.await()
            state = state.copy(hasPassword = tox.password != null, profileProtection = tox.protection.value)
            _passwordChanged.emit(result)
        }
        return true
    }

    fun getBootstrapNodeSource(): BootstrapNodeSource = settings.bootstrapNodeSource
    fun setBootstrapNodeSource(source: BootstrapNodeSource) {
        settings.bootstrapNodeSource = source
        nodeRegistry.reset()
        restartNeeded = true
        state = state.copy(bootstrapNodeSource = source, nodeImportError = null)
    }

    /**
     * Makes the JSON file at [uri] the list of bootstrap nodes. The source
     * only changes once the file has been checked and copied; otherwise the
     * state says what went wrong.
     */
    fun importNodes(uri: Uri) {
        viewModelScope.launch {
            val error = try {
                when {
                    !validateNodeJson(uri) -> NodeImportError.NoNodes
                    !importNodeJson(uri) -> NodeImportError.CopyFailed
                    else -> null
                }
            } catch (e: IOException) {
                Log.e(TAG, "Importing bootstrap nodes failed: $e")
                NodeImportError.CopyFailed
            } catch (e: SecurityException) {
                Log.e(TAG, "Importing bootstrap nodes failed: $e")
                NodeImportError.CopyFailed
            }
            if (error == null) {
                setBootstrapNodeSource(BootstrapNodeSource.UserProvided)
            } else {
                state = state.copy(nodeImportError = error)
            }
        }
    }

    suspend fun validateNodeJson(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val bytes = resolver.openInputStream(uri)?.use {
            it.readBytes()
        } ?: return@withContext false

        return@withContext nodeParser.parse(bytes.decodeToString()).isNotEmpty()
    }

    suspend fun importNodeJson(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val bytes = resolver.openInputStream(uri)?.use {
            it.readBytes()
        } ?: return@withContext false

        val out = File(context.filesDir, "user_nodes.json")
        out.delete()
        if (!out.createNewFile()) return@withContext false

        out.outputStream().use { it.write(bytes) }
        return@withContext true
    }

    fun setRemoveMetadata(remove: Boolean) {
        settings.removeMetadata = remove
        state = state.copy(removeMetadata = remove)
    }

    fun setAnonymiseFileNames(anonymise: Boolean) {
        settings.anonymiseFileNames = anonymise
        state = state.copy(anonymiseFileNames = anonymise)
    }

    fun setSendTyping(send: Boolean) {
        settings.sendTypingNotifications = send
        state = state.copy(sendTyping = send)
    }

    /** Showing less also closes the notifications of messages and requests on display (NotificationHelper). */
    fun setNotificationContent(content: NotificationContent) {
        notificationHelper.content = content
        state = state.copy(notificationContent = content)
    }

    fun getDisableScreenshots(): Boolean = settings.disableScreenshots
    fun setDisableScreenshots(disable: Boolean) {
        settings.disableScreenshots = disable
        state = state.copy(disableScreenshots = disable)
    }
}
