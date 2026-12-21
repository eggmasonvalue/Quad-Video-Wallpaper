package org.maocide.undeadwallpaper.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.maocide.undeadwallpaper.R
import org.maocide.undeadwallpaper.model.BackdropMode
import org.maocide.undeadwallpaper.model.ScalingMode
import org.maocide.undeadwallpaper.model.VideoSettings
import org.maocide.undeadwallpaper.utils.ColorMathHelper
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

            HorizontalDivider()
            Spacer(Modifier.height(8.dp))

            // Theme section ported from upstream v1.5.1 (Theme tab): backdrop canvas
            // mode + solid color, and the Material You accent override. The engine,
            // preview and persistence layers already support both fields; this is
            // the fork's Compose equivalent of upstream's ThemeSettingsController.
            Text(
                text = stringResource(R.string.theme_header),
                style = MaterialTheme.typography.titleMedium
            )
            Spacer(Modifier.height(8.dp))

            SectionLabel(stringResource(R.string.backdrop_label))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                ToggleButton(
                    checked = settings.backdropMode == BackdropMode.AMBIENT_BLUR,
                    onCheckedChange = { checked ->
                        if (checked) {
                            onPersist(current.copy(backdropMode = BackdropMode.AMBIENT_BLUR))
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.backdrop_mode_ambient), maxLines = 1)
                }
                ToggleButton(
                    checked = settings.backdropMode == BackdropMode.SOLID_COLOR,
                    onCheckedChange = { checked ->
                        if (checked) {
                            onPersist(current.copy(backdropMode = BackdropMode.SOLID_COLOR))
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.backdrop_mode_solid), maxLines = 1)
                }
            }
            if (settings.backdropMode == BackdropMode.SOLID_COLOR) {
                Spacer(Modifier.height(8.dp))
                SpectrumColorPicker(
                    color = settings.backdropColor,
                    resetKey = Triple(settings.fileName, settings.slot.name, resetNonce),
                    onColorChanged = { color ->
                        onSettingsChangedLocally(
                            current.copy(
                                backdropMode = BackdropMode.SOLID_COLOR,
                                backdropColor = color
                            )
                        )
                    },
                    onFinished = { color ->
                        onPersist(
                            current.copy(
                                backdropMode = BackdropMode.SOLID_COLOR,
                                backdropColor = color
                            )
                        )
                    }
                )
            }

            Spacer(Modifier.height(16.dp))
            SectionLabel(stringResource(R.string.accent_label))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                ToggleButton(
                    checked = settings.customAccentColor == null,
                    onCheckedChange = { checked ->
                        if (checked) onPersist(current.copy(customAccentColor = null))
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.accent_mode_auto), maxLines = 1)
                }
                ToggleButton(
                    checked = settings.customAccentColor != null,
                    onCheckedChange = { checked ->
                        if (checked) {
                            val initialAccent = current.customAccentColor
                                ?: current.primaryColor
                                ?: ColorMathHelper.DEFAULT_CUSTOM_ACCENT_COLOR
                            onPersist(current.copy(customAccentColor = initialAccent))
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.accent_mode_custom), maxLines = 1)
                }
            }
            settings.customAccentColor?.let { accentColor ->
                Spacer(Modifier.height(8.dp))
                SpectrumColorPicker(
                    color = accentColor,
                    resetKey = Triple(settings.fileName, settings.slot.name, resetNonce),
                    onColorChanged = { color ->
                        onSettingsChangedLocally(current.copy(customAccentColor = color))
                    },
                    onFinished = { color ->
                        onPersist(current.copy(customAccentColor = color))
                    }
                )
            }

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

