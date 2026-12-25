package com.koodoreader.reader.shell

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import com.koodoreader.core.designsystem.ThemeKind
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Pure-JVM tests for [FontThemeScope] (D-LAY-07) and the explicit theme-switch
 * sequence ([FontThemeScope.selectExplicitTheme]). Uses an in-memory
 * [SharedPreferences] and [ContextWrapper] — no Robolectric, no Android runtime.
 */
class FontThemeScopeTest {

    private class InMemorySp : SharedPreferences {
        private val data = LinkedHashMap<String, Any?>()
        private val listeners = LinkedHashSet<SharedPreferences.OnSharedPreferenceChangeListener>()

        override fun getAll(): MutableMap<String, *> = HashMap(data)

        override fun getString(key: String?, defValue: String?): String? =
            if (data.containsKey(key)) data[key] as? String else defValue

        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            if (data.containsKey(key)) HashSet(data[key] as Set<String>) else defValues

        override fun getInt(key: String?, defValue: Int): Int =
            (data[key] as? Int) ?: defValue

        override fun getLong(key: String?, defValue: Long): Long =
            (data[key] as? Long) ?: defValue

        override fun getFloat(key: String?, defValue: Float): Float =
            (data[key] as? Float) ?: defValue

        override fun getBoolean(key: String?, defValue: Boolean): Boolean =
            (data[key] as? Boolean) ?: defValue

        override fun contains(key: String?): Boolean = data.containsKey(key)

        override fun edit(): SharedPreferences.Editor = Editor()

        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {
            if (listener != null) listeners.add(listener)
        }

        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {
            listeners.remove(listener)
        }

        private inner class Editor : SharedPreferences.Editor {
            private val puts = LinkedHashMap<String, Any?>()
            private val removes = LinkedHashSet<String>()
            private var clearAll = false

            override fun putString(key: String?, value: String?): SharedPreferences.Editor =
                apply { puts[key!!] = value }

            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor =
                apply { puts[key!!] = values?.let { HashSet(it) } }

            override fun putInt(key: String?, value: Int): SharedPreferences.Editor =
                apply { puts[key!!] = value }

            override fun putLong(key: String?, value: Long): SharedPreferences.Editor =
                apply { puts[key!!] = value }

            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor =
                apply { puts[key!!] = value }

            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor =
                apply { puts[key!!] = value }

            override fun remove(key: String?): SharedPreferences.Editor =
                apply { removes.add(key!!) }

            override fun clear(): SharedPreferences.Editor = apply { clearAll = true }

            override fun commit(): Boolean {
                apply()
                return true
            }

            override fun apply() {
                val changed = LinkedHashSet<String>()
                if (clearAll) {
                    changed.addAll(data.keys)
                    data.clear()
                }
                for (k in removes) {
                    data.remove(k)
                    changed.add(k)
                }
                for ((k, v) in puts) {
                    if (v == null) data.remove(k) else data[k] = v
                    changed.add(k)
                }
                for (l in listeners.toList()) {
                    for (k in changed) l.onSharedPreferenceChanged(this@InMemorySp, k)
                }
            }
        }
    }

    private class FakeContext : ContextWrapper(null) {
        private val stores = HashMap<String, InMemorySp>()
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences =
            stores.getOrPut(name ?: "default") { InMemorySp() }

        override fun getApplicationContext(): Context = this
    }

    @Test
    fun `switching themes records outgoing font under old theme and restores incoming font`() {
        val context = FakeContext()
        FontThemeScope.mirrorScopeFlag(context, true)
        assertTrue(FontThemeScope.scopeEnabled(context))

        val prefs = ShellAppearancePrefs(context)
        // Outgoing theme: SEPIA (with followsApp still true before the explicit pick).
        prefs.readerThemeKind = ThemeKind.SEPIA
        prefs.readerThemeFollowsApp = true
        ReaderFeaturePrefs(context).save(
            ReaderFeatureState(fontKey = "serif-sepia", customBackgroundArgb = 0xFF123456L.toInt()),
        )

        // 1) Switch to NIGHT (no font recorded yet): old font must stay under SEPIA, not NIGHT.
        FontThemeScope.selectExplicitTheme(context, ThemeKind.NIGHT)
        assertEquals(ThemeKind.NIGHT, prefs.readerThemeKind)
        assertFalse(prefs.readerThemeFollowsApp)
        val appearanceSp = context.getSharedPreferences(ShellAppearancePrefs.FILE_NAME, Context.MODE_PRIVATE)
        assertEquals("serif-sepia", appearanceSp.getString("fontForTheme.SEPIA", null))
        assertNull(appearanceSp.getString("fontForTheme.NIGHT", null))
        assertEquals("serif-sepia", ReaderFeaturePrefs(context).load().fontKey)
        // Custom background cleared on explicit theme pick.
        assertNull(ReaderFeaturePrefs(context).load().customBackgroundArgb)

        // 2) User picks a different font while in NIGHT, then switches back to SEPIA.
        ReaderFeaturePrefs(context).save(ReaderFeatureState(fontKey = "sans-night"))
        FontThemeScope.selectExplicitTheme(context, ThemeKind.SEPIA)
        assertEquals("sans-night", appearanceSp.getString("fontForTheme.NIGHT", null))
        assertEquals("serif-sepia", appearanceSp.getString("fontForTheme.SEPIA", null))
        assertEquals("serif-sepia", ReaderFeaturePrefs(context).load().fontKey)
        prefs.close()
    }

    @Test
    fun `switching without custom background still records current font of old theme`() {
        val context = FakeContext()
        FontThemeScope.mirrorScopeFlag(context, true)
        val prefs = ShellAppearancePrefs(context)
        prefs.readerThemeKind = ThemeKind.PAPER
        prefs.readerThemeFollowsApp = false
        ReaderFeaturePrefs(context).save(ReaderFeatureState(fontKey = "lxgw", customBackgroundArgb = null))

        FontThemeScope.selectExplicitTheme(context, ThemeKind.NIGHT)
        val appearanceSp = context.getSharedPreferences(ShellAppearancePrefs.FILE_NAME, Context.MODE_PRIVATE)
        assertEquals("lxgw", appearanceSp.getString("fontForTheme.PAPER", null))
        assertNull(appearanceSp.getString("fontForTheme.NIGHT", null))
        assertEquals(ThemeKind.NIGHT, prefs.readerThemeKind)
        prefs.close()
    }

    @Test
    fun `disabled scope neither records nor restores fonts`() {
        val context = FakeContext()
        FontThemeScope.mirrorScopeFlag(context, false)
        val prefs = ShellAppearancePrefs(context)
        prefs.readerThemeKind = ThemeKind.PAPER
        prefs.readerThemeFollowsApp = false
        ReaderFeaturePrefs(context).save(ReaderFeatureState(fontKey = "font-a"))

        FontThemeScope.selectExplicitTheme(context, ThemeKind.NIGHT)
        val appearanceSp = context.getSharedPreferences(ShellAppearancePrefs.FILE_NAME, Context.MODE_PRIVATE)
        assertNull(appearanceSp.getString("fontForTheme.PAPER", null))
        assertEquals("font-a", ReaderFeaturePrefs(context).load().fontKey)
        prefs.close()
    }
}
