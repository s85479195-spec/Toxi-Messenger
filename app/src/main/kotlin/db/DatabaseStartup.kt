// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.db

import android.content.Context
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.sqlite.db.SupportSQLiteOpenHelper
import im.toxi.core.db.encryption.AndroidDurableFiles
import im.toxi.core.db.encryption.AndroidKeystoreWrappingKey
import im.toxi.core.db.encryption.CipherDatabaseOps
import im.toxi.core.db.encryption.DatabaseEncryption
import im.toxi.core.db.encryption.DatabaseEncryptionState
import im.toxi.core.db.encryption.DatabaseFiles
import im.toxi.core.db.encryption.DatabaseKeyVault
import im.toxi.core.db.encryption.PlaintextRemains
import im.toxi.core.db.encryption.SqlCipherDatabaseOps
import im.toxi.core.db.encryption.WrappedKeyFile
import im.toxi.core.db.encryption.sqlCipherOpenHelperFactory
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import kotlin.concurrent.thread

private const val TAG = "DatabaseStartup"

/** The database of versions before the encryption; converted once, then deleted. */
const val PLAINTEXT_DATABASE = "core_db"
const val ENCRYPTED_DATABASE = "core_db_enc"
private const val KEY_FILE = "core_db.key"

/** Where the user's decision to go on without encryption is kept. Holds no data of the user. */
private const val PREFERENCES = "database_startup"
private const val KEY_ACCEPTED_UNENCRYPTED = "accepted_unencrypted"

/** Not a failure of the encryption: a start without a screen does not convert a database. */
const val CODE_CONVERSION_NEEDS_SCREEN = "ConversionPending"

/** How the database that is in use is stored. The settings say exactly this, no more. */
enum class DatabaseProtection {
    Encrypted,

    /** Encrypted, but the files of the old plaintext database could not be deleted yet. */
    EncryptedWithPlaintextLeftover,

    /**
     * Encrypted, and next to it lies a plaintext database that is not known to be a mere copy. It
     * is neither used nor deleted.
     */
    EncryptedWithUnverifiedPlaintext,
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

    /**
     * An encrypted database is there and cannot be read. [code] names the cause for a bug report.
     *
     * @property partlyDeleted a deletion the user asked for failed half way: "nothing was changed" no longer holds.
     */
    data class Unreadable(val code: String, val partlyDeleted: Boolean = false) : DatabaseStatus

    /** There is no encrypted database and none could be set up; the user decides whether to go on without. */
    data class NotEncrypted(val code: String) : DatabaseStatus
}

/**
 * Decides once per process how the database is opened. Everything that
 * leads to the database (the activity, the service, the receivers) asks
 * here first and touches nothing of the app's object graph unless the
 * answer is [DatabaseStatus.Ready]: a database that cannot be opened must
 * end in a screen that says so, not in a crash on every start.
 *
 * Deciding reads files and asks the keystore, so nothing here but
 * [decided], [migrationPending] and [warmUp] may be called on the main
 * thread.
 */
interface DatabaseStartup {
    /** [status] would first convert an existing plaintext database, which can take a while. */
    val migrationPending: Boolean

    /** The decision, if it has been made. Never blocks. */
    val decided: DatabaseStatus?

    /** Starts deciding in the background where that is quick, so that the answer is there when it is asked for. */
    fun warmUp() = Unit

    /** The decision; made on the first call (blocking) and kept. */
    fun status(): DatabaseStatus

    /**
     * The decision for a start without a screen (blocking): like [status], but an existing plaintext
     * database is not converted, and "not encrypted" is answered with the plaintext database if the
     * user has chosen before to go on without encryption.
     */
    fun backgroundStatus(): DatabaseStatus = if (migrationPending) {
        DatabaseStatus.NotEncrypted(CODE_CONVERSION_NEEDS_SCREEN)
    } else {
        status()
    }

    /** Decides anew, unless the database is ready. */
    fun retry(): DatabaseStatus

    /**
     * After [DatabaseStatus.NotEncrypted]: use a plaintext database, in this run and in starts
     * without a screen, until the encryption works.
     */
    fun continueUnencrypted(): DatabaseStatus

    /** After [DatabaseStatus.Unreadable]: delete the unreadable database and its key, and start empty. */
    fun deleteUnreadable(): DatabaseStatus
}

/**
 * The real thing: SQLCipher, a key wrapped by the Android Keystore in the
 * directory that Android never backs up, and the conversion of a plaintext
 * database from an older version.
 *
 * What is on disk decides, not what was decided before: as long as the
 * encrypted database exists, no path here leads to the plaintext one.
 */
