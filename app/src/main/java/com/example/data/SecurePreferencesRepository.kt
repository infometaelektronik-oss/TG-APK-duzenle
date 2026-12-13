package com.example.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONObject
import java.nio.ByteBuffer
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "apk_cozucu_prefs")

class SecurePreferencesRepository(private val context: Context) {

    companion object {
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "apk_cozucu_aes_key_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128

        private val KEY_ENC_GITHUB_TOKEN = stringPreferencesKey("enc_github_token")
        private val KEY_ENC_KEYSTORE_PASS = stringPreferencesKey("enc_keystore_pass")
        private val KEY_GITHUB_USERNAME = stringPreferencesKey("github_username")
        private val KEY_GITHUB_AVATAR = stringPreferencesKey("github_avatar")
        private val KEY_GITHUB_CLIENT_ID = stringPreferencesKey("github_client_id")
        private val KEY_REPO_OWNER = stringPreferencesKey("repo_owner")
        private val KEY_REPO_NAME = stringPreferencesKey("repo_name")
        private val KEY_REPO_BRANCH = stringPreferencesKey("repo_branch")
        private val KEY_CUSTOM_AAPT2 = stringPreferencesKey("custom_aapt2")
        private val KEY_ACTIVE_PROJECT = stringPreferencesKey("active_project")
        private val KEY_PROJECT_META_JSON = stringPreferencesKey("project_meta_json")
        private val KEY_KEYSTORE_SHA256 = stringPreferencesKey("keystore_sha256")
    }

    data class StoredState(
        val githubUsername: String = "",
        val githubAvatarUrl: String = "",
        val githubClientId: String = "",
        val repoOwner: String = "",
        val repoName: String = "",
        val repoBranch: String = "main",
        val customAapt2Path: String = "",
        val activeProjectName: String = "",
        val keystoreSha256: String = "",
        val hasToken: Boolean = false
    )

    data class ProjectExtraMeta(
        val signedApkPath: String? = null,
        val githubFolderUrl: String? = null,
        val packageName: String? = null,
        val versionName: String? = null
    )

    val stateFlow: Flow<StoredState> = context.dataStore.data.map { prefs ->
        StoredState(
            githubUsername = prefs[KEY_GITHUB_USERNAME].orEmpty(),
            githubAvatarUrl = prefs[KEY_GITHUB_AVATAR].orEmpty(),
            githubClientId = prefs[KEY_GITHUB_CLIENT_ID].orEmpty(),
            repoOwner = prefs[KEY_REPO_OWNER].orEmpty(),
            repoName = prefs[KEY_REPO_NAME].orEmpty(),
            repoBranch = prefs[KEY_REPO_BRANCH].orEmpty().ifBlank { "main" },
            customAapt2Path = prefs[KEY_CUSTOM_AAPT2].orEmpty(),
            activeProjectName = prefs[KEY_ACTIVE_PROJECT].orEmpty(),
            keystoreSha256 = prefs[KEY_KEYSTORE_SHA256].orEmpty(),
            hasToken = !prefs[KEY_ENC_GITHUB_TOKEN].isNullOrBlank()
        )
    }

    suspend fun saveGitHubSession(token: String, username: String, avatarUrl: String?) {
        val encrypted = encrypt(token)
        context.dataStore.edit { prefs ->
            prefs[KEY_ENC_GITHUB_TOKEN] = encrypted
            prefs[KEY_GITHUB_USERNAME] = username
            if (avatarUrl != null) {
                prefs[KEY_GITHUB_AVATAR] = avatarUrl
            } else {
                prefs.remove(KEY_GITHUB_AVATAR)
            }
            if (prefs[KEY_REPO_OWNER].isNullOrBlank()) {
                prefs[KEY_REPO_OWNER] = username
            }
        }
    }

    suspend fun getGitHubToken(): String? {
        val prefs = context.dataStore.data.first()
        val encrypted = prefs[KEY_ENC_GITHUB_TOKEN] ?: return null
        return runCatching { decrypt(encrypted) }.getOrNull()
    }

    suspend fun clearGitHubSession() {
        context.dataStore.edit { prefs ->
            prefs.remove(KEY_ENC_GITHUB_TOKEN)
            prefs.remove(KEY_GITHUB_USERNAME)
            prefs.remove(KEY_GITHUB_AVATAR)
        }
    }

