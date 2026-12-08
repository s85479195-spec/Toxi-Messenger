// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.tox

import im.toxi.core.db.encryption.DurableFiles
import im.toxi.core.db.encryption.WrappingKeySource
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** Stands for the process dying: not an exception the code under test handles. */
class SimulatedCrash(val at: String) : Error("crash $at")

/**
 * Numbers the points at which the fakes can stop: before and after each file and keystore operation.
 * With [crashAt] set, the run ends there with a [SimulatedCrash].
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
 * Real file operations in a temporary directory. [failOn] makes one of them fail with an IOException;
 * [afterSync] runs after a file was "forced to storage", to change what is read back.
 */
class FakeDurableFiles(
    private val plan: CrashPlan = CrashPlan(),
    var failOn: ((String) -> Boolean)? = null,
    var afterSync: (File) -> Unit = {},
) : DurableFiles {
    private fun run(name: String, block: () -> Unit) {
        if (failOn?.invoke(name) == true) throw IOException("simulated failure of $name")
        plan.around(name, block)
    }

    override fun sync(file: File) = run("sync ${file.name}") { afterSync(file) }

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

/**
 * Stands for the Android Keystore: JCA AES keys by alias. It outlives the objects that use it, as the
 * keystore outlives a process; [lose] is a keystore reset.
 */
class FakeKeystore(var plan: CrashPlan = CrashPlan()) {
    val keys = mutableMapOf<String, SecretKey>()

    /** Thrown by every call while set. */
    var failure: Exception? = null

    fun source(alias: String): WrappingKeySource = object : WrappingKeySource {
        override fun get(): SecretKey? {
            failure?.let { throw it }
            return keys[alias]
        }

        override fun create(): SecretKey = plan.around("create key") {
            failure?.let { throw it }
            newAesKey().also { keys[alias] = it }
        }

        override fun delete() = plan.around("delete key") {
            failure?.let { throw it }
            keys.remove(alias)
            Unit
        }
    }

    fun lose() = keys.clear()

    companion object {
        fun newAesKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    }
}

/** A failure the keystore reports as a checked exception. */
class SimulatedKeystoreFailure : GeneralSecurityException("simulated")
