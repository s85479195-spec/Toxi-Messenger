// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.db.encryption

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/** [DurableFiles] on a device: `fsync` and `rename` of the operating system. */
object AndroidDurableFiles : DurableFiles {
    override fun sync(file: File) = RandomAccessFile(file, "rw").use { it.fd.sync() }

    override fun syncDirectory(directory: File) {
        try {
            val descriptor = Os.open(directory.path, OsConstants.O_RDONLY, 0)
            try {
                Os.fsync(descriptor)
            } finally {
                Os.close(descriptor)
            }
        } catch (e: ErrnoException) {
            // A file system that cannot sync a directory says EINVAL; there is nothing more to do on it.
            if (e.errno != OsConstants.EINVAL) throw IOException("Cannot sync the directory", e)
        }
    }

    override fun rename(from: File, to: File) {
        try {
            // rename(2) replaces the target atomically.
            Os.rename(from.path, to.path)
        } catch (e: ErrnoException) {
            throw IOException("Cannot move the file into place", e)
        }
    }

    override fun delete(file: File) {
        if (!file.delete() && file.exists()) throw IOException("Cannot delete ${file.name}")
    }
}
