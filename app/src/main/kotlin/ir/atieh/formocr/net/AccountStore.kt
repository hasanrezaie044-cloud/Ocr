package ir.atieh.formocr.net

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Where the GitHub account settings live: two plain strings and one secret.
 *
 * ## The token is never in the APK, and never in clear on disk
 *
 * The repository name and branch are ordinary preferences.  The fine-grained
 * token is encrypted with an **AES-256-GCM key held by the Android Keystore**,
 * which means the key material never leaves the secure element / TEE: a backup
 * of `/data/data/...` is useless on another phone, and `adb backup` cannot read
 * it back in clear.  The IV is stored next to the ciphertext, the tag is part of
 * the GCM blob, and a decrypt failure (restored phone, wiped keystore) is
 * reported as "token needs re-entering" rather than crashing the settings
 * screen.
 *
 * ## What the user is told
 *
 * The Settings card says, in Persian, which permissions the token needs
 * (Contents and Actions, on this repository only), that it is stored encrypted
 * on the device, and that removing it makes uploads impossible while leaving
 * every collected sample on the phone.
 */
object AccountStore {

    private const val PREFS = "form_ocr_github"
    private const val KEY_OWNER = "owner"
    private const val KEY_REPO = "repo"
    private const val KEY_BRANCH = "branch"
    private const val KEY_TOKEN = "token_gcm"
    private const val KEYSTORE = "AndroidKeyStore"
    private const val ALIAS = "formocr-github-token"

    fun load(context: Context): GitHubApi.Account {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val owner = prefs.getString(KEY_OWNER, "").orEmpty()
        val repo = prefs.getString(KEY_REPO, "").orEmpty()
        val branch = prefs.getString(KEY_BRANCH, "main").orEmpty().ifBlank { "main" }
        val token = prefs.getString(KEY_TOKEN, null)?.let { decrypt(context, it) }
        return GitHubApi.Account(owner.trim(), repo.trim(), token?.takeIf { it.isNotBlank() }, branch.trim())
    }

    fun save(context: Context, owner: String, repo: String, branch: String, token: String?) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_OWNER, owner.trim())
            .putString(KEY_REPO, repo.trim())
            .putString(KEY_BRANCH, branch.trim().ifBlank { "main" })
            .apply {
                if (token == null) remove(KEY_TOKEN)
                else putString(KEY_TOKEN, encrypt(token))
            }
            .apply()
    }

    fun clearToken(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(KEY_TOKEN).apply()
    }

    /** True when a token is stored *and* decryptable on this device. */
    fun hasUsableToken(context: Context): Boolean = !load(context).token.isNullOrBlank()

    // ------------------------------------------------------------ crypto

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                // No user-authentication requirement: the upload runs from a
                // button press, not from an unlocked-screen flow, and locking the
                // key to "device unlocked" is already true for app process data.
                .build()
        )
        return generator.generateKey()
    }

    private fun encrypt(plain: String): String = runCatching {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val iv = cipher.iv
        val body = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        Base64.encodeToString(iv + body, Base64.NO_WRAP)
    }.getOrElse { "" }

    private fun decrypt(context: Context, blob: String): String? = runCatching {
        val bytes = Base64.decode(blob, Base64.NO_WRAP)
        if (bytes.size < 13) return null
        val iv = bytes.copyOfRange(0, 12)
        val body = bytes.copyOfRange(12, bytes.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
        String(cipher.doFinal(body), Charsets.UTF_8)
    }.getOrElse { t ->
        // A restored phone has the ciphertext but not the key.  Say so once, and
        // let the settings screen ask for the token again.
        ir.atieh.formocr.pipeline.AppLog.add("GitHub: توکن ذخیره‌شده روی این گوشی باز نشد؛ دوباره وارد کنید", t)
        null
    }
}
