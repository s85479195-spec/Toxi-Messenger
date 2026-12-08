// SPDX-FileCopyrightText: 2019-2021 aTox contributors
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.di

import androidx.lifecycle.ViewModel
import dagger.Binds
import dagger.MapKey
import dagger.Module
import dagger.multibindings.IntoMap
import im.toxi.app.ui.addcontact.AddContactViewModel
import im.toxi.app.ui.call.CallViewModel
import im.toxi.app.ui.chat.ChatViewModel
import im.toxi.app.ui.contactlist.ContactListViewModel
import im.toxi.app.ui.contactprofile.ContactProfileViewModel
import im.toxi.app.ui.createprofile.CreateProfileViewModel
import im.toxi.app.ui.friendrequest.FriendRequestViewModel
import im.toxi.app.ui.group.GroupChatViewModel
import im.toxi.app.ui.group.GroupInfoViewModel
import im.toxi.app.ui.group.NewGroupViewModel
import im.toxi.app.ui.licenses.LicensesViewModel
import im.toxi.app.ui.settings.SettingsViewModel
import im.toxi.app.ui.userprofile.UserProfileViewModel
import im.toxi.app.ui.vpn.VpnViewModel
import kotlin.reflect.KClass

@MustBeDocumented
@Target(
    AnnotationTarget.FUNCTION,
    AnnotationTarget.PROPERTY_GETTER,
    AnnotationTarget.PROPERTY_SETTER,
)
@Retention(AnnotationRetention.RUNTIME)
@MapKey
annotation class ViewModelKey(val value: KClass<out ViewModel>)

@Suppress("unused")
@Module
abstract class ViewModelModule {
    @Binds
    @IntoMap
    @ViewModelKey(AddContactViewModel::class)
    abstract fun bindAddContactViewModel(vm: AddContactViewModel): ViewModel

    @Binds
    @IntoMap
    @ViewModelKey(CallViewModel::class)
    abstract fun bindCallViewModel(vm: CallViewModel): ViewModel

    @Binds
    @IntoMap
    @ViewModelKey(ChatViewModel::class)
    abstract fun bindChatViewModel(vm: ChatViewModel): ViewModel

    @Binds
    @IntoMap
    @ViewModelKey(ContactListViewModel::class)
    abstract fun bindContactListViewModel(vm: ContactListViewModel): ViewModel

    @Binds
    @IntoMap
    @ViewModelKey(ContactProfileViewModel::class)
    abstract fun bindContactProfileViewModel(vm: ContactProfileViewModel): ViewModel

    @Binds
    @IntoMap
    @ViewModelKey(FriendRequestViewModel::class)
    abstract fun bindFriendRequestViewModel(vm: FriendRequestViewModel): ViewModel

    @Binds
    @IntoMap
    @ViewModelKey(VpnViewModel::class)
    abstract fun bindVpnViewModel(vm: VpnViewModel): ViewModel

    @Binds
    @IntoMap
    @ViewModelKey(LicensesViewModel::class)
    abstract fun bindLicensesViewModel(vm: LicensesViewModel): ViewModel

    @Binds
    @IntoMap
    @ViewModelKey(CreateProfileViewModel::class)
    abstract fun bindProfileViewModel(vm: CreateProfileViewModel): ViewModel

    @Binds
    @IntoMap
    @ViewModelKey(SettingsViewModel::class)
    abstract fun bindSettingsViewModel(vm: SettingsViewModel): ViewModel

    @Binds
    @IntoMap
    @ViewModelKey(UserProfileViewModel::class)
    abstract fun bindUserProfileViewModel(vm: UserProfileViewModel): ViewModel

    @Binds
    @IntoMap
    @ViewModelKey(GroupChatViewModel::class)
    abstract fun bindGroupChatViewModel(vm: GroupChatViewModel): ViewModel

    @Binds
    @IntoMap
    @ViewModelKey(GroupInfoViewModel::class)
    abstract fun bindGroupInfoViewModel(vm: GroupInfoViewModel): ViewModel

    @Binds
    @IntoMap
    @ViewModelKey(NewGroupViewModel::class)
    abstract fun bindNewGroupViewModel(vm: NewGroupViewModel): ViewModel
}
