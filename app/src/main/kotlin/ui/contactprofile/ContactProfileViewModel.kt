// SPDX-FileCopyrightText: 2019-2025 Robin Lindén <dev@robinlinden.eu>
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.contactprofile

import androidx.lifecycle.LiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.asLiveData
import im.toxi.core.vo.Contact
import im.toxi.core.vo.PublicKey
import im.toxi.domain.feature.ContactManager
import javax.inject.Inject

class ContactProfileViewModel @Inject constructor(contactManager: ContactManager) : ViewModel() {
    var publicKey: PublicKey = PublicKey("")
    val contact: LiveData<Contact> by lazy { contactManager.get(publicKey).asLiveData() }
}
