// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.db

import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
import java.lang.reflect.Proxy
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
        startup.next = DatabaseStatus.Unreadable("Unexpected-IOException")
        app.componentOverride = forbiddenComponent

        ActivityScenario.launch(MainActivity::class.java).use {
            idle()
            rule.onNodeWithText("Delete message history").performScrollTo().performClick()
            settle()
            rule.onAllNodes(hasText("Delete message history"))[1].performClick()
            settle()
            rule.onNodeWithText("The database could not be deleted.").assertExists()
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
    fun `the service does not start on a database that is not ready`() {
        startup.current = DatabaseStatus.Unreadable("WrappingKeyMissing")
        app.componentOverride = forbiddenComponent

        val controller = Robolectric.buildService(ToxService::class.java).create()

        assertTrue(shadowOf(controller.get()).isStoppedBySelf)
        controller.destroy()
        assertEquals(emptyList(), componentUses)
    }

    @Test
    fun `the service does not run a conversion in the background`() {
        startup.migrationPending = true
        app.componentOverride = forbiddenComponent

        val controller = Robolectric.buildService(ToxService::class.java).create()

        assertTrue(shadowOf(controller.get()).isStoppedBySelf)
        assertEquals(emptyList(), startup.calls)
        assertEquals(emptyList(), componentUses)
    }

    @Test
    fun `the receivers do nothing on a database that is not ready`() {
        startup.current = DatabaseStatus.NotEncrypted("Keystore")
        app.componentOverride = forbiddenComponent

        BootReceiver().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        ActionReceiver().onReceive(app, Intent())

        assertEquals(emptyList(), componentUses)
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

    @Test
    fun `without SQLCipher and a keystore the real start-up reports it and can go on unencrypted`() {
        // On the JVM neither exists. That is the situation of a device on which SQLCipher does not load.
        val context: Context = app
        val real = EncryptedDatabaseStartup(context)

        val status = real.status()
        assertEquals(DatabaseStatus.NotEncrypted("CipherLibrary"), status)
        assertEquals(status, real.retry())
        assertNull(context.getDatabasePath(ENCRYPTED_DATABASE).takeIf { it.exists() })

        val ready = real.continueUnencrypted() as DatabaseStatus.Ready
        assertEquals(PLAINTEXT_DATABASE, ready.name)
        assertNull(ready.openHelperFactory)
        assertEquals(DatabaseProtection.NotEncrypted, ready.protection)
        assertNotNull(real.status() as? DatabaseStatus.Ready)
    }

    @Test
    fun `without SQLCipher an existing encrypted database is reported as unreadable and left alone`() {
        val file = app.getDatabasePath(ENCRYPTED_DATABASE)
        file.parentFile?.mkdirs()
        file.writeBytes(ByteArray(4096) { 0x5a })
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
