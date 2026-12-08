// SPDX-FileCopyrightText: 2019-2020 aTox contributors
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.di

import android.content.ContentResolver
import android.content.Context
import dagger.Module
import dagger.Provides
import im.toxi.app.App
import im.toxi.app.lock.AppLock
import im.toxi.app.lock.DeviceAuthentication
import im.toxi.app.wake.ConnectorUnifiedPush
import im.toxi.app.wake.HttpsWakeTransport
import im.toxi.app.wake.UnifiedPushClient
import im.toxi.app.wake.WakeKeeper
import im.toxi.app.wake.WakeTransport

@Module
class AndroidModule {
    @Provides
    fun provideContentResolver(context: Context): ContentResolver = context.contentResolver

    @Provides
    fun provideWakeTransport(transport: HttpsWakeTransport): WakeTransport = transport

    @Provides
    fun provideUnifiedPushClient(client: ConnectorUnifiedPush): UnifiedPushClient = client

    /** One per process, held by the application: it is needed before the database (and this graph) exists. */
    @Provides
    fun provideWakeKeeper(context: Context): WakeKeeper = (context.applicationContext as App).wakeKeeper

    @Provides
    fun provideAppLock(context: Context): AppLock = (context.applicationContext as App).appLock

    @Provides
    fun provideDeviceAuthentication(context: Context): DeviceAuthentication =
        (context.applicationContext as App).deviceAuthentication
}
