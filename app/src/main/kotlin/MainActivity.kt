// SPDX-FileCopyrightText: 2019-2025 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.ViewGroup
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.core.os.bundleOf
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavOptions
import androidx.navigation.fragment.findNavController
import im.toxi.app.db.DatabaseStartup
import im.toxi.app.db.DatabaseStatus
import im.toxi.app.di.ViewModelFactory
import im.toxi.app.lock.AppLock
import im.toxi.app.lock.AppLockState
import im.toxi.app.lock.AuthOutcome
import im.toxi.app.lock.LockAvailability
import im.toxi.app.lock.UnlockPrompt
import im.toxi.app.lock.applyWindowProtection
import im.toxi.app.settings.Settings
import im.toxi.app.settings.ToxiVariant
import im.toxi.app.tox.ToxStarter
import im.toxi.app.ui.contactlist.ARG_ADD_CONTACT
import im.toxi.app.ui.contactlist.ARG_SHARE
import im.toxi.app.ui.database.DatabaseGate
import im.toxi.app.ui.database.DatabaseStartupState
import im.toxi.app.ui.lock.AppLockScreen
import im.toxi.app.ui.lock.LockScreenState
import im.toxi.app.ui.splash.keepStartScreen
import im.toxi.app.ui.splash.updateStartScreenTheme
import im.toxi.app.ui.theme.ToxiTheme
import im.toxi.domain.tox.Tox
import im.toxi.domain.tox.ToxSaveStatus
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "MainActivity"
private const val SCHEME = "tox:"
private const val TOX_ID_LENGTH = 76
private const val STATE_DATABASE_GATE = "database_gate"

class MainActivity : AppCompatActivity() {
    @Inject
    lateinit var vmFactory: ViewModelFactory

    @Inject
    lateinit var autoAway: AutoAway

    @Inject
    lateinit var settings: Settings

    @Inject
    lateinit var tox: Tox

    @Inject
    lateinit var toxStarter: ToxStarter

    /** The database is not open; this activity shows why instead of the app (see [DatabaseStartup]). */
    private var databaseGate: DatabaseStartupState? by mutableStateOf(null)

    /**
     * What the system handed in while the database was not open yet: the screens of an earlier run.
     * Handed back when the state is saved, so that the activity that follows restores them.
     */
    private var stateBehindGate: Bundle? = null

    /** The app lock (App.appLock): while it is closed, the lock screen stands in front and no screen exists. */
    private lateinit var appLock: AppLock

    /** Android's prompt for the screen lock or biometrics, made in onCreate so that it survives a rotation. */
    private lateinit var unlockPrompt: UnlockPrompt

    private var lockScreen: LockScreenState by mutableStateOf(LockScreenState.Locked())

    private lateinit var lockOverlay: ComposeView

    /** Whether the screens are held below "created" (no views) as the lock last asked; null before the first time. */
    private var screensHeld: Boolean? = null

    private var windowLockEnabled: Boolean? = null

    /** While locked, back leaves Toxi instead of going back in the screens behind the lock. */
    private val backWhileLocked = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            moveTaskToBack(true)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // First of all: from the start screen's theme in the manifest to the app's (values/splash.xml).
        val startScreen = installSplashScreen()
        val startup = (application as App).databaseStartup
        // Only what is already decided: deciding asks the keystore and opens the database, and a
        // plaintext database of an older version is converted first. None of that on this thread.
        val status = startup.decided
        if (status !is DatabaseStatus.Ready) {
            // Nothing of the app's object graph is touched on this path: it would open the database.
            val settings = Settings(this)
            theme.applyStyle(settings.accent.accentOverlay, true)
            // Without the saved state: its screens need the database.
            stateBehindGate = savedInstanceState
            super.onCreate(null)
            setUpLock(settings)
            showDatabaseGate(startup, status, settings)
            showLockScreen(settings.accent)
            // While the decision is pending, the start screen stays instead of an empty background.
            val shownAt = SystemClock.uptimeMillis()
            startScreen.setKeepOnScreenCondition {
                keepStartScreen(databaseGate, SystemClock.uptimeMillis() - shownAt)
            }
            return
        }

        (application as App).component.inject(this)

        // Before super.onCreate so that AppCompat and every view see the accent colour.
        theme.applyStyle(settings.accent.accentOverlay, true)

        super.onCreate(savedInstanceState)

        setUpLock(settings)

        setContentView(R.layout.activity_main)
        showLockScreen(settings.accent)

