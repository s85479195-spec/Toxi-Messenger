// SPDX-FileCopyrightText: 2019-2021 aTox contributors
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.di

import android.content.Context
import dagger.BindsInstance
import dagger.Component
import im.toxi.app.ActionReceiver
import im.toxi.app.BootReceiver
import im.toxi.app.MainActivity
import im.toxi.app.ToxService
import im.toxi.app.wake.PushAddressSharer
import im.toxi.domain.tox.Tox
import javax.inject.Singleton

@Singleton
@Component(
    modules = [
        AndroidModule::class,
        AppModule::class,
        DatabaseModule::class,
        DaoModule::class,
        ViewModelModule::class,
    ],
)
interface AppComponent {
    @Component.Factory
    interface Factory {
        fun create(@BindsInstance appContext: Context): AppComponent
    }

    fun inject(activity: MainActivity)
    fun inject(service: ToxService)
    fun inject(receiver: BootReceiver)
    fun inject(receiver: ActionReceiver)

    fun tox(): Tox
    fun pushAddressSharer(): PushAddressSharer
}
