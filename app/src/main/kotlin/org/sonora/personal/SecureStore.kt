package org.sonora.personal

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Keeps reusable Spotify credentials encrypted with a device-bound Android Keystore key. */
class SecureStore @JvmOverloads constructor(context: Context, private val preferenceName: String = "account") {
    private val context: Context = context.applicationContext

    @Throws(Exception::class)
    private fun key(): SecretKey? {
        val store = KeyStore.getInstance("AndroidKeyStore")
        store.load(null)
        if (store.containsAlias(ALIAS)) return store.getKey(ALIAS, null) as SecretKey?
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return generator.generateKey()
    }

    @Throws(Exception::class)
    fun save(text: String) {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val saved = context.getSharedPreferences(preferenceName, 0).edit()
            .putString("iv", Base64.encodeToString(c.iv, Base64.NO_WRAP))
            .putString("data", Base64.encodeToString(c.doFinal(text.toByteArray(StandardCharsets.UTF_8)), Base64.NO_WRAP))
            .commit()
        if (!saved) throw IOException("Credential storage failed")
    }

    @Throws(Exception::class)
    fun read(): String? {
        val prefs = context.getSharedPreferences(preferenceName, 0)
        val data = prefs.getString("data", null)
        val iv = prefs.getString("iv", null)
        if (data == null || iv == null) return null
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
        return String(c.doFinal(Base64.decode(data, Base64.NO_WRAP)), StandardCharsets.UTF_8)
    }

    fun clear() {
        context.getSharedPreferences(preferenceName, 0).edit().clear().commit()
    }

    companion object {
        private const val ALIAS = "sonora.spotify.v1"
    }
}