    suspend fun saveGitHubConfig(
        clientId: String,
        repoOwner: String,
        repoName: String,
        branch: String
    ) {
        context.dataStore.edit { prefs ->
            prefs[KEY_GITHUB_CLIENT_ID] = clientId.trim()
            prefs[KEY_REPO_OWNER] = repoOwner.trim()
            prefs[KEY_REPO_NAME] = repoName.trim()
            prefs[KEY_REPO_BRANCH] = branch.trim().ifBlank { "main" }
        }
    }

    suspend fun saveCustomAapt2Path(path: String) {
        context.dataStore.edit { prefs ->
            prefs[KEY_CUSTOM_AAPT2] = path.trim()
        }
    }

    suspend fun saveActiveProject(projectName: String) {
        context.dataStore.edit { prefs ->
            prefs[KEY_ACTIVE_PROJECT] = projectName
        }
    }

    suspend fun getOrCreateKeystorePassword(generator: () -> String): String {
        val prefs = context.dataStore.data.first()
        val existingEnc = prefs[KEY_ENC_KEYSTORE_PASS]
        if (!existingEnc.isNullOrBlank()) {
            val decrypted = runCatching { decrypt(existingEnc) }.getOrNull()
            if (!decrypted.isNullOrBlank()) return decrypted
        }
        val fresh = generator()
        val enc = encrypt(fresh)
        context.dataStore.edit { it[KEY_ENC_KEYSTORE_PASS] = enc }
        return fresh
    }

    suspend fun saveKeystoreSha256(sha256: String) {
        context.dataStore.edit { it[KEY_KEYSTORE_SHA256] = sha256 }
    }

    suspend fun updateProjectMeta(projectName: String, update: (ProjectExtraMeta) -> ProjectExtraMeta) {
        context.dataStore.edit { prefs ->
            val root = runCatching {
                JSONObject(prefs[KEY_PROJECT_META_JSON] ?: "{}")
            }.getOrElse { JSONObject() }

            val existingJson = root.optJSONObject(projectName)
            val current = ProjectExtraMeta(
                signedApkPath = existingJson?.optString("signedApkPath")?.takeIf { it.isNotBlank() },
                githubFolderUrl = existingJson?.optString("githubFolderUrl")?.takeIf { it.isNotBlank() },
                packageName = existingJson?.optString("packageName")?.takeIf { it.isNotBlank() },
                versionName = existingJson?.optString("versionName")?.takeIf { it.isNotBlank() }
            )
            val next = update(current)
            val obj = JSONObject().apply {
                next.signedApkPath?.let { put("signedApkPath", it) }
                next.githubFolderUrl?.let { put("githubFolderUrl", it) }
                next.packageName?.let { put("packageName", it) }
                next.versionName?.let { put("versionName", it) }
            }
            root.put(projectName, obj)
            prefs[KEY_PROJECT_META_JSON] = root.toString()
        }
    }

    suspend fun getAllProjectMeta(): Map<String, ProjectExtraMeta> {
        val prefs = context.dataStore.data.first()
        val raw = prefs[KEY_PROJECT_META_JSON] ?: return emptyMap()
        return runCatching {
            val root = JSONObject(raw)
            val map = mutableMapOf<String, ProjectExtraMeta>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val obj = root.optJSONObject(key) ?: continue
                map[key] = ProjectExtraMeta(
                    signedApkPath = obj.optString("signedApkPath").takeIf { it.isNotBlank() },
                    githubFolderUrl = obj.optString("githubFolderUrl").takeIf { it.isNotBlank() },
                    packageName = obj.optString("packageName").takeIf { it.isNotBlank() },
                    versionName = obj.optString("versionName").takeIf { it.isNotBlank() }
                )
            }
            map
        }.getOrElse { emptyMap() }
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun encrypt(plainText: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val iv = cipher.iv
        val cipherBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        val combined = ByteBuffer.allocate(4 + iv.size + cipherBytes.size)
            .putInt(iv.size)
            .put(iv)
            .put(cipherBytes)
            .array()
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): String {
        val bytes = Base64.decode(encoded, Base64.NO_WRAP)
        val buffer = ByteBuffer.wrap(bytes)
        val ivLength = buffer.int
        val iv = ByteArray(ivLength)
        buffer.get(iv)
        val cipherBytes = ByteArray(buffer.remaining())
        buffer.get(cipherBytes)

        val cipher = Cipher.getInstance(TRANSFORMATION)
        val spec = GCMParameterSpec(GCM_TAG_BITS, iv)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), spec)
        val plain = cipher.doFinal(cipherBytes)
        return String(plain, Charsets.UTF_8)
    }
}
