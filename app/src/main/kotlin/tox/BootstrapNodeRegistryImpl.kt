// SPDX-FileCopyrightText: 2021-2022 aTox contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.tox

import android.content.Context
import android.widget.Toast
import im.toxi.app.R
import im.toxi.app.settings.BootstrapNodeSource
import im.toxi.app.settings.Settings
import im.toxi.domain.tox.BootstrapNode
import im.toxi.domain.tox.BootstrapNodeJsonParser
import im.toxi.domain.tox.BootstrapNodeRegistry
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Singleton
class BootstrapNodeRegistryImpl @Inject constructor(
    private val scope: CoroutineScope,
    private val context: Context,
    private val parser: BootstrapNodeJsonParser,
    private val settings: Settings,
) : BootstrapNodeRegistry {
    private lateinit var nodes: List<BootstrapNode>

    init {
        reset()
    }

    override fun reset() {
        scope.launch(Dispatchers.IO) {
            val str = if (settings.bootstrapNodeSource == BootstrapNodeSource.BuiltIn) {
                context.resources.openRawResource(R.raw.nodes).use { String(it.readBytes()) }
            } else {
                File(context.filesDir, "user_nodes.json").readBytes().decodeToString()
            }

            nodes = parser.parse(str)
            if (nodes.isEmpty()) {
                Toast.makeText(context, context.getString(R.string.error_no_nodes_loaded), Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun get(n: Int): List<BootstrapNode> = nodes.asSequence().shuffled().take(n).toList()
}
