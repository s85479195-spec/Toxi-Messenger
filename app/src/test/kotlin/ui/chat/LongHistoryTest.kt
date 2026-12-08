// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.chat

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.viewModelScope
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.db.HISTORY_STEP_MS
import im.toxi.app.db.fillHistory
import im.toxi.app.ui.DrainMainLooper
import im.toxi.app.ui.TestGraph
import im.toxi.app.ui.design.Presence
import im.toxi.app.ui.saveScreenshot
import im.toxi.app.ui.theme.ToxiTheme
import im.toxi.core.vo.Contact
import im.toxi.core.vo.Message
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.PublicKey
import im.toxi.core.vo.Sender
import java.text.DateFormat
import java.time.Duration
import java.util.Date
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val PK = "76518406F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"
private const val COUNT = 30_000

/** The most messages the view model keeps loaded (its paging configuration). */
private const val MAX_LOADED = 400
private const val TIMEOUT_MS = 20_000L

/**
 * A history of 30 000 messages in Room, read page by page by the real view model and shown by the chat
 * screen: it opens at the newest message with a few pages read, reaches the oldest one, jumps back, and
 * keeps the place of someone reading when a message arrives or the list comes back.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class LongHistoryTest {
    val rule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(DrainMainLooper()).around(rule)

    private val now = System.currentTimeMillis()
    private val newest = now - 60_000
    private lateinit var graph: TestGraph
    private lateinit var vm: ChatViewModel
    private val listState = LazyListState()
    private var showing by mutableStateOf(true)
    private lateinit var history: LazyPagingItems<Message>

    @Before
    fun setUp() {
        graph = TestGraph()
        graph.db.contactDao().save(Contact(PK, name = "Ada Lovelace"))
        graph.db.fillHistory(PK, COUNT, newest)
        vm = graph.chatViewModel()
        vm.setActiveChat(PublicKey(PK))
    }

    @After
    fun tearDown() {
        // The list stops reading before the database closes.
        showing = false
        rule.waitForIdle()
        graph.close(vm.viewModelScope.coroutineContext.job)
    }

    private fun show() {
        rule.setContent {
            ToxiTheme {
                if (showing) {
                    history = vm.history.collectAsLazyPagingItems()
                    val transfers by vm.transfers.collectAsState()
                    val search by vm.search.collectAsState()
                    ChatScreen(
                        ChatState(
                            name = "Ada Lovelace",
                            publicKey = PK,
                            presence = Presence.Available,
                            transfers = transfers,
                            call = CallAvailability.Available,
                            canAttach = true,
                            search = search,
                        ),
                        history,
                        TextFieldState(),
                        ChatActions(onSearch = vm::search, onSearchStep = vm::moveSearch),
                        listState = listState,
                        now = { now },
                    )
                }
            }
        }
    }

    private fun awaitText(text: String) = rule.waitUntil(TIMEOUT_MS) {
        rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }

    /** As [awaitText], with the clock of the main thread running: the search waits for a pause in the typing. */
    private fun awaitTextRunning(text: String) = rule.waitUntil(TIMEOUT_MS) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10))
        rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }

    /** Waits for [condition], with the screen brought up to date in between (as finding a text does). */
    private fun awaitIdle(condition: () -> Boolean) = rule.waitUntil(TIMEOUT_MS) { rule.runOnIdle(condition) }

    private fun loaded() = rule.runOnIdle { history.itemSnapshotList.items.size }

    private fun scrollTo(index: Int) {
        rule.runOnIdle { runBlocking { listState.scrollToItem(index) } }
        // Rows not read yet stand in at one height. Near the oldest end the list is placed by them; once the
        // row is read, scroll there again, as someone still pulling the list would.
        awaitIdle { history.peek(index) != null }
        rule.runOnIdle { runBlocking { listState.scrollToItem(index) } }
        awaitText("Message ${COUNT - index}")
        rule.waitForIdle()
    }

    private fun firstVisibleKey() = rule.runOnIdle { listState.layoutInfo.visibleItemsInfo.first().key }

    @Test
    fun `thirty thousand messages open at the newest with a few pages read`() {
        val start = System.nanoTime()
        show()
        awaitText("Message $COUNT")
        // On this machine's JVM, not on a phone: a number for the log, not a promise.
        println("LongHistoryTest: newest of $COUNT messages shown after ${(System.nanoTime() - start) / 1_000_000} ms")

        rule.onNodeWithText("Message $COUNT").assertIsDisplayed()
        assertEquals(COUNT, rule.runOnIdle { history.itemCount })
        assertTrue("${loaded()} messages loaded", loaded() <= MAX_LOADED)
        assertEquals(0, listState.firstVisibleItemIndex)
        rule.onNodeWithContentDescription("Jump to the newest message").assertDoesNotExist()
    }

    @Test
    fun `the oldest message is reached with its day, and the button jumps back to the newest`() {
        show()
        awaitText("Message $COUNT")

        scrollTo(COUNT - 1)
        rule.onNodeWithText("Message 1").assertIsDisplayed()
        val oldest = newest - (COUNT - 1) * HISTORY_STEP_MS
        rule.onNodeWithText(DateFormat.getDateInstance(DateFormat.LONG).format(Date(oldest))).assertIsDisplayed()
        // The pages on the way were not read, and what was read first has been let go.
        assertTrue("${loaded()} messages loaded", loaded() <= MAX_LOADED)
        saveScreenshot(rule.activity.window.decorView, "chat-long-history-oldest")

        rule.onNodeWithContentDescription("Jump to the newest message").performClick()
        awaitText("Message $COUNT")
        rule.waitForIdle()
        rule.onNodeWithText("Message $COUNT").assertIsDisplayed()
        assertEquals(0, listState.firstVisibleItemIndex)
    }

    @Test
    fun `a new message leaves what someone reading in the middle sees where it is`() {
        show()
        awaitText("Message $COUNT")
        scrollTo(COUNT / 2)
        val reading = firstVisibleKey()

        graph.db.messageDao().save(Message(PK, "Fresh from Ada", Sender.Received, MessageType.Normal, 1, now))
        awaitIdle { history.itemCount == COUNT + 1 }
        rule.waitForIdle()

        assertEquals(reading, firstVisibleKey())
        rule.onNodeWithText("Fresh from Ada").assertDoesNotExist()
        rule.onNodeWithContentDescription("Jump to the newest message").performClick()
        awaitText("Fresh from Ada")
    }

    @Test
    fun `the place in the history outlasts the list`() {
        show()
        awaitText("Message $COUNT")
        scrollTo(5_000)
        val reading = firstVisibleKey()

        // As when the chat comes back from another screen: the pages kept by the view model are shown at once.
        showing = false
        rule.waitForIdle()
        showing = true
        rule.waitForIdle()

        assertEquals(reading, firstVisibleKey())
        rule.onNodeWithText("Message ${COUNT - 5_000}").assertIsDisplayed()
    }

    @Test
    fun `a search finds messages far up and brings them into view one after the other`() {
        show()
        awaitText("Message $COUNT")
        rule.onNodeWithContentDescription("More options").performClick()
        rule.onNodeWithText("Search in chat").performClick()

        val start = System.nanoTime()
        rule.onNode(hasSetTextAction()).performTextInput("MESSAGE 7")
        // 7, 70 to 79, 700 to 799 and 7000 to 7999; the newest of them is 22 000 messages up.
        awaitTextRunning("1 of 1111")
        awaitText("Message 7999")
        println(
            "LongHistoryTest: search through $COUNT messages done after ${(System.nanoTime() - start) / 1_000_000} ms",
        )
        rule.waitForIdle()
        rule.onNodeWithText("Message 7999").assertIsDisplayed()
        assertTrue("${loaded()} messages loaded", loaded() <= MAX_LOADED)
        saveScreenshot(rule.activity.window.decorView, "chat-search-long-history")

        rule.onNodeWithContentDescription("Older match").performClick()
        awaitTextRunning("2 of 1111")
        awaitText("Message 7998")
        rule.waitForIdle()
        rule.onNodeWithText("Message 7998").assertIsDisplayed()

        rule.onNodeWithContentDescription("Close search").performClick()
        rule.waitForIdle()
        assertEquals(null, vm.search.value)
        // The place stays where the search left it.
        rule.onNodeWithText("Message 7998").assertIsDisplayed()
    }
}
