package org.maocide.undeadwallpaper.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalToggleButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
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
 * Slider edits update the ViewModel's in-memory [VideoSettings] live and are
 * persisted via `onValueChangeFinished`, then a `VideoSettingsChanged` event
 * is emitted for the owning slot.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoSettingsSheet(
    settings: VideoSettings,
    onSettingsChangedLocally: (VideoSettings) -> Unit,
    onFinished: () -> Unit,
    onResetTransforms: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.PartiallyExpanded,
        confirmValueChange = { true }
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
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
                        contentDescription = stringResource(R.string.cancel)
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            SectionLabel(stringResource(R.string.scaling_mode))
            Row(Modifier.fillMaxWidth()) {
                ScalingModeOption(
                    label = stringResource(R.string.scaling_mode_fit),
                    selected = settings.scalingMode == ScalingMode.FIT,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        onSettingsChangedLocally(settings.copy(scalingMode = ScalingMode.FIT))
                        onFinished()
                    }
                )
                ScalingModeOption(
                    label = stringResource(R.string.scaling_mode_fill),
                    selected = settings.scalingMode == ScalingMode.FILL,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        onSettingsChangedLocally(settings.copy(scalingMode = ScalingMode.FILL))
                        onFinished()
                    }
                )
                ScalingModeOption(
                    label = stringResource(R.string.scaling_mode_stretch),
                    selected = settings.scalingMode == ScalingMode.STRETCH,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        onSettingsChangedLocally(settings.copy(scalingMode = ScalingMode.STRETCH))
                        onFinished()
                    }
                )
            }

            Spacer(Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.mirror_video),
                style = MaterialTheme.typography.titleMedium
            )
            Row(Modifier.fillMaxWidth()) {
                FilledTonalToggleButton(
                    checked = settings.flipHorizontal,
                    onCheckedChange = { checked ->
                        onSettingsChangedLocally(settings.copy(flipHorizontal = checked))
                        onFinished()
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.flip_horizontal))
                }
                FilledTonalToggleButton(
                    checked = settings.flipVertical,
                    onCheckedChange = { checked ->
                        onSettingsChangedLocally(settings.copy(flipVertical = checked))
                        onFinished()
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.flip_vertical))
                }
            }

            Spacer(Modifier.height(8.dp))
            HorizontalDivider()
            Spacer(Modifier.height(8.dp))

            Text(
                text = stringResource(R.string.positioning_header),
                style = MaterialTheme.typography.titleMedium
            )

            key(settings.fileName, settings.slot.name) {
                TransformSlider(
                    label = stringResource(R.string.zoom),
                    value = settings.zoom,
                    valueRange = 0.5f..2.0f,
                    onValueChange = { onSettingsChangedLocally(settings.copy(zoom = it)) },
                    onFinished = onFinished
                )
                TransformSlider(
                    label = stringResource(R.string.horizontal_position),
                    value = settings.positionX,
                    valueRange = -2f..2f,
                    onValueChange = { onSettingsChangedLocally(settings.copy(positionX = it)) },
                    onFinished = onFinished
                )
                TransformSlider(
                    label = stringResource(R.string.vertical_position),
                    value = settings.positionY,
                    valueRange = -2f..2f,
                    onValueChange = { onSettingsChangedLocally(settings.copy(positionY = it)) },
                    onFinished = onFinished
                )
                TransformSlider(
                    label = stringResource(R.string.rotation),
                    value = settings.rotation,
                    valueRange = 0f..360f,
                    onValueChange = { onSettingsChangedLocally(settings.copy(rotation = it)) },
                    onFinished = onFinished
                )
            }

            HorizontalDivider()
            Spacer(Modifier.height(8.dp))

            Text(
                text = stringResource(R.string.color_header),
                style = MaterialTheme.typography.titleMedium
            )

            key(settings.fileName, settings.slot.name) {
                TransformSlider(
                    label = stringResource(R.string.brightness),
                    value = settings.brightness,
                    valueRange = 0f..2f,
                    onValueChange = { onSettingsChangedLocally(settings.copy(brightness = it)) },
                    onFinished = onFinished
                )
                TransformSlider(
                    label = stringResource(R.string.contrast),
                    value = settings.contrast,
                    valueRange = 0.5f..1.5f,
                    onValueChange = { onSettingsChangedLocally(settings.copy(contrast = it)) },
                    onFinished = onFinished
                )
                TransformSlider(
                    label = stringResource(R.string.saturation),
                    value = settings.saturation,
                    valueRange = 0f..2f,
                    onValueChange = { onSettingsChangedLocally(settings.copy(saturation = it)) },
                    onFinished = onFinished
                )
            }

            Spacer(Modifier.height(16.dp))
            FilledTonalButton(
                onClick = onResetTransforms,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(imageVector = Icons.Filled.Refresh, contentDescription = null)
                Text(
                    text = stringResource(R.string.reset_transforms),
                    modifier = Modifier.padding(start = 8.dp)
                )
            }
            Spacer(Modifier.height(8.dp))
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.align(Alignment.End)
            ) {
                Text(stringResource(R.string.cancel))
            }
        }
    }
}

@Composable
private fun ScalingModeOption(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    FilledTonalToggleButton(
        checked = selected,
        onCheckedChange = { if (it) onClick() },
        modifier = modifier
    ) {
        Text(label)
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

@Composable
private fun TransformSlider(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    onFinished: () -> Unit
) {
    val defaults = remember(valueRange) { defaultFor(label, valueRange) }
    val sliderState: SliderState = rememberSliderState(
        value = value,
        steps = 0,
        trackRange = valueRange
    )
    // Keep the stateful slider in sync when the sheet is reset externally.
    LaunchedEffect(value) {
        if (!sliderState.isDragging && abs(sliderState.value - value) > 0.0001f) {
            sliderState.value = value.coerceIn(valueRange)
        }
    }
    val modified = abs(value - defaults) > 0.001f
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
                text = String.format(Locale.US, "%.2f", value),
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

private fun defaultFor(label: String, valueRange: ClosedFloatingPointRange<Float>): Float {
    // Defaults mirror VideoSettings defaults; label is only a fallback hint.
    return when {
        valueRange.start == -2f -> 0f
        valueRange.start == 0f && valueRange.endInclusive == 360f -> 0f
        valueRange.start == 0.5f && valueRange.endInclusive == 2f -> 1f // zoom
        valueRange.start == 0.5f && valueRange.endInclusive == 1.5f -> 1f // contrast
        else -> 1f // brightness / saturation
    }
}

private fun formatDuration(durationMs: Long): String {
    val totalSeconds = durationMs / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return String.format(Locale.getDefault(), "%02d:%02d", minutes, seconds)
}
