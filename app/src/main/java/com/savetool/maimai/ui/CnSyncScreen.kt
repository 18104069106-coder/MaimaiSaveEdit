package com.savetool.maimai.ui

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.google.gson.GsonBuilder
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.savetool.maimai.logic.CnCabinetConfig
import com.savetool.maimai.logic.CnQrSyncManager
import com.savetool.maimai.logic.RinnetManager
import com.savetool.maimai.logic.SaveManager
import com.savetool.maimai.models.SaveData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun CnSyncScreen(
    saveData: SaveData?,
    isLocked: Boolean,
    onOpenRinnet: () -> Unit,
    onLoadLocalMain: () -> Unit,
    onOpenDownload: () -> Unit,
    onMergedUpdated: (SaveData) -> Unit,
    onLog: (String, String) -> Unit
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("settings", Context.MODE_PRIVATE) }
    val gson = remember { GsonBuilder().serializeNulls().create() }
    val scope = rememberCoroutineScope()

    var clientId by remember { mutableStateOf(prefs.getString("cn_client_id", "") ?: "") }
    var regionId by remember { mutableStateOf(prefs.getString("cn_region_id", "") ?: "") }
    var placeId by remember { mutableStateOf(prefs.getString("cn_place_id", "") ?: "") }
    var keychipId by remember { mutableStateOf(prefs.getString("cn_keychip_id", "") ?: "") }
    var uploadUrl by remember {
        mutableStateOf(prefs.getString("private_upload_url", RinnetManager.DEFAULT_UPLOAD_URL) ?: RinnetManager.DEFAULT_UPLOAD_URL)
    }
    var autoUpload by remember { mutableStateOf(prefs.getBoolean("cn_auto_upload", true)) }
    var showConfig by remember {
        mutableStateOf(clientId.isBlank() || regionId.isBlank() || placeId.isBlank() || keychipId.isBlank())
    }

    var qrInput by remember { mutableStateOf("") }
    var isSyncing by remember { mutableStateOf(false) }
    var progressText by remember { mutableStateOf("") }
    var resultSummary by remember { mutableStateOf<String?>(null) }
    var resultIsError by remember { mutableStateOf(false) }

    fun persistConfig() {
        prefs.edit()
            .putString("cn_client_id", clientId.trim())
            .putString("cn_region_id", regionId.trim())
            .putString("cn_place_id", placeId.trim())
            .putString("cn_keychip_id", keychipId.trim())
            .putString("private_upload_url", uploadUrl.trim().ifEmpty { RinnetManager.DEFAULT_UPLOAD_URL })
            .putBoolean("cn_auto_upload", autoUpload)
            .apply()
    }

    fun startSync(rawQr: String) {
        val target = saveData
        if (target == null || target.userData == null) {
            Toast.makeText(context, "请先载入私服主存档（在 RinNET 或信息页导入）", Toast.LENGTH_LONG).show()
            return
        }
        val cfg = CnCabinetConfig(
            clientId = clientId.trim(),
            regionId = regionId.trim().toIntOrNull() ?: 0,
            placeId = placeId.trim().toIntOrNull() ?: 0,
            keychipId = keychipId.trim()
        )
        if (!cfg.isValid()) {
            showConfig = true
            Toast.makeText(context, "请先填完国服机台参数（Client / Region / Place / Keychip ID）", Toast.LENGTH_LONG).show()
            return
        }
        val normalized = CnQrSyncManager.normalizeQr(rawQr)
        if (normalized == null) {
            Toast.makeText(context, "未识别到有效的国服 84 位 SGWCMAID 二维码", Toast.LENGTH_LONG).show()
            return
        }

        persistConfig()
        isSyncing = true
        resultIsError = false
        resultSummary = null
        progressText = "准备开始同步..."

        scope.launch {
            try {
                // Backup original private save before mutating
                withContext(Dispatchers.IO) {
                    prefs.edit().putString("rinnet_backup_before_cn_sync", gson.toJson(target)).apply()
                }

                val pullResult = CnQrSyncManager.pullCnSave(normalized, cfg) { msg ->
                    scope.launch(Dispatchers.Main) { progressText = msg }
                }

                progressText = "正在合并国服与私服数据（保留基础信息）..."
                val summary = withContext(Dispatchers.Default) {
                    SaveManager.mergeWithSummary(target, pullResult.saveData)
                }
                onMergedUpdated(target)

                var uploadStatus = "未启用自动上传（可前往『下载』页导出或手动上传）"
                if (autoUpload) {
                    val token = prefs.getString("rinnet_jwt_token", null) ?: ""
                    val targetUrl = uploadUrl.trim().ifEmpty { RinnetManager.DEFAULT_UPLOAD_URL }
                    if (token.isBlank() && targetUrl == RinnetManager.DEFAULT_UPLOAD_URL) {
                        uploadStatus = "合并完成，但未检测到私服登录凭证（请先在『RinNET』页登录再点击上传）"
                    } else {
                        progressText = "正在上传合并后的存档至私服..."
                        val mergedJson = withContext(Dispatchers.Default) { gson.toJson(target) }
                        RinnetManager.uploadSaveData(token, mergedJson, targetUrl)
                        uploadStatus = "已自动上传至私服！"
                    }
                }

                val detail = buildString {
                    appendLine("国服账号：${pullResult.cnUserName} (UID: ${pullResult.cnUserId})")
                    appendLine("国服退登：${if (pullResult.logoutConfirmed) "已确认安全退登" else "未确认 (${pullResult.logoutNote})"}")
                    appendLine("乐曲成绩：新增 ${summary.musicAdded} 条，更新/择优 ${summary.musicUpgraded} 条（总计 ${target.userMusicDetailList.size}）")
                    appendLine("收藏品：新增 ${summary.itemsAdded} 项（总计 ${target.userItemList.size}）")
                    appendLine("旅行伙伴：新增 ${summary.charactersAdded} 个（总计 ${target.userCharacterList.size}）")
                    appendLine("地图进度：新增 ${summary.mapsAdded} 张，KALEIDXSCOPE 新增 ${summary.kaleidxAdded} 门")
                    appendLine("搭档亲密度：新增 ${summary.intimatesAdded}，收藏夹新增 ${summary.favoritesAdded} 项")
                    append("私服同步：$uploadStatus")
                }

                resultSummary = detail
                resultIsError = false
                qrInput = ""
                onLog("国服扫码同步", detail)
                Toast.makeText(context, "国服同步合并完成！", Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                val msg = e.message ?: "未知错误"
                resultSummary = "同步失败：$msg"
                resultIsError = true
                onLog("国服同步失败", msg)
                Toast.makeText(context, "同步失败: $msg", Toast.LENGTH_LONG).show()
            } finally {
                isSyncing = false
                progressText = ""
            }
        }
    }

    // Live camera QR scanner launcher
    val cameraScanLauncher = rememberLauncherForActivityResult(ScanContract()) { result ->
        val contents = result.contents
        if (!contents.isNullOrBlank()) {
            qrInput = contents
            if (CnQrSyncManager.normalizeQr(contents) != null) {
                startSync(contents)
            } else {
                Toast.makeText(context, "扫到的内容不是国服舞萌二维码", Toast.LENGTH_LONG).show()
            }
        }
    }

    // Gallery screenshot QR decoder launcher
    val imagePickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            progressText = "正在解析图片中的二维码..."
            val decoded = withContext(Dispatchers.IO) {
                try {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        val bmp = BitmapFactory.decodeStream(stream)
                        if (bmp != null) {
                            try {
                                CnQrSyncManager.decodeQrFromBitmap(bmp)
                            } finally {
                                bmp.recycle()
                            }
                        } else null
                    }
                } catch (_: Exception) {
                    null
                }
            }
            progressText = ""
            if (decoded.isNullOrBlank()) {
                Toast.makeText(context, "图片中未识别到二维码，请换清晰截图重试", Toast.LENGTH_LONG).show()
            } else {
                qrInput = decoded
                if (CnQrSyncManager.normalizeQr(decoded) != null) {
                    startSync(decoded)
                } else {
                    Toast.makeText(context, "识别到的二维码不是国服舞萌登录码", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Target Private Server Save Card
        SectionCard("1. 目标私服存档") {
            if (saveData?.userData != null) {
                InfoRow("目标玩家", saveData.userData?.userName ?: "-")
                InfoRow("乐曲成绩数", saveData.userMusicDetailList.size.toString())
                InfoRow("收藏品数", saveData.userItemList.size.toString())
                InfoRow("角色 / 地图", "${saveData.userCharacterList.size} / ${saveData.userMapList.size}")
                Spacer(Modifier.height(4.dp))
                Text(
                    "合并时保留你的私服基础信息（昵称/装备/选项），同步成绩、收藏品、角色、地图、KALEIDXSCOPE、搭档亲密度与收藏夹。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Text("尚未载入私服主存档，请先获取私服存档：", color = Color.Red, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(onClick = onOpenRinnet, modifier = Modifier.weight(1f)) { Text("去 RinNET 导出") }
                    OutlinedButton(onClick = onLoadLocalMain, modifier = Modifier.weight(1f)) { Text("导入本地 JSON") }
                }
            }
        }

        // 2. Cabinet & Private Server Settings (Collapsible)
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("2. 国服机台与私服参数", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                    TextButton(onClick = { showConfig = !showConfig }) {
                        Text(if (showConfig) "收起" else "展开设置")
                    }
                }

                if (!showConfig) {
                    val configured = clientId.isNotBlank() && regionId.isNotBlank() && placeId.isNotBlank() && keychipId.isNotBlank()
                    Text(
                        if (configured) "已配置：Client=$clientId, Region=$regionId, Place=$placeId" else "未配置国服机台参数，请展开填写",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (configured) MaterialTheme.colorScheme.onSurfaceVariant else Color.Red
                    )
                } else {
                    OutlinedTextField(
                        value = clientId,
                        onValueChange = { clientId = it },
                        label = { Text("Client ID") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = regionId,
                            onValueChange = { if (it.all { c -> c.isDigit() }) regionId = it },
                            label = { Text("Region ID") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = placeId,
                            onValueChange = { if (it.all { c -> c.isDigit() }) placeId = it },
                            label = { Text("Place ID") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f)
                        )
                    }
                    OutlinedTextField(
                        value = keychipId,
                        onValueChange = { keychipId = it },
                        label = { Text("Keychip ID (含连字符)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = uploadUrl,
                        onValueChange = { uploadUrl = it },
                        label = { Text("私服导入接口 URL (默认 RinNET，可改 AquaDX/Artemis)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("合并完成后自动上传私服", style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = autoUpload, onCheckedChange = { autoUpload = it })
                    }
                    OutlinedButton(
                        onClick = {
                            persistConfig()
                            showConfig = false
                            Toast.makeText(context, "参数已保存", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("保存参数")
                    }
                }
            }
        }

        // 3. Scan / Import QR & Execute
        SectionCard("3. 扫描国服微信二维码") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = {
                        val opts = ScanOptions().apply {
                            setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                            setPrompt("请对准国服微信登录二维码")
                            setBeepEnabled(true)
                            setOrientationLocked(false)
                        }
                        cameraScanLauncher.launch(opts)
                    },
                    enabled = !isSyncing && !isLocked && saveData?.userData != null,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("摄像头扫码")
                }
                OutlinedButton(
                    onClick = { imagePickerLauncher.launch("image/*") },
                    enabled = !isSyncing && !isLocked && saveData?.userData != null,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("选二维码截图")
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = qrInput,
                onValueChange = { qrInput = it },
                label = { Text("或直接粘贴 SGWCMAID / 二维码链接") },
                enabled = !isSyncing && !isLocked,
                modifier = Modifier.fillMaxWidth(),
                maxLines = 2
            )
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = { startSync(qrInput) },
                enabled = !isSyncing && !isLocked && saveData?.userData != null && qrInput.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (isSyncing) "正在同步中..." else "拉取国服 → 合并 → 同步私服")
            }

            if (isSyncing || progressText.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(4.dp))
                Text(progressText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
        }

        // 4. Result Summary Card
        resultSummary?.let { summary ->
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (resultIsError) "同步异常" else "同步结果",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (resultIsError) Color.Red else Color(0xFF2E7D32)
                    )
                    Text(summary, style = MaterialTheme.typography.bodyMedium)
                    if (!resultIsError) {
                        OutlinedButton(onClick = onOpenDownload, modifier = Modifier.fillMaxWidth()) {
                            Text("前往『下载』页导出或再次上传")
                        }
                    }
                }
            }
        }
    }
}
