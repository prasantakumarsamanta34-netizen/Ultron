package com.ultron.assistant

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Local-only personal profile, encrypted with an Android Keystore AES-GCM key.
 * Do not log profile values or add them to prompts unless the user asks a question
 * that specifically requires the relevant field.
 */
object PersonalProfileStore {
    private const val PREFS = "ultron_private_profile_v1"
    private const val CIPHER_KEY = "profile_ciphertext"
    private const val KEY_ALIAS = "ultron_personal_profile_aes_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    // Stable keys make it easy for the profile UI to render editable fields.
    val supportedFields = listOf(
        "name", "age", "class_or_education", "occupation", "address",
        "phone", "email", "city", "state", "country", "languages",
        "school_or_college", "workplace", "birthday", "emergency_contact",
        "preferred_name", "about_me", "custom_notes", "date_of_birth", "course", "interests"
    )

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private fun encrypt(plain: ByteArray): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(plain)
        val combined = cipher.iv + encrypted
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): ByteArray {
        val combined = Base64.decode(encoded, Base64.NO_WRAP)
        require(combined.size > 12) { "Invalid encrypted profile" }
        val iv = combined.copyOfRange(0, 12)
        val ciphertext = combined.copyOfRange(12, combined.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        return cipher.doFinal(ciphertext)
    }

    @Synchronized
    fun saveField(context: Context, field: String, value: String) {
        require(field in supportedFields) { "Unsupported profile field" }
        val current = readAll(context)
        val clean = value.trim().take(2000)
        if (clean.isBlank()) current.remove(field) else current.put(field, clean)
        writeAll(context, current)
    }

    @Synchronized
    fun saveAll(context: Context, values: Map<String, String>) {
        val json = JSONObject()
        values.forEach { (field, value) ->
            if (field in supportedFields && value.isNotBlank()) json.put(field, value.trim().take(2000))
        }
        writeEncrypted(context, json.toString())
    }

    fun getField(context: Context, field: String): String {
        if (field !in supportedFields) return ""
        return readAll(context).optString(field, "")
    }

    fun isReadable(context: Context): Boolean {
        val encoded = prefs(context).getString(CIPHER_KEY, null) ?: return true
        return try {
            JSONObject(String(decrypt(encoded), StandardCharsets.UTF_8))
            true
        } catch (_: Exception) { false }
    }

    fun readAll(context: Context): JSONObject {
        val encoded = prefs(context).getString(CIPHER_KEY, null) ?: return JSONObject()
        return try {
            JSONObject(String(decrypt(encoded), StandardCharsets.UTF_8))
        } catch (_: Exception) {
            // Fail closed: never return corrupted or undecryptable personal data.
            JSONObject()
        }
    }

    fun clear(context: Context) {
        prefs(context).edit().remove(CIPHER_KEY).apply()
    }

    /**
     * Returns only the fields relevant to the question. This avoids sending the
     * entire profile (especially address/phone/email) for unrelated questions.
     */
    fun answerContextForQuestion(context: Context, question: String): String {
        val p = readAll(context)
        val q = question.lowercase()
        val selected = linkedMapOf<String, String>()
        val groups = listOf(
            listOf("name", "preferred_name") to listOf("name", "naam", "who am i", "mera naam", "my name"),
            listOf("age", "birthday", "date_of_birth") to listOf("age", "umar", "age kitni", "birthday", "janamdin", "date of birth"),
            listOf("class_or_education", "course", "school_or_college", "occupation", "workplace") to listOf("class", "study", "padh", "college", "school", "course", "job", "work", "occupation", "profession"),
            listOf("address", "city", "state", "country") to listOf("address", "pata", "kahan rehta", "where do i live", "city", "state", "country"),
            listOf("phone") to listOf("phone", "mobile number", "number mera", "mera number"),
            listOf("email") to listOf("email", "e-mail", "mail id"),
            listOf("languages") to listOf("language", "bhasha"),
            listOf("about_me", "custom_notes") to listOf("mere baare", "about me", "my details", "personal details", "mere details")
        )
        for ((fields, triggers) in groups) {
            if (triggers.any { q.contains(it) }) {
                fields.forEach { f -> p.optString(f, "").takeIf { it.isNotBlank() }?.let { selected[f] = it } }
            }
        }
        if (listOf("mere baare", "about me", "my details", "personal details", "mere details").any { q.contains(it) }) {
            listOf("name", "preferred_name", "age", "birthday", "date_of_birth", "class_or_education", "course",
                "school_or_college", "occupation", "workplace", "languages", "interests", "about_me", "custom_notes")
                .forEach { f -> p.optString(f, "").takeIf { it.isNotBlank() }?.let { selected[f] = it } }
        }
        if (selected.isEmpty()) return ""
        return selected.entries.joinToString("\n") { (k, v) -> "$k: ${v.take(500)}" }
    }


    /** User-defined optional fields are stored encrypted alongside standard fields. */
    @Synchronized
    fun saveCustomField(context: Context, key: String, value: String) {
        val cleanKey = key.trim().take(60)
        require(cleanKey.isNotBlank() && cleanKey.matches(Regex("[A-Za-z0-9 _.-]+"))) { "Invalid custom field name" }
        val json = readAll(context)
        val custom = json.optJSONObject("_custom") ?: JSONObject()
        if (value.isBlank()) custom.remove(cleanKey) else custom.put(cleanKey, value.trim().take(2000))
        if (custom.length() == 0) json.remove("_custom") else json.put("_custom", custom)
        writeAll(context, json)
    }

    fun customFields(context: Context): Map<String, String> {
        val custom = readAll(context).optJSONObject("_custom") ?: return emptyMap()
        val out = linkedMapOf<String, String>()
        val it = custom.keys()
        while (it.hasNext()) {
            val k = it.next()
            out[k] = custom.optString(k, "")
        }
        return out
    }

    fun exportJson(context: Context): String = readAll(context).toString(2)

    private fun writeAll(context: Context, json: JSONObject) = writeEncrypted(context, json.toString())

    private fun writeEncrypted(context: Context, plain: String) {
        val encrypted = encrypt(plain.toByteArray(StandardCharsets.UTF_8))
        prefs(context).edit().putString(CIPHER_KEY, encrypted).apply()
    }
}
