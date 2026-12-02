package com.example.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.MusicOff
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SoupKitchen
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.GameSettings
import com.example.model.CookMethod
import com.example.model.IngredientSpec
import com.example.model.IngredientType
import com.example.model.ItemPrepState
import com.example.ui.theme.BasilGreen
import com.example.ui.theme.BistroAwningCream
import com.example.ui.theme.BistroAwningRed
import com.example.ui.theme.CocoaMuted
import com.example.ui.theme.CocoaOutline
import com.example.ui.theme.EspressoInk
import com.example.ui.theme.FlameTerracotta
import com.example.ui.theme.SaffronGold
import com.example.ui.theme.WarmCardLight
import com.example.ui.theme.WarmCreamBg

@Composable
fun OvercookedBackdrop(
    modifier: Modifier = Modifier,
    showAwning: Boolean = true,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFFFFF6E8), Color(0xFFF6E2C8))
                )
            )
            .drawBehind {
                val tile = 34.dp.toPx()
                val cols = (size.width / tile).toInt() + 1
                val rows = (size.height / tile).toInt() + 1
                val alt = Color(0x0D8C4E32)
                for (r in 0..rows) {
                    for (c in 0..cols) {
                        if ((r + c) % 2 == 0) {
                            drawRect(
                                color = alt,
                                topLeft = Offset(c * tile, r * tile),
                                size = Size(tile, tile)
                            )
                        }
                    }
                }
                if (showAwning) {
                    val stripeW = 28.dp.toPx()
                    val awningH = 10.dp.toPx()
                    val sCount = (size.width / stripeW).toInt() + 1
                    for (i in 0..sCount) {
                        drawRect(
                            color = if (i % 2 == 0) BistroAwningRed else BistroAwningCream,
                            topLeft = Offset(i * stripeW, 0f),
                            size = Size(stripeW, awningH)
                        )
                    }
                    drawLine(
                        color = CocoaOutline,
                        start = Offset(0f, awningH),
                        end = Offset(size.width, awningH),
                        strokeWidth = 2.dp.toPx()
                    )
                }
            },
        content = content
    )
}

