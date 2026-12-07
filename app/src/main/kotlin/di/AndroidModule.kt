// SPDX-FileCopyrightText: 2019-2020 aTox contributors
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.di

import android.content.ContentResolver
import android.content.Context
import dagger.Module
import dagger.Provides
import im.toxi.app.wake.HttpsWakeTransport
import im.toxi.app.wake.WakeTransport

@Module
class AndroidModule {
    @Provides
    fun provideContentResolver(context: Context): ContentResolver = context.contentResolver

    @Provides
    fun provideWakeTransport(transport: HttpsWakeTransport): WakeTransport = transport
}
