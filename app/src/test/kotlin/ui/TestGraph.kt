// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui

import android.content.Context
import android.os.Looper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.squareup.picasso.Picasso
import im.tox.tox4j.core.exceptions.ToxFriendSendMessageException
import im.toxi.app.settings.Settings
import im.toxi.app.tox.EventListenerCallbacks
import im.toxi.app.tox.ToxStarter
import im.toxi.app.ui.chat.ChatViewModel
import im.toxi.app.ui.group.GroupNotifier
import im.toxi.app.vpn.FakeVpnGuard
import im.toxi.app.vpn.VpnEnforcer
import im.toxi.app.vpn.VpnPolicy
import im.toxi.app.wake.FakeUnifiedPush
import im.toxi.app.wake.FriendWaker
import im.toxi.app.wake.PushAddressSharer
import im.toxi.app.wake.RecordingWakeTransport
import im.toxi.app.wake.WakeKeeper
import im.toxi.app.wake.WakeUpStore
import im.toxi.app.wake.WakeUpSwitch
import im.toxi.core.db.Database
import im.toxi.core.db.encryption.DurableFiles
import im.toxi.core.db.encryption.WrappingKeySource
import im.toxi.core.repository.ContactRepository
import im.toxi.core.repository.FileTransferRepository
import im.toxi.core.repository.FriendRequestRepository
import im.toxi.core.repository.GroupInviteRepository
import im.toxi.core.repository.GroupMessageRepository
import im.toxi.core.repository.GroupRepository
import im.toxi.core.repository.MessageRepository
import im.toxi.core.repository.UserRepository
import im.toxi.core.vo.ConnectionStatus
import im.toxi.core.vo.FileKind
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.PublicKey
import im.toxi.domain.feature.CallManager
import im.toxi.domain.feature.ChatManager
import im.toxi.domain.feature.ContactManager
import im.toxi.domain.feature.ExportManager
import im.toxi.domain.feature.FileTransferManager
import im.toxi.domain.feature.GroupManager
import im.toxi.domain.feature.UserManager
import im.toxi.domain.metadata.MetadataScrubber
import im.toxi.domain.tox.BootstrapNode
import im.toxi.domain.tox.BootstrapNodeRegistry
import im.toxi.domain.tox.CustomPacketError
import im.toxi.domain.tox.OpenedProfile
import im.toxi.domain.tox.ProfileStore
import im.toxi.domain.tox.ProxyType
import im.toxi.domain.tox.SaveManager
import im.toxi.domain.tox.SaveOptions
import im.toxi.domain.tox.Tox
import im.toxi.domain.tox.ToxAvEventListener
import im.toxi.domain.tox.ToxEventListener
import im.toxi.domain.tox.WrappedDeviceProfileKeys
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.robolectric.Shadows.shadowOf

private const val POLL_MS = 10L
private const val TIMEOUT_MS = 20_000L

/** The profiles that were written, newest last, in place of files. */
class RecordingSaveManager : SaveManager {
    private val current = ConcurrentHashMap<String, ByteArray>()
    val saves = CopyOnWriteArrayList<ByteArray>()

    /** The profiles that were set aside, by public key and suffix. */
    val setAside = ConcurrentHashMap<String, ByteArray>()

    override fun list(): List<String> = current.keys.toList()

    override fun save(pk: PublicKey, saveData: ByteArray) {
        current[pk.string()] = saveData.copyOf()
        saves += saveData.copyOf()
    }

    override fun load(pk: PublicKey): ByteArray? = current[pk.string()]?.copyOf()

    override fun setAside(pk: PublicKey, suffix: String) {
        current.remove(pk.string())?.let { setAside["${pk.string()}.$suffix"] = it }
    }
}

/**
 * Stands for the Android Keystore: plain AES keys by alias, in memory. [failure], while set, is thrown by
 * every call, as by a keystore that does not work; [lose] is a keystore reset.
 */
class TestKeystore {
    val keys = ConcurrentHashMap<String, SecretKey>()

    @Volatile
    var failure: Exception? = null

    fun source(alias: String): WrappingKeySource = object : WrappingKeySource {
        override fun get(): SecretKey? {
            failure?.let { throw it }
            return keys[alias]
        }

        override fun create(): SecretKey {
            failure?.let { throw it }
            return KeyGenerator.getInstance("AES").apply { init(256) }.generateKey().also { keys[alias] = it }
        }

        override fun delete() {
            failure?.let { throw it }
            keys.remove(alias)
        }
    }