@Composable
fun KitchenChaosLogoBadge(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Surface(
            color = SaffronGold,
            shape = CircleShape,
            border = BorderStroke(2.dp, CocoaOutline),
            modifier = Modifier.size(36.dp)
        ) {
            Canvas(modifier = Modifier.fillMaxSize().padding(4.dp)) {
                val w = size.width
                val h = size.height
                // Mini chef toque over playful skillet silhouette
                drawCircle(Color.White, radius = w * 0.24f, center = Offset(w * 0.50f, h * 0.28f))
                drawCircle(Color.White, radius = w * 0.16f, center = Offset(w * 0.34f, h * 0.33f))
                drawCircle(Color.White, radius = w * 0.16f, center = Offset(w * 0.66f, h * 0.33f))
                drawRoundRect(
                    color = FlameTerracotta,
                    topLeft = Offset(w * 0.22f, h * 0.44f),
                    size = Size(w * 0.56f, h * 0.38f),
                    cornerRadius = CornerRadius(w * 0.18f, w * 0.18f)
                )
            }
        }
        Surface(
            color = SaffronGold,
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(2.dp, CocoaOutline)
        ) {
            Text(
                text = "CO-OP CULINARY PARTY",
                style = MaterialTheme.typography.labelLarge,
                color = EspressoInk,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
fun OvercookedPanel(
    modifier: Modifier = Modifier,
    backgroundColor: Color = WarmCardLight,
    cornerRadius: Dp = 18.dp,
    borderWidth: Dp = 2.dp,
    content: @Composable () -> Unit
) {
    Surface(
        modifier = modifier,
        color = backgroundColor,
        shape = RoundedCornerShape(cornerRadius),
        border = BorderStroke(borderWidth, CocoaOutline),
        shadowElevation = 4.dp,
        content = content
    )
}

@Composable
fun OvercookedTactileButton(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    textColor: Color = Color.White,
    enabled: Boolean = true,
    height: Dp = 48.dp,
    tag: String? = null,
    leadingContent: (@Composable () -> Unit)? = null,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.96f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "tactileButtonScale"
    )
    val lipColor = Color(
        red = (color.red * 0.68f).coerceIn(0f, 1f),
        green = (color.green * 0.68f).coerceIn(0f, 1f),
        blue = (color.blue * 0.68f).coerceIn(0f, 1f),
        alpha = if (enabled) 1f else 0.45f
    )
    val faceColor = if (enabled) color else color.copy(alpha = 0.50f)
    val mod = if (tag != null) modifier.testTag(tag) else modifier

    Box(
        modifier = mod
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .height(height)
            .defaultMinSize(minWidth = 76.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(lipColor)
            .border(2.dp, CocoaOutline, RoundedCornerShape(14.dp))
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                onClick = onClick
            )
            .drawBehind {
                val lipPx = if (pressed && enabled) 2.dp.toPx() else 4.dp.toPx()
                drawRoundRect(
                    color = faceColor,
                    topLeft = Offset.Zero,
                    size = Size(size.width, (size.height - lipPx).coerceAtLeast(0f)),
                    cornerRadius = CornerRadius(12.dp.toPx(), 12.dp.toPx())
                )
            }
            .padding(bottom = if (pressed && enabled) 2.dp else 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 14.dp)
        ) {
            if (leadingContent != null) {
                leadingContent()
                Spacer(modifier = Modifier.width(8.dp))
            }
            Text(
                text = text,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.ExtraBold,
                color = textColor,
                maxLines = 1
            )
        }
    }
}

@Composable
fun KitchenSettingsDialog(
    settings: GameSettings,
    onUpdate: (GameSettings) -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        OvercookedPanel(
            modifier = Modifier
                .padding(horizontal = 24.dp, vertical = 14.dp)
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .testTag("settings_dialog")
        ) {
            Column(
                modifier = Modifier
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Filled.Settings, contentDescription = null, tint = FlameTerracotta)
                        Text(
                            text = "Kitchen Settings",
                            style = MaterialTheme.typography.headlineSmall,
                            color = EspressoInk,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("settings_close_icon")
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = "Close settings", tint = EspressoInk)
                    }
                }

                // SFX Volume + Mute
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(
                        onClick = { onUpdate(settings.copy(sfxMuted = !settings.sfxMuted)) },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = if (settings.sfxMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = "Toggle SFX mute",
                            tint = if (settings.sfxMuted) MaterialTheme.colorScheme.error else EspressoInk
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Sound Effects (${(settings.sfxVolume * 100).toInt()}%)",
                            style = MaterialTheme.typography.labelLarge,
                            color = EspressoInk
                        )
                        Slider(
                            value = settings.sfxVolume,
                            onValueChange = { onUpdate(settings.copy(sfxVolume = it, sfxMuted = false)) },
                            colors = SliderDefaults.colors(thumbColor = FlameTerracotta, activeTrackColor = FlameTerracotta),
                            modifier = Modifier.testTag("settings_sfx_slider")
                        )
                    }
                }

                // BGM Volume + Mute
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(
                        onClick = { onUpdate(settings.copy(bgmMuted = !settings.bgmMuted)) },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = if (settings.bgmMuted) Icons.Filled.MusicOff else Icons.Filled.MusicNote,
                            contentDescription = "Toggle music mute",
                            tint = if (settings.bgmMuted) MaterialTheme.colorScheme.error else EspressoInk
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Background Music (${(settings.bgmVolume * 100).toInt()}%)",
                            style = MaterialTheme.typography.labelLarge,
                            color = EspressoInk
                        )
                        Slider(
                            value = settings.bgmVolume,
                            onValueChange = { onUpdate(settings.copy(bgmVolume = it, bgmMuted = false)) },
                            colors = SliderDefaults.colors(thumbColor = SaffronGold, activeTrackColor = SaffronGold),
                            modifier = Modifier.testTag("settings_bgm_slider")
                        )
                    }
                }

                // Virtual Joystick Scale
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Joystick Size (${(settings.joystickScale * 100).toInt()}%)",
                        style = MaterialTheme.typography.labelLarge,
                        color = EspressoInk
                    )
                    Slider(
                        value = settings.joystickScale,
                        onValueChange = { onUpdate(settings.copy(joystickScale = it)) },
                        valueRange = 0.85f..1.25f,
                        colors = SliderDefaults.colors(thumbColor = BasilGreen, activeTrackColor = BasilGreen),
                        modifier = Modifier.testTag("settings_joystick_slider")
                    )
                }

                // Toggles
                SettingSwitchRow(
                    title = "Haptic Feedback",
                    subtitle = "Tactile pulse on grab, chop, dash & serve",
                    checked = settings.hapticsEnabled,
                    tag = "settings_haptics_switch",
                    onCheckedChange = { onUpdate(settings.copy(hapticsEnabled = it)) }
                )
                SettingSwitchRow(
                    title = "Camera Shake",
                    subtitle = "Screen rumble on fires & stage hazards",
                    checked = settings.cameraShakeEnabled,
                    tag = "settings_shake_switch",
                    onCheckedChange = { onUpdate(settings.copy(cameraShakeEnabled = it)) }
                )
                SettingSwitchRow(
                    title = "Solo Sous-Chef Auto-Assist",
                    subtitle = "Idle solo partner automatically chops nearby items",
                    checked = settings.sousChefAutoAssist,
                    tag = "settings_assist_switch",
                    onCheckedChange = { onUpdate(settings.copy(sousChefAutoAssist = it)) }
                )

                OvercookedTactileButton(
                    text = "Done",
                    color = BasilGreen,
                    tag = "settings_close_button",
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onDismiss
                )
            }
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    tag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = EspressoInk)
            Text(text = subtitle, style = MaterialTheme.typography.labelSmall, color = CocoaMuted)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = BasilGreen),
            modifier = Modifier.testTag(tag)
        )
    }
}

