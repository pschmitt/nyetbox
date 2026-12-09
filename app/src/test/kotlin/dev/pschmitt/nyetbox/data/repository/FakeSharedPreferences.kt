package dev.pschmitt.nyetbox.data.repository

import android.content.SharedPreferences

/** In-memory [SharedPreferences] for JVM unit tests (no Robolectric in this project). */
class FakeSharedPreferences(initial: Map<String, Any> = emptyMap()) : SharedPreferences {
    private val data = LinkedHashMap<String, Any>(initial)

    override fun getAll(): MutableMap<String, *> = LinkedHashMap(data)

    override fun getString(key: String, defValue: String?): String? =
        data[key] as? String ?: defValue

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
        (data[key] as? Set<String>)?.toMutableSet() ?: defValues

    override fun getInt(key: String, defValue: Int): Int = data[key] as? Int ?: defValue

    override fun getLong(key: String, defValue: Long): Long = data[key] as? Long ?: defValue

    override fun getFloat(key: String, defValue: Float): Float = data[key] as? Float ?: defValue

    override fun getBoolean(key: String, defValue: Boolean): Boolean =
        data[key] as? Boolean ?: defValue

    override fun contains(key: String): Boolean = key in data

    override fun edit(): SharedPreferences.Editor = Editor()

    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?
    ) = Unit

    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?
    ) = Unit

    private inner class Editor : SharedPreferences.Editor {
        private val puts = LinkedHashMap<String, Any?>()
        private var clear = false

        override fun putString(key: String, value: String?) = apply { puts[key] = value }

        override fun putStringSet(key: String, values: MutableSet<String>?) = apply {
            puts[key] = values?.toSet()
        }

        override fun putInt(key: String, value: Int) = apply { puts[key] = value }

        override fun putLong(key: String, value: Long) = apply { puts[key] = value }

        override fun putFloat(key: String, value: Float) = apply { puts[key] = value }

        override fun putBoolean(key: String, value: Boolean) = apply { puts[key] = value }

        override fun remove(key: String) = apply { puts[key] = null }

        override fun clear() = apply { clear = true }

        override fun commit(): Boolean {
            if (clear) data.clear()
            puts.forEach { (key, value) ->
                if (value == null) data.remove(key) else data[key] = value
            }
            return true
        }

        override fun apply() {
            commit()
        }
    }
}
