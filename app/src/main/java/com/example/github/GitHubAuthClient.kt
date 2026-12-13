package com.example.github

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class GitHubAuthClient(
    val httpClient: OkHttpClient = defaultHttpClient()
) {
    companion object {
        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(120, TimeUnit.SECONDS)
            .build()
    }

    data class DeviceCodeResponse(
        val deviceCode: String,
        val userCode: String,
        val verificationUri: String,
        val expiresIn: Int,
        val interval: Int
    )

    data class GitHubUser(
        val login: String,
        val avatarUrl: String?
    )

    data class GitHubRepoSummary(
        val owner: String,
        val name: String,
        val fullName: String,
        val defaultBranch: String,
        val isPrivate: Boolean
    )

    suspend fun requestDeviceCode(clientId: String): DeviceCodeResponse = withContext(Dispatchers.IO) {
        val cleanId = clientId.trim()
        require(cleanId.isNotBlank()) {
            "GitHub OAuth Client ID boş. Lütfen Ayarlar > GitHub Client ID alanına OAuth App Client ID değerinizi girin."
        }

        val body = FormBody.Builder()
            .add("client_id", cleanId)
            .add("scope", "repo")
            .build()

        val request = Request.Builder()
            .url("https://github.com/login/device/code")
            .header("Accept", "application/json")
            .post(body)
            .build()

        httpClient.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IllegalStateException("GitHub Device Code hatası (HTTP ${response.code}): $text")
            }
            val json = JSONObject(text)
            if (json.has("error")) {
                val err = json.optString("error")
                val desc = json.optString("error_description", err)
                throw IllegalStateException("GitHub Device Flow reddedildi ($err): $desc")
            }
            DeviceCodeResponse(
                deviceCode = json.getString("device_code"),
                userCode = json.getString("user_code"),
                verificationUri = json.optString("verification_uri", "https://github.com/login/device"),
                expiresIn = json.optInt("expires_in", 900),
                interval = json.optInt("interval", 5).coerceAtLeast(5)
            )
        }
    }

    suspend fun pollForAccessToken(
        clientId: String,
        deviceCode: String,
        initialIntervalSeconds: Int,
        expiresInSeconds: Int
    ): String = withContext(Dispatchers.IO) {
        var intervalSec = initialIntervalSeconds.coerceAtLeast(5)
        val deadline = System.currentTimeMillis() + expiresInSeconds * 1000L

        while (currentCoroutineContext().isActive && System.currentTimeMillis() < deadline) {
            delay(intervalSec * 1000L)

            val body = FormBody.Builder()
                .add("client_id", clientId.trim())
                .add("device_code", deviceCode)
                .add("grant_type", "urn:ietf:params:oauth:grant-type:device_code")
                .build()

            val request = Request.Builder()
                .url("https://github.com/login/oauth/access_token")
                .header("Accept", "application/json")
                .post(body)
                .build()

            httpClient.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IllegalStateException("Token kontrol hatası (HTTP ${response.code}): $text")
                }
                val json = JSONObject(text)
                val accessToken = json.optString("access_token")
                if (accessToken.isNotBlank()) {
                    return@withContext accessToken
                }

                when (val err = json.optString("error")) {
                    "authorization_pending" -> Unit
                    "slow_down" -> intervalSec += 5
                    "expired_token" -> throw IllegalStateException("Doğrulama kodunun süresi doldu. Tekrar giriş yapın.")
                    "access_denied" -> throw IllegalStateException("GitHub yetkilendirmesi kullanıcı tarafından iptal edildi.")
                    else -> {
                        val desc = json.optString("error_description", err)
                        throw IllegalStateException("GitHub giriş hatası ($err): $desc")
                    }
                }
            }
        }
        throw IllegalStateException("GitHub doğrulama zaman aşımına uğradı.")
    }

    suspend fun fetchAuthenticatedUser(token: String): GitHubUser = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("https://api.github.com/user")
            .header("Accept", "application/vnd.github+json")
            .header("Authorization", "Bearer $token")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .get()
            .build()

        httpClient.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IllegalStateException("GitHub kullanıcı bilgisi alınamadı (HTTP ${response.code}): $text")
            }
            val json = JSONObject(text)
            GitHubUser(
                login = json.getString("login"),
                avatarUrl = json.optString("avatar_url").takeIf { it.isNotBlank() }
            )
        }
    }

    suspend fun listRepositories(token: String): List<GitHubRepoSummary> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("https://api.github.com/user/repos?per_page=100&sort=updated&affiliation=owner,collaborator")
            .header("Accept", "application/vnd.github+json")
            .header("Authorization", "Bearer $token")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .get()
            .build()

        httpClient.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IllegalStateException("Depo listesi alınamadı (HTTP ${response.code}): $text")
            }
            val array = JSONArray(text)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    val ownerObj = obj.getJSONObject("owner")
                    add(
                        GitHubRepoSummary(
                            owner = ownerObj.getString("login"),
                            name = obj.getString("name"),
                            fullName = obj.getString("full_name"),
                            defaultBranch = obj.optString("default_branch", "main").ifBlank { "main" },
                            isPrivate = obj.optBoolean("private", false)
                        )
                    )
                }
            }
        }
    }

    suspend fun createRepository(
        token: String,
        repoName: String,
        isPrivate: Boolean
    ): GitHubRepoSummary = withContext(Dispatchers.IO) {
        val payload = JSONObject().apply {
            put("name", repoName.trim())
            put("private", isPrivate)
            put("auto_init", true)
            put("description", "APK Cozucu ile cozulen Android projeleri")
        }
        val request = Request.Builder()
            .url("https://api.github.com/user/repos")
            .header("Accept", "application/vnd.github+json")
            .header("Authorization", "Bearer $token")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        httpClient.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IllegalStateException("Depo oluşturulamadı (HTTP ${response.code}): $text")
            }
            val obj = JSONObject(text)
            val ownerObj = obj.getJSONObject("owner")
            GitHubRepoSummary(
                owner = ownerObj.getString("login"),
                name = obj.getString("name"),
                fullName = obj.getString("full_name"),
                defaultBranch = obj.optString("default_branch", "main").ifBlank { "main" },
                isPrivate = obj.optBoolean("private", isPrivate)
            )
        }
    }
}