@Composable
fun IngredientIconBadge(
    spec: IngredientSpec,
    modifier: Modifier = Modifier,
    sizeDp: Dp = 26.dp
) {
    val base = Color(spec.type.r, spec.type.g, spec.type.b, 1f)
    Box(
        modifier = modifier
            .size(sizeDp)
            .clip(RoundedCornerShape(7.dp))
            .background(WarmCreamBg)
            .border(1.2.dp, CocoaOutline.copy(alpha = 0.7f), RoundedCornerShape(7.dp)),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize().padding(3.dp)) {
            val w = size.width
            val h = size.height
            val cx = w * 0.5f
            val cy = h * 0.52f
            when (spec.type) {
                IngredientType.TOMATO -> {
                    drawCircle(base, radius = w * 0.40f, center = Offset(cx, cy))
                    drawCircle(Color(0xFF28965A), radius = w * 0.14f, center = Offset(cx, cy - h * 0.28f))
                }
                IngredientType.LETTUCE -> {
                    drawCircle(Color(0xFF1F7A48), radius = w * 0.40f, center = Offset(cx, cy))
                    drawCircle(base, radius = w * 0.30f, center = Offset(cx - w * 0.08f, cy - h * 0.06f))
                }
                IngredientType.ONION -> {
                    drawCircle(base, radius = w * 0.36f, center = Offset(cx, cy + h * 0.06f))
                    drawLine(Color(0xFF28965A), Offset(cx, cy - h * 0.15f), Offset(cx, 0f), strokeWidth = 3f)
                }
                IngredientType.BUN -> {
                    drawRoundRect(base, topLeft = Offset(w * 0.08f, h * 0.22f), size = Size(w * 0.84f, h * 0.56f), cornerRadius = CornerRadius(12f, 12f))
                    drawCircle(Color(0xFFFFF3D6), radius = 1.8f, center = Offset(cx - w * 0.15f, h * 0.36f))
                    drawCircle(Color(0xFFFFF3D6), radius = 1.8f, center = Offset(cx + w * 0.14f, h * 0.38f))
                }
                IngredientType.PATTY -> {
                    drawRoundRect(base, topLeft = Offset(w * 0.06f, h * 0.28f), size = Size(w * 0.88f, h * 0.44f), cornerRadius = CornerRadius(8f, 8f))
                    drawLine(Color(0xFF2B120C), Offset(w * 0.25f, h * 0.35f), Offset(w * 0.45f, h * 0.65f), strokeWidth = 2.5f)
                    drawLine(Color(0xFF2B120C), Offset(w * 0.55f, h * 0.35f), Offset(w * 0.75f, h * 0.65f), strokeWidth = 2.5f)
                }
                IngredientType.CHEESE -> {
                    val path = Path().apply {
                        moveTo(w * 0.1f, h * 0.75f)
                        lineTo(w * 0.9f, h * 0.75f)
                        lineTo(w * 0.75f, h * 0.2f)
                        close()
                    }
                    drawPath(path, base)
                    drawCircle(Color(0xFFE09F1F), radius = 2.5f, center = Offset(w * 0.6f, h * 0.58f))
                }
                IngredientType.FISH -> {
                    drawOval(base, topLeft = Offset(w * 0.08f, h * 0.22f), size = Size(w * 0.84f, h * 0.56f))
                    drawLine(Color(0xFFFFD8CC), Offset(w * 0.25f, h * 0.35f), Offset(w * 0.42f, h * 0.65f), strokeWidth = 2.2f)
                    drawLine(Color(0xFFFFD8CC), Offset(w * 0.52f, h * 0.35f), Offset(w * 0.69f, h * 0.65f), strokeWidth = 2.2f)
                }
                IngredientType.RICE -> {
                    drawArc(Color(0xFF5D3422), 0f, 180f, true, topLeft = Offset(w * 0.08f, h * 0.30f), size = Size(w * 0.84f, h * 0.60f))
                    drawOval(Color.White, topLeft = Offset(w * 0.14f, h * 0.18f), size = Size(w * 0.72f, h * 0.42f))
                }
                IngredientType.NORI -> {
                    drawRoundRect(base, topLeft = Offset(w * 0.14f, h * 0.14f), size = Size(w * 0.72f, h * 0.72f), cornerRadius = CornerRadius(4f, 4f))
                }
                IngredientType.MUSHROOM -> {
                    drawRoundRect(Color(0xFFF3EAD8), topLeft = Offset(w * 0.36f, h * 0.46f), size = Size(w * 0.28f, h * 0.42f), cornerRadius = CornerRadius(4f, 4f))
                    drawArc(base, 180f, 180f, true, topLeft = Offset(w * 0.10f, h * 0.12f), size = Size(w * 0.80f, h * 0.70f))
                }
                IngredientType.PEPPERONI -> {
                    drawCircle(base, radius = w * 0.38f, center = Offset(cx, cy))
                    drawCircle(Color(0xFFFFC2B8), radius = 2.0f, center = Offset(cx - w * 0.12f, cy - h * 0.10f))
                    drawCircle(Color(0xFFFFC2B8), radius = 2.0f, center = Offset(cx + w * 0.12f, cy + h * 0.10f))
                }
                IngredientType.DOUGH -> {
                    drawCircle(base, radius = w * 0.40f, center = Offset(cx, cy))
                    drawCircle(Color(0xFFE0B46C), radius = w * 0.24f, center = Offset(cx, cy), style = Stroke(width = 2.2f))
                }
                IngredientType.PASTA -> {
                    drawCircle(base, radius = w * 0.34f, center = Offset(cx, cy), style = Stroke(width = 4.5f))
                }
                IngredientType.SHRIMP -> {
                    drawArc(base, 200f, 230f, false, topLeft = Offset(w * 0.14f, h * 0.18f), size = Size(w * 0.72f, h * 0.64f), style = Stroke(width = 5f))
                }
            }
        }
        if (spec.state == ItemPrepState.CHOPPED || spec.state == ItemPrepState.COOKED) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (spec.state == ItemPrepState.COOKED) Color(0xFFFF6B2B) else Color(0xFF28965A))
                    .border(1.dp, Color.White, CircleShape)
            )
        }
    }
}

