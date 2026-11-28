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
import dev.lily.app.settings.ModelVendor

/**
 * 向量化服务方选择器：抽屉 + 搜索。
 *
 * 和语音厂商一样，横排一排 chip 放不下——最后那个「自定义」会被挤出屏幕。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EmbeddingVendorPickerSheet(
    current: ModelVendor,
    onPick: (ModelVendor) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalLilyPalette.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var query by remember { mutableStateOf("") }

    val filtered = remember(query) {
        val keyword = query.trim().lowercase()
        ModelVendor.entries
            .filter { it.supportsEmbedding || it == ModelVendor.CUSTOM }
            .filter {
                keyword.isEmpty() ||
                    it.displayName.lowercase().contains(keyword) ||
                    it.name.lowercase().contains(keyword) ||
                    it.baseUrl.lowercase().contains(keyword)
            }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.bg,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = Space.page)) {
            Text(
                stringResource(R.string.models_embedding_sheet_title),
                style = MaterialTheme.typography.titleLarge,
                color = palette.ink,
                modifier = Modifier.padding(bottom = Space.md),
            )
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource(R.string.models_embedding_sheet_search)) },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                shape = RoundedCornerShape(Radius.md),
                modifier = Modifier.fillMaxWidth(),
            )
            LazyColumn(
                Modifier.fillMaxWidth().heightIn(max = 460.dp).padding(top = Space.md),
            ) {
                items(filtered, key = { it.name }) { vendor ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                onPick(vendor)
                                onDismiss()
                            }
                            .padding(vertical = Space.md),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                vendor.displayName,
                                style = MaterialTheme.typography.bodyLarge,
                                color = palette.ink,
                            )
                            Text(
                                vendor.baseUrl.ifBlank {
                                    stringResource(R.string.models_embedding_sheet_custom)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.ink2,
                            )
                        }
                        if (vendor == current) {
                            Icon(
                                Icons.Outlined.Check,
                                contentDescription = stringResource(R.string.models_vendor_selected),
                                tint = palette.accent,
                                modifier = Modifier.size(IconSize.lg),
                            )
                        }
                    }
                }
                if (filtered.isEmpty()) {
                    item(key = "empty") {
                        Text(
                            stringResource(R.string.models_embedding_sheet_none),
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.ink2,
                            modifier = Modifier.padding(vertical = Space.xl),
                        )
                    }
                }
            }
        }
    }
}

/** 向量化服务方的当前选择（做成一行入口，展开抽屉）。 */
@Composable
internal fun ModelVendorEntry(
    vendor: ModelVendor,
    onClick: () -> Unit,
) {
    val palette = LocalLilyPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .background(palette.surfaceLow, RoundedCornerShape(Radius.md))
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
                stringResource(R.string.models_embedding_sheet_switch),
                style = MaterialTheme.typography.bodyMedium,
                color = palette.ink2,
            )
        }
        Text("›", style = MaterialTheme.typography.headlineMedium, color = palette.ink2)
    }
}
