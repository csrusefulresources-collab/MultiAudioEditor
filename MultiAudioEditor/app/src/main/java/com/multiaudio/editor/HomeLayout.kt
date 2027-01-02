package com.multiaudio.editor

import android.content.SharedPreferences

/**
 * The buttons of the Home screen: which ones are shown (Settings > Home Screen) and in which order
 * (Move to Position 1, 2, 3 ... in the Actions menu / long press of a button). Settings itself is always shown.
 *
 * [weight] is the width of a button in a row; a new row starts when the next button no longer fits, so the default
 * order gives exactly the classic rows (Import | Recent | Save | Undo | Redo, Selection | Edit | Effects,
 * Recorder | Convert | Merge | Settings, Play 1 | Play 2 | Play 3 | Stop).
 */
object HomeLayout {
    class Item(val id: String, val label: String, val weight: Float, val filled: Boolean = false)

    const val ROW_CAPACITY = 6.25f
    const val SETTINGS = "settings"

    val ITEMS = listOf(
        Item("import", "Multiple Import Audios", 2f, true),
        Item("recent", "Recent Files", 1.2f),
        Item("save", "Save", 1f, true),
        Item("undo", "Undo", 1f),
        Item("redo", "Redo", 1f),
        Item("selection", "Selection", 2f),
        Item("edit", "Edit", 2f),
        Item("effects", "Effects", 2f),
        Item("removesilence", "Remove Silence", 2f),
        Item("splitaudios", "Split Audios", 2f),
        Item("recorder", "Recorder", 1.5f),
        Item("convert", "Convert", 1.5f),
        Item("merge", "Merge", 1.5f),
        Item("videomode", "Switch to Video Mode", 2f),
        Item("slideshow", "Create Slideshow", 2f),
        Item(SETTINGS, "Settings", 1.5f),
        Item("play1", "Play 1", 1.5f),
        Item("play2", "Play 2", 1.5f),
        Item("play3", "Play 3", 1.5f),
        Item("stop", "Stop", 1.5f)
    )

    private const val KEY_ORDER = "home_order"
    private const val KEY_HIDDEN = "home_hidden"

    fun item(id: String): Item? = ITEMS.firstOrNull { it.id == id }
    fun defaultOrder(): List<String> = ITEMS.map { it.id }

    fun loadOrder(p: SharedPreferences): List<String> {
        val saved = (p.getString(KEY_ORDER, "") ?: "").split(",").filter { id -> ITEMS.any { it.id == id } }.distinct()
        // buttons that are not in the saved order (a newer version) are added at their default place at the end
        // buttons that are new in this version go to their default position (Remove Silence = 9); the user can still move them
        val out = saved.toMutableList()
        defaultOrder().forEachIndexed { idx, id -> if (id !in out) out.add(minOf(idx, out.size), id) }
        return out
    }

    fun loadHidden(p: SharedPreferences): Set<String> =
        (p.getString(KEY_HIDDEN, "") ?: "").split(",").filter { id -> ITEMS.any { it.id == id } && id != SETTINGS }.toSet()

    fun saveOrder(p: SharedPreferences, order: List<String>) { p.edit().putString(KEY_ORDER, order.joinToString(",")).apply() }
    fun saveHidden(p: SharedPreferences, hidden: Set<String>) { p.edit().putString(KEY_HIDDEN, hidden.joinToString(",")).apply() }

    /**
     * Moves [id] to [position] (1 = first) among the buttons that are shown now ([shown], in their current order).
     * The buttons that are switched off keep their own places.
     */
    fun move(order: List<String>, shown: List<String>, id: String, position: Int): List<String> {
        if (id !in shown) return order
        val vis = shown.toMutableList()
        vis.remove(id)
        vis.add((position - 1).coerceIn(0, vis.size), id)
        val shownSet = shown.toSet()
        var k = 0
        return order.map { if (it in shownSet) vis[k++] else it }
    }

    /** Splits the shown buttons into rows. */
    fun rows(ids: List<String>): List<List<Item>> {
        val rows = ArrayList<MutableList<Item>>()
        var used = 0f
        for (id in ids) {
            val it = item(id) ?: continue
            if (rows.isEmpty() || used + it.weight > ROW_CAPACITY + 0.001f) { rows += mutableListOf(it); used = it.weight }
            else { rows.last() += it; used += it.weight }
        }
        return rows
    }
}
