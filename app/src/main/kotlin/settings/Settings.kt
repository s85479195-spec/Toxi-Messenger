// SPDX-FileCopyrightText: 2020-2025 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2022 aTox contributors
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.settings

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import im.toxi.app.BootReceiver
import im.toxi.app.MainActivity
import im.toxi.app.lock.AppLockStore
import im.toxi.app.lock.AppLockTimeout
import im.toxi.domain.tox.ProxyType
import javax.inject.Inject

enum class FtAutoAccept {
    None,
    Images,
    All,
}

enum class BootstrapNodeSource {
    BuiltIn,
    UserProvided,
}

class Settings @Inject constructor(private val ctx: Context) : AppLockStore {
    private val preferences = PreferenceManager.getDefaultSharedPreferences(ctx)

    var theme: Int
        // Dark by default: the Toxi design is built on black, like the icon.
        get() = preferences.getInt("theme", AppCompatDelegate.MODE_NIGHT_YES)
        set(theme) {
            preferences.edit { putInt("theme", theme) }
            AppCompatDelegate.setDefaultNightMode(theme)
        }

    var accent: ToxiVariant
        get() = ToxiVariant.fromKey(preferences.getString("accent", null))
        set(accent) = preferences.edit { putString("accent", accent.key) }

    /**
     * The launcher icon, read from and written to the enabled state of the
     * launcher `<activity-alias>` entries, so it cannot drift from what the
     * launcher shows.
     */
    var appIcon: ToxiVariant
        get() = ToxiVariant.entries.firstOrNull { isLauncherAliasEnabled(it) } ?: ToxiVariant.Default
        set(icon) {
            // Enable the new entry before disabling the others so there is
            // always at least one way to open the app from the launcher.
            setLauncherAliasEnabled(icon, true)
            ToxiVariant.entries.filter { it != icon }.forEach { setLauncherAliasEnabled(it, false) }
        }

    // The aliases sit next to MainActivity in the manifest namespace, which
    // differs from the package name in debug builds (applicationIdSuffix).
    private fun launcherAlias(variant: ToxiVariant) = ComponentName(
        ctx.packageName,
        "${MainActivity::class.java.name.substringBeforeLast('.')}.${variant.launcherAlias}",
    )

