package org.maocide.undeadwallpaper.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.maocide.undeadwallpaper.R
import org.maocide.undeadwallpaper.model.ScalingMode
import org.maocide.undeadwallpaper.model.VideoSettings
import java.util.Locale
import kotlin.math.abs

/**
 * Per-video tuning sheet (scaling, flip, pan/zoom/rotation, color grading).
 *
 * Slider drags update the ViewModel's in-memory [VideoSettings] live via
 * [onSettingsChangedLocally]; drag-finished and discrete edits persist the
 * latest value (read through `rememberUpdatedState`, never a stale capture)
 * via [onPersist]. [resetNonce] changes on transform reset so every slider
 * re-seeds its [SliderState] from the reset defaults.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoSettingsSheet(
    settings: VideoSettings,
    resetNonce: Int = 0,
    onSettingsChangedLocally: (VideoSettings) -> Unit,
    onPersist: (VideoSettings) -> Unit,
    onResetTransforms: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.PartiallyExpanded,
        confirmValueChange = { true }
    )
    // Always-latest settings for slider/toggle lambdas (avoids stale captures
    // resurrecting pre-edit values on rapid successive edits).
    val current by rememberUpdatedState(settings)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = settings.getEffectiveDisplayName(),
                        style = MaterialTheme.typography.titleLarge
                    )
                    settings.durationMs?.let { duration ->
                        Text(
                            text = formatDuration(duration),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "Close"
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            SectionLabel(stringResource(R.string.scaling_mode))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                ScalingMode.entries.forEach { mode ->
                    ToggleButton(
                        checked = settings.scalingMode == mode,
                        onCheckedChange = { checked ->
                            if (checked) onPersist(current.copy(scalingMode = mode))
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = stringResource(
                                when (mode) {
                                    ScalingMode.FIT -> R.string.scaling_mode_fit
                                    ScalingMode.FILL -> R.string.scaling_mode_fill
                                    ScalingMode.STRETCH -> R.string.scaling_mode_stretch
                                }
                            ),
                            maxLines = 1
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.mirror_video),
                style = MaterialTheme.typography.titleMedium
            )
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                ToggleButton(
                    checked = settings.flipHorizontal,
                    onCheckedChange = { checked ->
                        onPersist(current.copy(flipHorizontal = checked))
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.flip_horizontal), maxLines = 1)
                }
                ToggleButton(
                    checked = settings.flipVertical,
                    onCheckedChange = { checked ->
                        onPersist(current.copy(flipVertical = checked))
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.flip_vertical), maxLines = 1)
                }
            }

            Spacer(Modifier.height(16.dp))
            HorizontalDivider()
            Spacer(Modifier.height(8.dp))

            Text(
                text = stringResource(R.string.positioning_header),
                style = MaterialTheme.typography.titleMedium
            )
            Spacer(Modifier.height(4.dp))

            TransformSlider(
                resetKey = Triple(settings.fileName, settings.slot.name, resetNonce),
                label = stringResource(R.string.zoom),
                value = settings.zoom,
                defaultValue = 1f,
                valueRange = 0.5f..2.0f,
                onValueChange = { onSettingsChangedLocally(current.copy(zoom = it)) },
                onFinished = { onPersist(current) }
            )
            TransformSlider(
                resetKey = Triple(settings.fileName, settings.slot.name, resetNonce),
                label = stringResource(R.string.horizontal_position),
                value = settings.positionX,
                defaultValue = 0f,
                valueRange = -2f..2f,
                onValueChange = { onSettingsChangedLocally(current.copy(positionX = it)) },
                onFinished = { onPersist(current) }
            )
            TransformSlider(
                resetKey = Triple(settings.fileName, settings.slot.name, resetNonce),
                label = stringResource(R.string.vertical_position),
                value = settings.positionY,
                defaultValue = 0f,
                valueRange = -2f..2f,
                onValueChange = { onSettingsChangedLocally(current.copy(positionY = it)) },
                onFinished = { onPersist(current) }
            )
            TransformSlider(
                resetKey = Triple(settings.fileName, settings.slot.name, resetNonce),
                label = stringResource(R.string.rotation),
                value = settings.rotation,
                defaultValue = 0f,
                valueRange = 0f..360f,
                onValueChange = { onSettingsChangedLocally(current.copy(rotation = it)) },
                onFinished = { onPersist(current) }
            )

            HorizontalDivider()
            Spacer(Modifier.height(8.dp))

            Text(
                text = stringResource(R.string.color_header),
                style = MaterialTheme.typography.titleMedium
            )
            Spacer(Modifier.height(4.dp))

            TransformSlider(
                resetKey = Triple(settings.fileName, settings.slot.name, resetNonce),
                label = stringResource(R.string.brightness),
                value = settings.brightness,
                defaultValue = 1f,
                valueRange = 0f..2f,
                onValueChange = { onSettingsChangedLocally(current.copy(brightness = it)) },
                onFinished = { onPersist(current) }
            )
            TransformSlider(
                resetKey = Triple(settings.fileName, settings.slot.name, resetNonce),
                label = stringResource(R.string.contrast),
                value = settings.contrast,
                defaultValue = 1f,
                valueRange = 0.5f..1.5f,
                onValueChange = { onSettingsChangedLocally(current.copy(contrast = it)) },
                onFinished = { onPersist(current) }
            )
            TransformSlider(
                resetKey = Triple(settings.fileName, settings.slot.name, resetNonce),
                label = stringResource(R.string.saturation),
                value = settings.saturation,
                defaultValue = 1f,
                valueRange = 0f..2f,
                onValueChange = { onSettingsChangedLocally(current.copy(saturation = it)) },
                onFinished = { onPersist(current) }
            )

            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = onResetTransforms,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(imageVector = Icons.Filled.Refresh, contentDescription = null)
                    Text(
                        text = stringResource(R.string.reset_transforms),
                        modifier = Modifier.padding(start = 8.dp),
                        maxLines = 1
                    )
                }
                Button(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Done", maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.padding(bottom = 8.dp)
    )
}

/**
 * Slider seeded once per [resetKey] (video + slot + reset nonce). The label
 * reads the live [SliderState.value] so drags update instantly; there is no
 * external-value sync effect — a reset or video switch recreates the state.
 */
@Composable
private fun TransformSlider(
    resetKey: Triple<String, String, Int>,
    label: String,
    value: Float,
    defaultValue: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    onFinished: () -> Unit
) {
    val sliderState: SliderState = remember(resetKey, label) {
        SliderState(value = value.coerceIn(valueRange), trackRange = valueRange)
    }
    val liveValue = sliderState.value
    val modified = abs(liveValue - defaultValue) > 0.001f
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = if (modified) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                modifier = Modifier.weight(1f)
            )
            Text(
                text = String.format(Locale.US, "%.2f", liveValue),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Slider(
            state = sliderState,
            onValueChange = onValueChange,
            onValueChangeFinished = onFinished,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

private fun formatDuration(durationMs: Long): String {
    val totalSeconds = durationMs / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return String.format(Locale.getDefault(), "%02d:%02d", minutes, seconds)
}
