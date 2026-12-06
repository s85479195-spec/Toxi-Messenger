// SPDX-FileCopyrightText: 2026 aTox Modern contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package ltd.evilcorp.domain.tox

import ltd.evilcorp.core.vo.PublicKey

/**
 * Resolves toxcore friend numbers to public keys when dispatching Tox events.
 *
 * toxcore may deliver an event for a friend number we don't (or no longer) know about, e.g. while a contact is
 * being deleted. Callers get `null` for those instead of an exception, so the Tox iteration thread survives.
 *
 * Lookups are O(1). The mapping is replaced atomically, so it's safe to update it from one thread while the
 * Tox thread reads it.
 */
class FriendKeyMapping {
    @Volatile
    private var keys: Map<Int, String> = emptyMap()

    fun update(contacts: List<Pair<PublicKey, Int>>) {
        keys = contacts.associate { (publicKey, friendNo) -> friendNo to publicKey.string() }
    }

    fun keyFor(friendNo: Int): String? = keys[friendNo]
}
