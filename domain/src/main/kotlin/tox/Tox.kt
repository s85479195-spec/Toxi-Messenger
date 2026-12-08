// SPDX-FileCopyrightText: 2019-2025 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2019-2020 aTox contributors
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.tox

import android.util.Log
import im.tox.tox4j.core.data.ToxPassSalt
import im.tox.tox4j.core.exceptions.ToxBootstrapException
import im.tox.tox4j.core.exceptions.ToxNewException
import im.tox.tox4j.crypto.ToxCryptoConstants
import im.tox.tox4j.crypto.exceptions.ToxDecryptionException
import im.tox.tox4j.impl.jni.PassKey
import im.tox.tox4j.impl.jni.ToxCryptoImpl
import im.toxi.core.repository.ContactRepository
import im.toxi.core.repository.UserRepository
import im.toxi.core.vo.ChatId
import im.toxi.core.vo.ConnectionStatus
import im.toxi.core.vo.Contact
import im.toxi.core.vo.FileKind
import im.toxi.core.vo.GroupPrivacy
import im.toxi.core.vo.GroupRole
import im.toxi.core.vo.GroupVoice
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.PublicKey
import im.toxi.core.vo.UserStatus
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.collections.forEach as kForEach
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val TAG = "Tox"
private const val SLOW_ITERATION_LIMIT_MS = 10
private const val LOOP_POLL_MS = 10L

