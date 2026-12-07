// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.vpn

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/**
 * Looks at an OpenVPN client profile (`.ovpn`) before it is handed to another app. The file comes
 * from wherever the user got it and is not trusted: it is only read as text, never run, and nothing of
 * its content is logged or kept here.
 *
 * What is checked: size, that it is text, that it is a client profile that stands on its own, and the
 * directives that make OpenVPN run programs, load code, open a control port or read further files.
 * Those lines are taken out of what is handed over, and the caller is told which.
 */
object OvpnConfig {
    /**
     * Profiles with all certificates inline are a few kilobytes. The limit also keeps the text, which
     * crosses to the other app in one Binder transaction (about 1 MB, two bytes per character), well
     * inside what that carries.
     */
    const val MAX_BYTES = 256 * 1024

    enum class Problem {
        Empty,
        TooLarge,

        /** Not UTF-8, or control characters that no text file has. */
        NotText,

        /** A block like `<ca>` is opened and not closed. */
        Malformed,

        /** No `remote`: nothing to connect to. */
        NoServer,

        /** `tls-server` or `mode server`: a server's configuration. */
        NotAClient,

        /** Certificates or keys are named as files next to the profile; only the profile is handed over. */
        NeedsOtherFiles,
    }

    /** A line that is not handed over. [line] counts from 1; a removed block is named by its first line. */
    data class Removed(val line: Int, val directive: String)

    sealed interface Result {
        /** [directives] names what a [Problem.NeedsOtherFiles] is about, and is empty otherwise. */
        data class Rejected(val problem: Problem, val directives: List<String> = emptyList()) : Result

        data class Accepted(
            /** The profile without the [removed] lines; everything else as it was. */
            val config: String,
            val removed: List<Removed>,
            /** `auth-user-pass` without the name and password in the file: OpenVPN asks for them. */
            val asksForCredentials: Boolean,
            /** A user name and password are in the file. */
            val carriesCredentials: Boolean,
            /** A private key or a static key is in the file. */
            val carriesPrivateKey: Boolean,
        ) : Result
    }

    // OpenVPN 2.6 manual, "Script Hooks", "Plug-in Interface", "Management Interface", plus what makes
    // it read another configuration. OpenVPN for Android drops most of these itself (its ConfigParser,
    // "Ignore all scripts"); Toxi does not rely on that.
    private val removedDirectives = setOf(
        "script-security", "up", "down", "up-restart", "down-pre", "route-up", "route-pre-down", "ipchange",
        "tls-verify", "auth-user-pass-verify", "client-connect", "client-disconnect", "client-crresponse",
        "learn-address", "iproute", "plugin", "config", "cd", "chroot",
    )
    private const val MANAGEMENT_PREFIX = "management"

    // Options whose argument is a file that a client profile cannot do without.
    private val fileDirectives = setOf(
        "ca", "cert", "key", "pkcs12", "tls-auth", "tls-crypt", "tls-crypt-v2", "secret", "extra-certs",
    )
    private val credentialBlocks = setOf("auth-user-pass", "http-proxy-user-pass")
    private val privateKeyBlocks = setOf("key", "pkcs12", "secret", "tls-auth", "tls-crypt", "tls-crypt-v2")

    // The one block that holds directives instead of data.
    private const val CONNECTION_BLOCK = "connection"

    private val blockOpen = Regex("^<([A-Za-z0-9-]+)>$")
    private const val INLINE_MARK = "[inline]"

    fun read(bytes: ByteArray): Result {
        if (bytes.size > MAX_BYTES) return Result.Rejected(Problem.TooLarge)
        val text = decode(bytes) ?: return Result.Rejected(Problem.NotText)
        if (text.isBlank()) return Result.Rejected(Problem.Empty)
        return inspect(text)
    }

    private fun decode(bytes: ByteArray): String? {
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val text = try {
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            return null
        }.removePrefix("\uFEFF")
        return text.takeIf { all -> all.none { it.isISOControl() && it != '\n' && it != '\r' && it != '\t' } }
    }

