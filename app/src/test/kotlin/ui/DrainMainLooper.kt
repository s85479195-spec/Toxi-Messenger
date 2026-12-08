// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui

import android.os.Looper
import androidx.compose.ui.platform.AndroidUiDispatcher
import kotlin.coroutines.ContinuationInterceptor
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import org.robolectric.Shadows.shadowOf

/**
 * Keeps paged lists (`collectAsLazyPagingItems`) loading from one test to the next. They show their pages
 * through Compose's `AndroidUiDispatcher`, which posts to the main looper once and waits for that post to run
 * before it posts again. Robolectric throws the main looper's messages away after each test: a post lost that
 * way leaves the dispatcher waiting for good, and the paged lists of all later tests in the same process
 * without a single new page. Any test with a Compose view can leave it so (in the full run, one of the
 * screens tested before the chat does).
 *
 * Before the test this runs the dispatcher's own callback for that post, which runs what it holds and lets it
 * post again; after the test it runs what is left on the main looper, once the activity of the compose rule
 * inside this one is gone. Put it outside the compose rule: `RuleChain.outerRule(DrainMainLooper()).around(rule)`.
 */
class DrainMainLooper : TestRule {
    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            wakeUiDispatcher()
            try {
                base.evaluate()
            } finally {
                shadowOf(Looper.getMainLooper()).idle()
            }
        }
    }

    private fun wakeUiDispatcher() {
        val dispatcher = AndroidUiDispatcher.Main[ContinuationInterceptor] as AndroidUiDispatcher
        // Private in Compose: there is no other way to reach a dispatcher whose post was thrown away.
        val callback = AndroidUiDispatcher::class.java.getDeclaredField("dispatchCallback")
        callback.isAccessible = true
        (callback.get(dispatcher) as Runnable).run()
    }
}