// Open, with the calls that put something on the wire, so that tests can see what would be sent.
@Singleton
open class Tox @Inject constructor(
    private val scope: CoroutineScope,
    private val contactRepository: ContactRepository,
    private val userRepository: UserRepository,
    private val saveManager: SaveManager,
    private val nodeRegistry: BootstrapNodeRegistry,
) : ToxGroups {
    val toxId: ToxID get() = tox.getToxId()
    val publicKey: PublicKey by lazy { tox.getPublicKey() }
    val nospam: Int get() = tox.getNospam()

    /** Changes the NoSpam and writes the profile with it. The job ends when the profile is written. */
    fun changeNospam(value: Int): Job {
        tox.setNospam(value)
        return save()
    }

    /** True from the moment a toxcore instance exists until it has been killed by [stop]. */
    @Volatile
    var started = false

    @Volatile
    var isBootstrapNeeded = true

    @Volatile
    private var running = false

    @Volatile
    private var iterating = false

    @Volatile
    private var toxAvRunning = false

    // Once Tox runs, only read or replaced while holding saveMutex: closing a
    // PassKey frees its native slot, which the next derived key can reuse.
    private var passkey: PassKey? = null
    var password: String? = null
        private set

    fun changePassword(new: String?) {
        val newKey = if (new.isNullOrEmpty()) {
            null
        } else {
            val salt = ByteArray(ToxCryptoConstants.SALT_LENGTH)
            Random.Default.nextBytes(salt)
            ToxCryptoImpl.passKeyDeriveWithSalt(new.toByteArray(), ToxPassSalt(salt))
        }
        password = new
        save { replacePassKey(newKey) }
    }

    private fun replacePassKey(key: PassKey?) {
        val old = passkey
        passkey = key
        old?.close()
    }

    // Replaced by switchNetwork while other threads call into it.
    @Volatile
    private lateinit var tox: ToxWrapper
    private lateinit var listener: ToxEventListener
    private lateinit var avListener: ToxAvEventListener

    /**
     * The network settings of the running instance, without the save data. Meaningful while [started].
     */
    @Volatile
    var network: SaveOptions = SaveOptions(null, false, ProxyType.None, "", 0)
        private set

    // Serialises start-up of the loops, switchNetwork and stop.
    private val lifecycleMutex = Mutex()

    fun start(saveOption: SaveOptions, password: String?, listener: ToxEventListener, avListener: ToxAvEventListener) {
        tox = if (password == null) {
            replacePassKey(null)
            ToxWrapper(listener, avListener, saveOption)
        } else {
            val saveData = checkNotNull(saveOption.saveData) { "An encrypted profile needs save data" }
            val key = ToxCryptoImpl.passKeyDeriveWithSalt(password.toByteArray(), ToxCryptoImpl.getSalt(saveData))
            val decrypted = try {
                ToxCryptoImpl.decrypt(key, saveData)
            } catch (e: ToxDecryptionException) {
                key.close()
                throw e
            }
            replacePassKey(key)
            ToxWrapper(listener, avListener, saveOption.copy(saveData = decrypted))
        }

        this.listener = listener
        this.avListener = avListener
        this.password = password
        network = saveOption.copy(saveData = null)
        started = true

        save()
        startLoops()
    }

    // The friend list is read here, from the instance that was just made: by the time the coroutine
    // gets to it, stop() or switchNetwork() may have killed that instance.
    private fun loadContacts(): Job {
        val contacts = tox.getContacts()
        return scope.launch {
            contactRepository.resetTransientData()

            for ((publicKey, _) in contacts) {
                if (!contactRepository.exists(publicKey.string())) {
                    contactRepository.add(Contact(publicKey.string()))
                }
            }
        }
    }

    private fun iterateForeverAv(instance: ToxWrapper) = scope.launch {
        while (running) {
            instance.iterateAv()
            delay(instance.iterationIntervalAv())
        }
        toxAvRunning = false
    }

    private fun iterateForever(instance: ToxWrapper, groups: List<GroupState>) = scope.launch {
        userRepository.updateConnection(publicKey.string(), ConnectionStatus.None)
        // Before the first iteration, so before any group event of this instance.
        listener.groupListHandler(groups)
        while (running || toxAvRunning) {
            if (isBootstrapNeeded) {
                try {
                    bootstrap()
                    isBootstrapNeeded = false
                } catch (e: ToxBootstrapException) {
                    Log.e(TAG, e.toString())
                }
            }

            val before = System.currentTimeMillis()
            instance.iterate()
            val timeTaken = System.currentTimeMillis() - before
            val iterationInterval = instance.iterationInterval()
            if (timeTaken > SLOW_ITERATION_LIMIT_MS && timeTaken > iterationInterval) {
                Log.w(TAG, "Tox thread overran: $timeTaken/$iterationInterval.")
            }
            delay(iterationInterval - timeTaken)
        }
        iterating = false
    }

    /**
     * Starts what keeps the current instance on the network. An offline instance is never iterated and
     * never bootstrapped: toxcore sends and connects only from inside its iteration.
     */
    private fun startLoops() {
        loadContacts()
        // Read here, from the instance that was just made, for the same reason as the friend list.
        val groups = tox.getGroups()
        if (network.offline) {
            val self = publicKey.string()
            scope.launch {
                userRepository.updateConnection(self, ConnectionStatus.None)
                listener.groupListHandler(groups)
            }
            return
        }
        // Set here and not in the loops, so that stopping right after starting waits for them.
        running = true
        iterating = true
        toxAvRunning = true
        val instance = tox
        iterateForever(instance, groups)
        iterateForeverAv(instance)
    }

    private suspend fun stopLoops() {
        running = false
        while (iterating || toxAvRunning) delay(LOOP_POLL_MS)
    }

    /**
     * Replaces the running toxcore instance by a new one for the same profile with the network settings
     * of [options] (its save data is ignored). The old instance is no longer iterated from the moment
     * its loops have ended, and is killed, which closes its sockets, as soon as the new one exists.
     * [started] stays true throughout, so the app keeps working on the profile.
     *
     * If the new instance cannot be made (toxcore reports a bad proxy, for example), the old one is
     * put back to what it was doing and the exception is thrown.
     */
    suspend fun switchNetwork(options: SaveOptions) = withContext(NonCancellable) {
        // Not to be left half done: a cancelled switch would leave an instance that nothing iterates.
        lifecycleMutex.withLock {
            if (!started) return@withLock
            stopLoops()
            val old = tox
            val replacement = try {
                ToxWrapper(listener, avListener, options.copy(saveData = saveMutex.withLock { old.getSaveData() }))
            } catch (e: ToxNewException) {
                startLoops()
                throw e
            }
            saveMutex.withLock { tox = replacement }
            old.stop()
            network = options.copy(saveData = null)
            isBootstrapNeeded = true
            startLoops()
        }
    }

    /** Ends the instance: the loops stop, the profile is written, toxcore is killed. Does nothing twice. */
    fun stop() = scope.launch {
        lifecycleMutex.withLock {
            if (!started) return@withLock
            stopLoops()
            save().join()
            tox.stop()
            saveMutex.withLock { replacePassKey(null) }
            started = false
        }
    }

    private val saveMutex = Mutex()
    private fun save(beforeSave: () -> Unit = {}) = scope.launch {
        saveMutex.withLock {
            beforeSave()
            saveManager.save(publicKey, encryptedSaveData())
        }
    }

    // Call with saveMutex held.
    private fun encryptedSaveData(): ByteArray {
        val passkey = passkey
        return if (passkey == null) {
            tox.getSaveData()
        } else {
            ToxCryptoImpl.encrypt(passkey, tox.getSaveData())
        }
    }

    fun acceptFriendRequest(publicKey: PublicKey) {
        tox.acceptFriendRequest(publicKey)
        save()
    }

    fun startFileTransfer(pk: PublicKey, fileNumber: Int) {
        Log.i(TAG, "Starting file transfer $fileNumber from ${pk.fingerprint()}")
        tox.startFileTransfer(pk, fileNumber)
    }

    open fun stopFileTransfer(pk: PublicKey, fileNumber: Int) {
        Log.i(TAG, "Stopping file transfer $fileNumber from ${pk.fingerprint()}")
        tox.stopFileTransfer(pk, fileNumber)
    }

    open fun sendFile(pk: PublicKey, fileKind: FileKind, fileSize: Long, fileName: String) =
        tox.sendFile(pk, fileKind, fileSize, fileName)

    open fun sendFileChunk(pk: PublicKey, fileNo: Int, pos: Long, data: ByteArray): Result<Unit> =
        tox.sendFileChunk(pk, fileNo, pos, data)

    fun getName() = tox.getName()
    fun setName(name: String) {
        tox.setName(name)
        save()
    }

    fun getStatusMessage() = tox.getStatusMessage()
    fun setStatusMessage(statusMessage: String) {
        tox.setStatusMessage(statusMessage)
        save()
    }

    fun addContact(toxId: ToxID, message: String) {
        tox.addContact(toxId, message)
        save()
    }

    fun deleteContact(publicKey: PublicKey) {
        tox.deleteContact(publicKey)
        save()
    }

    /** Hands a message to toxcore; returns toxcore's id for it, which its receipt names. */
    open fun sendMessage(publicKey: PublicKey, message: String, type: MessageType): Int =
        tox.sendMessage(publicKey, message, type)

    suspend fun getSaveData(): ByteArray = saveMutex.withLock { encryptedSaveData() }

    private fun bootstrap() {
        nodeRegistry.get(4).kForEach { node ->
            Log.i(TAG, "Bootstrapping from $node")
            tox.bootstrap(node.address, node.port, node.publicKey.bytes())
        }
    }

    open fun setTyping(publicKey: PublicKey, typing: Boolean) = tox.setTyping(publicKey, typing)

    fun getStatus() = tox.getStatus()
    fun setStatus(status: UserStatus) {
        tox.setStatus(status)
        save()
    }

    open fun sendLosslessPacket(pk: PublicKey, packet: ByteArray): CustomPacketError =
        tox.sendLosslessPacket(pk, packet)

    /** Where another instance can bootstrap from this one, e.g. on the same machine or network. */
    fun dhtId(): ByteArray = tox.getDhtId()
    fun udpPort(): Int = tox.getUdpPort()

    // Groups. What changes the group state toxcore keeps in the profile writes the profile.
    override fun groupChatId(groupNumber: Int): ChatId? = tox.groupChatId(groupNumber)
    override fun groupState(groupNumber: Int): GroupState? = tox.groupState(groupNumber)
    override fun groupPeer(groupNumber: Int, peerId: Int): GroupPeerState? = tox.groupPeer(groupNumber, peerId)

    override fun createGroup(privacy: GroupPrivacy, name: String, selfName: String, password: String?): GroupState =
        tox.createGroup(privacy, name, selfName, password).also { save() }

    override fun joinGroup(chatId: ChatId, selfName: String, password: String?): GroupState =
        tox.joinGroup(chatId, selfName, password).also { save() }

    override fun acceptGroupInvite(
        friend: PublicKey,
        inviteData: ByteArray,
        selfName: String,
        password: String?,
    ): GroupState = tox.acceptGroupInvite(friend, inviteData, selfName, password).also { save() }

    override fun inviteToGroup(chatId: ChatId, friend: PublicKey) = tox.inviteToGroup(chatId, friend)

    override fun leaveGroup(chatId: ChatId, partMessage: String) {
        tox.leaveGroup(chatId, partMessage)
        save()
    }

    override fun sendGroupMessage(chatId: ChatId, type: MessageType, message: String): Int =
        tox.sendGroupMessage(chatId, type, message)

    override fun sendGroupPrivateMessage(
        chatId: ChatId,
        peerId: Int,
        peerKey: PublicKey,
        type: MessageType,
        message: String,
    ): Int = tox.sendGroupPrivateMessage(chatId, peerId, peerKey, type, message)

    override fun setGroupTopic(chatId: ChatId, topic: String) {
        tox.setGroupTopic(chatId, topic)
        save()
    }

    override fun setGroupSelfName(chatId: ChatId, name: String) {
        tox.setGroupSelfName(chatId, name)
        save()
    }

    // Called a while after group events too, when the instance may have been stopped or be stopping: under the
    // lifecycle lock, so that the profile is only ever read from an instance that runs.
    override fun saveGroups() {
        scope.launch { lifecycleMutex.withLock { if (started) save().join() } }
    }

    // Moderation and the founder's controls (D4). The profile keeps roles, the group's settings and whether it
    // is disconnected; whom we ignore it does not keep.
    override fun groupStateOf(chatId: ChatId): GroupState? = tox.groupStateOf(chatId)
    override fun groupPeerOf(chatId: ChatId, peerId: Int): GroupPeerState? = tox.groupPeerOf(chatId, peerId)

    override fun setGroupPeerRole(chatId: ChatId, peerId: Int, peerKey: PublicKey, role: GroupRole) {
        tox.setGroupPeerRole(chatId, peerId, peerKey, role)
        save()
    }

    override fun kickGroupPeer(chatId: ChatId, peerId: Int, peerKey: PublicKey) {
        tox.kickGroupPeer(chatId, peerId, peerKey)
        save()
    }

    override fun setGroupPeerIgnored(chatId: ChatId, peerId: Int, peerKey: PublicKey, ignored: Boolean) =
        tox.setGroupPeerIgnored(chatId, peerId, peerKey, ignored)

    override fun setGroupTopicLock(chatId: ChatId, locked: Boolean) {
        tox.setGroupTopicLock(chatId, locked)
        save()
    }

    override fun setGroupVoice(chatId: ChatId, voice: GroupVoice) {
        tox.setGroupVoice(chatId, voice)
        save()
    }

    override fun setGroupPrivacy(chatId: ChatId, privacy: GroupPrivacy) {
        tox.setGroupPrivacy(chatId, privacy)
        save()
    }

    override fun setGroupPeerLimit(chatId: ChatId, limit: Int) {
        tox.setGroupPeerLimit(chatId, limit)
        save()
    }

    override fun changeGroupPassword(chatId: ChatId, password: String?) {
        tox.changeGroupPassword(chatId, password)
        save()
    }

    override fun groupPassword(chatId: ChatId): String = tox.groupPassword(chatId)

    override fun disconnectGroup(chatId: ChatId) {
        tox.disconnectGroup(chatId)
        save()
    }

    // ToxAv, probably move these.
    fun startCall(pk: PublicKey) = tox.startCall(pk)
    fun answerCall(pk: PublicKey) = tox.answerCall(pk)
    fun endCall(pk: PublicKey) = tox.endCall(pk)
    fun sendAudio(pk: PublicKey, pcm: ShortArray, channels: Int, samplingRate: Int) =
        tox.sendAudio(pk, pcm, channels, samplingRate)
}
