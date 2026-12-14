package org.sonora.personal.data.core

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.sonora.personal.data.Container
import org.sonora.personal.data.Pref
import org.sonora.personal.data.SettingsRepository

/** The SharedPreferences file "view" (the old `view()`): each key is read and written as the type of its default. */
internal class PrefsSettingsRepository(private val c: Container) : SettingsRepository {
    /** A key somebody watches: the pref it is read with and the flow that carries its value. */
    private class Watched(val pref: Pref<*>, val flow: MutableStateFlow<Any>)

    private val watched = HashMap<String, Watched>()

    // The file holds its listeners weakly, so this one is kept here for as long as the repository lives. It
    // hears every write to the file, the engine's too (Tuning.set, the first-run answers), on the main thread.
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        val changed = synchronized(watched) {
            // A null key says the whole file was cleared: every watched key is read again.
            if (key == null) watched.values.toList() else listOfNotNull(watched[key])
        }
        for (entry in changed) entry.flow.value = read(entry.pref)
    }

    private val store: SharedPreferences by lazy {
        c.app.getSharedPreferences("view", 0).also { it.registerOnSharedPreferenceChangeListener(listener) }
    }

    override fun <T : Any> get(pref: Pref<T>): T = read(pref)

    override fun <T : Any> set(pref: Pref<T>, value: T) {
        val edit = store.edit()
        when (value) {
            is String -> edit.putString(pref.key, value)
            is Boolean -> edit.putBoolean(pref.key, value)
            is Int -> edit.putInt(pref.key, value)
            is Long -> edit.putLong(pref.key, value)
            is Set<*> -> edit.putStringSet(pref.key, value.mapTo(HashSet()) { it.toString() })
            else -> throw IllegalArgumentException("view/${pref.key} cannot hold a ${value.javaClass.simpleName}")
        }
        edit.apply()
        // The listener is told on the main thread, which may be later than now when the write came from another
        // thread: whoever reads the flow right after writing finds the new value there already.
        synchronized(watched) { watched[pref.key] }?.flow?.value = read(pref)
    }

    @Suppress("UNCHECKED_CAST")
    override fun <T : Any> flow(pref: Pref<T>): StateFlow<T> {
        var made = false
        val entry = synchronized(watched) {
            watched[pref.key] ?: Watched(pref, MutableStateFlow<Any>(read(pref))).also {
                watched[pref.key] = it
                made = true
            }
        }
        // A write that fell between the reading and the keeping found nobody to tell.
        if (made) entry.flow.value = read(pref)
        return entry.flow as StateFlow<T>
    }

    override fun has(pref: Pref<*>): Boolean = store.contains(pref.key)

    /** The stored value as the type of the default. A value some other build stored as another type reads as
     *  the default, where the file itself would throw. */
    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> read(pref: Pref<T>): T {
        val default = pref.default
        return try {
            when (default) {
                is String -> store.getString(pref.key, default) ?: default
                is Boolean -> store.getBoolean(pref.key, default)
                is Int -> store.getInt(pref.key, default)
                is Long -> store.getLong(pref.key, default)
                // The set the file hands out is its own and must not be changed: a copy leaves here.
                is Set<*> -> store.getStringSet(pref.key, null)?.toSet() ?: default
                else -> throw IllegalArgumentException("view/${pref.key} cannot hold a ${default.javaClass.simpleName}")
            } as T
        } catch (mistyped: ClassCastException) {
            default
        }
    }
}
