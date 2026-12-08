// SPDX-FileCopyrightText: 2020-2026 Robin Lindén <dev@robinlinden.eu>
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app

import android.content.Context
import android.os.Build
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dagger.BindsInstance
import dagger.Component
import dagger.Module
import dagger.Provides
import im.toxi.app.db.DatabaseProtection
import im.toxi.app.db.DatabaseStartup
import im.toxi.app.db.DatabaseStatus
import im.toxi.app.db.PLAINTEXT_DATABASE
import im.toxi.app.di.AndroidModule
import im.toxi.app.di.AppComponent
import im.toxi.app.di.DaoModule
import im.toxi.app.di.ViewModelModule
import im.toxi.app.tox.BootstrapNodeRegistryImpl
import im.toxi.app.vpn.AndroidVpnGuard
import im.toxi.app.vpn.OpenVpnController
import im.toxi.app.vpn.OpenVpnForAndroid
import im.toxi.core.db.Database
import im.toxi.core.vo.PublicKey
import im.toxi.domain.tox.BootstrapNodeRegistry
import im.toxi.domain.tox.DeviceProfileKeys
import im.toxi.domain.tox.SaveManager
import im.toxi.domain.tox.Tox
import im.toxi.domain.tox.ToxGroups
import im.toxi.domain.tox.WrappedDeviceProfileKeys
import im.toxi.domain.vpn.VpnGuard
import javax.inject.Singleton
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Rule
import org.junit.runner.RunWith

private const val TIMEOUT_MS = 30_000L

/**
 * The database of this test is in memory (see [TestModule]); the start-up
 * check of the real, encrypted one is not what is tested here, so it is
 * answered with "ready" (EncryptedDatabaseTest in :core covers the real one).
 */
private object ReadyDatabaseStartup : DatabaseStartup {
    private val ready = DatabaseStatus.Ready(PLAINTEXT_DATABASE, null, DatabaseProtection.NotEncrypted)
    override val migrationPending = false
    override val decided: DatabaseStatus = ready
    override fun status(): DatabaseStatus = ready
    override fun retry(): DatabaseStatus = ready
    override fun continueUnencrypted(): DatabaseStatus = ready
    override fun deleteUnreadable(): DatabaseStatus = ready
}

class FakeSaveManager : SaveManager {
    override fun list(): List<String> = listOf()
    override fun load(pk: PublicKey): ByteArray? = null
    override fun save(pk: PublicKey, saveData: ByteArray) {}
    override fun setAside(pk: PublicKey, suffix: String) {}
}

@Module
class TestModule {
    @Singleton
    @Provides
    fun provideDatabase(appContext: Context): Database =
        Room.inMemoryDatabaseBuilder(appContext, Database::class.java).build()

    @Provides
    fun provideDatabaseStartup(appContext: Context): DatabaseStartup =
        (appContext.applicationContext as App).databaseStartup

    @Provides
    fun provideBootstrapNodeRegistry(nodeRegistry: BootstrapNodeRegistryImpl): BootstrapNodeRegistry = nodeRegistry

    @Provides
    fun provideVpnGuard(guard: AndroidVpnGuard): VpnGuard = guard

    @Provides
    fun provideOpenVpnController(controller: OpenVpnForAndroid): OpenVpnController = controller

    @Provides
    fun provideToxGroups(tox: Tox): ToxGroups = tox

    @Provides
    fun provideCoroutineScope(): CoroutineScope = CoroutineScope(Dispatchers.Default)

    @Provides
    fun provideSaveManager(): SaveManager = FakeSaveManager()

    /** The real records and the real Android Keystore: a new profile is protected by this device. */
    @Provides
    fun provideDeviceProfileKeys(appContext: Context): DeviceProfileKeys = WrappedDeviceProfileKeys.android(appContext)
}

@Singleton
@Component(
    modules = [
        AndroidModule::class,
        TestModule::class,
        DaoModule::class,
        ViewModelModule::class,
    ],
)
interface TestComponent : AppComponent {
    @Component.Factory
    interface Factory {
        fun create(@BindsInstance appContext: Context): AppComponent
    }
}

/** The app from its first screen on, through the Compose screens, with real toxcore. */
@RunWith(AndroidJUnit4::class)
class IntegrationTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as App

    @BeforeTest
    fun setUp() {
        app.databaseStartupOverride = ReadyDatabaseStartup
        app.componentOverride = DaggerTestComponent.factory().create(app)
        // Otherwise the system's permission dialog covers the screen after the profile is created.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            instrumentation.uiAutomation.grantRuntimePermission(
                BuildConfig.APPLICATION_ID,
                android.Manifest.permission.POST_NOTIFICATIONS,
            )
        }
    }

    @AfterTest
    fun tearDown() {
        app.databaseStartupOverride = null
    }

    @Test
    fun profileCreationWorks() {
        ActivityScenario.launch(MainActivity::class.java).use {
            // The first screen: no profile yet.
            rule.waitUntil(TIMEOUT_MS) { rule.onAllNodesWithText("Create").fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithText("Name").performTextInput("mr robotto")
            rule.onNodeWithText("Create").performClick()

            // The home screen shows the new profile's name in its header.
            rule.waitUntil(TIMEOUT_MS) { rule.onAllNodesWithText("mr robotto").fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithText("mr robotto").assertExists()
        }
    }
}