    private class Scan {
        val kept = mutableListOf<String>()
        val removed = mutableListOf<Removed>()
        val blocks = mutableSetOf<String>()
        val fileArguments = mutableSetOf<String>()
        var remote = false
        var server = false
        var authUserPass = false
    }

    private fun inspect(text: String): Result {
        val scan = Scan()
        val lines = text.split('\n')
        var index = 0
        while (index < lines.size) {
            val line = lines[index]
            val block = blockOpen.matchEntire(line.trim())?.groupValues?.get(1)?.lowercase()
            if (block != null && block != CONNECTION_BLOCK) {
                val end = (index + 1 until lines.size).firstOrNull { lines[it].trim().lowercase() == "</$block>" }
                    ?: return Result.Rejected(Problem.Malformed)
                if (isRemoved(block)) {
                    scan.removed += Removed(index + 1, block)
                } else {
                    scan.blocks += block
                    scan.kept += lines.subList(index, end + 1)
                }
                index = end + 1
                continue
            }
            directive(line, index + 1, scan)
            index++
        }
        return verdict(scan)
    }

    private fun directive(line: String, number: Int, scan: Scan) {
        val words = words(line)
        val name = words.firstOrNull()?.removePrefix("--")?.lowercase()
        if (name != null && isRemoved(name)) {
            scan.removed += Removed(number, name)
            return
        }
        scan.kept += line
        when (name) {
            null -> Unit
            "remote" -> scan.remote = true
            "tls-server" -> scan.server = true
            "mode" -> if (words.getOrNull(1) == "server") scan.server = true
            "auth-user-pass" -> scan.authUserPass = true
            in fileDirectives -> if (words.size > 1 && words[1].lowercase() != INLINE_MARK) scan.fileArguments += name
        }
    }

    private fun verdict(scan: Scan): Result {
        val missing = (scan.fileArguments - scan.blocks).sorted()
        return when {
            scan.server -> Result.Rejected(Problem.NotAClient)
            !scan.remote -> Result.Rejected(Problem.NoServer)
            missing.isNotEmpty() -> Result.Rejected(Problem.NeedsOtherFiles, missing)
            else -> Result.Accepted(
                config = scan.kept.joinToString("\n"),
                removed = scan.removed,
                asksForCredentials = scan.authUserPass && "auth-user-pass" !in scan.blocks,
                carriesCredentials = scan.blocks.any { it in credentialBlocks },
                carriesPrivateKey = scan.blocks.any { it in privateKeyBlocks },
            )
        }
    }

    private fun isRemoved(directive: String) = directive in removedDirectives || directive.startsWith(MANAGEMENT_PREFIX)

    /**
     * The first two words of a line the way OpenVPN splits it: blank-separated, with quotes and
     * backslashes, `#` and `;` starting a comment. Enough to name the directive however it is written.
     */
    private fun words(line: String): List<String> {
        val words = mutableListOf<String>()
        val word = StringBuilder()
        var quote: Char? = null
        var inWord = false
        var i = 0
        while (i < line.length && words.size < 2) {
            val c = line[i]
            when {
                quote != null -> when {
                    c == quote -> quote = null
                    c == '\\' && quote == '"' && i + 1 < line.length -> word.append(line[++i])
                    else -> word.append(c)
                }

                c == '\\' && i + 1 < line.length -> {
                    inWord = true
                    word.append(line[++i])
                }

                c == '"' || c == '\'' -> {
                    inWord = true
                    quote = c
                }

                c.isWhitespace() -> if (inWord) {
                    words += word.toString()
                    word.clear()
                    inWord = false
                }

                (c == '#' || c == ';') && !inWord -> break

                else -> {
                    inWord = true
                    word.append(c)
                }
            }
            i++
        }
        if (inWord && words.size < 2) words += word.toString()
        return words
    }
}
