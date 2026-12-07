// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.settings

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.TextView
import androidx.core.content.ContextCompat
import im.toxi.app.R
import im.toxi.app.settings.ToxiVariant
import im.toxi.app.ui.design.brandMarkOf

/** Spinner entries for the icon variants: the brand mark, without a tile, next to the colour name. */
class VariantAdapter(context: Context) :
    ArrayAdapter<ToxiVariant>(context, R.layout.variant_spinner_item, ToxiVariant.entries) {
    private val inflater = LayoutInflater.from(context)
    private val iconSize = context.resources.getDimensionPixelSize(R.dimen.variant_icon_size)

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
        bind(position, convertView, parent)

    override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View =
        bind(position, convertView, parent)

    private fun bind(position: Int, convertView: View?, parent: ViewGroup): View {
        val view = (convertView ?: inflater.inflate(R.layout.variant_spinner_item, parent, false)) as TextView
        val variant = getItem(position)!!
        view.text = context.getString(variant.label)
        val icon = ContextCompat.getDrawable(context, brandMarkOf(variant))?.mutate()
        icon?.setBounds(0, 0, iconSize, iconSize)
        view.setCompoundDrawablesRelative(icon, null, null, null)
        return view
    }
}
