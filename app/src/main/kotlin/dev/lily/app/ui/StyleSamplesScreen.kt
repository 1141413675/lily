package dev.lily.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lily.agent.StyleSample
import dev.lily.app.AppGraph
import dev.lily.app.R
import dev.lily.app.style.StyleSampleStore

/**
 * 少样本示例的管理页。
 *
 * 她会自动收集自己说过的话，但**哪些值得当范例由用户说了算**——
 * 可以钉住某几句（永远优先用），也可以删掉不想要的。
 */
@Composable
internal fun StyleSamplesScreen(graph: AppGraph, onBack: () -> Unit) {
    val store = graph.styleSamples
    val pinned by store.pinned.collectAsStateWithLifecycle()
    val candidates by store.candidates.collectAsStateWithLifecycle()

    SettingsSubpage(stringResource(R.string.style_samples_title), onBack) {
        SettingsNote(stringResource(R.string.style_samples_intro))

        if (pinned.isNotEmpty()) {
            SettingsGroup(stringResource(R.string.style_samples_pinned)) {
                pinned.forEach { sample ->
                    StyleSampleRow(sample, store)
                }
            }
        }

        SettingsGroup(stringResource(R.string.style_samples_candidates)) {
            if (candidates.isEmpty()) {
                SettingsNote(stringResource(R.string.style_samples_empty))
            } else {
                candidates.take(30).forEach { sample ->
                    StyleSampleRow(sample, store)
                }
            }
        }
    }
}

@Composable
private fun StyleSampleRow(sample: StyleSample, store: StyleSampleStore) {
    val palette = LocalLilyPalette.current
    val pinned by store.pinned.collectAsStateWithLifecycle()
    val isPinned = pinned.any { it.reply == sample.reply }
    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            "「${sample.user}」",
            style = MaterialTheme.typography.bodyMedium,
            color = palette.ink2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            sample.reply,
            style = MaterialTheme.typography.bodyLarge,
            color = palette.ink,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LilyTextButton(
                onClick = { store.togglePin(sample) },
                text = stringResource(
                    if (isPinned) R.string.style_samples_unpin else R.string.style_samples_pin,
                ),
            )
            LilyTextButton(
                onClick = { store.remove(sample) },
                text = stringResource(R.string.style_samples_remove),
            )
        }
    }
}
