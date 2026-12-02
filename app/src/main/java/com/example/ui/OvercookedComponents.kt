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
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.SoupKitchen
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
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
import com.example.model.CookMethod
import com.example.model.IngredientSpec
import com.example.model.IngredientType
import com.example.model.ItemPrepState
import com.example.ui.theme.BistroAwningCream
import com.example.ui.theme.BistroAwningRed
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
            .drawWithCache {
                val bgBrush = Brush.verticalGradient(
                    colors = listOf(Color(0xFFFFF6E8), Color(0xFFF6E2C8))
                )
                val tile = 34.dp.toPx()
                val cols = (size.width / tile).toInt() + 1
                val rows = (size.height / tile).toInt() + 1
                val alt = Color(0x0D8C4E32)
                val checkerPath = Path().apply {
                    for (r in 0..rows) {
                        for (c in 0..cols) {
                            if ((r + c) % 2 == 0) {
                                addRect(Rect(c * tile, r * tile, (c + 1) * tile, (r + 1) * tile))
                            }
                        }
                    }
                }
                val stripeW = 28.dp.toPx()
                val awningH = 10.dp.toPx()
                val awningStrokePx = 2.dp.toPx()
                val sCount = (size.width / stripeW).toInt() + 1
                val redAwningPath = if (showAwning) Path().apply {
                    for (i in 0..sCount step 2) {
                        addRect(Rect(i * stripeW, 0f, (i + 1) * stripeW, awningH))
                    }
                } else null
                val creamAwningPath = if (showAwning) Path().apply {
                    for (i in 1..sCount step 2) {
                        addRect(Rect(i * stripeW, 0f, (i + 1) * stripeW, awningH))
                    }
                } else null

                onDrawBehind {
                    drawRect(brush = bgBrush)
                    drawPath(path = checkerPath, color = alt)
                    if (showAwning && redAwningPath != null && creamAwningPath != null) {
                        drawPath(path = redAwningPath, color = BistroAwningRed)
                        drawPath(path = creamAwningPath, color = BistroAwningCream)
                        drawLine(
                            color = CocoaOutline,
                            start = Offset(0f, awningH),
                            end = Offset(size.width, awningH),
                            strokeWidth = awningStrokePx
                        )
                    }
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

@Composable
fun ResultStatTile(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        color = WarmCreamBg,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.2.dp, CocoaOutline.copy(alpha = 0.45f)),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.ExtraBold,
                color = accent,
                maxLines = 1
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = com.example.ui.theme.CocoaMuted,
                maxLines = 1
            )
        }
    }
}

@Composable
fun OvercookedRecipeGuideOverlay(
    guide: com.example.model.KitchenGuideInfo,
    isSoloMode: Boolean,
    onDismiss: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xC8140B08))
            .clickable(enabled = false) {}
            .safeDrawingPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        OvercookedPanel(
            modifier = Modifier
                .widthIn(max = 680.dp)
                .fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    color = Color(guide.level.worldTheme.accentHex),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.5.dp, CocoaOutline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = guide.bannerTitle,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.ExtraBold,
                                color = Color.White,
                                maxLines = 1
                            )
                            Text(
                                text = "${guide.level.worldTheme.title} • ${guide.level.title}",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White.copy(alpha = 0.92f)
                            )
                        }
                        Surface(
                            color = Color(0xCC261712),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = if (isSoloMode) "TIMER PAUSED" else "LIVE SHIFT",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.ExtraBold,
                                color = SaffronGold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(androidx.compose.foundation.rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    guide.level.recipes.forEach { recipe ->
                        val isNew = recipe.id in guide.newRecipes
                        Surface(
                            color = WarmCreamBg,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(
                                width = if (isNew) 2.dp else 1.dp,
                                color = if (isNew) SaffronGold else CocoaOutline.copy(alpha = 0.45f)
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        if (isNew) {
                                            Surface(
                                                color = FlameTerracotta,
                                                shape = RoundedCornerShape(6.dp)
                                            ) {
                                                Text(
                                                    text = "NEW!",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    color = Color.White,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                        Text(
                                            text = recipe.name,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.ExtraBold,
                                            color = EspressoInk
                                        )
                                    }
                                    Surface(
                                        color = com.example.ui.theme.BasilGreen.copy(alpha = 0.16f),
                                        shape = RoundedCornerShape(6.dp)
                                    ) {
                                        Text(
                                            text = "+${recipe.points} pts",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = com.example.ui.theme.BasilGreen,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                        )
                                    }
                                }

                                Row(
                                    modifier = Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    recipe.requiredIngredients.forEach { spec ->
                                        val newIng = spec.type in guide.newIngredients
                                        Surface(
                                            color = WarmCardLight,
                                            shape = RoundedCornerShape(8.dp),
                                            border = BorderStroke(
                                                1.dp,
                                                if (newIng) SaffronGold else CocoaOutline.copy(alpha = 0.3f)
                                            )
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                                            ) {
                                                IngredientIconBadge(spec = spec, sizeDp = 24.dp)
                                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                    Text(
                                                        text = spec.type.displayName,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.Bold,
                                                        color = EspressoInk
                                                    )
                                                    PrepActionPill(spec = spec)
                                                }
                                            }
                                        }
                                    }
                                }

                                Text(
                                    text = com.example.model.LevelGuideCatalog.buildPrepStepsText(recipe),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = com.example.ui.theme.CocoaMuted,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }

                    if (guide.mechanicTips.isNotEmpty()) {
                        guide.mechanicTips.forEach { tip ->
                            Surface(
                                color = Color(tip.badgeHex).copy(alpha = 0.12f),
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.2.dp, Color(tip.badgeHex))
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 7.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = tip.title,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = EspressoInk
                                    )
                                    Text(
                                        text = tip.detail,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = EspressoInk
                                    )
                                }
                            }
                        }
                    }
                }

                OvercookedTactileButton(
                    text = "LET'S COOK!",
                    color = com.example.ui.theme.BasilGreen,
                    height = 44.dp,
                    tag = "guide_start_button",
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onDismiss
                )
            }
        }
    }
}

