// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.db

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.navigation.fragment.findNavController
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.ActionReceiver
import im.toxi.app.App
import im.toxi.app.BootReceiver
import im.toxi.app.FakeDatabaseStartup
import im.toxi.app.MainActivity
import im.toxi.app.R
import im.toxi.app.ToxService
import im.toxi.app.di.AppComponent
import im.toxi.app.di.DatabaseModule
import im.toxi.app.ui.database.DATABASE_STARTUP_TITLE_TAG
import im.toxi.core.db.encryption.CipherDatabaseOps
import im.toxi.core.db.encryption.DatabaseKey
import java.io.File
import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * What the app does when the database is not ready: the activity shows
 * the start-up screen, the service and the receivers do nothing, and none
 * of them touches the object graph, which would open the database.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class DatabaseGateTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val app: App = ApplicationProvider.getApplicationContext()
    private val startup = FakeDatabaseStartup()
    private val componentUses = mutableListOf<String>()

    /** Stands for the object graph: any use of it is recorded and fails. */
    private val forbiddenComponent = Proxy.newProxyInstance(
        AppComponent::class.java.classLoader,
        arrayOf(AppComponent::class.java),
    ) { _, method, _ ->
        componentUses += method.name
        error("The component was used although the database is not ready")
    } as AppComponent

    @Before
    fun setUp() {
        app.databaseStartupOverride = startup
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    @After
    fun tearDown() {
        app.componentOverride = null
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /** Lets the decision made on the IO dispatcher arrive on the main thread. */
    private fun settle() {
        repeat(50) {
            idle()
            rule.waitForIdle()
            Thread.sleep(10)
        }
        idle()
    }

    private fun hasNavHost(scenario: ActivityScenario<MainActivity>): Boolean {
        var found = false
        scenario.onActivity { found = it.supportFragmentManager.findFragmentById(R.id.nav_host_fragment) != null }
        return found
    }

    @Test
    fun `an unreadable database ends in the start-up screen, not in the app`() {
        startup.current = DatabaseStatus.Unreadable("WrappingKeyMissing")
        app.componentOverride = forbiddenComponent

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            idle()
            rule.onNodeWithText("Toxi cannot read your message history").assertExists()
            rule.onNodeWithText("Details for a bug report: WrappingKeyMissing").assertExists()
            assertTrue(!hasNavHost(scenario))
            // Leaving and returning must not need anything of the app either.
            scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
            scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
            scenario.recreate()
            idle()
            rule.onNodeWithText("Toxi cannot read your message history").assertExists()
        }
        assertEquals(emptyList(), componentUses)
    }

    @Test
    fun `trying again without success stays on the start-up screen`() {
        startup.current = DatabaseStatus.Unreadable("KeystoreError")
        startup.next = DatabaseStatus.Unreadable("KeystoreError")
        app.componentOverride = forbiddenComponent

        ActivityScenario.launch(MainActivity::class.java).use {
            idle()
            rule.onNodeWithText("Try again").performScrollTo().performClick()
            settle()
            rule.onNodeWithText("Toxi cannot read your message history").assertExists()
        }
        assertTrue("retry" in startup.calls)
        assertEquals(emptyList(), componentUses)
    }

    @Test
    fun `trying again with success leads into the app`() {
        startup.current = DatabaseStatus.Unreadable("KeystoreError")

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            idle()
            rule.onNodeWithText("Try again").performScrollTo().performClick()
            settle()
            assertTrue(hasNavHost(scenario))
            rule.onNodeWithTag(DATABASE_STARTUP_TITLE_TAG).assertDoesNotExist()
        }
    }

    @Test
    fun `the history is deleted only after the confirmation, and the app starts`() {
        startup.current = DatabaseStatus.Unreadable("KeyRejected")

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            idle()
            rule.onNodeWithText("Delete message history").performScrollTo().performClick()
            settle()
            assertTrue("deleteUnreadable" !in startup.calls)
            rule.onAllNodes(hasText("Delete message history"))[1].performClick()
            settle()
            assertTrue("deleteUnreadable" in startup.calls)
            assertTrue(hasNavHost(scenario))
        }
    }

    @Test
    fun `a deletion that fails is reported and the screen stays`() {
        startup.current = DatabaseStatus.Unreadable("KeyRejected")
        startup.next = DatabaseStatus.Unreadable("Unexpected-IOException", partlyDeleted = true)
        app.componentOverride = forbiddenComponent

        ActivityScenario.launch(MainActivity::class.java).use {
            idle()
            rule.onNodeWithText("Delete message history").performScrollTo().performClick()
            settle()
            rule.onAllNodes(hasText("Delete message history"))[1].performClick()
            settle()
            rule.onNodeWithText("The database could not be deleted completely.", substring = true).assertExists()
        }
        assertEquals(emptyList(), componentUses)
    }

    @Test
    fun `after a failed encryption the user can go on without it`() {
        startup.current = DatabaseStatus.NotEncrypted("ExportFailed")

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            idle()
            rule.onNodeWithText("The message history could not be encrypted").assertExists()
            assertTrue(!hasNavHost(scenario))
            rule.onNodeWithText("Continue without encryption").performScrollTo().performClick()
            settle()
            assertTrue("continueUnencrypted" in startup.calls)
            assertTrue(hasNavHost(scenario))
        }
    }

    @Test
    fun `a pending conversion runs off the main thread and then the app starts`() {
        startup.migrationPending = true

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            settle()
            assertTrue(hasNavHost(scenario))
        }
        val first = startup.calls.first()
        assertTrue(first.startsWith("status on ") && "main" !in first.lowercase(), first)
    }

    @Test
    fun `a cold start decides off the main thread, shows nothing of the app meanwhile, and then starts it`() {
        startup.undecided = true
        // Deciding takes as long as the test wants: were it done on the main thread, launching
        // the activity would never return.
        val deciding = CountDownLatch(1)
        startup.hold = deciding

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            settle()
            assertTrue(!hasNavHost(scenario))
            // It takes long enough for the notice to appear, which an ordinary start never shows.
            rule.waitUntil(5_000) {
                idle()
                rule.onAllNodes(hasText("Opening the message database…")).fetchSemanticsNodes().isNotEmpty()
            }
            deciding.countDown()
            settle()
            assertTrue(hasNavHost(scenario))
        }
        assertEquals(1, startup.calls.size, startup.calls.toString())
        val call = startup.calls.single()
        assertTrue(call.startsWith("status on ") && "main" !in call.lowercase(), call)
    }

    @Test
    fun `the screens of an earlier run come back after the database was opened behind the start-up screen`() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            idle()
            scenario.onActivity {
                it.supportFragmentManager.findFragmentById(R.id.nav_host_fragment)!!
                    .findNavController().navigate(R.id.settingsFragment)
            }
            idle()

            // The process was killed and comes back: nothing is decided, the saved state arrives.
            startup.undecided = true
            scenario.recreate()
            settle()

            var destination: Int? = null
            scenario.onActivity {
                destination = it.supportFragmentManager.findFragmentById(R.id.nav_host_fragment)
                    ?.findNavController()?.currentDestination?.id
            }
            assertEquals(R.id.settingsFragment, destination)
        }
    }

    private fun notifications() =
        shadowOf(app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).allNotifications

    private fun assertToldToOpenToxi() {
        val titles = notifications().map { it.extras.getCharSequence(Notification.EXTRA_TITLE).toString() }
        assertEquals(listOf("Toxi was not started"), titles)
    }

    @Test
    fun `the service does not start on a database that is not ready, and says so`() {
        startup.current = DatabaseStatus.Unreadable("WrappingKeyMissing")
        app.componentOverride = forbiddenComponent

        val controller = Robolectric.buildService(ToxService::class.java).create()

        assertTrue(shadowOf(controller.get()).isStoppedBySelf)
        assertToldToOpenToxi()
        controller.destroy()
        assertEquals(emptyList(), componentUses)
    }

    @Test
    fun `a service restarted in a new process decides off the main thread`() {
        startup.undecided = true
        startup.current = DatabaseStatus.Unreadable("WrappingKeyMissing")
        app.componentOverride = forbiddenComponent

        val controller = Robolectric.buildService(ToxService::class.java).create()
        // The decision may already be running on its worker; it must not have run on this thread.
        assertTrue(startup.calls.none { "main" in it.lowercase() }, "decided inside onCreate: ${startup.calls}")
        settle()

        val call = startup.calls.single()
        assertTrue(call.startsWith("backgroundStatus on ") && "main" !in call.lowercase(), call)
        assertTrue(shadowOf(controller.get()).isStoppedBySelf)
        assertToldToOpenToxi()
        assertEquals(emptyList(), componentUses)
    }

    @Test
    fun `the service does not run a conversion in the background, and says so`() {
        startup.migrationPending = true
        app.componentOverride = forbiddenComponent

        val controller = Robolectric.buildService(ToxService::class.java).create()
        settle()

        assertTrue(shadowOf(controller.get()).isStoppedBySelf)
        assertTrue(startup.calls.none { it.startsWith("status") }, startup.calls.toString())
        assertToldToOpenToxi()
        assertEquals(emptyList(), componentUses)
    }

    @Test
    fun `the receivers do nothing on a database that is not ready, and say so`() {
        startup.current = DatabaseStatus.NotEncrypted("Keystore")
        app.componentOverride = forbiddenComponent

        BootReceiver().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertToldToOpenToxi()
        (app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancelAll()
        ActionReceiver().onReceive(app, Intent())
        assertToldToOpenToxi()

        assertEquals(emptyList(), componentUses)
    }

    @Test
    fun `a receiver in a new process decides off the main thread`() {
        for (receiver in listOf(BootReceiver(), ActionReceiver())) {
            startup.calls.clear()
            startup.undecided = true
            startup.current = DatabaseStatus.Unreadable("KeystoreError")
            app.componentOverride = forbiddenComponent

            receiver.onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
            settle()

            val call = startup.calls.single()
            assertTrue(call.startsWith("backgroundStatus on ") && "main" !in call.lowercase(), call)
            assertToldToOpenToxi()
            assertEquals(emptyList(), componentUses)
        }
    }

    @Test
    fun `the database is not handed out unless it is ready`() {
        startup.current = DatabaseStatus.Unreadable("KeyRejected")
        assertFailsWith<IllegalStateException> { DatabaseModule().provideDatabase(app, startup) }
    }

    @Test
    fun `a ready plaintext database is opened under its old name`() {
        val db = DatabaseModule().provideDatabase(app, startup)
        try {
            assertEquals(PLAINTEXT_DATABASE, db.openHelper.databaseName)
        } finally {
            db.close()
        }
    }

    private fun writePlaintextDatabase() = app.getDatabasePath(PLAINTEXT_DATABASE).apply {
        parentFile?.mkdirs()
        writeBytes("SQLite format 3\u0000".toByteArray() + ByteArray(4080))
    }

    private fun writeEncryptedDatabase() = app.getDatabasePath(ENCRYPTED_DATABASE).apply {
        parentFile?.mkdirs()
        writeBytes(ByteArray(4096) { 0x5a })
    }

    @Test
    fun `without SQLCipher and a keystore the real start-up reports it and can go on unencrypted`() {
        // On the JVM neither exists. That is the situation of a device on which SQLCipher does not load.
        val context: Context = app
        val real = EncryptedDatabaseStartup(context)
        assertNull(real.decided)

        val status = real.status()
        assertEquals(DatabaseStatus.NotEncrypted("CipherLibrary"), status)
        assertEquals(status, real.decided)
        assertEquals(status, real.retry())
        assertNull(context.getDatabasePath(ENCRYPTED_DATABASE).takeIf { it.exists() })

        val ready = real.continueUnencrypted() as DatabaseStatus.Ready
        assertEquals(PLAINTEXT_DATABASE, ready.name)
        assertNull(ready.openHelperFactory)
        assertEquals(DatabaseProtection.NotEncrypted, ready.protection)
        assertNotNull(real.status() as? DatabaseStatus.Ready)
    }

    @Test
    fun `going on unencrypted is refused once an encrypted database exists`() {
        writePlaintextDatabase()
        val real = EncryptedDatabaseStartup(app)
        assertEquals(DatabaseStatus.NotEncrypted("CipherLibrary"), real.status())
        // What a conversion leaves behind if it reports a failure after putting the copy in place.
        val encrypted = writeEncryptedDatabase()

        val status = real.continueUnencrypted()

        // The plaintext database is not offered: the next start would delete what is written to it.
        assertEquals(DatabaseStatus.Unreadable("CipherLibrary"), status)
        assertEquals(status, real.decided)
        assertEquals(4096, encrypted.length())
    }

    @Test
    fun `a start without a screen neither converts nor goes on unencrypted unless the user chose that`() {
        writePlaintextDatabase()

        val first = EncryptedDatabaseStartup(app)
        assertEquals(DatabaseStatus.NotEncrypted(CODE_CONVERSION_NEEDS_SCREEN), first.backgroundStatus())
        // Left for the activity to decide.
        assertNull(first.decided)
        assertTrue(first.migrationPending)

        // The user sees the failure and chooses to go on.
        assertEquals(DatabaseStatus.NotEncrypted("CipherLibrary"), first.status())
        assertNotNull(first.continueUnencrypted() as? DatabaseStatus.Ready)

        // The next process, started without a screen, keeps to that choice.
        val second = EncryptedDatabaseStartup(app)
        val ready = second.backgroundStatus() as DatabaseStatus.Ready
        assertEquals(PLAINTEXT_DATABASE, ready.name)
        assertEquals(DatabaseProtection.NotEncrypted, ready.protection)

        // A start with the screen still tries to encrypt, and reports the failure again.
        assertEquals(DatabaseStatus.NotEncrypted("CipherLibrary"), EncryptedDatabaseStartup(app).status())

        // The choice does not reach past an encrypted database.
        writeEncryptedDatabase()
        assertEquals(DatabaseStatus.Unreadable("CipherLibrary"), EncryptedDatabaseStartup(app).backgroundStatus())
    }

    /** A database library that is there and breaks on its first use. */
    private class BrokenLibrary(private val error: () -> Throwable) : CipherDatabaseOps {
        override fun checkAvailable() = throw error()
        override fun probe(file: File, key: DatabaseKey) = throw error()
        override fun summarize(file: File, key: DatabaseKey?) = throw error()
        override fun checkIntegrity(file: File, key: DatabaseKey) = throw error()
        override fun exportEncrypted(plaintext: File, encrypted: File, key: DatabaseKey) = throw error()
    }

    @Test
    fun `a database library that breaks on its first call ends in the start-up screen, not in a crash`() {
        for (error in listOf<() -> Throwable>(
            { UnsatisfiedLinkError("simulated: no implementation found for nativeOpen") },
            { NoClassDefFoundError("simulated") },
            { ExceptionInInitializerError("simulated") },
            { IllegalStateException("simulated") },
        )) {
            val name = error().javaClass.simpleName
            assertEquals(
                DatabaseStatus.NotEncrypted("Unexpected-$name"),
                EncryptedDatabaseStartup(app, BrokenLibrary(error)).status(),
            )
            val encrypted = writeEncryptedDatabase()
            assertEquals(
                DatabaseStatus.Unreadable("Unexpected-$name"),
                EncryptedDatabaseStartup(app, BrokenLibrary(error)).status(),
            )
            assertEquals(4096, encrypted.length())
            encrypted.delete()
        }
    }

    @Test
    fun `a deletion that fails before anything is gone is reported as such`() {
        val encrypted = writeEncryptedDatabase()
        // Something under the old database's name that cannot be deleted like a file.
        val obstacle = File(app.getDatabasePath(PLAINTEXT_DATABASE), "kept").apply {
            parentFile?.mkdirs()
            writeText("x")
        }
        val real = EncryptedDatabaseStartup(app)
        assertEquals(DatabaseStatus.Unreadable("CipherLibrary"), real.status())

        val status = real.deleteUnreadable()

        assertEquals(DatabaseStatus.Unreadable("Unexpected-IOException", partlyDeleted = true), status)
        assertEquals(4096, encrypted.length())
        assertTrue(obstacle.exists())
    }

    @Test
    fun `deleting an unreadable database deletes it and what is left of the plaintext one`() {
        writeEncryptedDatabase()
        writePlaintextDatabase()
        val real = EncryptedDatabaseStartup(app)
        assertEquals(DatabaseStatus.Unreadable("CipherLibrary"), real.status())

        // Without the library no new encrypted database can be set up; the files are gone all the same.
        assertEquals(DatabaseStatus.NotEncrypted("CipherLibrary"), real.deleteUnreadable())
        assertTrue(!app.getDatabasePath(ENCRYPTED_DATABASE).exists())
        assertTrue(!app.getDatabasePath(PLAINTEXT_DATABASE).exists())
        assertTrue(!real.migrationPending)
    }

    @Test
    fun `without SQLCipher an existing encrypted database is reported as unreadable and left alone`() {
        val file = writeEncryptedDatabase()
        try {
            val real = EncryptedDatabaseStartup(app)
            assertEquals(DatabaseStatus.Unreadable("CipherLibrary"), real.status())
            // Going on unencrypted is not an answer to an unreadable database.
            assertEquals(DatabaseStatus.Unreadable("CipherLibrary"), real.continueUnencrypted())
            assertEquals(4096, file.length())
        } finally {
            file.delete()
        }
    }
}
