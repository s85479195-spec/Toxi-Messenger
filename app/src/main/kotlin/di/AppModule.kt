// SPDX-FileCopyrightText: 2021-2022 Robin Lindén <dev@robinlinden.eu>
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.di

import android.content.Context
import dagger.Module
import dagger.Provides
import im.toxi.app.tox.BootstrapNodeRegistryImpl
import im.toxi.domain.tox.AndroidSaveManager
import im.toxi.domain.tox.BootstrapNodeRegistry
import im.toxi.domain.tox.SaveManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers

@Module
class AppModule {
    @Provides
    fun provideBootstrapNodeRegistry(nodeRegistry: BootstrapNodeRegistryImpl): BootstrapNodeRegistry = nodeRegistry

    @Provides
    fun provideCoroutineScope(): CoroutineScope = CoroutineScope(Dispatchers.Default)

    @Provides
    fun provideSaveManager(ctx: Context): SaveManager = AndroidSaveManager(ctx)
}
