package com.savetool.maimai.logic

import android.content.SharedPreferences
import android.graphics.Bitmap
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.savetool.maimai.models.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import java.util.zip.Deflater
import java.util.zip.Inflater
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

data class CnCabinetConfig(
    val clientId: String,
    val regionId: Int,
    val placeId: Int,
    val keychipId: String
) {
    fun isValid(): Boolean {
        return clientId.isNotBlank() && regionId > 0 && placeId > 0 && keychipId.isNotBlank()
    }
}

data class CnPullResult(
    val saveData: SaveData,
    val cnUserId: Long,
    val cnUserName: String,
    val logoutConfirmed: Boolean,
    val logoutNote: String
)

object CnQrSyncManager {
    private const val GAME_BASE = "https://maimai-gm.wahlap.com:42081/Maimai2Servlet/mE2s3Jhd/"
    private const val QR_URL = "https://ai.sys-allnet.cn/wc_aime/api/get_data"
    private const val QR_SIGN_KEY = "XcW5FW4cPArBXEk4vzKz3CIrMuA5EVVW"
    private const val AES_KEY = "FKM2JX:VjZNK6hc:A0<JU:i5oR7LA]9W"
    private const val AES_IV = "F>;24DjU9W6ZsRH["
    private const val MAI_ENCODING = "1.55"

    // GlobalSign GCC R46 AlphaSSL CA 2025 (DER/Base64) — completes intermediate TLS chain for ai.sys-allnet.cn
    private const val QR_TLS_ISSUER_B64 =
        "MIIFfjCCA2agAwIBAgIRAIRDWG9jliZDgTN8gBouYRgwDQYJKoZIhvcNAQELBQAw" +
        "RjELMAkGA1UEBhMCQkUxGTAXBgNVBAoTEEdsb2JhbFNpZ24gbnYtc2ExHDAaBgNV" +
        "BAMTE0dsb2JhbFNpZ24gUm9vdCBSNDYwHhcNMjUwOTE3MDI1NTMwWhcNMjkwNjIz" +
        "MDAwMDAwWjBWMQswCQYDVQQGEwJCRTEZMBcGA1UEChMQR2xvYmFsU2lnbiBudi1z" +
        "YTEsMCoGA1UEAxMjR2xvYmFsU2lnbiBHQ0MgUjQ2IEFscGhhU1NMIENBIDIwMjUw" +
        "ggEiMA0GCSqGSIb3DQEBAQUAA4IBDwAwggEKAoIBAQCV0s/1NfwruxzhrfoOWN/B" +
        "V8j/6KxInyuIpVJ50pmHimyU5ACjC4ST2ZyU2Ltggfc/ydc1OrTUqDyoTGjWOazH" +
        "obK+GQQtBd+MUEykZbnVCfNj14Um7UiqTGOFaOK551Etd9aE/F9/hYl+4XMXJPqC" +
        "+V3ziJbO0QQcL4/wZBvqbW3xZjqb/bcLKHttfNF+JMmO+DrT9VWyomNWVeC3Grs4" +
        "DybZLgs4RVmg8sp/Ic0quOdBjIhE+W0jYbUW6Z9HP9q2lh7UVCwn1rZ1mFTRhIXa" +
        "shGqL43uXnXfRls3T93w2dnCpgTundq28WmWuzb/RZ6kHvALQmu8f891gHfbb+kb" +
        "AgMBAAGjggFVMIIBUTAOBgNVHQ8BAf8EBAMCAYYwEwYDVR0lBAwwCgYIKwYBBQUH" +
        "AwEwEgYDVR0TAQH/BAgwBgEB/wIBADAdBgNVHQ4EFgQUo0yssb+0iO2LdNhfNDjJ" +
        "6QolnnswHwYDVR0jBBgwFoAUA1yrc4GHqMywptWU4jaWSf8FmSwwewYIKwYBBQUH" +
        "AQEEbzBtMC4GCCsGAQUFBzABhiJodHRwOi8vb2NzcC5nbG9iYWxzaWduLmNvbS9y" +
        "b290cjQ2MDsGCCsGAQUFBzAChi9odHRwOi8vc2VjdXJlLmdsb2JhbHNpZ24uY29t" +
        "L2NhY2VydC9yb290cjQ2LmNydDA2BgNVHR8ELzAtMCugKaAnhiVodHRwOi8vY3Js" +
        "Lmdsb2JhbHNpZ24uY29tL3Jvb3RyNDYuY3JsMCEGA1UdIAQaMBgwCAYGZ4EMAQIB" +
        "MAwGCisGAQQBoDIKAQMwDQYJKoZIhvcNAQELBQADggIBAFidiFkGjaslf0o1kWbY" +
        "Y1Fe0N/OtR28cj5js0b6mhb0AXgyi8m3IOBBnHFsyGb/OGpGlsfnyOCNHNc4p12Z" +
        "f8tqkqtd1qh2oks7+MvEAatwDy4NMlQYmjRpdTzTu6+HFv3waK+UOHbm1NC5s5fb" +
        "lPjio082KdjQsG+isWSCUGP7hjVjTcPioy5v0HJDYzmbX1oro7fa7potZ4vjNPRI" +
        "mMH2St+E2OphOO4NkrllXtSUw5ThyiFaymFIvWfSXSWOHIcK3HwOlUxgpgrJMDi0" +
        "ZuKX3W2+wDVRmrPJXgaX+6R/uBqtdMi2O+ebkjmS5zyk2U7sHsaa9lPQz3PS5hBv" +
        "aeW0FHeJK4Yc2yeQ/HBRL3YORG5JQdH1+P/+OJnv7s10Qjipe0tPwHccfMSprzRs" +
        "0t/2wG3b2GdTBX9JJjxWp3SJs/Bib7ScMJYyMMgrUBQ/BSCreEpvKvrsw2SAsPwY" +
        "dx7fjCpsFBM0Tdrqzc1HUm/qNgETPA6tWTMn+27ot19Q94KpnEHYL1hRyCJ5JB/6" +
        "OWVNCbn2YhtwJON6787ZbkVHOz9itAZKajPNH/nO/wB4gtlhnQb1yhZ6nG6LZAsug" +
        "JBL58/BSqH1KWGnHyp9s7VwFJPI3LoSEqLd5BryAOQg/5P5uW339YFmbJCcqS3G3" +
        "CVvDrQnx+qrRlxBrS/QeigQ"

