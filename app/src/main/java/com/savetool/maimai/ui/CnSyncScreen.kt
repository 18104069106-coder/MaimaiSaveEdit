package com.savetool.maimai.ui

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.google.gson.GsonBuilder
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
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
    onOpenServerSettings: () -> Unit,
    onLoadLocalMain: () -> Unit,
    onOpenDownload: () -> Unit,
    onPrivateSavePulled: (SaveData) -> Unit,
    onMergedUpdated: (SaveData) -> Unit,
    onLog: (String, String) -> Unit
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("settings", Context.MODE_PRIVATE) }
    val gson = remember { GsonBuilder().serializeNulls().create() }
    val scope = rememberCoroutineScope()

    val cnCfg = CnQrSyncManager.loadConfig(prefs)
    val privateCfg = RinnetManager.loadConfig(prefs)

    var qrInput by remember { mutableStateOf("") }
    var isSyncing by remember { mutableStateOf(false) }
    var isPullingPrivate by remember { mutableStateOf(false) }
    var progressText by remember { mutableStateOf("") }
    var resultSummary by remember { mutableStateOf<String?>(null) }
    var resultIsError by remember { mutableStateOf(false) }

    val canAutoPullPrivate = saveData?.userData != null || privateCfg.hasPullUrl()

    fun pullPrivateOnly() {
        val cfg = RinnetManager.loadConfig(prefs)
        if (!cfg.hasPullUrl()) {
            Toast.makeText(context, "请先在『服务器设置』填写私服拉取接口 URL", Toast.LENGTH_LONG).show()
            onOpenServerSettings()
            return
        }
        isPullingPrivate = true
        progressText = "正在从私服拉取最新存档..."
        scope.launch {
            try {
                val pulled = RinnetManager.pullSaveData(cfg)
                onPrivateSavePulled(pulled)
                onLog("拉取私服存档", "玩家: ${pulled.userData?.userName}, 成绩: ${pulled.userMusicDetailList.size}, 物品: ${pulled.userItemList.size}")
                Toast.makeText(context, "私服存档拉取成功！", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                val msg = e.message ?: "拉取失败"
                onLog("拉取私服失败", msg)
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            } finally {
                isPullingPrivate = false
                progressText = ""
            }
        }
    }

    fun startSync(rawQr: String) {
        val currentCnCfg = CnQrSyncManager.loadConfig(prefs)
        val currentPrivateCfg = RinnetManager.loadConfig(prefs)

        if (!currentCnCfg.isValid()) {
            Toast.makeText(context, "请先在『服务器设置』填完国服机台参数", Toast.LENGTH_LONG).show()
            onOpenServerSettings()
            return
        }
        if ((saveData == null || saveData.userData == null) && !currentPrivateCfg.hasPullUrl()) {
            Toast.makeText(context, "请先配置私服拉取接口或导入本地私服存档", Toast.LENGTH_LONG).show()
            return
        }
        val normalized = CnQrSyncManager.normalizeQr(rawQr)
        if (normalized == null) {
            Toast.makeText(context, "未识别到有效的国服 84 位 SGWCMAID 二维码", Toast.LENGTH_LONG).show()
            return
        }

        isSyncing = true
        resultIsError = false
        resultSummary = null
        progressText = "准备开始同步..."

        scope.launch {
            try {
                // Step 1: Ensure private server base save is loaded (auto-pull if not loaded)
                val target: SaveData = if (saveData?.userData != null) {
                    saveData
                } else {
                    progressText = "正在从私服拉取当前存档..."
                    val pulled = RinnetManager.pullSaveData(currentPrivateCfg)
                    onPrivateSavePulled(pulled)
                    pulled
                }

                // Backup original private save before mutating
                withContext(Dispatchers.IO) {
                    prefs.edit().putString("rinnet_backup_before_cn_sync", gson.toJson(target)).apply()
                }

                // Step 2: Pull National Server save via WeChat QR (read-only + verified logout)
                val pullResult = CnQrSyncManager.pullCnSave(normalized, currentCnCfg) { msg ->
                    scope.launch(Dispatchers.Main) { progressText = msg }
                }

                // Step 3: Merge into private save
                progressText = "正在合并国服与私服数据（保留基础信息）..."
                val summary = withContext(Dispatchers.Default) {
                    SaveManager.mergeWithSummary(target, pullResult.saveData)
                }
                onMergedUpdated(target)

                // Step 4: Upload merged save to private server if enabled
                var uploadStatus = "未启用自动上传（可前往『下载』页导出或手动上传）"
                if (currentPrivateCfg.autoUpload) {
                    if (!currentPrivateCfg.hasUploadUrl()) {
                        uploadStatus = "合并完成，但未配置私服上传接口（请前往『服务器设置』填写）"
                    } else if (currentPrivateCfg.token.isBlank() && currentPrivateCfg.uploadUrl == RinnetManager.DEFAULT_UPLOAD_URL) {
                        uploadStatus = "合并完成，但未填写 RinNET Token（请前往『服务器设置』填写后再上传）"
                    } else {
                        progressText = "正在上传合并后的存档至私服..."
                        val mergedJson = withContext(Dispatchers.Default) { gson.toJson(target) }
                        RinnetManager.uploadSaveData(currentPrivateCfg, mergedJson)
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
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { pullPrivateOnly() },
                        enabled = !isPullingPrivate && !isSyncing && !isLocked && privateCfg.hasPullUrl(),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(if (isPullingPrivate) "拉取中..." else "重新拉取私服")
                    }
                    OutlinedButton(
                        onClick = onLoadLocalMain,
                        enabled = !isSyncing && !isLocked,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("导入本地 JSON")
                    }
                }
            } else {
                Text(
                    if (privateCfg.hasPullUrl()) {
                        "尚未载入私服存档（扫码时将自动从私服拉取，也可手动先拉取或导入本地 JSON）："
                    } else {
                        "尚未载入私服主存档，请先在『服务器设置』配置拉取接口，或导入本地 JSON："
                    },
                    color = if (privateCfg.hasPullUrl()) MaterialTheme.colorScheme.onSurfaceVariant else Color.Red,
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = { pullPrivateOnly() },
                        enabled = !isPullingPrivate && !isSyncing && !isLocked,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(if (isPullingPrivate) "拉取中..." else "从私服拉取存档")
                    }
                    OutlinedButton(
                        onClick = onLoadLocalMain,
                        enabled = !isSyncing && !isLocked,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("导入本地 JSON")
                    }
                }
            }
        }

        // 2. Server Configuration Summary Card
        SectionCard("2. 当前服务器配置") {
            InfoRow(
                "国服机台",
                if (cnCfg.isValid()) "${cnCfg.clientId} (R:${cnCfg.regionId}/P:${cnCfg.placeId})" else "未配置"
            )
            InfoRow("私服拉取", if (privateCfg.hasPullUrl()) "已配置" else "未配置")
            InfoRow(
                "私服上传",
                if (privateCfg.autoUpload) (if (privateCfg.hasUploadUrl()) "自动上传已开启" else "未配置地址") else "仅本地合并"
            )
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onOpenServerSettings, modifier = Modifier.fillMaxWidth()) {
                Text("前往『服务器设置』修改参数")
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
                    enabled = !isSyncing && !isLocked && canAutoPullPrivate,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("摄像头扫码")
                }
                OutlinedButton(
                    onClick = { imagePickerLauncher.launch("image/*") },
                    enabled = !isSyncing && !isLocked && canAutoPullPrivate,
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
                enabled = !isSyncing && !isLocked && canAutoPullPrivate && qrInput.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (isSyncing) "正在同步中..." else "拉取 → 合并 → 同步私服")
            }

            if (isSyncing || isPullingPrivate || progressText.isNotBlank()) {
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
