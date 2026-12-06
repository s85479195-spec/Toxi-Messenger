// SPDX-FileCopyrightText: 2020-2024 Robin Lindén <dev@robinlinden.eu>
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.db

import im.toxi.core.vo.ConnectionStatus
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.Sender
import im.toxi.core.vo.UserStatus
import kotlin.test.Test
import kotlin.test.assertEquals

class ConvertersTest {
    @Test
    fun `user status can be converted`() {
        UserStatus.entries.forEach {
            assertEquals(it.ordinal, Converters.fromStatus(it))
            assertEquals(it, Converters.toStatus(it.ordinal))
        }
    }

    @Test
    fun `connection status can be converted`() {
        ConnectionStatus.entries.forEach {
            assertEquals(it.ordinal, Converters.fromConnection(it))
            assertEquals(it, Converters.toConnection(it.ordinal))
        }
    }

    @Test
    fun `sender can be converted`() {
        Sender.entries.forEach {
            assertEquals(it.ordinal, Converters.fromSender(it))
            assertEquals(it, Converters.toSender(it.ordinal))
        }
    }

    @Test
    fun `message type can be converted`() {
        MessageType.entries.forEach {
            assertEquals(it.ordinal, Converters.fromMessageType(it))
            assertEquals(it, Converters.toMessageType(it.ordinal))
        }
    }
}
