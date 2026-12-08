// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.wake

import java.net.URI
import java.net.URISyntaxException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/**
 * The first byte of the lossless custom packet in which a friend's client gives its push URL, as
 * TRIfA's "generic mobile wakeup" proposal (GEMP) defines it: `CONTROL_PROXY_MESSAGE_TYPE_PUSH_URL_FOR_FRIEND`.
 * The rest of the packet is the URL in UTF-8, 0 to [MAX_PUSH_URL_BYTES] bytes; none at all withdraws it.
 */
const val PUSH_URL_PACKET_ID = 181

/** The longest push URL the packet may carry, in bytes of UTF-8. */
const val MAX_PUSH_URL_BYTES = 1000

private const val MAX_PORT = 65535

/** What a friend's push-URL packet says. */
sealed interface PushUrlPacket {
    /** The friend gives this address to wake their device. It is not called before the user agrees. */
    data class Offered(val url: String) : PushUrlPacket

    /** The packet carries no URL: the friend takes back the one they gave. */
    data object Withdrawn : PushUrlPacket

    /** Not an address Toxi would call; the packet is ignored. Names the reason, never the address. */
    data class Rejected(val problem: PushUrlProblem) : PushUrlPacket
}

/** Why a push URL is not taken. */
enum class PushUrlProblem {
    /** More than [MAX_PUSH_URL_BYTES] bytes. */
    TooLong,

    /** The bytes are not valid UTF-8. */
    NotUtf8,

    /** White space, a control character or an invisible formatting character (e.g. a direction override). */
    ForbiddenCharacter,

    /** Not a URI at all. */
    NotUri,

    /** The scheme is not `https`. */
    NotHttps,

    /** There is no host to call. */
    NoHost,

    /** A port outside 1 to 65535. */
    BadPort,

    /** A user name or password before the host (`https://name@host/`), which could make the host hard to read. */
    UserInfo,
}

/**
 * Reads a lossless custom packet of a friend, as toxcore hands it over: the packet id first. Returns
 * null for every other packet id, which Toxi ignores as before.
 */
fun readPushUrlPacket(data: ByteArray): PushUrlPacket? {
    if (data.isEmpty() || (data[0].toInt() and 0xFF) != PUSH_URL_PACKET_ID) return null
    val length = data.size - 1
    if (length == 0) return PushUrlPacket.Withdrawn
    if (length > MAX_PUSH_URL_BYTES) return PushUrlPacket.Rejected(PushUrlProblem.TooLong)
    val url = try {
        StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(data, 1, length))
            .toString()
    } catch (_: CharacterCodingException) {
        return PushUrlPacket.Rejected(PushUrlProblem.NotUtf8)
    }
    return when (val problem = pushUrlProblem(url)) {
        null -> PushUrlPacket.Offered(url)
        else -> PushUrlPacket.Rejected(problem)
    }
}

/**
 * Why [url] is not a push URL Toxi would call, or null if it is one: an absolute `https` URL (the scheme in
 * any case) with a host, a valid port if any, no user name or password, and nothing in it that is
 * white space, a control character or an invisible formatting character. Checked when a friend sends an
 * address and again before every call to it.
 */
fun pushUrlProblem(url: String): PushUrlProblem? {
    if (url.toByteArray(StandardCharsets.UTF_8).size > MAX_PUSH_URL_BYTES) return PushUrlProblem.TooLong
    if (url.any(::isForbidden)) return PushUrlProblem.ForbiddenCharacter
    val uri = try {
        URI(url)
    } catch (_: URISyntaxException) {
        return PushUrlProblem.NotUri
    }
    return when {
        !"https".equals(uri.scheme, ignoreCase = true) -> PushUrlProblem.NotHttps
        uri.rawUserInfo != null -> PushUrlProblem.UserInfo
        uri.host.isNullOrEmpty() -> PushUrlProblem.NoHost
        uri.port != -1 && uri.port !in 1..MAX_PORT -> PushUrlProblem.BadPort
        else -> null
    }
}

// White space (also the no-break space), C0/C1 controls and format characters such as U+202E or U+200B:
// none belongs in a URL, and some would make the address shown for consent read differently from what is
// called.
private fun isForbidden(c: Char): Boolean = Character.isWhitespace(c) ||
    Character.isSpaceChar(c) ||
    Character.isISOControl(c) ||
    Character.getType(c) == Character.FORMAT.toInt()
