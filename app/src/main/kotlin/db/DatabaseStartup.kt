// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.db

import android.content.Context
import android.util.Log
import androidx.sqlite.db.SupportSQLiteOpenHelper
import im.toxi.core.db.encryption.AndroidDurableFiles
import im.toxi.core.db.encryption.AndroidKeystoreWrappingKey
import im.toxi.core.db.encryption.DatabaseEncryption
import im.toxi.core.db.encryption.DatabaseEncryptionState
import im.toxi.core.db.encryption.DatabaseFiles
import im.toxi.core.db.encryption.DatabaseKeyVault
import im.toxi.core.db.encryption.SqlCipherDatabaseOps
import im.toxi.core.db.encryption.WrappedKeyFile
import im.toxi.core.db.encryption.sqlCipherOpenHelperFactory
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException

private const val TAG = "DatabaseStartup"

/** The database of versions before the encryption; converted once, then deleted. */
const val PLAINTEXT_DATABASE = "core_db"
const val ENCRYPTED_DATABASE = "core_db_enc"
private const val KEY_FILE = "core_db.key"

/** How the database that is in use is stored. The settings say exactly this, no more. */
enum class DatabaseProtection {
    Encrypted,

    /** Encrypted, but files of the old plaintext database are still on the device. */
    EncryptedWithPlaintextLeftover,
    NotEncrypted,
}

sealed interface DatabaseStatus {
    /**
     * The database can be opened under [name], through [openHelperFactory]
     * or, if that is null, as a plain SQLite database.
     */
    class Ready(
        val name: String,
        val openHelperFactory: SupportSQLiteOpenHelper.Factory?,
        val protection: DatabaseProtection,
    ) : DatabaseStatus

    /** An encrypted database is there and cannot be read. [code] names the cause for a bug report. */
    data class Unreadable(val code: String) : DatabaseStatus

    /** Encryption could not be set up; the user decides whether to go on without. */
    data class NotEncrypted(val code: String) : DatabaseStatus
}

/**
 * Decides once per process how the database is opened. Everything that
 * leads to the database (the activity, the service, the receivers) asks
 * here first and touches nothing of the app's object graph unless the
 * answer is [DatabaseStatus.Ready]: a database that cannot be opened must
 * end in a screen that says so, not in a crash on every start.
 */
interface DatabaseStartup {
    /** [status] would first convert an existing plaintext database, which can take a while. */
    val migrationPending: Boolean

    /** The decision; made on the first call (blocking) and kept. */
    fun status(): DatabaseStatus

    /** Decides anew, unless the database is ready. */
    fun retry(): DatabaseStatus

    /** After [DatabaseStatus.NotEncrypted]: use a plaintext database for this run. */
    fun continueUnencrypted(): DatabaseStatus

    /** After [DatabaseStatus.Unreadable]: delete the unreadable database and its key, and start empty. */
    fun deleteUnreadable(): DatabaseStatus

    /** For starts without a screen: ready, and without a conversion that would block the main thread. */
    fun readyInBackground(): Boolean = !migrationPending && status() is DatabaseStatus.Ready
}

/**
 * The real thing: SQLCipher, a key wrapped by the Android Keystore in the
 * directory that Android never backs up, and the conversion of a plaintext
 * database from an older version.
 */
class EncryptedDatabaseStartup(context: Context) : DatabaseStartup {
    private val appContext = context.applicationContext

    private val encryption by lazy {
        DatabaseEncryption(
            DatabaseFiles(
                plaintext = appContext.getDatabasePath(PLAINTEXT_DATABASE),
                encrypted = appContext.getDatabasePath(ENCRYPTED_DATABASE),
            ),
            DatabaseKeyVault(
                AndroidKeystoreWrappingKey(appContext),
                WrappedKeyFile(File(appContext.noBackupFilesDir, KEY_FILE), AndroidDurableFiles),
            ),
            SqlCipherDatabaseOps,
            AndroidDurableFiles,
        )
    }

    @Volatile
    private var status: DatabaseStatus? = null

    // Not synchronized: it is asked on the main thread while a conversion may be running on another.
    override val migrationPending: Boolean
        get() = status == null && encryption.migrationPending

    @Synchronized
    override fun status(): DatabaseStatus = status ?: decide { encryption.prepare() }

    @Synchronized
    override fun retry(): DatabaseStatus {
        val current = status
        return if (current is DatabaseStatus.Ready) current else decide { encryption.prepare() }
    }

    @Synchronized
    override fun continueUnencrypted(): DatabaseStatus {
        val current = status()
        if (current !is DatabaseStatus.NotEncrypted) return current
        Log.w(TAG, "Continuing with a plaintext database (${current.code})")
        return DatabaseStatus.Ready(PLAINTEXT_DATABASE, null, DatabaseProtection.NotEncrypted).also { status = it }
    }

    @Synchronized
    override fun deleteUnreadable(): DatabaseStatus {
        val current = status()
        if (current !is DatabaseStatus.Unreadable) return current
        Log.w(TAG, "Deleting the unreadable database on the user's request (${current.code})")
        return decide { encryption.discardUnreadable() }
    }

    private fun decide(run: () -> DatabaseEncryptionState): DatabaseStatus {
        val hadEncryptedDatabase = appContext.getDatabasePath(ENCRYPTED_DATABASE).length() > 0
        val decided = try {
            when (val state = run()) {
                is DatabaseEncryptionState.Encrypted -> try {
                    val factory = sqlCipherOpenHelperFactory(state.key)
                    if (state.migrated) Log.i(TAG, "The plaintext database was converted to an encrypted one")
                    if (state.plaintextLeftover) Log.w(TAG, "Files of the plaintext database could not be deleted")
                    DatabaseStatus.Ready(
                        ENCRYPTED_DATABASE,
                        factory,
                        if (state.plaintextLeftover) {
                            DatabaseProtection.EncryptedWithPlaintextLeftover
                        } else {
                            DatabaseProtection.Encrypted
                        },
                    )
                } finally {
                    // The factory has its own copy, in the form SQLCipher takes.
                    state.key.destroy()
                }
                is DatabaseEncryptionState.Unreadable -> DatabaseStatus.Unreadable(state.reason.name)
                is DatabaseEncryptionState.NotEncrypted -> DatabaseStatus.NotEncrypted(state.reason.name)
            }
        } catch (e: IOException) {
            failed(e, hadEncryptedDatabase)
        } catch (e: GeneralSecurityException) {
            failed(e, hadEncryptedDatabase)
        } catch (e: RuntimeException) {
            // Keystore implementations throw unchecked exceptions of their own. Whatever it is, it must
            // not end the process on every start.
            failed(e, hadEncryptedDatabase)
        }
        if (decided is DatabaseStatus.Ready) {
            Log.i(TAG, "Database ready: ${decided.protection}")
        } else {
            Log.e(TAG, "Database not ready: $decided")
        }
        status = decided
        return decided
    }

    private fun failed(e: Exception, hadEncryptedDatabase: Boolean): DatabaseStatus {
        // The class only: a message could carry a path, and nothing here should invite logging more.
        val code = "Unexpected-${e.javaClass.simpleName}"
        return if (hadEncryptedDatabase) DatabaseStatus.Unreadable(code) else DatabaseStatus.NotEncrypted(code)
    }
}
