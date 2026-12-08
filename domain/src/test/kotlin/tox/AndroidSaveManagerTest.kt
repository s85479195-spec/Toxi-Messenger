// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.tox

import im.toxi.core.vo.PublicKey
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val PK = PublicKey("76518406F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39")

/** The profile files on disk, with the file operations stopped or failed at every point. */
class AndroidSaveManagerTest {
    private val directory: File = Files.createTempDirectory("profiles").toFile()
    private val profile = File(directory, "${PK.string()}.tox")
    private val old = "the profile as it was".toByteArray()
    private val new = "the profile as it is now, a little longer".toByteArray()

    @AfterTest
    fun cleanUp() {
        directory.deleteRecursively()
    }

    private fun manager(files: FakeDurableFiles = FakeDurableFiles()) = AndroidSaveManager(directory, files)

    @Test
    fun `a saved profile is listed and loads, and no temporary file is left`() {
        val manager = manager()
        assertEquals(emptyList(), manager.list())
        assertNull(manager.load(PK))
        manager.save(PK, new)
        assertEquals(listOf(PK.string()), manager.list())
        assertContentEquals(new, manager.load(PK))
        assertEquals(listOf(profile.name), directory.list()!!.toList())
    }

    @Test
    fun `the check is given what was written and read back, and its failure keeps the old file`() {
        manager().save(PK, old)
        val seen = mutableListOf<ByteArray>()
        manager().save(PK, new) { seen += it }
        assertContentEquals(new, seen.single())

        assertFailsWith<IOException> { manager().save(PK, old) { throw IOException("does not match") } }
        assertContentEquals(new, profile.readBytes())
        assertEquals(listOf(profile.name), directory.list()!!.toList())
    }

    @Test
    fun `what is read back is what is on storage, not what was meant to be written`() {
        manager().save(PK, old)
        // Storage that changes a byte of what it was given.
        val files = FakeDurableFiles(afterSync = { it.writeBytes(it.readBytes().also { bytes -> bytes[0] = 0 }) })
        val seen = mutableListOf<ByteArray>()
        assertFailsWith<IOException> {
            manager(files).save(PK, new) {
                seen += it
                if (!it.contentEquals(new)) throw IOException("differs")
            }
        }
        assertEquals(0, seen.single()[0])
        assertContentEquals(old, profile.readBytes())
    }

    @Test
    fun `a crash at any point of a save leaves the old or the new profile, complete`() {
        seed()
        val plan = CrashPlan()
        manager(FakeDurableFiles(plan)).save(PK, new)
        val points = plan.points
        assertTrue(points.size >= 6, "too few points: $points")
        for (crashAt in 1..points.size) {
            seed()
            assertFailsWith<SimulatedCrash> { manager(FakeDurableFiles(CrashPlan(crashAt))).save(PK, new) }
            val loaded = manager().load(PK)
            assertTrue(
                loaded.contentEquals(old) || loaded.contentEquals(new),
                "crash at ${points[crashAt - 1]} left ${loaded?.decodeToString()}",
            )
            assertEquals(listOf(PK.string()), manager().list())
            // The next save works and cleans up.
            manager().save(PK, new)
            assertContentEquals(new, manager().load(PK))
            assertFalse(File(profile.path + ".tmp").exists())
        }
    }

    @Test
    fun `a failed write keeps the old profile and leaves no temporary file`() {
        for (failing in listOf("sync", "rename")) {
            seed()
            val files = FakeDurableFiles(failOn = { it.startsWith(failing) })
            assertFailsWith<IOException> { manager(files).save(PK, new) }
            assertContentEquals(old, profile.readBytes(), failing)
            assertFalse(File(profile.path + ".tmp").exists(), failing)
        }
    }

    @Test
    fun `once the new file is in place, a failure to sync the directory does not count as a failed save`() {
        seed()
        manager(FakeDurableFiles(failOn = { it == "syncDirectory" })).save(PK, new)
        assertContentEquals(new, profile.readBytes())
    }

    @Test
    fun `an interrupted write of the old AtomicFile before Android 11 is undone from its backup`() {
        // AtomicFile renamed the profile to .bak and had begun the new one.
        File(profile.path + ".bak").writeBytes(old)
        profile.writeBytes(new.copyOf(5))
        assertEquals(listOf(PK.string()), manager().list())
        assertContentEquals(old, manager().load(PK))
        assertFalse(File(profile.path + ".bak").exists())
    }

    @Test
    fun `a profile that exists only as the old AtomicFile's backup is found`() {
        File(profile.path + ".bak").writeBytes(old)
        assertEquals(listOf(PK.string()), manager().list())
        assertContentEquals(old, manager().load(PK))
    }

    @Test
    fun `a backup of the old AtomicFile is resolved before a save, so that it cannot come back over it`() {
        File(profile.path + ".bak").writeBytes(old)
        profile.writeBytes(new.copyOf(5))
        manager().save(PK, new)
        assertFalse(File(profile.path + ".bak").exists())
        assertContentEquals(new, manager().load(PK))
    }

    @Test
    fun `an unfinished new file of the old AtomicFile from Android 11 on is dropped`() {
        profile.writeBytes(old)
        File(profile.path + ".new").writeBytes(new.copyOf(5))
        assertEquals(listOf(PK.string()), manager().list())
        assertContentEquals(old, manager().load(PK))
        assertFalse(File(profile.path + ".new").exists())
    }

    @Test
    fun `a profile set aside is no longer listed and is not deleted`() {
        manager().save(PK, old)
        manager().setAside(PK, "unopenable-1")
        assertEquals(emptyList(), manager().list())
        assertNull(manager().load(PK))
        assertContentEquals(old, File(profile.path + ".unopenable-1").readBytes())
    }

    private fun seed() {
        directory.listFiles()!!.forEach { it.delete() }
        profile.writeBytes(old)
    }
}