class EncryptedDatabaseStartup @VisibleForTesting internal constructor(
    context: Context,
    private val ops: CipherDatabaseOps,
) : DatabaseStartup {
    constructor(context: Context) : this(context, SqlCipherDatabaseOps)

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
            ops,
            AndroidDurableFiles,
        )
    }

    private val preferences by lazy { appContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE) }

    @Volatile
    private var status: DatabaseStatus? = null

    override val decided: DatabaseStatus?
        get() = status

    // Not synchronized: it is asked on the main thread while a conversion may be running on another.
    override val migrationPending: Boolean
        get() = status == null && encryption.migrationPending

    override fun warmUp() {
        thread(name = "database-startup", isDaemon = true) {
            // A conversion is left to the activity, which shows that it is running.
            if (!migrationPending) status()
        }
    }

    @Synchronized
    override fun status(): DatabaseStatus = status ?: decide { encryption.prepare() }

    @Synchronized
    override fun backgroundStatus(): DatabaseStatus {
        status?.let { return it }
        val accepted = preferences.getBoolean(KEY_ACCEPTED_UNENCRYPTED, false)
        if (encryption.migrationPending) {
            // The refusal is not kept: the activity is to convert the database when it comes.
            return if (accepted) plaintext() else DatabaseStatus.NotEncrypted(CODE_CONVERSION_NEEDS_SCREEN)
        }
        val decided = decide { encryption.prepare() }
        return if (decided is DatabaseStatus.NotEncrypted && accepted) plaintext() else decided
    }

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
        return plaintext().also {
            if (it is DatabaseStatus.Ready && it.openHelperFactory == null) {
                preferences.edit().putBoolean(KEY_ACCEPTED_UNENCRYPTED, true).apply()
            }
        }
    }

    @Synchronized
    override fun deleteUnreadable(): DatabaseStatus {
        val current = status()
        if (current !is DatabaseStatus.Unreadable) return current
        Log.w(TAG, "Deleting the unreadable database on the user's request (${current.code})")
        return decide(deleting = true) {
            try {
                encryption.discardUnreadable()
            } catch (e: IOException) {
                afterFailedDeletion(e)
            } catch (e: GeneralSecurityException) {
                afterFailedDeletion(e)
            }
        }
    }

    /**
     * The deletion stopped half way. If the database itself is gone by then, there is nothing left
     * to call unreadable, and an ordinary start sorts out the rest; otherwise the failure stands.
     */
    private fun afterFailedDeletion(e: Exception): DatabaseEncryptionState {
        if (encryption.encryptedDatabaseExists) throw e
        return encryption.prepare()
    }

    /**
     * The plaintext database as the one to use. The disk is asked again, whatever was decided
     * before: once an encrypted database exists, everything written to the plaintext one would be
     * lost to the next start, so then the answer is whatever that encrypted database allows.
     */
    private fun plaintext(): DatabaseStatus {
        if (encryption.encryptedDatabaseExists) return decide { encryption.prepare() }
        return DatabaseStatus.Ready(PLAINTEXT_DATABASE, null, DatabaseProtection.NotEncrypted).also { status = it }
    }

    private fun decide(deleting: Boolean = false, run: () -> DatabaseEncryptionState): DatabaseStatus {
        val decided = try {
            when (val state = run()) {
                is DatabaseEncryptionState.Encrypted -> try {
                    val factory = sqlCipherOpenHelperFactory(state.key)
                    if (state.migrated) Log.i(TAG, "The plaintext database was converted to an encrypted one")
                    DatabaseStatus.Ready(
                        ENCRYPTED_DATABASE,
                        factory,
                        when (state.plaintext) {
                            PlaintextRemains.None -> DatabaseProtection.Encrypted
                            PlaintextRemains.Stale -> DatabaseProtection.EncryptedWithPlaintextLeftover
                            PlaintextRemains.Unverified -> DatabaseProtection.EncryptedWithUnverifiedPlaintext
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
            failed(e, deleting)
        } catch (e: GeneralSecurityException) {
            failed(e, deleting)
        } catch (e: RuntimeException) {
            // Keystore implementations throw unchecked exceptions of their own. Whatever it is, it must
            // not end the process on every start.
            failed(e, deleting)
        } catch (e: LinkageError) {
            // The native library loaded and then lacks a function, or a class of the database library
            // does not initialise: the same as a library that does not load, and as little a reason
            // to end the process on every start.
            failed(e, deleting)
        }
        if (decided is DatabaseStatus.Ready) {
            Log.i(TAG, "Database ready: ${decided.protection}")
            if (decided.openHelperFactory != null && preferences.contains(KEY_ACCEPTED_UNENCRYPTED)) {
                // The encryption works now. Should it ever fail again, the user is asked again.
                preferences.edit().remove(KEY_ACCEPTED_UNENCRYPTED).apply()
            }
        } else {
            Log.e(TAG, "Database not ready: $decided")
        }
        status = decided
        return decided
    }

    private fun failed(e: Throwable, deleting: Boolean): DatabaseStatus {
        // The class only: a message could carry a path, and nothing here should invite logging more.
        val code = "Unexpected-${e.javaClass.simpleName}"
        // Asked after the attempt: what is on disk now says which of the two it is.
        return if (encryption.encryptedDatabaseExists) {
            DatabaseStatus.Unreadable(code, partlyDeleted = deleting)
        } else {
            DatabaseStatus.NotEncrypted(code)
        }
    }
}
