package dev.lily.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.lily.app.R
import dev.lily.app.settings.ModelVendor
import dev.lily.app.settings.VendorKind

/**
 * 厂商选择器：先分组，再搜索。
 *
 * 厂商有二十多家，按「自家模型厂商 / 聚合平台 / 本机与自建」分组放在卡片里。
 * 一体化模式展示这一家实际会被接管的能力；自定义模式仍展示接口地址，
 * 避免把“整包不接管语音/生图”误读成“这家厂商没有语音/生图”。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VendorPickerSheet(
    current: ModelVendor,
    onPick: (ModelVendor) -> Unit,
    onDismiss: () -> Unit,
    unified: Boolean = false,
) {
    val palette = LocalLilyPalette.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var query by remember { mutableStateOf("") }

    val grouped = remember(query) {
        val keyword = query.trim().lowercase()
        val filtered = if (keyword.isEmpty()) {
            ModelVendor.entries
        } else {
            ModelVendor.entries.filter {
                it.displayName.lowercase().contains(keyword) ||
                    it.name.lowercase().contains(keyword) ||
                    it.baseUrl.lowercase().contains(keyword)
            }
        }
        filtered.groupBy { it.kind }
            .toList()
            .sortedBy { (_, list) -> list.first().kindOrder }
    }

    LilyModalSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.bg,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = Space.page)) {
            Text(
                stringResource(R.string.models_vendor_sheet_title),
                style = MaterialTheme.typography.titleLarge,
                color = palette.ink,
                modifier = Modifier.padding(bottom = Space.lg),
            )
            LilyTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource(R.string.models_vendor_search_hint)) },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (unified) {
                SettingsNote(stringResource(R.string.models_vendor_unified_capability_hint))
            }
            LazyColumn(
                Modifier.fillMaxWidth().heightIn(max = SizeTokens.sheetMaxHeight).padding(top = Space.sm),
                verticalArrangement = Arrangement.spacedBy(Space.lg),
            ) {
                grouped.forEach { (kind, vendors) ->
                    item(key = "head-${kind.name}") {
                        Text(
                            stringResource(kindLabel(kind)),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.ink2,
                            modifier = Modifier.padding(top = Space.sm, bottom = Space.xs),
                        )
                    }
                    item(key = "group-${kind.name}") {
                        LilyCard {
                            vendors.forEachIndexed { index, vendor ->
                                VendorRow(
                                    vendor = vendor,
                                    selected = vendor == current,
                                    unified = unified,
                                    onClick = {
                                        onPick(vendor)
                                        onDismiss()
                                    },
                                )
                                if (index < vendors.lastIndex) {
                                    HorizontalDivider(
                                        thickness = SizeTokens.hairline,
                                        color = palette.line,
                                        modifier = Modifier.padding(start = Space.xl),
                                    )
                                }
                            }
                        }
                    }
                }
                if (grouped.isEmpty()) {
                    item(key = "empty") {
                        Text(
                            stringResource(R.string.models_vendor_none),
                            style = MaterialTheme.typography.bodyLarge,
                            color = palette.ink2,
                            modifier = Modifier.padding(vertical = Space.page),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VendorRow(
    vendor: ModelVendor,
    selected: Boolean,
    unified: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalLilyPalette.current
    val detail = if (unified) {
        vendor.unifiedCapabilityLabels(
            chat = stringResource(R.string.models_vendor_capability_chat),
            voice = stringResource(R.string.models_vendor_capability_voice),
            image = stringResource(R.string.models_vendor_capability_image),
        ).joinToString(" · ")
    } else {
        vendor.baseUrl
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
            .clickable(onClick = onClick)
            .heightIn(min = SizeTokens.rowDouble)
            .padding(horizontal = Space.xl, vertical = Space.lg),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                vendor.displayName,
                style = MaterialTheme.typography.bodyLarge,
                color = palette.ink,
            )
            if (detail.isNotBlank()) {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.ink3,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        if (selected) {
            Icon(
                Icons.Filled.Check,
                contentDescription = stringResource(R.string.models_vendor_selected),
                tint = palette.accent,
                modifier = Modifier.size(IconSize.lg),
            )
        }
    }
}

/** 分组标题：说清这一段里的服务方有什么区别。 */
private fun kindLabel(kind: VendorKind): Int = when (kind) {
    VendorKind.SELF -> R.string.models_vendor_group_self
    VendorKind.AGGREGATOR -> R.string.models_vendor_group_aggregator
    VendorKind.LOCAL -> R.string.models_vendor_group_local
}

/** 选中态的浅紫底，用在只读的状态条上。 */
@Composable
internal fun SelectedChip(text: String) {
    val palette = LocalLilyPalette.current
    Box(
        Modifier
            .background(
                color = palette.accentSoft,
                shape = RoundedCornerShape(Radius.pill),
            )
            .padding(horizontal = Space.lg, vertical = Space.xs),
    ) {
        Text(text, style = MaterialTheme.typography.bodySmall, color = palette.accentOnSoft)
    }
}
