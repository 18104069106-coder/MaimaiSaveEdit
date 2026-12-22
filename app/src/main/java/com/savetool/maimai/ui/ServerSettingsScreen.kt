package com.savetool.maimai.ui

import android.content.Context
import android.widget.Toast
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.savetool.maimai.logic.CnCabinetConfig
import com.savetool.maimai.logic.CnQrSyncManager
import com.savetool.maimai.logic.PrivateServerConfig
import com.savetool.maimai.logic.RinnetManager
import com.savetool.maimai.models.SaveData
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServerSettingsScreen(
    isLocked: Boolean,
    scannedAccessCode: String?,
    onReadNfcClick: () -> Unit,
    onPrivateSavePulled: (SaveData) -> Unit,
    onOpenCnSync: () -> Unit,
    onLog: (String, String) -> Unit
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("settings", Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()

    // National Server (国服机台) config
    var clientId by remember { mutableStateOf(prefs.getString("cn_client_id", "") ?: "") }
    var regionId by remember { mutableStateOf(prefs.getString("cn_region_id", "") ?: "") }
    var placeId by remember { mutableStateOf(prefs.getString("cn_place_id", "") ?: "") }
    var keychipId by remember { mutableStateOf(prefs.getString("cn_keychip_id", "") ?: "") }

    // Private Server (私服) config
    val initialPrivate = remember { RinnetManager.loadConfig(prefs) }
    var pullUrl by remember { mutableStateOf(initialPrivate.pullUrl) }
    var uploadUrl by remember { mutableStateOf(initialPrivate.uploadUrl) }
    var token by remember { mutableStateOf(initialPrivate.token) }
    var showToken by remember { mutableStateOf(false) }
    var accessCode by remember { mutableStateOf(initialPrivate.accessCode) }
    var customHeaderName by remember { mutableStateOf(initialPrivate.customHeaderName) }
    var customHeaderValue by remember { mutableStateOf(initialPrivate.customHeaderValue) }
    var showAdvancedHeader by remember {
        mutableStateOf(initialPrivate.customHeaderName.isNotBlank() || initialPrivate.customHeaderValue.isNotBlank())
    }
    var autoUpload by remember { mutableStateOf(initialPrivate.autoUpload) }

    var isTestingCn by remember { mutableStateOf(false) }
    var isPullingPrivate by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }

    LaunchedEffect(scannedAccessCode) {
        if (!scannedAccessCode.isNullOrBlank()) {
            accessCode = scannedAccessCode
        }
    }

    fun buildPrivateConfig(): PrivateServerConfig {
        return PrivateServerConfig(
            pullUrl = pullUrl.trim(),
            uploadUrl = uploadUrl.trim().ifEmpty { RinnetManager.DEFAULT_UPLOAD_URL },
            token = token.trim(),
            accessCode = accessCode.trim(),
            customHeaderName = customHeaderName.trim(),
            customHeaderValue = customHeaderValue.trim(),
            autoUpload = autoUpload
        )
    }

    fun saveAllSettings(showToast: Boolean = true) {
        CnQrSyncManager.saveConfig(prefs, clientId, regionId, placeId, keychipId)
        RinnetManager.saveConfig(prefs, buildPrivateConfig())
        if (showToast) {
            Toast.makeText(context, "服务器设置已保存", Toast.LENGTH_SHORT).show()
            onLog("服务器设置", "已保存国服机台与私服同步配置")
        }
    }

    val cnReady = CnCabinetConfig(
        clientId = clientId.trim(),
        regionId = regionId.trim().toIntOrNull() ?: 0,
        placeId = placeId.trim().toIntOrNull() ?: 0,
        keychipId = keychipId.trim()
    ).isValid()
    val privateReady = uploadUrl.trim().isNotEmpty()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Overview Status Banner
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("服务器配置状态", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                InfoRow("国服机台参数", if (cnReady) "已就绪" else "未填完")
                InfoRow("私服拉取接口", if (pullUrl.isNotBlank()) "已配置" else "未配置（可用本地导入）")
                InfoRow("私服上传接口", if (privateReady) "已配置" else "未配置")
            }
        }

        // Card 1: National Server Cabinet Settings
        SectionCard("1. 国服机台参数（扫码拉取国服存档）") {
            Text(
                "用于微信二维码换取国服 UserID 并以只读方式拉取成绩/收藏品后安全退登。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = clientId,
                onValueChange = { clientId = it },
                label = { Text("Client ID（机台序列号，如 A63E01...）") },
                singleLine = true,
                enabled = !isLocked,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = regionId,
                    onValueChange = { if (it.all { c -> c.isDigit() }) regionId = it },
                    label = { Text("Region ID") },
                    singleLine = true,
                    enabled = !isLocked,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = placeId,
                    onValueChange = { if (it.all { c -> c.isDigit() }) placeId = it },
                    label = { Text("Place ID") },
                    singleLine = true,
                    enabled = !isLocked,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = keychipId,
                onValueChange = { keychipId = it },
                label = { Text("Keychip ID（含连字符，如 A63E-01...）") },
                singleLine = true,
                enabled = !isLocked,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
            OutlinedButton(
                onClick = {
                    saveAllSettings(showToast = false)
                    isTestingCn = true
                    statusMessage = null
                    scope.launch {
                        try {
                            val res = CnQrSyncManager.pingCnServer(clientId)
                            statusIsError = false
                            statusMessage = "国服连通性测试成功：$res"
                            onLog("国服测试", "Ping 成功: $res")
                        } catch (e: Exception) {
                            statusIsError = true
                            statusMessage = "国服连通性测试失败：${e.message}"
                            onLog("国服测试失败", e.message ?: "未知错误")
                        } finally {
                            isTestingCn = false
                        }
                    }
                },
                enabled = !isTestingCn,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (isTestingCn) "正在测试国服连接..." else "测试国服连通性 (Ping)")
            }
        }

        // Card 2: Private Server Settings
        SectionCard("2. 私服服务器设置（拉取 / 同步上传）") {
            Text(
                "快捷预设：",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                FilterChip(
                    selected = uploadUrl.contains("naominet.live"),
                    onClick = {
                        pullUrl = RinnetManager.DEFAULT_PULL_URL
                        uploadUrl = RinnetManager.DEFAULT_UPLOAD_URL
                    },
                    label = { Text("RinNET 默认") }
                )
                FilterChip(
                    selected = !uploadUrl.contains("naominet.live"),
                    onClick = {
                        if (pullUrl == RinnetManager.DEFAULT_PULL_URL) pullUrl = ""
                        if (uploadUrl == RinnetManager.DEFAULT_UPLOAD_URL) uploadUrl = ""
                    },
                    label = { Text("自定义 / AquaDX / Artemis") }
                )
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = pullUrl,
                onValueChange = { pullUrl = it },
                label = { Text("私服拉取/导出接口 URL（支持 {accessCode}）") },
                placeholder = { Text("https://.../api/game/maimai2/export") },
                singleLine = true,
                enabled = !isLocked,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = uploadUrl,
                onValueChange = { uploadUrl = it },
                label = { Text("私服上传/导入接口 URL（支持 {accessCode}）") },
                placeholder = { Text("https://.../api/game/maimai2/import") },
                singleLine = true,
                enabled = !isLocked,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = token,
                onValueChange = { token = it },
                label = { Text("鉴权 Token（Bearer JWT / API Key，可选）") },
                singleLine = true,
                enabled = !isLocked,
                visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    TextButton(onClick = { showToken = !showToken }) {
                        Text(if (showToken) "隐藏" else "显示")
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = accessCode,
                    onValueChange = { if (it.all { c -> c.isDigit() } && it.length <= 20) accessCode = it },
                    label = { Text("私服卡号 AccessCode（20位，可选）") },
                    singleLine = true,
                    enabled = !isLocked,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(onClick = onReadNfcClick, enabled = !isLocked) {
                    Text("NFC读卡")
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("自定义鉴权请求头（可选）", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { showAdvancedHeader = !showAdvancedHeader }) {
                    Text(if (showAdvancedHeader) "收起" else "展开")
                }
            }
            if (showAdvancedHeader) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = customHeaderName,
                        onValueChange = { customHeaderName = it },
                        label = { Text("Header 名称") },
                        placeholder = { Text("如 X-API-Key") },
                        singleLine = true,
                        enabled = !isLocked,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = customHeaderValue,
                        onValueChange = { customHeaderValue = it },
                        label = { Text("Header 值") },
                        singleLine = true,
                        enabled = !isLocked,
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(6.dp))
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("合并完成后自动上传至私服", style = MaterialTheme.typography.bodyMedium)
                Switch(checked = autoUpload, onCheckedChange = { autoUpload = it }, enabled = !isLocked)
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = {
                    saveAllSettings(showToast = false)
                    val cfg = buildPrivateConfig()
                    isPullingPrivate = true
                    statusMessage = null
                    scope.launch {
                        try {
                            val pulled = RinnetManager.pullSaveData(cfg)
                            onPrivateSavePulled(pulled)
                            statusIsError = false
                            statusMessage = "私服存档拉取成功：${pulled.userData?.userName ?: "-"}（成绩 ${pulled.userMusicDetailList.size} 条，收藏品 ${pulled.userItemList.size} 项）"
                            onLog("拉取私服存档", statusMessage ?: "")
                            Toast.makeText(context, "私服存档已拉取并载入！", Toast.LENGTH_SHORT).show()
                        } catch (e: Exception) {
                            statusIsError = true
                            statusMessage = e.message ?: "拉取私服存档失败"
                            onLog("拉取私服失败", statusMessage ?: "")
                            Toast.makeText(context, statusMessage, Toast.LENGTH_LONG).show()
                        } finally {
                            isPullingPrivate = false
                        }
                    }
                },
                enabled = !isPullingPrivate && !isLocked && pullUrl.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (isPullingPrivate) "正在拉取私服存档..." else "测试并立即拉取私服存档")
            }
        }

        // Action Buttons
        Button(
            onClick = { saveAllSettings(showToast = true) },
            enabled = !isLocked,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("保存全部服务器设置")
        }

        OutlinedButton(
            onClick = {
                saveAllSettings(showToast = false)
                onOpenCnSync()
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("前往『国服同步』拉取 · 合并 · 同步")
        }

        statusMessage?.let { msg ->
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        if (statusIsError) "提示 / 错误" else "测试结果",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (statusIsError) Color.Red else Color(0xFF2E7D32)
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(msg, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}
