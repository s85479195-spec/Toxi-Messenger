// SPDX-FileCopyrightText: 2019-2024 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.db

import androidx.room.TypeConverter
import im.toxi.core.vo.ConnectionStatus
import im.toxi.core.vo.GroupConnection
import im.toxi.core.vo.GroupDisconnectReason
import im.toxi.core.vo.GroupMembership
import im.toxi.core.vo.GroupPrivacy
import im.toxi.core.vo.GroupRole
import im.toxi.core.vo.GroupVoice
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.Sender
import im.toxi.core.vo.UserStatus
import im.toxi.core.vo.Verification

class Converters private constructor() {
    companion object {
        @TypeConverter
        @JvmStatic
        fun toStatus(status: Int): UserStatus = UserStatus.entries[status]

        @TypeConverter
        @JvmStatic
        fun fromStatus(status: UserStatus): Int = status.ordinal

        @TypeConverter
        @JvmStatic
        fun toVerification(verification: Int): Verification = Verification.entries[verification]

        @TypeConverter
        @JvmStatic
        fun fromVerification(verification: Verification): Int = verification.ordinal

        @TypeConverter
        @JvmStatic
        fun toConnection(connection: Int): ConnectionStatus = ConnectionStatus.entries[connection]

        @TypeConverter
        @JvmStatic
        fun fromConnection(connection: ConnectionStatus): Int = connection.ordinal

        @TypeConverter
        @JvmStatic
        fun toSender(sender: Int): Sender = Sender.entries[sender]

        @TypeConverter
        @JvmStatic
        fun fromSender(sender: Sender): Int = sender.ordinal

        @TypeConverter
        @JvmStatic
        fun toMessageType(type: Int): MessageType = MessageType.entries[type]

        @TypeConverter
        @JvmStatic
        fun fromMessageType(type: MessageType): Int = type.ordinal

        @TypeConverter
        @JvmStatic
        fun toGroupPrivacy(privacy: Int): GroupPrivacy = GroupPrivacy.entries[privacy]

        @TypeConverter
        @JvmStatic
        fun fromGroupPrivacy(privacy: GroupPrivacy): Int = privacy.ordinal

        @TypeConverter
        @JvmStatic
        fun toGroupVoice(voice: Int): GroupVoice = GroupVoice.entries[voice]

        @TypeConverter
        @JvmStatic
        fun fromGroupVoice(voice: GroupVoice): Int = voice.ordinal

        @TypeConverter
        @JvmStatic
        fun toGroupRole(role: Int): GroupRole = GroupRole.entries[role]

        @TypeConverter
        @JvmStatic
        fun fromGroupRole(role: GroupRole): Int = role.ordinal

        @TypeConverter
        @JvmStatic
        fun toGroupMembership(membership: Int): GroupMembership = GroupMembership.entries[membership]

        @TypeConverter
        @JvmStatic
        fun fromGroupMembership(membership: GroupMembership): Int = membership.ordinal

        @TypeConverter
        @JvmStatic
        fun toGroupConnection(connection: Int): GroupConnection = GroupConnection.entries[connection]

        @TypeConverter
        @JvmStatic
        fun fromGroupConnection(connection: GroupConnection): Int = connection.ordinal

        @TypeConverter
        @JvmStatic
        fun toGroupDisconnectReason(reason: Int?): GroupDisconnectReason? =
            reason?.let { GroupDisconnectReason.entries[it] }

        @TypeConverter
        @JvmStatic
        fun fromGroupDisconnectReason(reason: GroupDisconnectReason?): Int? = reason?.ordinal
    }
}
