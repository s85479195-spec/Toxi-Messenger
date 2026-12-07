// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app

import im.toxi.app.db.CODE_CONVERSION_NEEDS_SCREEN
import im.toxi.app.db.DatabaseProtection
import im.toxi.app.db.DatabaseStartup
import im.toxi.app.db.DatabaseStatus
import im.toxi.app.db.PLAINTEXT_DATABASE

/**
 * The application of the Robolectric tests (robolectric.properties). The
 * database is plain SQLite unless a test puts another [DatabaseStartup] in
 * place: SQLCipher and the Android Keystore need a device.
 */
class TestApp : App() {
    init {
        databaseStartupOverride = FakeDatabaseStartup()
    }
}

/** A [DatabaseStartup] whose answers the test sets. Each call is recorded in [calls], with its thread. */
class FakeDatabaseStartup(
    @Volatile var current: DatabaseStatus = PLAIN,
    @Volatile override var migrationPending: Boolean = false,
    /** Nothing is decided yet, as at the start of a process. */
    @Volatile var undecided: Boolean = false,
) : DatabaseStartup {
    val calls = java.util.concurrent.CopyOnWriteArrayList<String>()

    /** What [retry], [continueUnencrypted] and [deleteUnreadable] lead to. */
    @Volatile
    var next: DatabaseStatus = PLAIN

    /** While set, deciding takes until the test counts it down. */
    @Volatile
    var hold: java.util.concurrent.CountDownLatch? = null

    override val decided: DatabaseStatus?
        get() = if (undecided || migrationPending) null else current

    override fun status(): DatabaseStatus {
        calls += "status on ${Thread.currentThread().name}"
        hold?.await()
        migrationPending = false
        undecided = false
        return current
    }

    override fun backgroundStatus(): DatabaseStatus {
        calls += "backgroundStatus on ${Thread.currentThread().name}"
        hold?.await()
        if (migrationPending) return DatabaseStatus.NotEncrypted(CODE_CONVERSION_NEEDS_SCREEN)
        undecided = false
        return current
    }

    override fun retry(): DatabaseStatus = move("retry")

    override fun continueUnencrypted(): DatabaseStatus = move("continueUnencrypted")

    override fun deleteUnreadable(): DatabaseStatus = move("deleteUnreadable")

    private fun move(call: String): DatabaseStatus {
        calls += call
        current = next
        return current
    }

    companion object {
        val PLAIN = DatabaseStatus.Ready(PLAINTEXT_DATABASE, null, DatabaseProtection.NotEncrypted)
    }
}
