package com.rk.betanalyst.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/** A tiny string store, so the fail-closed rule can be unit tested without Android. */
interface KeyValue {
    fun get(key: String): String?
    fun put(values: Map<String, String?>) // a null value removes the key
    fun clear()
}

/**
 * Secure storage that fails closed (QA M-2). Values go to the encrypted backend only. If the encrypted backend cannot be
 * opened, or a write to it fails, values are kept in memory for the life of the process and are NEVER written anywhere
 * else: there is no plain-text fallback. [degraded] tells the screens to say so in plain words.
 */
class FailClosedKv(private val backend: KeyValue?, private val memory: MutableMap<String, String>) {
    @Volatile var degraded: Boolean = backend == null
        private set

    fun get(key: String): String? {
        if (backend != null && !degraded) {
            return try { backend.get(key) } catch (e: Exception) { null }
        }
        return memory[key]
    }

    fun put(values: Map<String, String?>) {
        if (backend != null && !degraded) {
            try { backend.put(values); return } catch (e: Exception) { degraded = true }
        }
        values.forEach { (k, v) -> if (v == null) memory.remove(k) else memory[k] = v }
    }

    fun clear() {
        memory.clear()
        try { backend?.clear() } catch (e: Exception) { /* nothing more can be done; nothing plain exists */ }
    }
}

object SecureKvFactory {
    private val memories = HashMap<String, MutableMap<String, String>>()

    /** Opens the encrypted file. On failure the unreadable file is deleted once (a restored backup or reset keystore) and opening is retried. */
    private fun open(context: Context, file: String): KeyValue? {
        val app = context.applicationContext
        fun create(): SharedPreferences? = try {
            val key = MasterKey.Builder(app).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
            EncryptedSharedPreferences.create(app, file, key,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
        } catch (e: Exception) { null }
        val prefs = create() ?: run {
            try { app.deleteSharedPreferences(file) } catch (_: Exception) {}
            create()
        } ?: return null
        return object : KeyValue {
            // any stored type is read as text (older versions stored numbers and flags natively)
            override fun get(key: String): String? = prefs.all[key]?.toString()
            override fun put(values: Map<String, String?>) {
                val ed = prefs.edit()
                values.forEach { (k, v) -> if (v == null) ed.remove(k) else ed.putString(k, v) }
                ed.apply()
            }
            override fun clear() { prefs.edit().clear().apply() }
        }
    }

    @Synchronized
    fun create(context: Context, file: String): FailClosedKv {
        val memory = memories.getOrPut(file) { HashMap() }
        return FailClosedKv(open(context, file), memory)
    }
}