    fun lose() = keys.clear()
}

/** [DurableFiles] on the build machine: the device's fsync of a directory is left out. */
object JvmDurableFiles : DurableFiles {
    override fun sync(file: File) = RandomAccessFile(file, "rw").use { it.fd.sync() }

    override fun syncDirectory(directory: File) = Unit

    override fun rename(from: File, to: File) {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    override fun delete(file: File) {
        if (!file.delete() && file.exists()) throw IOException("Cannot delete ${file.name}")
    }
}

/**
 * Tox with a tap on what goes to a contact. Sending a message, a file or a typing notification needs a friend
 * who is connected, which no test here has. With [recording] set, those calls are written down instead of
 * handed to toxcore; everything else is the real thing.
 */
class RecordingTox(
    scope: CoroutineScope,
    contactRepository: ContactRepository,
    userRepository: UserRepository,
    profileStore: ProfileStore,
    nodeRegistry: BootstrapNodeRegistry,
) : Tox(scope, contactRepository, userRepository, profileStore, nodeRegistry) {
    class OfferedFile(val contact: PublicKey, val size: Long, val name: String) {
        /** The chunks that were sent, by position. */
        val chunks = ConcurrentHashMap<Long, ByteArray>()
        fun bytes(): ByteArray = chunks.toSortedMap().values.fold(ByteArray(0)) { all, chunk -> all + chunk }
    }

    @Volatile
    var recording = false
    val files = CopyOnWriteArrayList<OfferedFile>()
    val stopped = CopyOnWriteArrayList<Int>()
    val typing = CopyOnWriteArrayList<Pair<PublicKey, Boolean>>()
    val packets = CopyOnWriteArrayList<Pair<PublicKey, ByteArray>>()

    /** The text messages handed over while [recording], with the id toxcore would have given each. */
    val messages = CopyOnWriteArrayList<Triple<PublicKey, String, Int>>()

    /** While set and [recording], toxcore refuses messages as if the friend had just gone offline. */
    @Volatile
    var refuseMessages = false

    /** What toxcore answers to a lossless packet while [recording]. */
    @Volatile
    var packetResult = CustomPacketError.Success

    override fun sendFile(pk: PublicKey, fileKind: FileKind, fileSize: Long, fileName: String): Int {
        if (!recording) return super.sendFile(pk, fileKind, fileSize, fileName)
        files += OfferedFile(pk, fileSize, fileName)
        return files.size - 1
    }

    override fun sendFileChunk(pk: PublicKey, fileNo: Int, pos: Long, data: ByteArray): Result<Unit> {
        if (!recording) return super.sendFileChunk(pk, fileNo, pos, data)
        files[fileNo].chunks[pos] = data
        return Result.success(Unit)
    }

    override fun stopFileTransfer(pk: PublicKey, fileNumber: Int) {
        if (!recording) return super.stopFileTransfer(pk, fileNumber)
        stopped += fileNumber
    }

    override fun sendMessage(publicKey: PublicKey, message: String, type: MessageType): Int {
        if (!recording) return super.sendMessage(publicKey, message, type)
        if (refuseMessages) {
            throw ToxFriendSendMessageException(ToxFriendSendMessageException.Code.FRIEND_NOT_CONNECTED, "")
        }
        // toxcore numbers the messages to a friend from 1 on.
        val id = messages.count { it.first == publicKey } + 1
        messages += Triple(publicKey, message, id)
        return id
    }

    override fun setTyping(publicKey: PublicKey, typing: Boolean) {
        if (!recording) return super.setTyping(publicKey, typing)
        this.typing += publicKey to typing
    }

    override fun sendLosslessPacket(pk: PublicKey, packet: ByteArray): CustomPacketError {
        if (!recording) return super.sendLosslessPacket(pk, packet)
        packets += pk to packet
        return packetResult
    }
}

/**
 * The real classes behind the view models, wired by hand the way Dagger wires them in the app, over a
 * database in memory. Nothing is faked but the interfaces at the edge: where profiles are written
 * ([saveManager]), the keystore that protects a profile without a password ([keystore], with the records
 * of [deviceKeys] in a temporary directory), the bootstrap nodes (none, so that Tox stays off the
 * network), the VPN ([vpnGuard]) and the calls to push URLs ([wakeTransport]). The wake-up state is the app's own ([wakeUpStore] in the
 * preferences of the test's application), but [wakeKeeper] is a new one, not the application's.
 *
 * What fails in a coroutine of the app's scope ends up in [failures] instead of ending the process.
 */
class TestGraph {
    val context: Context = ApplicationProvider.getApplicationContext()
    val failures = CopyOnWriteArrayList<Throwable>()
    val scope = CoroutineScope(
        Dispatchers.Default + SupervisorJob() + CoroutineExceptionHandler { _, e -> failures += e },
    )
    val db: Database = Room.inMemoryDatabaseBuilder(context, Database::class.java).allowMainThreadQueries().build()
    val saveManager = RecordingSaveManager()
    val keystore = TestKeystore()
    private val profileDirectory: File = Files.createTempDirectory("profiles").toFile()
    val deviceKeys = WrappedDeviceProfileKeys(profileDirectory, keystore::source, JvmDurableFiles)
    val profileStore = ProfileStore(saveManager, deviceKeys)

