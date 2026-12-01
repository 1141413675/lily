package dev.lily.app.ui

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
import androidx.compose.material.icons.filled.Check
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.lily.app.R
import dev.lily.app.settings.ArkCatalog
import dev.lily.app.settings.ArkModel
import dev.lily.app.settings.ModelPurpose

/**
 * 模型选择器：底部抽屉 + 搜索框。
 *
 * 不用下拉菜单的理由（DESIGN.md §7）：模型有二十来个，
 * `DropdownMenu` 既长又难找，在 Android 上还会被窗口高度裁掉一半。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ModelPickerSheet(
    purpose: ModelPurpose,
    current: String,
    models: List<ArkModel>,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalLilyPalette.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var query by remember { mutableStateOf("") }

    val filtered = remember(query, models) {
        val keyword = query.trim().lowercase()
        if (keyword.isEmpty()) models else models.filter {
            it.id.lowercase().contains(keyword) || it.displayName.lowercase().contains(keyword)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.bg,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = Space.page)) {
            Text(
                stringResource(R.string.models_model_sheet_title),
                style = MaterialTheme.typography.titleLarge,
                color = palette.ink,
                modifier = Modifier.padding(bottom = Space.md),
            )
            LilyTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource(R.string.models_model_search_hint)) },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            LazyColumn(
                Modifier.fillMaxWidth().heightIn(max = SizeTokens.sheetMaxHeight).padding(top = Space.sm),
                verticalArrangement = Arrangement.spacedBy(Space.xs),
            ) {
                items(filtered, key = { it.id }) { model ->
                    ModelPickerRow(
                        model = model,
                        purpose = purpose,
                        selected = model.id == current,
                        onClick = {
                            onPick(model.id)
                            onDismiss()
                        },
                    )
                }
                if (filtered.isEmpty()) {
                    item {
                        Text(
                            stringResource(R.string.models_model_sheet_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.ink2,
                            modifier = Modifier.padding(vertical = Space.lg),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelPickerRow(
    model: ArkModel,
    purpose: ModelPurpose,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalLilyPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = SizeTokens.rowSingle)
            .clickable(onClick = onClick)
            .padding(vertical = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                model.displayName,
                style = MaterialTheme.typography.bodyLarge,
                color = palette.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val detail = buildString {
                // 抽屉里也用短价格：完整那句太长，会被截断成「百万 toke」。
                if (model.priceShortText.isNotBlank()) append(model.priceShortText)
                // 这一项能不能干这个用途，说清楚，别让用户自己猜。
                if (purpose == ModelPurpose.OPERATOR && !model.vision) {
                    if (isNotEmpty()) append(" · ")
                    append(stringResource(R.string.models_ark_text_only))
                }
            }
            if (detail.isNotBlank()) {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.ink2,
                )
            }
        }
        if (selected) {
            Icon(
                Icons.Filled.Check,
                contentDescription = null,
                tint = palette.accent,
                modifier = Modifier.size(IconSize.lg),
            )
        }
    }
}


/**
 * 朗读版本的选择：只有 2.0 / 3.0 两代，同样用抽屉而不是下拉菜单，
 * 免得点了就跳成第一个选项。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VoiceVersionSheet(
    current: String,
    choices: List<String>,
    labelOf: (String) -> String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalLilyPalette.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.bg,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = Space.page)) {
            Text(
                stringResource(R.string.models_model_sheet_title),
                style = MaterialTheme.typography.titleLarge,
                color = palette.ink,
                modifier = Modifier.padding(bottom = Space.md),
            )
            choices.forEach { choice ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = SizeTokens.rowSingle)
                        .clickable {
                            onPick(choice)
                            onDismiss()
                        }
                        .padding(vertical = Space.sm),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.md),
                ) {
                    Text(
                        labelOf(choice),
                        style = MaterialTheme.typography.bodyLarge,
                        color = palette.ink,
                        modifier = Modifier.weight(1f),
                    )
                    if (choice == current) {
                        Icon(
                            Icons.Filled.Check,
                            contentDescription = null,
                            tint = palette.accent,
                            modifier = Modifier.size(IconSize.lg),
                        )
                    }
                }
            }
        }
    }
}