@Composable
fun HudMiniIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    bg: Color,
    desc: String,
    tag: String,
    onClick: () -> Unit
) {
    Surface(
        color = bg,
        shape = CircleShape,
        border = BorderStroke(1.5.dp, Color.White.copy(alpha = 0.4f)),
        modifier = Modifier.size(38.dp)
    ) {
        androidx.compose.material3.IconButton(onClick = onClick, modifier = Modifier.testTag(tag)) {
            androidx.compose.material3.Icon(icon, contentDescription = desc, tint = Color.White, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
fun ArcadeCircleButton(
    label: String,
    color: Color,
    sizeDp: Int,
    tag: String,
    textColor: Color = Color.White,
    onClick: () -> Unit
) {
    Surface(
        color = color,
        shape = CircleShape,
        border = BorderStroke(2.5.dp, CocoaOutline),
        shadowElevation = 5.dp,
        modifier = Modifier
            .size(sizeDp.dp)
            .clickable(onClick = onClick)
            .testTag(tag)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                color = textColor,
                fontSize = if (sizeDp >= 60) 13.sp else 10.sp,
                fontWeight = FontWeight.ExtraBold
            )
        }
    }
}

@Composable
fun VirtualJoystick(
    modifier: Modifier = Modifier,
    scaleFactor: Float = 1.0f,
    onStickMoved: (Float, Float) -> Unit
) {
    var knobOffset by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    val clampedScale = scaleFactor.coerceIn(0.85f, 1.25f)
    val baseSize = (104f * clampedScale).dp
    val outerRadiusPx = 98f * clampedScale

    Box(
        modifier = modifier
            .size(baseSize)
            .pointerInput(clampedScale) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val center = androidx.compose.ui.geometry.Offset(size.width / 2f, size.height / 2f)

                    fun updateFromPos(pos: androidx.compose.ui.geometry.Offset) {
                        val delta = pos - center
                        val dist = kotlin.math.hypot(delta.x, delta.y)
                        val clamped = if (dist > outerRadiusPx) {
                            androidx.compose.ui.geometry.Offset(delta.x * outerRadiusPx / dist, delta.y * outerRadiusPx / dist)
                        } else delta
                        knobOffset = clamped
                        onStickMoved(
                            (clamped.x / outerRadiusPx).coerceIn(-1f, 1f),
                            (clamped.y / outerRadiusPx).coerceIn(-1f, 1f)
                        )
                    }

                    updateFromPos(down.position)
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            knobOffset = androidx.compose.ui.geometry.Offset.Zero
                            onStickMoved(0f, 0f)
                            break
                        }
                        updateFromPos(change.position)
                        change.consume()
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = androidx.compose.ui.geometry.Offset(size.width / 2f, size.height / 2f)
            drawCircle(
                color = Color(0x551E1614),
                radius = size.minDimension * 0.48f,
                center = center
            )
            drawCircle(
                color = Color(0x66FFF4E3),
                radius = size.minDimension * 0.46f,
                center = center,
                style = Stroke(width = 3f)
            )
            drawCircle(
                color = Color(0xEBFFF8F0),
                radius = size.minDimension * 0.21f,
                center = center + knobOffset
            )
            drawCircle(
                color = CocoaOutline,
                radius = size.minDimension * 0.21f,
                center = center + knobOffset,
                style = Stroke(width = 2.5f)
            )
        }
    }
}