    private fun isLauncherAliasEnabled(variant: ToxiVariant): Boolean =
        when (ctx.packageManager.getComponentEnabledSetting(launcherAlias(variant))) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> variant == ToxiVariant.Default
            else -> false
        }

    private fun setLauncherAliasEnabled(variant: ToxiVariant, enabled: Boolean) {
        val state = if (enabled) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        ctx.packageManager.setComponentEnabledSetting(launcherAlias(variant), state, PackageManager.DONT_KILL_APP)
    }

    var udpEnabled: Boolean
        get() = preferences.getBoolean("udp_enabled", false)
        set(enabled) = preferences.edit { putBoolean("udp_enabled", enabled) }

    var runAtStartup: Boolean
        get() = ctx.packageManager.getComponentEnabledSetting(
            ComponentName(ctx, BootReceiver::class.java),
        ) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        set(runAtStartup) {
            val state = if (runAtStartup) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            } else {
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            }

            ctx.packageManager.setComponentEnabledSetting(
                ComponentName(ctx, BootReceiver::class.java),
                state,
                PackageManager.DONT_KILL_APP,
            )
        }

    var autoAwayEnabled: Boolean
        get() = preferences.getBoolean("auto_away_enabled", false)
        set(enabled) = preferences.edit { putBoolean("auto_away_enabled", enabled) }

    var autoAwaySeconds: Long
        get() = preferences.getLong("auto_away_seconds", 180)
        set(seconds) = preferences.edit { putLong("auto_away_seconds", seconds) }

    var proxyType: ProxyType
        get() = ProxyType.entries[preferences.getInt("proxy_type", 0)]
        set(type) = preferences.edit { putInt("proxy_type", type.ordinal) }

    var proxyAddress: String
        get() = preferences.getString("proxy_address", null) ?: ""
        set(address) = preferences.edit { putString("proxy_address", address) }

    var proxyPort: Int
        get() = preferences.getInt("proxy_port", 0)
        set(port) = preferences.edit { putInt("proxy_port", port) }

    var ftAutoAccept: FtAutoAccept
        get() = FtAutoAccept.entries[preferences.getInt("ft_auto_accept", 0)]
        set(autoAccept) = preferences.edit { putInt("ft_auto_accept", autoAccept.ordinal) }

    var bootstrapNodeSource: BootstrapNodeSource
        get() = BootstrapNodeSource.entries[preferences.getInt("bootstrap_node_source", 0)]
        set(source) = preferences.edit { putInt("bootstrap_node_source", source.ordinal) }

    var disableScreenshots: Boolean
        get() = preferences.getBoolean("disable_screenshots", false)
        set(disable) = preferences.edit { putBoolean("disable_screenshots", disable) }

    /** Read once per process by App.appLock, which is what the app follows; change it through that. */
    override var appLockEnabled: Boolean
        get() = preferences.getBoolean("app_lock", false)
        set(enabled) = preferences.edit { putBoolean("app_lock", enabled) }

    override var appLockTimeout: AppLockTimeout
        get() = AppLockTimeout.fromKey(preferences.getString("app_lock_timeout", null))
        set(timeout) = preferences.edit { putString("app_lock_timeout", timeout.key) }

    var confirmQuitting: Boolean
        get() = preferences.getBoolean("confirm_quitting", true)
        set(confirm) = preferences.edit { putBoolean("confirm_quitting", confirm) }

    var confirmCalling: Boolean
        get() = preferences.getBoolean("confirm_calling", true)
        set(confirm) = preferences.edit { putBoolean("confirm_calling", confirm) }

    /**
     * Send a copy without metadata where Toxi can make one, and ask before sending a file where it
     * cannot. On unless turned off: what a picture says about where and with what it was taken is rarely
     * meant to be sent along.
     */
    var removeMetadata: Boolean
        get() = preferences.getBoolean("remove_metadata", true)
        set(remove) = preferences.edit { putBoolean("remove_metadata", remove) }

    /**
     * Announce files under a random name. Off unless turned on: only the contact the file goes to sees
     * the name, and for a document the name is usually part of what the sender wants to say.
     */
    var anonymiseFileNames: Boolean
        get() = preferences.getBoolean("anonymise_file_names", false)
        set(anonymise) = preferences.edit { putBoolean("anonymise_file_names", anonymise) }

    /**
     * The home screen said that a profile only this device can open comes back only from an export, and the
     * user exported the profile or put the note away. It is not said again.
     */
    var profileExportReminded: Boolean
        get() = preferences.getBoolean("profile_export_reminded", false)
        set(reminded) = preferences.edit { putBoolean("profile_export_reminded", reminded) }

    /**
     * What notifications show. Who wrote and what unless changed, as it has always been. Change it through
     * NotificationHelper.content, which also closes notifications made with more.
     */
    var notificationContent: NotificationContent
        get() = NotificationContent.fromKey(preferences.getString("notification_content", null))
        set(content) = preferences.edit { putString("notification_content", content.key) }

    /** Tell the contact when text is being written in their chat. On, as it has always been. */
    var sendTypingNotifications: Boolean
        get() = preferences.getBoolean("send_typing_notifications", true)
        set(send) = preferences.edit { putBoolean("send_typing_notifications", send) }

    /**
     * Tox runs only while the network this app uses is a VPN. Off unless turned on: without a VPN on
     * the device it would keep Tox off the network altogether.
     */
    var vpnOnly: Boolean
        get() = preferences.getBoolean("vpn_only", false)
        set(only) = preferences.edit { putBoolean("vpn_only", only) }

    /**
     * The profile in OpenVPN for Android that "Connect" starts: its id and name there. The profile
     * itself, with its keys and any password, is only in that app.
     */
    var openVpnProfile: Pair<String, String>?
        get() {
            val uuid = preferences.getString("openvpn_profile_uuid", null) ?: return null
            return uuid to (preferences.getString("openvpn_profile_name", null) ?: "")
        }
        set(profile) = preferences.edit {
            if (profile == null) {
                remove("openvpn_profile_uuid")
                remove("openvpn_profile_name")
            } else {
                putString("openvpn_profile_uuid", profile.first)
                putString("openvpn_profile_name", profile.second)
            }
        }
}
