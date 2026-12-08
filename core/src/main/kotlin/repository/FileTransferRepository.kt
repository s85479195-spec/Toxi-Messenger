// SPDX-FileCopyrightText: 2019-2020 aTox contributors
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.repository

import im.toxi.core.db.FileTransferDao
import im.toxi.core.vo.FileTransfer
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow

@Singleton
class FileTransferRepository @Inject internal constructor(private val dao: FileTransferDao) {
    fun add(ft: FileTransfer): Long = dao.save(ft)

    fun delete(id: Int) = dao.delete(id)

    fun get(publicKey: String): Flow<List<FileTransfer>> = dao.load(publicKey)

    fun get(id: Int): Flow<FileTransfer?> = dao.load(id)

    fun setDestination(id: Int, destination: String) = dao.setDestination(id, destination)

    fun updateProgress(id: Int, progress: Long) = dao.updateProgress(id, progress)

    fun resetTransientData() = dao.resetTransientData()

    /** How many transfers are running: accepted and not complete. */
    fun countRunning(): Int = dao.countRunning()
}