    /** Where Tox bootstraps from: nowhere, unless a test adds another instance on this machine. */
    val bootstrapNodes = CopyOnWriteArrayList<BootstrapNode>()
    val nodeRegistry = object : BootstrapNodeRegistry {
        override fun get(n: Int): List<BootstrapNode> = bootstrapNodes.take(n)
        override fun reset() = Unit
    }

    val contactRepository = ContactRepository(db.contactDao())
    val userRepository = UserRepository(db.userDao())

    // These three keep their constructors to their module; Dagger reaches them through generated code.
    val messageRepository: MessageRepository = moduleInternal(db.messageDao(), contactRepository)
    val fileTransferRepository: FileTransferRepository = moduleInternal(db.fileTransferDao())
    val friendRequestRepository: FriendRequestRepository = moduleInternal(db.friendRequestDao())
    val groupRepository = GroupRepository(db.groupDao())
    val groupMessageRepository = GroupMessageRepository(db.groupMessageDao())
    val groupInviteRepository = GroupInviteRepository(db.groupInviteDao())

    val settings = Settings(context)
    val tox = RecordingTox(scope, contactRepository, userRepository, profileStore, nodeRegistry)
    val callManager = CallManager(tox, scope, context)
    val chatManager = ChatManager(scope, contactRepository, messageRepository, tox)
    val contactManager = ContactManager(scope, contactRepository, tox)
    val exportManager = ExportManager(messageRepository)
    val fileTransferManager = FileTransferManager(
        scope,
        context,
        context.contentResolver,
        contactRepository,
        messageRepository,
        fileTransferRepository,
        tox,
    )
    val groupManager = GroupManager(scope, groupRepository, groupMessageRepository, groupInviteRepository, tox)
    val metadataScrubber = MetadataScrubber(context)
    val notificationHelper = NotificationHelper(context, settings)
    val groupNotifier = GroupNotifier(context, notificationHelper, tox)
    val vpnGuard = FakeVpnGuard()
    val vpnPolicy = VpnPolicy(settings, vpnGuard)
    val vpnEnforcer = VpnEnforcer(tox, vpnPolicy, fileTransferManager, callManager)

    /** Calls to push URLs are written down instead of sent; see [RecordingWakeTransport]. */
    val wakeTransport = RecordingWakeTransport()
    val friendWaker = FriendWaker(scope, contactRepository, settings, vpnPolicy, wakeTransport)
    val wakeUpStore = WakeUpStore(context)
    val wakeKeeper = WakeKeeper(context, wakeUpStore)
    val pushAddressSharer = PushAddressSharer(scope, tox, contactRepository, wakeUpStore)

    /** The distributor apps and the connector; see [FakeUnifiedPush]. */
    val unifiedPush = FakeUnifiedPush()
    val wakeUpSwitch = WakeUpSwitch(context, wakeUpStore, unifiedPush, pushAddressSharer)
    val eventListenerCallbacks = EventListenerCallbacks(
        context,
        contactRepository,
        friendRequestRepository,
        messageRepository,
        userRepository,
        callManager,
        chatManager,
        fileTransferManager,
        notificationHelper,
        tox,
        settings,
        pushAddressSharer,
        wakeKeeper,
    )
    val toxStarter = ToxStarter(
        fileTransferManager,
        profileStore,
        UserManager(scope, userRepository, tox),
        eventListenerCallbacks,
        tox,
        ToxEventListener(),
        ToxAvEventListener(),
        context,
        vpnPolicy,
        groupManager,
        groupNotifier,
    )

    /** The view model of a chat over this graph; the test sets the chat and closes its scope with [close]. */
    fun chatViewModel() = ChatViewModel(
        callManager,
        chatManager,
        exportManager,
        contactManager,
        fileTransferManager,
        notificationHelper,
        context.contentResolver,
        context,
        scope,
        settings,
        metadataScrubber,
        friendWaker,
        groupManager,
    )