/**
 * Compose equivalent of upstream's 2D `ColorSpectrumView` + hex binding, built
 * directly on [ColorMathHelper]'s tested spectrum mapping (x = hue sweep,
 * y = white → pure hue → black) so picked colors match upstream exactly:
 * - dragging/tapping updates [onColorChanged] live; [onFinished] fires on
 *   drag end / tap / completed hex entry with the final color;
 * - local color/hex state re-seeds per [resetKey] (video + slot + reset nonce);
 * - the hex field only commits once [ColorMathHelper.parseHexOrNull] accepts
 *   the full 6-digit value, mirroring upstream's two-way hex binding.
 */
@Composable
private fun SpectrumColorPicker(
    color: Int,
    resetKey: Triple<String, String, Int>,
    onColorChanged: (Int) -> Unit,
    onFinished: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var localColor by remember(resetKey) { mutableIntStateOf(color) }
    var hexText by remember(resetKey) { mutableStateOf(ColorMathHelper.formatHex(color)) }
    val currentOnColorChanged by rememberUpdatedState(onColorChanged)
    val currentOnFinished by rememberUpdatedState(onFinished)

    fun applyColor(newColor: Int) {
        localColor = newColor
        hexText = ColorMathHelper.formatHex(newColor)
        currentOnColorChanged(newColor)
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(120.dp)
                .clip(RoundedCornerShape(16.dp))
                .pointerInput(resetKey) {
                    detectTapGestures { offset ->
                        val picked = ColorMathHelper.spectrumCoordinatesToArgb(
                            xNorm = offset.x / size.width.coerceAtLeast(1),
                            yNorm = offset.y / size.height.coerceAtLeast(1)
                        )
                        applyColor(picked)
                        currentOnFinished(picked)
                    }
                }
                .pointerInput(resetKey) {
                    detectDragGestures(
                        onDragStart = { offset ->
                            applyColor(
                                ColorMathHelper.spectrumCoordinatesToArgb(
                                    xNorm = offset.x / size.width.coerceAtLeast(1),
                                    yNorm = offset.y / size.height.coerceAtLeast(1)
                                )
                            )
                        },
                        onDragEnd = { currentOnFinished(localColor) }
                    ) { change, _ ->
                        applyColor(
                            ColorMathHelper.spectrumCoordinatesToArgb(
                                xNorm = change.position.x / size.width.coerceAtLeast(1),
                                yNorm = change.position.y / size.height.coerceAtLeast(1)
                            )
                        )
                        change.consume()
                    }
                }
        ) {
            val (xNorm, yNorm) = ColorMathHelper.argbToSpectrumCoordinates(localColor)
            Canvas(modifier = Modifier.fillMaxSize()) {
                // Pure-hue stops at the spectrum midline, then the same
                // white → transparent → black vertical wash the GPU mapping uses.
                val hueStops = (0..12).map { step ->
                    Color(ColorMathHelper.spectrumCoordinatesToArgb(step / 12f, 0.5f))
                }
                drawRect(brush = Brush.horizontalGradient(hueStops))
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(Color.White, Color.Transparent, Color.Black)
                    )
                )
                val center = Offset(xNorm * size.width, yNorm * size.height)
                val radius = size.height * 0.09f
                drawCircle(
                    color = Color.Black,
                    radius = radius,
                    center = center,
                    style = Stroke(width = radius * 0.45f)
                )
                drawCircle(
                    color = Color.White,
                    radius = radius,
                    center = center,
                    style = Stroke(width = radius * 0.28f)
                )
            }
        }

        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(localColor))
                    .border(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.outline,
                        shape = RoundedCornerShape(12.dp)
                    )
            )
            OutlinedTextField(
                value = hexText,
                onValueChange = { input ->
                    hexText = input
                    ColorMathHelper.parseHexOrNull(input)?.let { parsed ->
                        localColor = parsed
                        onColorChanged(parsed)
                        onFinished(parsed)
                    }
                },
                label = { Text(stringResource(R.string.hex_color_hint)) },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

private fun formatDuration(durationMs: Long): String {
    val totalSeconds = durationMs / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return String.format(Locale.getDefault(), "%02d:%02d", minutes, seconds)
}
