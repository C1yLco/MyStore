package com.looker.droidify.compose.appList

import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.graphics.drawable.toBitmap
import com.looker.droidify.R
import android.content.Context
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.looker.droidify.data.encryption.sha256Hex
import com.looker.droidify.utility.common.cache.Cache
import com.looker.droidify.utility.common.extension.installedWithDifferentSignature
import com.looker.droidify.utility.common.extension.isVersionDowngrade
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val APK_TYPE = "application/vnd.android.package-archive"
private val catalogueName = Regex("[0-9a-fA-F]{64}\\.apk")

private data class DownloadedApk(
    val file: File,
    val pkg: String,
    val label: String,
    val version: String,
    val size: Long,
    val modified: Long,
) {
    var icon: ImageBitmap? = null
}

@Suppress("DEPRECATION")
private fun Context.describeApk(file: File, withIcon: Boolean = false): DownloadedApk? {
    val modified = file.lastModified()
    val info = packageManager.getPackageArchiveInfo(file.path, 0) ?: return null
    val label = info.applicationInfo?.let {
        it.sourceDir = file.path
        it.publicSourceDir = file.path
        runCatching { it.loadLabel(packageManager).toString() }.getOrNull()
    }
    return DownloadedApk(
        file, info.packageName, label ?: info.packageName, info.versionName.orEmpty(), file.length(), modified,
    ).also { entry ->
        if (withIcon) entry.icon = runCatching {
            info.applicationInfo?.loadIcon(packageManager)?.toBitmap(108, 108)?.asImageBitmap()
        }.getOrNull()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DownloadedApksDialog(
    onInstall: suspend (String, String) -> Unit,
    recover: suspend () -> Unit,
    installing: (String) -> Boolean,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var downloads by remember { mutableStateOf<List<DownloadedApk>?>(null) }
    var exporting by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<DownloadedApk?>(null) }
    var busy by remember { mutableStateOf(false) }
    fun message(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    fun perform(action: suspend () -> Unit) {
        busy = true
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message("操作失败，请检查文件是否仍在或重新下载")
            } finally {
                busy = false
            }
        }
    }
    LaunchedEffect(context) {
        runCatching { recover() }
        downloads = withContext(Dispatchers.IO) {
            Cache.downloadedApks(context).mapNotNull { runCatching { context.describeApk(it, withIcon = true) }.getOrNull() }
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(APK_TYPE)) { uri ->
        val name = exporting
        exporting = null
        if (uri != null && name != null) perform {
            withContext(Dispatchers.IO) {
                Cache.getReleaseFile(context, name).inputStream().use { input ->
                    checkNotNull(context.contentResolver.openOutputStream(uri)).use { output -> input.copyTo(output) }
                }
            }
            message("APK 已保存")
        }
    }
    deleting?.let { apk ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("删除安装包？") },
            text = { Text("${apk.label} ${apk.version}\n仅删除缓存，不会卸载应用或删除另存的文件。") },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("取消") } },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    perform {
                        if (installing(apk.pkg)) {
                            message("正在安装，请稍后再试")
                        } else {
                            val removed = withContext(Dispatchers.IO) {
                                Cache.deleteSnapshot(apk.file, apk.modified, apk.size)
                            }
                            if (removed) downloads = downloads.orEmpty() - apk
                            else message("删除失败或文件已变更，请重新打开列表")
                        }
                    }
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
        )
    }
    ModalBottomSheet(
        onDismissRequest = { if (!busy) onClose() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        val entries = downloads
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
            Text(stringResource(R.string.store_downloads), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(
                when {
                    busy -> "处理中…"
                    entries == null -> "正在读取…"
                    entries.isEmpty() -> "暂无安装包，下载完成后会显示在这里"
                    else -> "${entries.size} 个安装包 · ${Formatter.formatFileSize(context, entries.sumOf { it.size })} · 临时缓存"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 16.dp),
            )
            LazyColumn(
                modifier = Modifier.heightIn(max = 560.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(entries.orEmpty(), key = { it.file.name }) { apk ->
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface,
                    ) {
                        Column(Modifier.fillMaxWidth().padding(14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                val icon = apk.icon
                                if (icon != null) Image(icon, null, Modifier.size(48.dp))
                                else Icon(painterResource(R.drawable.ic_apk_install), null, Modifier.size(48.dp))
                                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                    Text(apk.label, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(apk.pkg, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                IconButton(enabled = !busy, onClick = { deleting = apk }) {
                                    Icon(painterResource(R.drawable.ic_delete), "删除安装包", tint = MaterialTheme.colorScheme.error)
                                }
                            }
                            Row(
                                modifier = Modifier.padding(top = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(apk.version.ifBlank { "未知版本" }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(Formatter.formatFileSize(context, apk.size), style = MaterialTheme.typography.labelMedium)
                                }
                                TextButton(enabled = !busy, onClick = {
                                    exporting = apk.file.name
                                    runCatching { save.launch("${apk.pkg}.apk") }
                                        .onFailure { exporting = null; message("无法打开文件选择器") }
                                }) { Text("另存为") }
                                FilledTonalButton(enabled = !busy, onClick = {
                                    perform {
                                        val allowed = withContext(Dispatchers.IO) {
                                            val pm = context.packageManager
                                            val file = apk.file
                                            context.describeApk(file) == apk &&
                                                (!catalogueName.matches(file.name) ||
                                                    file.sha256Hex().equals(file.nameWithoutExtension, true)) &&
                                                !pm.installedWithDifferentSignature(apk.pkg, file) &&
                                                !pm.isVersionDowngrade(apk.pkg, file)
                                        }
                                        if (allowed) {
                                            onInstall(apk.pkg, apk.file.name)
                                            onClose()
                                        } else message("文件已变更、签名不匹配或版本过低，无法安装")
                                    }
                                }) { Text("安装") }
                            }
                        }
                    }
                }
            }
        }
    }
}
