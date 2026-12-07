// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.db.encryption

import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.MessageDigest
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** Stands for the process dying: not an exception the code under test handles. */
class SimulatedCrash(val at: String) : Error("crash $at")

/**
 * Numbers the points at which the fakes can stop: before and after each
 * file, keystore and database operation. With [crashAt] set, the run ends
 * there with a [SimulatedCrash].
 */
class CrashPlan(private val crashAt: Int? = null) {
    val points = mutableListOf<String>()

    fun point(name: String) {
        points += name
        if (points.size == crashAt) throw SimulatedCrash(name)
    }

    inline fun <T> around(name: String, block: () -> T): T {
        point("before $name")
        return block().also { point("after $name") }
    }
}

/**
 * Real file operations in a temporary directory; [failOn] makes one of them fail with an IOException.
 * [attempted] lists every operation that was asked for, failed or not.
 */
class FakeDurableFiles(private val plan: CrashPlan = CrashPlan(), var failOn: ((String) -> Boolean)? = null) :
    DurableFiles {
    val attempted = mutableListOf<String>()

    private fun run(name: String, block: () -> Unit) {
        attempted += name
        if (failOn?.invoke(name) == true) throw IOException("simulated failure of $name")
        plan.around(name, block)
    }

    override fun sync(file: File) = run("sync ${file.name}") {}

    override fun syncDirectory(directory: File) = run("syncDirectory") {}

    override fun rename(from: File, to: File) = run("rename ${from.name} to ${to.name}") {
        if (!from.renameTo(to)) throw IOException("rename failed")
    }

    override fun delete(file: File) {
        if (!file.exists()) return
        run("delete ${file.name}") {
            if (!file.delete()) throw IOException("delete failed")
        }
    }
}

/** A JCA AES key where a device has the Android Keystore. */
class FakeWrappingKeys(private val plan: CrashPlan = CrashPlan()) : WrappingKeySource {
    var key: SecretKey? = null
    var failure: GeneralSecurityException? = null
    var created = 0

    override fun get(): SecretKey? {
        failure?.let { throw it }
        return key
    }

    override fun create(): SecretKey = plan.around("create wrapping key") {
        failure?.let { throw it }
        created++
        newAesKey().also { key = it }
    }

    override fun delete() = plan.around("delete wrapping key") { key = null }

    companion object {
        fun newAesKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    }
}

private const val PLAIN_MAGIC = "SQLite format 3\u0000"
private const val CIPHER_MAGIC = "FAKE-CIPHER-DATABASE"

/**
 * Stands in for SQLCipher. A "database" is a text file: a plaintext one
 * starts like a real SQLite file, an encrypted one with a marker and a
 * digest of its key, and it only opens with that key. Nothing here
 * encrypts anything; it serves to drive the order of steps around it.
 */
class FakeCipherOps(private val plan: CrashPlan = CrashPlan()) : CipherDatabaseOps {
    var available = true
    var exportFailure: IOException? = null

    /** Changes what an export writes, to simulate a faulty copy. */
    var corruptExport: (DatabaseSummary) -> DatabaseSummary = { it }
    var exportAsPlaintext = false

    /** Runs in the middle of an export, while the target is half written. */
    var duringExport: () -> Unit = {}

    /** What the integrity check of a copy reports. */
    var integrityFailure: IOException? = null

    /** The files that were read in full, and those that were only opened. */
    val summarized = mutableListOf<String>()
    val probed = mutableListOf<String>()

    override fun checkAvailable() {
        if (!available) throw CipherUnavailableException("simulated: no library")
    }

    override fun probe(file: File, key: DatabaseKey) {
        probed += file.name
        if (!file.isFile) throw DatabaseUnreadableException("no file")
        if (file.useLines { it.first() } != CIPHER_MAGIC + digest(key)) {
            throw DatabaseUnreadableException("the key does not fit")
        }
    }

    override fun checkIntegrity(file: File, key: DatabaseKey) {
        probe(file, key)
        integrityFailure?.let { throw it }
    }

    override fun summarize(file: File, key: DatabaseKey?): DatabaseSummary {
        summarized += file.name
        if (!file.isFile) throw DatabaseUnreadableException("no file")
        val lines = file.readText().split("\n")
        val expected = if (key == null) PLAIN_MAGIC else CIPHER_MAGIC + digest(key)
        if (lines.first() != expected ||
            lines.last() != "END"
        ) {
            throw DatabaseUnreadableException("file is not a database")
        }
        return DatabaseSummary(
            userVersion = lines[1].toInt(),
            schemaObjects = lines[2].toInt(),
            rowCounts = lines.drop(3).dropLast(1).associate {
                it.substringBefore('=') to it.substringAfter('=').toLong()
            },
        )
    }

    override fun exportEncrypted(plaintext: File, encrypted: File, key: DatabaseKey) {
        exportFailure?.let { throw it }
        if (encrypted.exists()) throw IOException("target exists")
        val content = text(corruptExport(summarize(plaintext, null)), if (exportAsPlaintext) null else key)
        plan.around("export") {
            encrypted.writeText(content.substring(0, content.length / 2))
            plan.point("during export")
            duringExport()
            encrypted.writeText(content)
        }
    }

    companion object {
        fun writePlaintext(file: File, summary: DatabaseSummary) = file.writeText(text(summary, null))

        fun writeEncrypted(file: File, summary: DatabaseSummary, key: DatabaseKey) = file.writeText(text(summary, key))

        private fun text(summary: DatabaseSummary, key: DatabaseKey?) = buildString {
            append(if (key == null) PLAIN_MAGIC else CIPHER_MAGIC + digest(key)).append('\n')
            append(summary.userVersion).append('\n')
            append(summary.schemaObjects).append('\n')
            summary.rowCounts.forEach { (table, rows) -> append(table).append('=').append(rows).append('\n') }
            append("END")
        }

        private fun digest(key: DatabaseKey): String {
            val raw = key.copyBytes()
            return MessageDigest.getInstance("SHA-256").digest(raw).joinToString("") { "%02x".format(it) }
        }
    }
}
