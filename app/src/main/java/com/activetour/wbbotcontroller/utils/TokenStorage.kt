package com.activetour.wbbotcontroller.utils

import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Токены шифруются ключом приложения из Android Keystore. */
internal object TokenStorage {
    private const val KEY_ALIAS = "fbs_helper_tokens_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_BYTES = 12

    @Synchronized
    fun read(prefs: SharedPreferences, name: String): String {
        val encrypted = prefs.getString("encrypted_$name", null)
        if (encrypted != null) {
            return runCatching {
                val bytes = Base64.decode(encrypted, Base64.NO_WRAP)
                require(bytes.size > IV_BYTES)
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOf(IV_BYTES)))
                cipher.updateAAD(name.toByteArray())
                cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES).decodeToString()
            }.getOrDefault("")
        }

        val legacy = prefs.getString(name, "").orEmpty()
        if (legacy.isNotEmpty()) {
            val editor = prefs.edit()
            if (runCatching { write(editor, name, legacy) }.isFailure) return ""
            editor.apply()
        }
        return legacy
    }

    @Synchronized
    fun write(editor: SharedPreferences.Editor, name: String, token: String) {
        if (token.isEmpty()) {
            editor.remove("encrypted_$name")
        } else {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key())
            cipher.updateAAD(name.toByteArray())
            val bytes = cipher.iv + cipher.doFinal(token.toByteArray())
            editor.putString("encrypted_$name", Base64.encodeToString(bytes, Base64.NO_WRAP))
        }
        editor.remove(name)
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return (store.getKey(KEY_ALIAS, null) as? SecretKey)
            ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
                init(
                    KeyGenParameterSpec.Builder(
                        KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                    ).setKeySize(256)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .build()
                )
                generateKey()
            }
    }
}
