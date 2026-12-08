// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.chat

import androidx.paging.LoadState
import androidx.paging.PagingData
import androidx.paging.PagingDataEvent
import androidx.paging.PagingDataPresenter
import im.toxi.app.ui.awaitUntil
import im.toxi.core.vo.Message
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/** The rows of a whole conversation given oldest first, as the list shows them, oldest first. */
internal fun chatRows(messages: List<Message>, inputs: RowInputs): List<MessageRow> {
    val newestFirst = messages.asReversed()
    return newestFirst.indices.map { checkNotNull(messageRow(it, newestFirst.size, newestFirst::getOrNull, inputs)) }
        .asReversed()
}

/** The rows of the loaded part of a history given newest first; a message that is not loaded has none. */
internal fun loadedRows(history: List<Message?>, inputs: RowInputs): List<MessageRow> =
    history.indices.mapNotNull { messageRow(it, history.size, history::getOrNull, inputs) }

/**
 * A paged history collected the way the list collects it, on a thread of its own, which is also where it
 * is read. The pages come in as the main looper runs: wait for them with awaitUntil.
 */
internal class PagedHistory(flow: Flow<PagingData<Message>>) : AutoCloseable {
    private val thread = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val presenter = object : PagingDataPresenter<Message>(thread) {
        override suspend fun presentPagingDataEvent(event: PagingDataEvent<Message>) = Unit
    }
    private val collecting = CoroutineScope(thread).launch { flow.collectLatest { presenter.collectFrom(it) } }

    /** The whole history newest first, null where a message is not loaded. */
    fun snapshot(): List<Message?> = runBlocking(thread) { presenter.snapshot().toList() }

    /** Asks for the message at [index] as showing it does, which loads the pages around it. */
    fun show(index: Int): Message? = runBlocking(thread) { presenter[index] }

    /** The first load is done. */
    val loaded: Boolean get() = runBlocking(thread) { presenter.loadStateFlow.value?.refresh is LoadState.NotLoading }

    override fun close() {
        collecting.cancel()
        runBlocking { collecting.join() }
        thread.close()
    }
}

/**
 * What the chat screen of [vm] shows: the loaded rows, newest first, nothing while loading. It collects
 * what the screen collects for as long as it is open.
 */
internal class ShownChat(private val vm: ChatViewModel) : AutoCloseable {
    private val history = PagedHistory(vm.history)
    private val collecting = CoroutineScope(Dispatchers.Default).launch {
        launch { vm.transfers.collect {} }
        launch { vm.awaitingReceipt.collect {} }
    }

    init {
        // Open as the screen opens before anything is written: Room tells a page of what changes only once it
        // has been read.
        awaitUntil("the chat to open") { history.loaded && vm.transfers.value != null }
    }

    fun items(): List<ChatItem> {
        val transfers = vm.transfers.value
        if (transfers == null || !history.loaded) return emptyList()
        val inputs = RowInputs(transfers, vm.cleanedTransfers.value, vm.awaitingReceipt.value)
        return loadedRows(history.snapshot(), inputs).map { it.item }
    }

    override fun close() {
        collecting.cancel()
        runBlocking { collecting.join() }
        history.close()
    }
}