        // Only handle intent the first time it triggers the app: on a new start, or when the
        // start-up screen of the database gave way to the app.
        if (savedInstanceState != null && !savedInstanceState.getBoolean(STATE_DATABASE_GATE)) return
        handleIntent(intent)
    }

    private fun setUpLock(settings: Settings) {
        val app = application as App
        appLock = app.appLock
        unlockPrompt = app.deviceAuthentication.prompt(this, ::unlockAnswered)
        onBackPressedDispatcher.addCallback(this, backWhileLocked)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        lifecycleScope.launch {
            appLock.state.collect { follow(it, settings) }
        }
    }

    /**
     * The lock screen over everything else in the window. The screens behind it are not only covered: while
     * the lock is closed the navigation host is held at "created", so no screen has a view and nothing of
     * Toxi's content is composed (and no chat counts as open, so its messages are not marked read).
     */
    private fun showLockScreen(accent: ToxiVariant) {
        lockOverlay = ComposeView(this).apply {
            setContent {
                ToxiTheme(accent) {
                    val state by appLock.state.collectAsState()
                    if (state.locked) AppLockScreen(lockScreen, onUnlock = ::askToUnlock, onTurnOff = ::turnOffLock)
                }
            }
        }
        addContentView(
            lockOverlay,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        follow(appLock.state.value, Settings(this))
    }

    private fun follow(state: AppLockState, settings: Settings) {
        backWhileLocked.isEnabled = state.locked
        if (::lockOverlay.isInitialized) lockOverlay.isVisible = state.locked
        if (!state.locked) lockScreen = LockScreenState.Locked()
        if (windowLockEnabled != state.enabled) {
            windowLockEnabled = state.enabled
            applyWindowProtection(settings.disableScreenshots, state.enabled)
        }
        holdScreens(state.locked)
    }

    private fun holdScreens(hold: Boolean) {
        if (screensHeld == hold) return
        val host = supportFragmentManager.findFragmentById(R.id.nav_host_fragment) ?: return
        screensHeld = hold
        supportFragmentManager.beginTransaction()
            .setMaxLifecycle(host, if (hold) Lifecycle.State.CREATED else Lifecycle.State.RESUMED)
            // Also from onStart, before the state saved in onStop is cleared; the lock state lives in App.
            .commitNowAllowingStateLoss()
    }

    private fun askToUnlock() {
        if ((application as App).deviceAuthentication.availability() == LockAvailability.NoScreenLock) {
            lockScreen = LockScreenState.NoScreenLock
            return
        }
        lockScreen = LockScreenState.Locked()
        appLock.prompted()
        unlockPrompt.show(getString(R.string.app_lock_prompt_title), getString(R.string.app_lock_prompt_subtitle))
    }

    private fun unlockAnswered(outcome: AuthOutcome) {
        when (outcome) {
            AuthOutcome.Succeeded -> appLock.authenticated()
            AuthOutcome.Canceled -> {
                appLock.promptEnded()
                lockScreen = LockScreenState.Locked()
            }
            AuthOutcome.NoScreenLock -> {
                appLock.promptEnded()
                lockScreen = LockScreenState.NoScreenLock
            }
            is AuthOutcome.Failed -> {
                appLock.promptEnded()
                lockScreen = LockScreenState.Locked(outcome.message)
            }
        }
    }

    /**
     * Only offered while the device has no screen lock: removing it in Android's settings takes the screen lock
     * itself, so this gives nobody a way in that the screen lock did not already give.
     */
    private fun turnOffLock() {
        if ((application as App).deviceAuthentication.availability() != LockAvailability.NoScreenLock) {
            lockScreen = LockScreenState.Locked()
            return
        }
        appLock.turnOff()
    }

    /** [status] is null while it is still to be decided, which is then done off the main thread. */
    private fun showDatabaseGate(startup: DatabaseStartup, status: DatabaseStatus?, settings: Settings) {
        val converting = status == null && startup.migrationPending
        databaseGate = status?.let(::gateStateOf) ?: DatabaseStartupState.Working(converting)
        setContentView(
            ComposeView(this).apply {
                setContent {
                    ToxiTheme(settings.accent) {
                        // Behind the lock screen nothing is composed, not even this.
                        val locked = appLock.state.collectAsState().value.locked
                        databaseGate?.takeUnless { locked }?.let { state ->
                            DatabaseGate(
                                state,
                                onRetry = { decide { startup.retry() } },
                                onContinueUnencrypted = { decide { startup.continueUnencrypted() } },
                                onDeleteHistory = { decide { startup.deleteUnreadable() } },
                            )
                        }
                    }
                }
            },
        )
        if (status == null) decide(first = true, converting) { startup.status() }
    }

    private fun decide(first: Boolean = false, converting: Boolean = false, action: () -> DatabaseStatus) {
        // One at a time; the first call finds the state it has just been given.
        if (databaseGate is DatabaseStartupState.Working && !first) return
        databaseGate = DatabaseStartupState.Working(converting)
        lifecycleScope.launch {
            val status = withContext(Dispatchers.IO) { action() }
            if (status is DatabaseStatus.Ready) {
                // Start over, this time into the app.
                recreate()
            } else {
                databaseGate = gateStateOf(status)
            }
        }
    }

    private fun gateStateOf(status: DatabaseStatus): DatabaseStartupState = when (status) {
        is DatabaseStatus.Unreadable -> DatabaseStartupState.Unreadable(status.code, status.partlyDeleted)
        is DatabaseStatus.NotEncrypted -> DatabaseStartupState.NotEncrypted(status.code)
        is DatabaseStatus.Ready -> DatabaseStartupState.Working(migrating = false)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val behindGate = stateBehindGate
        if (databaseGate != null && behindGate != null) {
            // This activity only stood in front of the one whose state this is.
            outState.clear()
            outState.putAll(behindGate)
            return
        }
        outState.putBoolean(STATE_DATABASE_GATE, databaseGate != null)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (databaseGate != null) {
            // Kept for when the app itself is on the screen.
            setIntent(intent)
            return
        }
        handleIntent(intent)
    }

    override fun onPause() {
        super.onPause()
        if (::autoAway.isInitialized) autoAway.onBackground()
    }

    override fun onStart() {
        // Before the screens start: if Toxi was away long enough, they stay without views.
        appLock.returned()
        follow(appLock.state.value, Settings(this))
        super.onStart()
        if (::tox.isInitialized) resumeAfterWakeUpWindow()
    }

    /**
     * Wake-up via UnifiedPush: the service may have stopped Tox while the app was away from the screen. The
     * screen that is shown again needs it, so Tox is started again; if that does not work by itself (a password,
     * a broken proxy), the home screen takes over, which asks for what is missing.
     */
    private fun resumeAfterWakeUpWindow() {
        val stopping = (application as App).wakeKeeper.takeStoppedForWindow() ?: return
        lifecycleScope.launch {
            stopping.join()
            if (tox.started) return@launch
            if (toxStarter.tryLoadTox(null) == ToxSaveStatus.Ok) return@launch
            val nav = supportFragmentManager.findFragmentById(R.id.nav_host_fragment)?.findNavController()
                ?: return@launch
            nav.navigate(
                R.id.contactListFragment,
                null,
                NavOptions.Builder().setPopUpTo(R.id.contactListFragment, inclusive = true).build(),
            )
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) appLock.left()
        // Also when a change of the light/dark setting recreates the activity.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) updateStartScreenTheme()
    }

    override fun onResume() {
        super.onResume()
        if (::autoAway.isInitialized) autoAway.onForeground()
        if (!appLock.locked) return
        val noScreenLock =
            (application as App).deviceAuthentication.availability() == LockAvailability.NoScreenLock
        if (noScreenLock) {
            lockScreen = LockScreenState.NoScreenLock
        } else {
            // A screen lock was set again while Toxi was away.
            if (lockScreen == LockScreenState.NoScreenLock) lockScreen = LockScreenState.Locked()
            if (appLock.takeAutoPrompt()) askToUnlock()
        }
    }

    private fun handleIntent(intent: Intent) {
        when (intent.action) {
            Intent.ACTION_VIEW -> handleToxLinkIntent(intent)
            Intent.ACTION_SEND -> handleShareIntent(intent)
        }
    }

    private fun handleToxLinkIntent(intent: Intent) {
        val data = intent.dataString ?: ""
        // The link holds a Tox ID: never logged, only whether it was usable.
        Log.i(TAG, "Got a tox: link")
        if (!data.startsWith(SCHEME) || data.length != SCHEME.length + TOX_ID_LENGTH) {
            Log.e(TAG, "Got a malformed tox: link (${data.length} characters)")
            return
        }

        supportFragmentManager.findFragmentById(R.id.nav_host_fragment)?.findNavController()?.navigate(
            R.id.contactListFragment,
            bundleOf(ARG_ADD_CONTACT to data.drop(SCHEME.length)),
        )
    }

    private fun handleShareIntent(intent: Intent) {
        if (intent.type != "text/plain") {
            Log.e(TAG, "Got unsupported share type ${intent.type}")
            return
        }

        val data = intent.getStringExtra(Intent.EXTRA_TEXT)
        if (data.isNullOrEmpty()) {
            Log.e(TAG, "Got share intent with no data")
            return
        }

        // What was shared is the user's text: its length only.
        Log.i(TAG, "Got a text share (${data.length} characters)")
        val navController =
            supportFragmentManager.findFragmentById(R.id.nav_host_fragment)?.findNavController() ?: return
        navController.navigate(R.id.contactListFragment, bundleOf(ARG_SHARE to data))
    }
}