    /**
     * Starts a new profile on real toxcore, without a password, or the profile in [saveData]. Needs libtox4j-c
     * for the build machine (`scripts/native/build-tox4j.sh host`): without it the test is skipped, unless
     * TOXI_REQUIRE_NATIVE_TESTS=1 makes that a failure, as in the domain module. Without UDP, and with no
     * [bootstrapNodes], the instance reaches nobody.
     */
    fun startTox(
        listener: ToxEventListener = ToxEventListener(),
        udpEnabled: Boolean = false,
        saveData: ByteArray? = null,
    ) {
        val options = SaveOptions(saveData, udpEnabled, ProxyType.None, "", 0, ipv6Enabled = false)
        val savesBefore = saveManager.saves.size
        try {
            tox.start(options, null, listener, ToxAvEventListener())
        } catch (e: UnsatisfiedLinkError) {
            check(System.getenv("TOXI_REQUIRE_NATIVE_TESTS") != "1") { "libtox4j-c is required but missing: $e" }
            assumeTrue("libtox4j-c not built for this machine: $e", false)
        }
        // Starting writes the profile once.
        awaitUntil("the first save") { saveManager.saves.size > savesBefore }
    }

    /**
     * The profile as Tox last wrote it, in the clear. Tox writes it encrypted: with the password, or protected
     * by [keystore].
     */
    fun savedProfile(password: String? = tox.password): ByteArray {
        val pk = PublicKey(saveManager.list().single())
        val opened = profileStore.open(pk, password)
        check(opened is OpenedProfile.Ready) { "The profile does not open: $opened" }
        opened.key?.close()
        return opened.saveData
    }

    /**
     * [startTox] for a test that puts contacts online. After each start Tox sets every contact offline, in the
     * background; a contact put online before that has happened would be set offline again behind the test's
     * back. The contacts [witnesses], in the database and online before the start, show when it has happened.
     */
    fun startToxAndAwaitContactsOffline(vararg witnesses: String) {
        require(witnesses.isNotEmpty()) { "Nothing would show that the contacts were set offline" }
        startTox()
        awaitUntil("Tox to set the contacts offline after its start") {
            runBlocking { contactRepository.getAll().first() }
                .filter { it.publicKey in witnesses }
                .all { it.connectionStatus == ConnectionStatus.None }
        }
    }

    /**
     * Ends the graph. [others] are the jobs and scopes of the test that read the database too: the
     * collector a test started, the `viewModelScope` of the view model under test.
     *
     * The database is closed only after all of them have ended, not merely been cancelled. A
     * cancelled coroutine can still be inside a query on another thread, and a view model keeps the
     * flows behind a `stateIn` running after its last collector has left. Closing the database
     * under such a query makes the query throw; the exception surfaces in a coroutine on the main
     * dispatcher, where Robolectric keeps it and rethrows it when the main looper next runs, which
     * is in whatever test comes after this one.
     */
    fun close(vararg others: Job) {
        if (tox.started) runBlocking { tox.stop().join() }
        val jobs = others.toList() + scope.coroutineContext.job
        jobs.forEach { it.cancel() }
        // Not a blocking join: some of the coroutines finish on the main looper, which this drives.
        awaitUntil("the coroutines that use the database to end") { jobs.all { it.isCompleted } }
        db.close()
        profileDirectory.deleteRecursively()
    }

    private inline fun <reified T> moduleInternal(vararg args: Any): T =
        T::class.java.declaredConstructors.single().apply { isAccessible = true }.newInstance(*args) as T
}

/**
 * Picasso finds its context through a content provider that does not run in these tests, and it takes an
 * instance only once per class loader, which Robolectric shares between test classes: the first test that
 * needs one sets it.
 */
fun ensurePicasso(context: Context) {
    try {
        Picasso.setSingletonInstance(Picasso.Builder(context).build())
    } catch (_: IllegalStateException) {
        // An earlier test set it.
    }
}

/** Lets the main thread and the background work run until [condition] holds. */
fun awaitUntil(what: String, condition: () -> Boolean) {
    val end = System.nanoTime() + Duration.ofMillis(TIMEOUT_MS).toNanos()
    while (true) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(POLL_MS))
        if (condition()) return
        check(System.nanoTime() < end) { "Timed out waiting for: $what" }
        Thread.sleep(POLL_MS)
    }
}