    private val API_HASH = mapOf(
        "Ping" to "3bae8c1162b3148abcfc38a89c03e3e7",
        "GetUserPreviewApi" to "c8879fabbc5690846938b6b4290914bc",
        "UserLoginApi" to "04dd218d2070685e728719b974f9b8c0",
        "UserLogoutApi" to "aaa0817a628ae9cc3df35b120ecb33a4",
        "GetUserDataApi" to "fd656c2487aa5ed41c6a0012f0000288",
        "GetUserCharacterApi" to "5a34d0599287aee1fd7c158eb74ec4bd",
        "GetUserMapApi" to "6928c643503647fc37fbbd64b8d46418",
        "GetUserItemApi" to "4ddc03719f4cb07ad3bd5bef2c25d68b",
        "GetUserMusicApi" to "0b31f4a74d0b4eb07ef53e036625ed89",
        "GetUserFavoriteApi" to "19faf77e2fe1f7fe9356a5ad31c74959",
        "GetUserIntimateApi" to "c9ee09165f4fae205df8afb3014f5a4b",
        "GetUserFavoriteItemApi" to "0fd23ee034286ca52c0f7a0ac54b0e4b",
        "GetUserKaleidxScopeApi" to "71e6a618242f7380783ec9f158e3cd93"
    )