@Composable
fun MultiplayerDiagnosticsDialog(
    diagnostics: com.example.network.ConnectionDiagnostics,
    speakers: Map<String, com.example.audio.VoiceSpeakerState>,
    localMicEnabled: Boolean,
    onRetryConnection: () -> Unit,
    onDismiss: () -> Unit
) {
    val verdictColor = when {
        !diagnostics.isActiveLink && !diagnostics.lastError.isNullOrBlank() -> com.example.ui.theme.FlameTerracotta
        diagnostics.isRelayed -> com.example.ui.theme.SaffronGold
        diagnostics.isActiveLink -> com.example.ui.theme.BasilGreen
        else -> com.example.ui.theme.SaffronGold
    }
    val verdictText = when {
        !diagnostics.isActiveLink && !diagnostics.lastError.isNullOrBlank() -> "Connection Failed"
        diagnostics.isRelayed -> "Relay Connected (${diagnostics.rttMs} ms)"
        diagnostics.isActiveLink -> "Direct Link Connected (${diagnostics.rttMs} ms)"
        else -> "${diagnostics.connectionPathType.ifBlank { "Host Socket" }}: ${diagnostics.iceState}"
    }
    val maskedUid = if (diagnostics.localUid.length > 10) {
        "${diagnostics.localUid.take(5)}…${diagnostics.localUid.takeLast(4)}"
    } else diagnostics.localUid.ifBlank { "-" }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xC0140B08))
            .clickable(enabled = false) {}
            .safeDrawingPadding()
            .padding(horizontal = 18.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        OvercookedPanel(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Multiplayer & Voice Diagnostics",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = EspressoInk
                    )
                    Surface(
                        color = verdictColor.copy(alpha = 0.18f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.2.dp, verdictColor)
                    ) {
                        Text(
                            text = diagnostics.role.ifBlank { "NONE" },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = if (verdictColor == SaffronGold) EspressoInk else verdictColor,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }

                Surface(
                    color = WarmCreamBg,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, CocoaOutline.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(verdictText, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.ExtraBold, color = EspressoInk)
                        Text(
                            text = "Role: ${diagnostics.mode}  •  Room: ${diagnostics.roomCode.ifBlank { "-" }}  •  UID: $maskedUid",
                            style = MaterialTheme.typography.labelSmall,
                            color = com.example.ui.theme.CocoaMuted
                        )
                        Text(
                            text = "Host Socket: ${diagnostics.hostDirectAddress.ifBlank { "-" }}  •  LAN Beacon: ${if (diagnostics.lanBroadcastActive) "ON" else "OFF"}",
                            style = MaterialTheme.typography.labelSmall,
                            color = EspressoInk
                        )
                        Text(
                            text = "UPnP / NAT: ${diagnostics.upnpStatus.ifBlank { "-" }}",
                            style = MaterialTheme.typography.labelSmall,
                            color = EspressoInk
                        )
                        Text(
                            text = "Link: ${diagnostics.iceState}  •  Uptime: ${diagnostics.connectionDurationSec}s  •  Path: ${diagnostics.connectionPathType}",
                            style = MaterialTheme.typography.labelSmall,
                            color = EspressoInk
                        )
                        Text(
                            text = "Relay: ${diagnostics.relayStatus}",
                            style = MaterialTheme.typography.labelSmall,
                            color = EspressoInk
                        )
                        Text(
                            text = "RTT: ${diagnostics.rttMs} ms  •  Packet Loss: ${"%.1f".format(diagnostics.packetLossPct)}%  •  Peers: ${diagnostics.connectedClients}",
                            style = MaterialTheme.typography.labelSmall,
                            color = EspressoInk
                        )
                        Text(
                            text = "Rate TX/RX: ${"%.1f".format(diagnostics.sendRateKBps)} / ${"%.1f".format(diagnostics.recvRateKBps)} KB/s  •  Channels: ${diagnostics.dataChannelStates}",
                            style = MaterialTheme.typography.labelSmall,
                            color = EspressoInk
                        )
                        Text(
                            text = "Packets TX/RX: ${diagnostics.packetsSent}/${diagnostics.packetsReceived} (${diagnostics.bytesSent}/${diagnostics.bytesReceived} B)  •  Rej: ${diagnostics.rejectedPacketsCount}",
                            style = MaterialTheme.typography.labelSmall,
                            color = EspressoInk
                        )
                        Text(
                            text = "Last Snapshot Tick: ${diagnostics.lastSnapshotTick}  •  Peer Links: ${diagnostics.hostPeerSummary.ifBlank { "-" }}",
                            style = MaterialTheme.typography.labelSmall,
                            color = EspressoInk
                        )
                        Text(
                            text = "Voice: ${diagnostics.voiceState.ifBlank { if (localMicEnabled) "Mic ON" else "Idle" }}",
                            style = MaterialTheme.typography.labelSmall,
                            color = EspressoInk
                        )
                        val talkingList = speakers.values.filter { it.speaking }.joinToString(", ") { it.displayName }
                        if (talkingList.isNotBlank()) {
                            Text(
                                text = "Speaking now: $talkingList",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = com.example.ui.theme.BasilGreen
                            )
                        }
                        if (!diagnostics.lastError.isNullOrBlank()) {
                            Text(
                                text = "Notice: ${diagnostics.lastError}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = com.example.ui.theme.FlameTerracotta
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OvercookedTactileButton(
                        text = "Reconnect Host Link",
                        color = FlameTerracotta,
                        height = 48.dp,
                        tag = "diag_retry_p2p_button",
                        modifier = Modifier.weight(1f),
                        onClick = onRetryConnection
                    )
                    OvercookedTactileButton(
                        text = "Close",
                        color = com.example.ui.theme.BasilGreen,
                        height = 48.dp,
                        tag = "diag_close_button",
                        modifier = Modifier.weight(0.7f),
                        onClick = onDismiss
                    )
                }
            }
        }
    }
}

