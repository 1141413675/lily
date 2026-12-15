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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import dev.lily.app.R
import dev.lily.app.settings.VoiceVendor

/**
 * 语音服务方选择器：抽屉 + 搜索。
 *
 * 语音厂商已经七家，横排一行放不下——后面几家会被挤出屏幕，点不到。
 * 这里和「模型厂商选择器」用同一种做法：底部抽屉，顶部搜索框，下面分组列开。
 *
 * 分组只有两组：能朗读的、也能识别的。豆包 3.0 只有朗读；
 * 其它家大多两家都能做。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VoiceVendorPickerSheet(
    current: VoiceVendor,
    onPick: (VoiceVendor) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalLilyPalette.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var query by remember { mutableStateOf("") }

    val filtered = remember(query) {
        val keyword = query.trim().lowercase()
        if (keyword.isEmpty()) {
            VoiceVendor.entries.toList()
        } else {
            VoiceVendor.entries.filter {
                it.displayName.lowercase().contains(keyword) ||
                    it.name.lowercase().contains(keyword) ||
                    it.keyHint.lowercase().contains(keyword)
            }
        }
    }
    val (both, ttsOnly, asrOnly) = groupVoiceVendors(filtered)

    LilyModalSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.bg,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = Space.page)) {
            Text(
                stringResource(R.string.models_voice_sheet_title),
                style = MaterialTheme.typography.titleLarge,
                color = palette.ink,
                modifier = Modifier.padding(bottom = Space.lg),
            )
            LilyTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource(R.string.models_voice_sheet_search)) },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                modifier = Modifier.fillMaxWidth(),
            )
            LazyColumn(
                Modifier.fillMaxWidth().heightIn(max = SizeTokens.sheetMaxHeight).padding(top = Space.lg),
            ) {
                if (both.isNotEmpty()) {
                    item(key = "head-both") {
                        Text(
                            stringResource(R.string.models_voice_sheet_group_both),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.ink2,
                            modifier = Modifier.padding(top = Space.lg, bottom = Space.sm),
                        )
                    }
                    items(both, key = { it.name }) { vendor ->
                        VoiceVendorRow(
                            vendor = vendor,
                            selected = vendor == current,
                            onClick = {
                                onPick(vendor)
                                onDismiss()
                            },
                        )
                    }
                }
                if (ttsOnly.isNotEmpty()) {
                    item(key = "head-tts") {
                        Text(
                            stringResource(R.string.models_voice_sheet_group_tts),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.ink2,
                            modifier = Modifier.padding(top = Space.lg, bottom = Space.sm),
                        )
                    }
                    items(ttsOnly, key = { it.name }) { vendor ->
                        VoiceVendorRow(
                            vendor = vendor,
                            selected = vendor == current,
                            onClick = {
                                onPick(vendor)
                                onDismiss()
                            },
                        )
                    }
                }
                if (asrOnly.isNotEmpty()) {
                    item(key = "head-asr") {
                        Text(
                            stringResource(R.string.models_voice_sheet_group_asr),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.ink2,
                            modifier = Modifier.padding(top = Space.lg, bottom = Space.sm),
                        )
                    }
                    items(asrOnly, key = { it.name }) { vendor ->
                        VoiceVendorRow(
                            vendor = vendor,
                            selected = vendor == current,
                            onClick = {
                                onPick(vendor)
                                onDismiss()
                            },
                        )
                    }
                }
                if (filtered.isEmpty()) {
                    item(key = "empty") {
                        Text(
                            stringResource(R.string.models_voice_sheet_none),
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.ink2,
                            modifier = Modifier.padding(vertical = Space.xl),
                        )
                    }
                }
            }
            Text(
                stringResource(R.string.models_voice_sheet_no_fallback),
                style = MaterialTheme.typography.bodySmall,
                color = palette.ink3,
                modifier = Modifier.padding(top = Space.lg, bottom = Space.xl),
            )
        }
    }
}

/** 一行服务方：名字 + 能力说明，选中的打勾。 */
@Composable
private fun VoiceVendorRow(
    vendor: VoiceVendor,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalLilyPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = Space.lg),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                vendor.displayName,
                style = MaterialTheme.typography.bodyLarge,
                color = palette.ink,
            )
            Text(
                stringResource(
                    if (vendor.supportsTts && vendor.supportsAsr) {
                        R.string.models_voice_sheet_cap_both
                    } else {
                        R.string.models_voice_sheet_cap_tts
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
                color = palette.ink2,
            )
        }
        if (selected) {
            Icon(
                Icons.Outlined.Check,
                contentDescription = stringResource(R.string.models_vendor_selected),
                tint = palette.accent,
                modifier = Modifier.size(IconSize.lg),
            )
        }
    }
}

/** 语音厂商的当前选择（做成一行可点的入口，展开抽屉）。 */
@Composable
internal fun VoiceVendorEntry(
    vendor: VoiceVendor,
    onClick: () -> Unit,
) {
    val palette = LocalLilyPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .background(palette.surface2, RoundedCornerShape(Radius.md))
            .clickable(onClick = onClick)
            .padding(horizontal = Space.xl, vertical = Space.lg),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                vendor.displayName,
                style = MaterialTheme.typography.headlineMedium,
                color = palette.ink,
            )
            Text(
                stringResource(R.string.models_voice_sheet_switch),
                style = MaterialTheme.typography.bodyMedium,
                color = palette.ink2,
            )
        }
        Text(stringResource(R.string.ui_auto_60ecbc7f40), style = MaterialTheme.typography.headlineMedium, color = palette.ink2)
    }
}


/**
 * 按能力把服务方分成三组：都能做 / 只能朗读 / 只能识别。
 *
 * 之前把「只能朗读」也放进了「都行」那组，组标题跟内容对不上——
 * 用户会以为豆包 3.0、MiniMax 这些也能做识别。
 */
internal fun groupVoiceVendors(
    vendors: List<VoiceVendor>,
): Triple<List<VoiceVendor>, List<VoiceVendor>, List<VoiceVendor>> {
    val both = vendors.filter { it.supportsTts && it.supportsAsr }
    val ttsOnly = vendors.filter { it.supportsTts && !it.supportsAsr }
    val asrOnly = vendors.filter { !it.supportsTts && it.supportsAsr }
    return Triple(both, ttsOnly, asrOnly)
}