    private val ITEM_KINDS = listOf(1, 2, 3, 4, 5, 6, 7, 8, 10, 11, 12, 14)
    private val FAV_KINDS = listOf(3, 1, 2, 10, 11)

    private val EMPTY_DELAY_LOG: String = run {
        val emptyStat = """{"count":0,"size":0,"msec":0,"retry":0}"""
        val reqArr = (0 until 26).joinToString(",") { emptyStat }
        """{"dlRequests":0,"dlSize":0,"dlRetry":0,"loginMsec":0,"saveMsec":0,"reductionMusic":0,"reductionItem":0,"request":[$reqArr]}"""
    }

    private val gson = Gson()

    private val gameClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    private val qrClient: OkHttpClient by lazy {
        buildQrClient()
    }

    fun loadConfig(prefs: SharedPreferences): CnCabinetConfig {
        return CnCabinetConfig(
            clientId = prefs.getString("cn_client_id", "") ?: "",
            regionId = (prefs.getString("cn_region_id", "") ?: "").toIntOrNull() ?: 0,
            placeId = (prefs.getString("cn_place_id", "") ?: "").toIntOrNull() ?: 0,
            keychipId = prefs.getString("cn_keychip_id", "") ?: ""
        )
    }

    fun saveConfig(prefs: SharedPreferences, clientId: String, regionId: String, placeId: String, keychipId: String) {
        prefs.edit()
            .putString("cn_client_id", clientId.trim())
            .putString("cn_region_id", regionId.trim())
            .putString("cn_place_id", placeId.trim())
            .putString("cn_keychip_id", keychipId.trim())
            .apply()
    }

    suspend fun pingCnServer(clientId: String = ""): String = withContext(Dispatchers.IO) {
        val cid = clientId.trim().ifEmpty { "A63E01A0000" }
        val payload = gson.toJson(mapOf("clientId" to cid))
        val (resp, _) = callGameApi("Ping", payload, cid, 0L, 0L, null)
        resp.get("result")?.asString ?: resp.toString()
    }

    private fun buildQrClient(): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
        try {
            val cf = CertificateFactory.getInstance("X.509")
            val issuerBytes = Base64.getDecoder().decode(QR_TLS_ISSUER_B64)
            val issuerCert = cf.generateCertificate(ByteArrayInputStream(issuerBytes)) as X509Certificate

            // Merge Android system truststore + GlobalSign GCC R46 intermediate cert
            val sysTmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            sysTmf.init(null as KeyStore?)
            val sysTm = sysTmf.trustManagers.filterIsInstance<X509TrustManager>().first()

            val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
                load(null, null)
                sysTm.acceptedIssuers.forEachIndexed { idx, cert ->
                    setCertificateEntry("sys_$idx", cert)
                }
                setCertificateEntry("qr_globalsign_r46", issuerCert)
            }
            val mergedTmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            mergedTmf.init(ks)
            val mergedTm = mergedTmf.trustManagers.filterIsInstance<X509TrustManager>().first()

