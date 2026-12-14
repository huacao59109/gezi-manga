package eu.kanade.tachiyomi.ui.reader.viewer.pager

import android.content.SharedPreferences

/** Normal reading remembers positions across launches. Incognito positions live only in the reader. */
internal class PanelHistory(private val preferences: SharedPreferences?) {
    private val session = mutableMapOf<String, Int>()

    fun restore(page: PanelPosition): PanelPosition {
        val key = page.historyKey
        return page.copy(panelIndex = preferences?.getInt(key, 0) ?: session.getOrDefault(key, 0))
    }

    fun remember(position: PanelPosition) {
        if (restore(position) == position) return
        if (preferences == null) {
            session[position.historyKey] = position.panelIndex
        } else {
            preferences.edit().putInt(position.historyKey, position.panelIndex).apply()
        }
    }
}