@Composable
fun PrepActionPill(
    spec: IngredientSpec,
    modifier: Modifier = Modifier
) {
    val (label, bg) = when {
        spec.state == ItemPrepState.CHOPPED -> "CHOP" to Color(0xFF28965A)
        spec.state == ItemPrepState.COOKED -> when (spec.type.cookMethod) {
            CookMethod.POT, CookMethod.POT_OR_RAW, CookMethod.POT_OR_PAN, CookMethod.POT_OR_OVEN -> "POT" to Color(0xFFD96B27)
            CookMethod.PAN, CookMethod.RAW_OR_PAN -> "PAN" to Color(0xFFE03E2D)
            CookMethod.OVEN, CookMethod.RAW_OR_OVEN -> "OVEN" to Color(0xFF8C3B2B)
            CookMethod.STEAMER -> "STEAM" to Color(0xFF2E9F8F)
            CookMethod.RAW_ONLY -> "RAW" to Color(0xFF6B5B56)
        }
        else -> "RAW" to Color(0xFF6B5B56)
    }
    Surface(
        color = bg,
        shape = RoundedCornerShape(4.dp),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            if (spec.state == ItemPrepState.CHOPPED) {
                Icon(Icons.Filled.ContentCut, contentDescription = null, tint = Color.White, modifier = Modifier.size(8.dp))
            } else if (spec.state == ItemPrepState.COOKED) {
                val icon = when (spec.type.cookMethod) {
                    CookMethod.PAN, CookMethod.RAW_OR_PAN -> Icons.Filled.Whatshot
                    CookMethod.OVEN, CookMethod.RAW_OR_OVEN -> Icons.Filled.LocalFireDepartment
                    else -> Icons.Filled.SoupKitchen
                }
                Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(8.dp))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.ExtraBold,
                color = Color.White,
                maxLines = 1
            )
        }
    }
}