            val sslCtx = SSLContext.getInstance("TLS")
            sslCtx.init(null, arrayOf(mergedTm), null)
            builder.sslSocketFactory(sslCtx.socketFactory, mergedTm)
        } catch (_: Exception) {
            // Fall back to default system truststore if custom merge fails
        }
        return builder.build()
    }

    /**
     * Normalize raw WeChat QR text or URL to the 84-char `SGWCMAID...` payload.
     * Returns null if format does not match a National Server QR code.
     */
    fun normalizeQr(input: String): String? {
        var qr = input.trim()
        if (qr.startsWith("https://", ignoreCase = true) || qr.startsWith("http://", ignoreCase = true)) {
            val marker = "/qrcode/req/"
            val idx = qr.indexOf(marker)
            if (idx < 0 || !qr.endsWith(".html")) return null
            qr = "SGWC" + qr.substring(idx + marker.length, qr.length - 5)
        }
        if (qr.length != 84 || !qr.startsWith("SGWCMAID")) return null
        for (i in 8 until 20) {
            if (qr[i] !in '0'..'9') return null
        }
        for (i in 20 until 84) {
            val c = qr[i]
            if (c !in '0'..'9' && c !in 'A'..'F') return null
        }
        return qr
    }

    /**
     * Decode a QR code directly from an Android Bitmap (e.g. WeChat screenshot from gallery).
     */
    fun decodeQrFromBitmap(bitmap: Bitmap): String? {
        val maxDim = 1600
        val scaled = if (bitmap.width > maxDim || bitmap.height > maxDim) {
            val ratio = minOf(maxDim.toFloat() / bitmap.width, maxDim.toFloat() / bitmap.height)
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * ratio).toInt().coerceAtLeast(1),
                (bitmap.height * ratio).toInt().coerceAtLeast(1),
                true
            )
        } else {
            bitmap
        }

        return try {
            val w = scaled.width
            val h = scaled.height
            val pixels = IntArray(w * h)
            scaled.getPixels(pixels, 0, w, 0, 0, w, h)
            val source = RGBLuminanceSource(w, h, pixels)
            val hints = mapOf(
                DecodeHintType.TRY_HARDER to true,
                DecodeHintType.CHARACTER_SET to "UTF-8"
            )
            val reader = QRCodeReader()
            try {
                reader.decode(BinaryBitmap(HybridBinarizer(source)), hints).text
            } catch (_: Exception) {
                reader.reset()
                reader.decode(BinaryBitmap(HybridBinarizer(source.invert())), hints).text
            }
        } catch (_: Exception) {
            null
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
    }

    internal fun sha256Hex(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    internal fun ymdhmsUtc8(epochSec: Long): String {
        val sdf = SimpleDateFormat("yyMMddHHmmss", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("GMT+8")
        return sdf.format(Date(epochSec * 1000L))
    }

    internal fun encodeServletPayload(json: String): ByteArray {
        val raw = json.toByteArray(Charsets.UTF_8)
        val deflater = Deflater()
        val deflated = ByteArrayOutputStream()
        try {
            deflater.setInput(raw)
            deflater.finish()
            val buf = ByteArray(4096)
            while (!deflater.finished()) {
                val n = deflater.deflate(buf)
                if (n > 0) deflated.write(buf, 0, n)
            }
        } finally {
            deflater.end()
        }

        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(AES_KEY.toByteArray(Charsets.US_ASCII), "AES"),
            IvParameterSpec(AES_IV.toByteArray(Charsets.US_ASCII))
        )
        return cipher.doFinal(deflated.toByteArray())
    }

    internal fun decodeServletPayload(encrypted: ByteArray): String {
        if (encrypted.isEmpty() || encrypted.size % 16 != 0) {
            throw IOException("国服响应密文长度异常 (${encrypted.size} bytes)")
        }
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(AES_KEY.toByteArray(Charsets.US_ASCII), "AES"),
            IvParameterSpec(AES_IV.toByteArray(Charsets.US_ASCII))
        )
        val deflated = cipher.doFinal(encrypted)
        val inflater = Inflater()
        val out = ByteArrayOutputStream()
        try {
            inflater.setInput(deflated)
            val buf = ByteArray(8192)
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n > 0) {
                    out.write(buf, 0, n)
                } else if (inflater.needsInput() || inflater.needsDictionary()) {
                    break
                }
            }
        } finally {
            inflater.end()
        }
        return out.toString("UTF-8").removePrefix("\uFEFF")
    }

    private data class ServletReply(val json: JsonObject, val setCookie: String?)

    private fun callGameApi(
        api: String,
        bodyJson: String,
        clientId: String,
        uid: Long,
        pingMsec: Long,
        cookie: String?
    ): ServletReply {
        val hash = API_HASH[api] ?: throw IllegalArgumentException("未知国服接口: $api")
        val payload = encodeServletPayload(bodyJson)
        val uaSuffix = if (uid != 0L) uid.toString() else clientId
        val reqBuilder = Request.Builder()
            .url(GAME_BASE + hash)
            .addHeader("User-Agent", "$hash#$uaSuffix")
            .addHeader("charset", "UTF-8")
            .addHeader("Mai-Encoding", MAI_ENCODING)
            .addHeader("Accept-Encoding", "")
            .addHeader("Content-Type", "application/json")
            .addHeader("Content-Encoding", "deflate")
            .post(payload.toRequestBody("application/octet-stream".toMediaType()))

        if (api != "Ping") {
            reqBuilder.addHeader("number", pingMsec.toString())
        }
        if (!cookie.isNullOrBlank()) {
            reqBuilder.addHeader("Cookie", cookie)
        }

        gameClient.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IOException("$api 请求失败: HTTP ${resp.code}")
            }
            val rawBytes = resp.body?.bytes() ?: throw IOException("$api 响应体为空")
            val text = decodeServletPayload(rawBytes)
            val obj = gson.fromJson(text, JsonObject::class.java)
                ?: throw IOException("$api 响应 JSON 解析失败")
            val setCookie = resp.header("Set-Cookie")
            return ServletReply(obj, setCookie)
        }
    }

    private fun exchangeQr(qr84: String, config: CnCabinetConfig): Pair<Long, String> {
        val ts = ymdhmsUtc8(System.currentTimeMillis() / 1000L)
        val sig = sha256Hex(config.keychipId + ts + QR_SIGN_KEY)
        val body = JsonObject().apply {
            addProperty("chipID", config.keychipId)
            addProperty("openGameID", "MAID")
            addProperty("key", sig)
            addProperty("qrCode", qr84.substring(20))
            addProperty("timestamp", ts)
            addProperty("titlekey", "SDGB")
        }.toString()

        val req = Request.Builder()
            .url(QR_URL)
            .addHeader("User-Agent", "WC_AIME_LIB")
            .addHeader("Connection", "Keep-Alive")
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        qrClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IOException("二维码交换失败: HTTP ${resp.code}")
            }
            val text = resp.body?.string() ?: throw IOException("二维码交换响应为空")
            val obj = gson.fromJson(text, JsonObject::class.java)
                ?: throw IOException("二维码交换 JSON 解析失败")
            val errorId = obj.get("errorID")?.asInt ?: throw IOException("二维码响应缺少 errorID")
            if (errorId != 0) {
                throw IOException("二维码已过期或无效 (errorID=$errorId)，请重新刷新微信二维码")
            }
            val userId = obj.get("userID")?.asLong ?: 0L
            val token = obj.get("token")?.asString ?: ""
            if (userId <= 0L || token.isBlank()) {
                throw IOException("二维码交换未返回有效账号身份")
            }
            return userId to token
        }
    }

    /**
     * Pull National Server save data (read-only) for merging into a private server save.
     * Always attempts a verified UserLogoutApi in `finally` so the CN account is not left online.
     */
    suspend fun pullCnSave(
        qrInput: String,
        config: CnCabinetConfig,
        onProgress: (String) -> Unit = {}
    ): CnPullResult = withContext(Dispatchers.IO) {
        if (!config.isValid()) {
            throw IllegalArgumentException("请先填写完整的国服机台参数（Client ID / Region ID / Place ID / Keychip ID）")
        }
        val qr84 = normalizeQr(qrInput)
            ?: throw IllegalArgumentException("二维码格式无效（需为 84 位 SGWCMAID 或国服二维码链接）")

        onProgress("1/10 正在验证国服二维码...")
        val (userId, token) = exchangeQr(qr84, config)

        onProgress("2/10 正在连接国服服务器 (Ping)...")
        val pingStart = System.currentTimeMillis()
        callGameApi("Ping", """{"clientId":"${config.clientId}"}""", config.clientId, 0L, 0L, null)
        val pingMsec = (System.currentTimeMillis() - pingStart).coerceAtLeast(1L)

        onProgress("3/10 正在检查账号预览状态...")
        val previewBody = JsonObject().apply {
            addProperty("userId", userId)
            addProperty("segaIdAuthKey", "")
            addProperty("token", token)
            addProperty("clientId", config.clientId)
        }.toString()
        val preview = callGameApi("GetUserPreviewApi", previewBody, config.clientId, userId, pingMsec, null).json
        if (preview.getBooleanSafe("isLogin", false)) {
            throw IOException("该国服账号当前在线（或上次未退登），请稍后再试")
        }
        if (preview.getIntSafe("banState", 0) != 0) {
            throw IOException("该国服账号状态异常 (banState!=0)")
        }
        val cnUserName = preview.getStringSafe("userName", "CNPlayer")

        onProgress("4/10 正在登录国服 ($cnUserName)...")
        val loginNow = System.currentTimeMillis() / 1000L
        val loginDateTime = loginNow + 28800L
        val loginBody = JsonObject().apply {
            addProperty("userId", userId)
            addProperty("accessCode", "")
            addProperty("regionId", config.regionId)
            addProperty("placeId", config.placeId)
            addProperty("clientId", config.clientId)
            addProperty("dateTime", loginNow)
            addProperty("loginDateTime", loginDateTime)
            addProperty("isContinue", false)
            addProperty("genericFlag", 0)
            addProperty("token", token)
        }.toString()

        val loginReply = callGameApi("UserLoginApi", loginBody, config.clientId, userId, pingMsec, null)
        val loginCode = loginReply.json.getIntSafe("returnCode", -1)
        if (loginCode != 1) {
            throw IOException("国服登录失败 (returnCode=$loginCode)")
        }
        val cookie = loginReply.setCookie?.let { raw ->
            Regex("(JSESSIONID=[^;]*)").find(raw)?.groupValues?.getOrNull(1) ?: raw
        }

        val musicList = mutableListOf<MusicDetail>()
        val itemList = mutableListOf<UserItem>()
        val charList = mutableListOf<UserCharacter>()
        val mapList = mutableListOf<UserMap>()
        val kaleidxList = mutableListOf<UserKaleidxScope>()
        val intimateList = mutableListOf<UserIntimate>()
        val favoriteList = mutableListOf<UserFavorite>()

        var logoutConfirmed = false
        var logoutNote = ""

        try {
            // 5. Music Scores (paged, maxCount=50)
            onProgress("5/10 正在拉取乐曲成绩...")
            var musicCursor = 0L
            val seenMusic = mutableSetOf(0L)
            while (true) {
                val reqBody = """{"userId":$userId,"nextIndex":$musicCursor,"maxCount":50}"""
                val resp = callGameApi("GetUserMusicApi", reqBody, config.clientId, userId, pingMsec, cookie).json
                resp.getAsJsonArray("userMusicList")?.forEach { entryEl ->
                    entryEl.asJsonObject.getAsJsonArray("userMusicDetailList")?.forEach { detailEl ->
                        val dm = detailEl.asJsonObject
                        musicList.add(
                            MusicDetail(
                                musicId = dm.getIntSafe("musicId"),
                                level = dm.getIntSafe("level"),
                                playCount = dm.getIntSafe("playCount"),
                                achievement = dm.getIntSafe("achievement"),
                                comboStatus = dm.getIntSafe("comboStatus"),
                                syncStatus = dm.getIntSafe("syncStatus"),
                                deluxscoreMax = dm.getIntSafe("deluxscoreMax"),
                                scoreRank = dm.getIntSafe("scoreRank"),
                                extNum1 = dm.getIntSafe("extNum1")
                            )
                        )
                    }
                }
                val next = resp.getLongSafe("nextIndex", 0L)
                if (next <= 0L || !seenMusic.add(next)) break
                musicCursor = next
            }

            // 6. Items / Collectibles (paged per kind)
            onProgress("6/10 正在拉取收藏品（头像/姓名框/称号/背景等）...")
            for (kind in ITEM_KINDS) {
                var cursor = kind.toLong() * 10_000_000_000L
                val seen = mutableSetOf(cursor)
                while (true) {
                    val reqBody = """{"userId":$userId,"nextIndex":$cursor,"maxCount":100}"""
                    val resp = callGameApi("GetUserItemApi", reqBody, config.clientId, userId, pingMsec, cookie).json
                    resp.getAsJsonArray("userItemList")?.forEach { el ->
                        val it = el.asJsonObject
                        itemList.add(
                            UserItem(
                                itemKind = it.getIntSafe("itemKind", kind),
                                itemId = it.getIntSafe("itemId"),
                                stock = it.getIntSafe("stock", 1),
                                isValid = it.getBooleanSafe("isValid", true)
                            )
                        )
                    }
                    val next = resp.getLongSafe("nextIndex", 0L)
                    if (next <= 0L || !seen.add(next)) break
                    cursor = next
                }
            }

            // 7. Characters
            onProgress("7/10 正在拉取旅行伙伴（角色）...")
            run {
                val resp = callGameApi("GetUserCharacterApi", """{"userId":$userId}""", config.clientId, userId, pingMsec, cookie).json
                resp.getAsJsonArray("userCharacterList")?.forEach { el ->
                    val co = el.asJsonObject
                    charList.add(
                        UserCharacter(
                            characterId = co.getIntSafe("characterId"),
                            point = co.getIntSafe("point"),
                            count = 0,
                            level = co.getIntSafe("level"),
                            nextAwake = co.getIntSafe("nextAwake"),
                            nextAwakePercent = co.getIntSafe("nextAwakePercent"),
                            favorite = false,
                            awakening = co.getIntSafe("awakening"),
                            useCount = co.getIntSafe("useCount")
                        )
                    )
                }
            }

            // 8. Maps & KaleidxScope
            onProgress("8/10 正在拉取地图进度与 KALEIDXSCOPE...")
            run {
                var mapCursor = 0L
                val seenMaps = mutableSetOf(0L)
                while (true) {
                    val reqBody = """{"userId":$userId,"nextIndex":$mapCursor,"maxCount":1000}"""
                    val resp = callGameApi("GetUserMapApi", reqBody, config.clientId, userId, pingMsec, cookie).json
                    resp.getAsJsonArray("userMapList")?.forEach { el ->
                        val mo = el.asJsonObject
                        mapList.add(
                            UserMap(
                                mapId = mo.getIntSafe("mapId"),
                                distance = mo.getIntSafe("distance"),
                                isLock = mo.getBooleanSafe("isLock"),
                                isClear = mo.getBooleanSafe("isClear"),
                                isComplete = mo.getBooleanSafe("isComplete"),
                                unlockFlag = mo.getBooleanSafe("unlockFlag")
                            )
                        )
                    }
                    val next = resp.getLongSafe("nextIndex", 0L)
                    if (next <= 0L || !seenMaps.add(next)) break
                    mapCursor = next
                }

                val kResp = callGameApi("GetUserKaleidxScopeApi", """{"userId":$userId}""", config.clientId, userId, pingMsec, cookie).json
                kResp.getAsJsonArray("userKaleidxScopeList")?.forEach { el ->
                    val g = el.asJsonObject
                    kaleidxList.add(
                        UserKaleidxScope(
                            gateId = g.getIntSafe("gateId"),
                            totalRestLife = if (g.has("totalRestlife")) g.getIntSafe("totalRestlife") else g.getIntSafe("totalRestLife"),
                            totalAchievement = g.getIntSafe("totalAchievement"),
                            totalDeluxscore = g.getIntSafe("totalDeluxscore"),
                            bestAchievement = g.getIntSafe("bestAchievement"),
                            bestDeluxscore = g.getIntSafe("bestDeluxscore"),
                            bestAchievementDate = g.getStringSafe("bestAchievementDate", ""),
                            bestDeluxscoreDate = g.getStringSafe("bestDeluxscoreDate", ""),
                            playCount = g.getIntSafe("playCount"),
                            clearDate = g.getStringSafe("clearDate", ""),
                            lastPlayDate = g.getStringSafe("lastPlayDate", ""),
                            isGateFound = g.getBooleanSafe("isGateFound"),
                            isKeyFound = g.getBooleanSafe("isKeyFound"),
                            isClear = g.getBooleanSafe("isClear"),
                            isInfoWatched = g.getBooleanSafe("isInfoWatched")
                        )
                    )
                }
            }

            // 9. Partner Intimacy & Favorites
            onProgress("9/10 正在拉取搭档亲密度与收藏夹...")
            run {
                val iResp = callGameApi("GetUserIntimateApi", """{"userId":$userId}""", config.clientId, userId, pingMsec, cookie).json
                iResp.getAsJsonArray("userIntimateList")?.forEach { el ->
                    val io = el.asJsonObject
                    intimateList.add(
                        UserIntimate(
                            partnerId = io.getIntSafe("partnerId"),
                            intimateLevel = io.getIntSafe("intimateLevel"),
                            intimateCountRewarded = io.getIntSafe("intimateCountRewarded")
                        )
                    )
                }

                for (kind in FAV_KINDS) {
                    val fResp = callGameApi("GetUserFavoriteApi", """{"userId":$userId,"itemKind":$kind}""", config.clientId, userId, pingMsec, cookie).json
                    val favObj = fResp.get("userFavorite")?.takeIf { it.isJsonObject }?.asJsonObject
                    val ids = favObj?.getAsJsonArray("itemIdList")?.mapNotNull {
                        runCatching { it.asInt }.getOrNull()
                    } ?: emptyList()
                    favoriteList.add(UserFavorite(itemKind = kind, itemIdList = ids.toMutableList()))
                }
            }
        } finally {
            // 10. Guaranteed Safe Logout!
            onProgress("10/10 正在安全退登国服账号...")
            val logoutBody = """{"userId":$userId,"accessCode":"","regionId":${config.regionId},"placeId":${config.placeId},"clientId":"${config.clientId}","loginDateTime":$loginDateTime,"type":1,"delayLog":$EMPTY_DELAY_LOG}"""
            for (attempt in 1..3) {
                try {
                    val lResp = callGameApi("UserLogoutApi", logoutBody, config.clientId, userId, pingMsec, cookie).json
                    val rc = lResp.getIntSafe("returnCode", -1)
                    if (rc == 1) {
                        delay(800)
                        val check = callGameApi("GetUserPreviewApi", previewBody, config.clientId, userId, pingMsec, null).json
                        if (!check.getBooleanSafe("isLogin", true)) {
                            logoutConfirmed = true
                            logoutNote = "国服已安全退登"
                            break
                        }
                    }
                    logoutNote = "退登尝试 #$attempt 返回 returnCode=$rc"
                } catch (e: Exception) {
                    logoutNote = "退登尝试 #$attempt 异常: ${e.message}"
                }
                if (attempt < 3) delay(2000)
            }
        }

        val pulledSave = SaveData(
            gameId = "SDEZ",
            userData = UserData(userName = cnUserName),
            userCharacterList = charList,
            userItemList = itemList,
            userMapList = mapList,
            userMusicDetailList = musicList,
            userIntimateList = intimateList,
            userFavoriteList = favoriteList,
            userKaleidxScopeList = kaleidxList
        )

        CnPullResult(
            saveData = pulledSave,
            cnUserId = userId,
            cnUserName = cnUserName,
            logoutConfirmed = logoutConfirmed,
            logoutNote = logoutNote
        )
    }
}
