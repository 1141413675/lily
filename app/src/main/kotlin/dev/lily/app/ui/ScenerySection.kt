package dev.lily.app.ui
import androidx.compose.ui.res.stringResource
import dev.lily.app.R

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import dev.lily.app.media.SceneryStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 生活分享图库：导入、按地点打标签、删除。只存本机；图库为空时聊天侧静默跳过。
 * 设计稿暂无这一屏，按设置页现有区块样式实现（见报告）。
 */
@Composable
internal fun ScenerySection(store: dev.lily.app.media.SceneryStore, name: String = "角色") {
    val palette = LocalLilyPalette.current
    val items by store.items.collectAsStateWithLifecycle()
    val city by store.city.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var place by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<SceneryStore.Scenery?>(null) }
    // 删除不可恢复：先确认再删。
    var pendingRemove by remember { mutableStateOf<SceneryStore.Scenery?>(null) }
    // 默认收起：空库时不主动提示用户去添加图片或写标签。
    var open by remember { mutableStateOf(false) }

    fun copyToCache(uri: Uri): File? = try {
        val temp = File(context.cacheDir, "scenery-${System.currentTimeMillis()}-${(0..999).random()}")
        context.contentResolver.openInputStream(uri)?.use { input -> temp.outputStream().use { input.copyTo(it) } }
        temp.takeIf { it.length() > 0 }
    } catch (e: Exception) {
        null
    }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            uris.forEach { uri ->
                val temp = copyToCache(uri) ?: return@forEach
                store.add(temp, place)
                temp.delete()
            }
            withContext(Dispatchers.Main) {
                Toast.makeText(context, "放进来了 ${uris.size} 张", Toast.LENGTH_SHORT).show()
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        Row(
            Modifier.fillMaxWidth().tapTarget().clickable { open = !open },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.ui_auto_eab52b3026), Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
            Text(
                if (items.isEmpty()) "未使用" else "${items.size} 张",
                style = MaterialTheme.typography.bodyMedium,
                color = LocalLilyPalette.current.ink2,
            )
            Icon(
                if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                contentDescription = null,
                tint = LocalLilyPalette.current.ink2,
                modifier = Modifier.size(IconSize.md),
            )
        }
        if (open || items.isNotEmpty()) {
        Text(
            "只在没有 Key 或生成失败时兜底，平时不会用到；空着也没关系。",
            style = MaterialTheme.typography.bodyMedium,
            color = LocalLilyPalette.current.ink2,
        )
        LilyTextField(
            value = place,
            onValueChange = { place = it },
            label = { Text(stringResource(R.string.ui_auto_e9e0a3f4e5)) },
            singleLine = true,
                modifier = Modifier.fillMaxWidth(),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            LilyButton(
                onClick = { importer.launch("image/*") },
                text = stringResource(R.string.ui_auto_55d5580e8f),
            )
            Text(
                if (items.isEmpty()) "" else "${items.size} 张 · ${store.places().size} 个地点",
                style = MaterialTheme.typography.bodyMedium,
                color = LocalLilyPalette.current.ink2,
                modifier = Modifier.padding(start = Space.lg),
            )
        }
        LilyTextField(
            value = city,
            onValueChange = { store.setCity(it) },
            label = { Text(stringResource(R.string.city_label, name)) },
            singleLine = true,
                modifier = Modifier.fillMaxWidth(),
        )
        if (items.isNotEmpty()) {
            items.forEach { s ->
                // §5：卡片走 LilyCard（surfaceLow 底 + Radius.lg + 暗色内高光）。
                Surface(
                    onClick = { editing = s },
                    shape = RoundedCornerShape(Radius.lg),
                    color = palette.surface2,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(Modifier.padding(start = Space.lg, end = Space.xs, top = Space.sm, bottom = Space.sm), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(44.dp).clip(RoundedCornerShape(Radius.sm))
                                .background(MaterialTheme.colorScheme.surfaceContainerLow),
                        ) {
                            // 44dp 的缩略图让 Coil 按格子尺寸解码，不读整张原图。
                            AsyncImage(
                                model = File(s.file),
                                contentDescription = s.place,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        Column(Modifier.weight(1f).padding(horizontal = Space.lg)) {
                            Text(s.place.ifBlank { "未标地点" }, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(
                                "点一下改地点或删除",
                                style = MaterialTheme.typography.bodyMedium,
                                color = LocalLilyPalette.current.ink2,
                            )
                        }
                        IconButton(onClick = { pendingRemove = s }) {
                            Icon(
                                Icons.Outlined.Delete,
                                "删除这张图",
                                tint = LocalLilyPalette.current.ink2,
                                modifier = Modifier.size(IconSize.md),
                            )
                        }
                    }
                }
            }
        }
        Text(
            "只存本机，不联网；删除只影响本机图库。",
            style = MaterialTheme.typography.bodyMedium,
            color = LocalLilyPalette.current.ink2,
        )
        }
    }

    pendingRemove?.let { s ->
        ConfirmDangerDialog(
            title = "删掉这张图？",
            text = "删掉就找不回来了，聊天里引用过它的动态也会失效。",
            onConfirm = { store.remove(s.id) },
            onDismiss = { pendingRemove = null },
        )
    }

    editing?.let { s ->
        LilyInputDialog(
            title = "这张图的地点",
            initial = s.place,
            hint = "地点标签",
            onDismiss = { editing = null },
            onConfirm = { place ->
                store.setPlace(s.id, place)
                editing = null
            },
            dismiss = {
                TextButton(onClick = {
                    store.remove(s.id)
                    editing = null
                }) { Text(stringResource(R.string.ui_auto_3755f56f2f), color = MaterialTheme.colorScheme.error) }
            },
        )
    }
}
