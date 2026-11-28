package com.tunnathub.app.guard.settings

import android.content.SharedPreferences
import com.tunnathub.app.guard.model.GuardDesiredState
import com.tunnathub.app.guard.model.GuardRunReport
import com.tunnathub.app.guard.model.NetworkResult
import com.tunnathub.app.guard.model.RadioResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.Assert.fail

class GuardPreferencesTest {
    @Test
    fun emptyStorageUsesSafeDisabledDefaults() {
        val preferences = GuardPreferences(InMemorySharedPreferences())

        assertEquals(GuardDesiredState(radioDisabled = false, networkBlocked = false), preferences.loadDesired())
        assertNull(preferences.loadLastReport())
    }

    @Test
    fun savedDesiredStateCanBeReadBack() {
        val preferences = GuardPreferences(InMemorySharedPreferences())
        val desired = GuardDesiredState(radioDisabled = true, networkBlocked = false)

        preferences.saveDesired(desired)

        assertEquals(desired, preferences.loadDesired())
    }

    @Test
    fun radioAndNetworkResultsRoundTripIndependently() {
        val preferences = GuardPreferences(InMemorySharedPreferences())
        val report = GuardRunReport(
            trigger = "retry-60",
            startedAtEpochMs = 1_800_000_123L,
            radioResult = RadioResult(success = false, detail = "driver still bound"),
            networkResult = NetworkResult(success = true, detail = "IPv4 and IPv6 blocked")
        )

        preferences.saveLastReport(report)

        assertEquals(report, preferences.loadLastReport())
        assertEquals(false, preferences.loadLastReport()?.radioResult?.success)
        assertEquals(true, preferences.loadLastReport()?.networkResult?.success)
    }

    @Test
    fun failedDesiredCommitIsReported() {
        val preferences = GuardPreferences(InMemorySharedPreferences(commitSucceeds = false))

        try {
            preferences.saveDesired(GuardDesiredState(radioDisabled = true, networkBlocked = true))
            fail("saveDesired must report a failed durable commit")
        } catch (expected: IllegalStateException) {
            assertEquals("无法持久化 RC Guard 设置", expected.message)
        }
    }
}

private class InMemorySharedPreferences(private val commitSucceeds: Boolean = true) : SharedPreferences {
    private val values = mutableMapOf<String, Any?>()

    override fun getAll(): MutableMap<String, *> = values.toMutableMap()

    override fun getString(key: String, defaultValue: String?): String? =
        values[key] as? String ?: defaultValue

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, defaultValues: MutableSet<String>?): MutableSet<String>? =
        (values[key] as? Set<String>)?.toMutableSet() ?: defaultValues

    override fun getInt(key: String, defaultValue: Int): Int = values[key] as? Int ?: defaultValue

    override fun getLong(key: String, defaultValue: Long): Long = values[key] as? Long ?: defaultValue

    override fun getFloat(key: String, defaultValue: Float): Float = values[key] as? Float ?: defaultValue

    override fun getBoolean(key: String, defaultValue: Boolean): Boolean =
        values[key] as? Boolean ?: defaultValue

    override fun contains(key: String): Boolean = values.containsKey(key)

    override fun edit(): SharedPreferences.Editor = Editor(values, commitSucceeds)

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

    private class Editor(
        private val values: MutableMap<String, Any?>,
        private val commitSucceeds: Boolean
    ) : SharedPreferences.Editor {
        private val updates = mutableMapOf<String, Any?>()
        private val removals = mutableSetOf<String>()
        private var clearRequested = false

        override fun putString(key: String, value: String?): SharedPreferences.Editor = apply {
            updates[key] = value
        }

        override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor = apply {
            updates[key] = values?.toSet()
        }

        override fun putInt(key: String, value: Int): SharedPreferences.Editor = apply {
            updates[key] = value
        }

        override fun putLong(key: String, value: Long): SharedPreferences.Editor = apply {
            updates[key] = value
        }

        override fun putFloat(key: String, value: Float): SharedPreferences.Editor = apply {
            updates[key] = value
        }

        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = apply {
            updates[key] = value
        }

        override fun remove(key: String): SharedPreferences.Editor = apply {
            removals += key
        }

        override fun clear(): SharedPreferences.Editor = apply {
            clearRequested = true
        }

        override fun commit(): Boolean {
            if (!commitSucceeds) return false
            applyChanges()
            return true
        }

        override fun apply() {
            applyChanges()
        }

        private fun applyChanges() {
            if (clearRequested) values.clear()
            removals.forEach(values::remove)
            values.putAll(updates)
        }
    }
}
