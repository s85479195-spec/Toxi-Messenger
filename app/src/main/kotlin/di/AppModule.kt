// SPDX-FileCopyrightText: 2021-2022 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.di

import android.content.Context
import dagger.Module
import dagger.Provides
import im.toxi.app.tox.BootstrapNodeRegistryImpl
import im.toxi.app.vpn.AndroidVpnGuard
import im.toxi.app.vpn.OpenVpnController
import im.toxi.app.vpn.OpenVpnForAndroid
import im.toxi.domain.tox.AndroidSaveManager
import im.toxi.domain.tox.BootstrapNodeRegistry
import im.toxi.domain.tox.DeviceProfileKeys
import im.toxi.domain.tox.SaveManager
import im.toxi.domain.tox.Tox
import im.toxi.domain.tox.ToxGroups
import im.toxi.domain.tox.WrappedDeviceProfileKeys
import im.toxi.domain.vpn.VpnGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers

@Module
class AppModule {
    @Provides
    fun provideBootstrapNodeRegistry(nodeRegistry: BootstrapNodeRegistryImpl): BootstrapNodeRegistry = nodeRegistry

    @Provides
    fun provideVpnGuard(guard: AndroidVpnGuard): VpnGuard = guard

    @Provides
    fun provideOpenVpnController(controller: OpenVpnForAndroid): OpenVpnController = controller

    @Provides
    fun provideCoroutineScope(): CoroutineScope = CoroutineScope(Dispatchers.Default)

    @Provides
    fun provideSaveManager(ctx: Context): SaveManager = AndroidSaveManager(ctx)

    /** The device secrets of profiles without a password: wrapped by Android Keystore keys. */
    @Provides
    fun provideDeviceProfileKeys(ctx: Context): DeviceProfileKeys = WrappedDeviceProfileKeys.android(ctx)

    @Provides
    fun provideToxGroups(tox: Tox): ToxGroups = tox
}
