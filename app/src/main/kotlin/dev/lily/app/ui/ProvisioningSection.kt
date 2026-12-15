package dev.lily.app.ui

import androidx.compose.ui.Alignment
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material.icons.outlined.Check
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import dev.lily.api.ModelConfig
import dev.lily.api.ModelDirectory
import dev.lily.api.ModelRole
import dev.lily.llm.LlmCapabilities
import dev.lily.llm.TemperatureRule
import dev.lily.app.R
import dev.lily.app.settings.ArkCatalog
import dev.lily.app.settings.ModelRequestSettings
import dev.lily.app.settings.ModelVendor
import dev.lily.app.settings.ProvisioningMode
import dev.lily.app.settings.SettingsForm
import dev.lily.app.settings.VoiceVendor
import dev.lily.app.volc.ArkControlPlane
import dev.lily.app.volc.PriceBook
import dev.lily.app.volc.VolcCredential
import kotlinx.coroutines.launch
import java.io.File

@Composable
internal fun ProvisioningSection(
    mode: ProvisioningMode,
    onMode: (ProvisioningMode) -> Unit,
) {
    var sheet by remember { mutableStateOf(false) }
    val palette = LocalLilyPalette.current
    SettingsNote(stringResource(R.string.models_provisioning_hint))
    // 和其它服务方选择一样：一行入口 + 底部抽屉，形态统一。
    Row(
        Modifier
            .fillMaxWidth()
            .background(palette.surface2, RoundedCornerShape(Radius.md))
            .clickable { sheet = true }
            .padding(horizontal = Space.xl, vertical = Space.lg),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(
                    if (mode == ProvisioningMode.UNIFIED) {
                        R.string.models_provisioning_unified
                    } else {
                        R.string.models_provisioning_custom
                    },
                ),
                style = MaterialTheme.typography.headlineMedium,
                color = palette.ink,
            )
            Text(
                stringResource(
                    if (mode == ProvisioningMode.UNIFIED) {
                        R.string.models_provisioning_unified_hint
                    } else {
                        R.string.models_provisioning_custom_hint
                    },
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = palette.ink2,
            )
        }
        Text(stringResource(R.string.ui_auto_60ecbc7f40), style = MaterialTheme.typography.headlineMedium, color = palette.ink2)
    }
    if (sheet) {
        ProvisioningPickerSheet(
            current = mode,
            onPick = {
                onMode(it)
                sheet = false
            },
            onDismiss = { sheet = false },
        )
    }
}

/** 选接法的抽屉：两种，各带一句说明。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProvisioningPickerSheet(
    current: ProvisioningMode,
    onPick: (ProvisioningMode) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalLilyPalette.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    LilyModalSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.bg,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = Space.page)) {
            Text(
                stringResource(R.string.models_provisioning_sheet_title),
                style = MaterialTheme.typography.titleLarge,
                color = palette.ink,
                modifier = Modifier.padding(bottom = Space.lg),
            )
            ProvisioningMode.entries.forEach { mode ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onPick(mode) }
                        .padding(vertical = Space.lg),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(
                                if (mode == ProvisioningMode.UNIFIED) {
                                    R.string.models_provisioning_unified
                                } else {
                                    R.string.models_provisioning_custom
                                },
                            ),
                            style = MaterialTheme.typography.bodyLarge,
                            color = palette.ink,
                        )
                        Text(
                            stringResource(
                                if (mode == ProvisioningMode.UNIFIED) {
                                    R.string.models_provisioning_unified_hint
                                } else {
                                    R.string.models_provisioning_custom_hint
                                },
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.ink2,
                        )
                    }
                    if (mode == current) {
                        Icon(
                            Icons.Outlined.Check,
                            contentDescription = stringResource(R.string.models_vendor_selected),
                            tint = palette.accent,
                            modifier = Modifier.size(IconSize.lg),
                        )
                    }
                }
            }
        }
    }
}

/**
 * 一体化面板：一个服务方、一个 Key、几个模型。
 *
 * 结构是：先选服务方，填它的 Key，再挑模型——模型下面直接写着价格，
 * 选之前就知道大概要花多少钱。
 */
