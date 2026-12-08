// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui

import android.os.Looper
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import org.robolectric.Shadows.shadowOf

/**
 * Runs what is left on the main looper after the test, once the activity of the compose rule inside this one
 * is gone, before Robolectric throws it away. A paged list (`collectAsLazyPagingItems`) shows its pages through
 * Compose's `AndroidUiDispatcher`, which posts to the main looper once and waits for that to run before it
 * posts again: a post thrown away at the end of one test leaves the paged lists of all later tests in the same
 * process without a single page. Put it outside the compose rule:
 * `RuleChain.outerRule(DrainMainLooper()).around(rule)`.
 */
class DrainMainLooper : TestRule {
    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            try {
                base.evaluate()
            } finally {
                shadowOf(Looper.getMainLooper()).idle()
            }
        }
    }
}
