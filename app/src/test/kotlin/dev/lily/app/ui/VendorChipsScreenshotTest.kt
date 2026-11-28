package dev.lily.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import dev.lily.app.appearance.ThemeMode
import dev.lily.app.settings.ModelVendor
import dev.lily.app.settings.VoiceVendor
import org.junit.Rule
import org.junit.Test

/**
 * 厂商选择按钮的排布。
 *
 * 语音厂商有 7 家，横排必然放不下——`Row` 不换行也不滚动，
 * 后面的厂商会被挤出屏幕，**根本点不到**。这张基线就是盯这个的。
 */
class VendorChipsScreenshotTest {
    @get:Rule
    val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig(
            screenWidth = 390,
            screenHeight = 844,
            density = com.android.resources.Density.MEDIUM,
            softButtons = false,
        ),
        showSystemUi = false,
    )

    @Test fun voiceVendors() = shot {
        VoiceVendorChips(
            vendors = VoiceVendor.entries.filter { it.supportsTts },
            current = VoiceVendor.SILICONFLOW,
            onPick = {},
        )
    }

    @Test fun embeddingVendors() = shot {
        androidx.compose.foundation.layout.Row(
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            ModelVendor.entries
                .filter { it.supportsEmbedding || it == ModelVendor.CUSTOM }
                .forEach { vendor ->
                    androidx.compose.material3.FilterChip(
                        selected = vendor == ModelVendor.OPENAI,
                        onClick = {},
                        label = { androidx.compose.material3.Text(vendor.displayName) },
                    )
                }
        }
    }

    private fun shot(content: @Composable () -> Unit) {
        paparazzi.snapshot {
            LilyTheme(mode = ThemeMode.LIGHT) {
                Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxSize().padding(20.dp)) { content() }
                }
            }
        }
    }
}
