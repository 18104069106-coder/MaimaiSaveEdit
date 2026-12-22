package com.savetool.maimai.logic

import android.content.SharedPreferences
import com.google.gson.GsonBuilder
import com.savetool.maimai.models.SaveData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

data class PrivateServerConfig(
    val pullUrl: String = RinnetManager.DEFAULT_PULL_URL,
    val uploadUrl: String = RinnetManager.DEFAULT_UPLOAD_URL,
    val token: String = "",
    val accessCode: String = "",
    val customHeaderName: String = "",
    val customHeaderValue: String = "",
    val autoUpload: Boolean = true
) {
    fun hasPullUrl(): Boolean = pullUrl.trim().isNotEmpty()
    fun hasUploadUrl(): Boolean = uploadUrl.trim().isNotEmpty()
}

object RinnetManager {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val gson = GsonBuilder().serializeNulls().create()

    const val DEFAULT_PULL_URL = "https://portal.naominet.live/api/game/maimai2/export"
    const val DEFAULT_UPLOAD_URL = "https://portal.naominet.live/api/game/maimai2/import"

    fun loadConfig(prefs: SharedPreferences): PrivateServerConfig {
        return PrivateServerConfig(
            pullUrl = prefs.getString("private_pull_url", DEFAULT_PULL_URL) ?: DEFAULT_PULL_URL,
            uploadUrl = prefs.getString("private_upload_url", DEFAULT_UPLOAD_URL) ?: DEFAULT_UPLOAD_URL,
            token = prefs.getString("rinnet_jwt_token", "") ?: "",
            accessCode = prefs.getString("private_access_code", "") ?: "",
            customHeaderName = prefs.getString("private_header_name", "") ?: "",
            customHeaderValue = prefs.getString("private_header_value", "") ?: "",
            autoUpload = prefs.getBoolean("cn_auto_upload", true)
        )
    }

    fun saveConfig(prefs: SharedPreferences, config: PrivateServerConfig) {
        prefs.edit()
            .putString("private_pull_url", config.pullUrl.trim())
            .putString("private_upload_url", config.uploadUrl.trim().ifEmpty { DEFAULT_UPLOAD_URL })
            .putString("rinnet_jwt_token", config.token.trim())
            .putString("private_access_code", config.accessCode.trim())
            .putString("private_header_name", config.customHeaderName.trim())
            .putString("private_header_value", config.customHeaderValue.trim())
            .putBoolean("cn_auto_upload", config.autoUpload)
            .apply()
    }

    private fun resolveUrl(rawUrl: String, accessCode: String): String {
        val trimmed = rawUrl.trim()
        return if (trimmed.contains("{accessCode}")) {
            trimmed.replace("{accessCode}", accessCode.trim())
        } else {
            trimmed
        }
    }

    private fun applyAuthHeaders(
        builder: Request.Builder,
        token: String,
        customHeaderName: String,
        customHeaderValue: String
    ) {
        val cleanToken = token.replace("\"", "").trim()
        if (cleanToken.isNotEmpty()) {
            val headerVal = if (cleanToken.startsWith("Bearer ", ignoreCase = true)) {
                cleanToken
            } else {
                "Bearer $cleanToken"
            }
            builder.addHeader("Authorization", headerVal)
        }
        val hName = customHeaderName.trim()
        val hVal = customHeaderValue.trim()
        if (hName.isNotEmpty() && hVal.isNotEmpty()) {
            builder.addHeader(hName, hVal)
        }
    }

    suspend fun pullSaveData(config: PrivateServerConfig): SaveData = withContext(Dispatchers.IO) {
        val rawUrl = config.pullUrl.trim()
        if (rawUrl.isEmpty()) {
            throw IOException("请先在『服务器设置』填写私服拉取/导出接口 URL")
        }
        if (rawUrl.contains("{accessCode}") && config.accessCode.trim().isEmpty()) {
            throw IOException("拉取接口包含 {accessCode}，请先填写私服卡号 AccessCode")
        }
        val targetUrl = resolveUrl(rawUrl, config.accessCode)

        val reqBuilder = Request.Builder()
            .url(targetUrl)
            .addHeader("User-Agent", "MaiSaveTool-Android")
            .addHeader("Accept", "application/json")
            .get()

        applyAuthHeaders(reqBuilder, config.token, config.customHeaderName, config.customHeaderValue)

        client.newCall(reqBuilder.build()).execute().use { response ->
            val bodyStr = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val snippet = bodyStr.take(160).trim()
                throw IOException("拉取私服存档失败: HTTP ${response.code} ${response.message}" + if (snippet.isNotEmpty()) " ($snippet)" else "")
            }
            val parsed = try {
                gson.fromJson(bodyStr, SaveData::class.java)
            } catch (e: Exception) {
                throw IOException("私服返回的 JSON 解析失败: ${e.message}")
            }
            if (parsed == null || parsed.userData == null) {
                throw IOException("私服返回的数据缺少 userData 字段，请确认拉取接口地址与鉴权 Token 是否正确")
            }
            return@withContext parsed
        }
    }

    suspend fun uploadSaveData(
        token: String,
        json: String,
        uploadUrl: String = DEFAULT_UPLOAD_URL,
        customHeaderName: String = "",
        customHeaderValue: String = "",
        accessCode: String = ""
    ): Boolean = withContext(Dispatchers.IO) {
        val rawUrl = uploadUrl.trim().ifEmpty { DEFAULT_UPLOAD_URL }
        if (rawUrl.contains("{accessCode}") && accessCode.trim().isEmpty()) {
            throw IOException("上传接口包含 {accessCode}，请先填写私服卡号 AccessCode")
        }
        val targetUrl = resolveUrl(rawUrl, accessCode)
        val requestBody = json.toRequestBody("application/json".toMediaTypeOrNull())

        val reqBuilder = Request.Builder()
            .url(targetUrl)
            .addHeader("User-Agent", "MaiSaveTool-Android")
            .post(requestBody)

        applyAuthHeaders(reqBuilder, token, customHeaderName, customHeaderValue)

        client.newCall(reqBuilder.build()).execute().use { response ->
            if (!response.isSuccessful) {
                val snippet = response.body?.string().orEmpty().take(160).trim()
                throw IOException("上传失败: HTTP ${response.code} ${response.message}" + if (snippet.isNotEmpty()) " ($snippet)" else "")
            }
            return@withContext true
        }
    }

    suspend fun uploadSaveData(config: PrivateServerConfig, json: String): Boolean {
        return uploadSaveData(
            token = config.token,
            json = json,
            uploadUrl = config.uploadUrl,
            customHeaderName = config.customHeaderName,
            customHeaderValue = config.customHeaderValue,
            accessCode = config.accessCode
        )
    }
}
