package app.tinyasr.notes.ask

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import app.tinyasr.notes.TAG
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Encrypts with a key that Android keeps and gives to nobody, so that what is stored is of no use elsewhere. */
object KeySafe {
    private const val STORE = "AndroidKeyStore"
    private const val ALIAS = "ask"
    private const val METHOD = "AES/GCM/NoPadding"
    private const val KEY_BITS = 256
    private const val TAG_BITS = 128
    private const val IV_BYTES = 12

    /** Null if the phone can't. */
    fun lock(text: String): String? =
        guarded {
            val cipher = Cipher.getInstance(METHOD).apply { init(Cipher.ENCRYPT_MODE, key()) }
            Base64.encodeToString(cipher.iv + cipher.doFinal(text.toByteArray()), Base64.NO_WRAP)
        }

    /** Null if it was locked on another phone, or the key is gone. */
    fun unlock(locked: String): String? =
        guarded {
            val bytes = Base64.decode(locked, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(METHOD).apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES)) }
            String(cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES))
        }

    private fun guarded(work: () -> String): String? =
        try {
            work()
        } catch (e: GeneralSecurityException) {
            Log.w(TAG, "key safe", e)
            null
        } catch (e: ProviderException) {
            Log.w(TAG, "key safe", e)
            null
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "key safe", e)
            null
        }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(STORE).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val spec =
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_BITS)
                .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE).apply { init(spec) }.generateKey()
    }
}
