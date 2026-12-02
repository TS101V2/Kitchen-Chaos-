package com.example.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.CookMethod
import com.example.model.IngredientSpec
import com.example.model.ItemPrepState
import com.example.model.OrderTicket
import com.example.ui.theme.BasilGreen
import com.example.ui.theme.CocoaMuted
import com.example.ui.theme.CocoaOutline
import com.example.ui.theme.EspressoInk
import com.example.ui.theme.SaffronGold
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

data class ReceiptIngredientGroup(
    val spec: IngredientSpec,
    val count: Int
)

fun groupReceiptIngredients(ingredients: List<IngredientSpec>): List<ReceiptIngredientGroup> {
    if (ingredients.isEmpty()) return emptyList()
    val grouped = LinkedHashMap<Pair<com.example.model.IngredientType, ItemPrepState>, Int>()
    for (spec in ingredients) {
        val key = spec.type to spec.state
        grouped[key] = (grouped[key] ?: 0) + 1
    }
    return grouped.entries.map { (k, count) ->
        ReceiptIngredientGroup(IngredientSpec(k.first, k.second), count)
    }
}

fun extractReceiptNumber(ticketId: String, fallbackIdx: Int): String {
    val digits = ticketId.filter { it.isDigit() }.toIntOrNull() ?: (fallbackIdx + 1)
    return "#%03d".format(digits.coerceIn(1, 999))
}

/**
 * Physical torn thermal receipt paper shape: smooth rounded top corners and irregular sawtooth torn bottom edge.
 */
class TornReceiptShape(
    private val seed: Int,
    private val toothWidthDp: Dp = 6.5.dp,
    private val toothDepthDp: Dp = 4.5.dp,
    private val topCornerDp: Dp = 5.dp
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density
    ): Outline {
        val w = size.width
        val h = size.height
        val r = with(density) { topCornerDp.toPx() }.coerceAtMost(w * 0.2f)
        val toothW = with(density) { toothWidthDp.toPx() }.coerceAtLeast(4f)
        val toothD = with(density) { toothDepthDp.toPx() }.coerceIn(2f, h * 0.25f)

        val path = Path().apply {
            moveTo(0f, r)
            quadraticTo(0f, 0f, r, 0f)
            lineTo(w - r, 0f)
            quadraticTo(w, 0f, w, r)
            lineTo(w, h - toothD)

            // Torn irregular edge from right -> left
            val teeth = ((w / toothW).toInt()).coerceAtLeast(6)
            val step = w / teeth
            for (i in teeth downTo 1) {
                val xMid = (i - 0.5f) * step
                val xLeft = (i - 1) * step
                val hHash = abs(((seed * 31 + i * 17) xor (i shl 5)) % 100) / 100f
                val dHash = abs(((seed * 13 + i * 29) xor (i shl 3)) % 100) / 100f
                val peakY = h - toothD * (0.10f + hHash * 0.45f)
                val valleyY = h - toothD * (0.55f + dHash * 0.45f)
                lineTo(xMid, valleyY)
                lineTo(xLeft, peakY)
            }
            close()
        }
        return Outline.Generic(path)
    }
}

private data class ExitingReceiptItem(
    val ticket: OrderTicket,
    val slotIdx: Int,
    val served: Boolean
)

@Composable
fun OrderReceiptConveyorRail(
    orders: List<OrderTicket>,
    matchedRecipeId: String?,
    ordersServedCount: Int,
    ordersFailedCount: Int,
    compactReceipts: Boolean,
    uiScale: Float,
    largerText: Boolean,
    highContrastHud: Boolean,
    animationsEnabled: Boolean,
    modifier: Modifier = Modifier
) {
    val scale = uiScale.coerceIn(0.85f, 1.15f)
    val cardWidth = (if (compactReceipts) 102f else 124f) * scale
    val cardSpacing = (if (compactReceipts) 6f else 8f) * scale
    val stepDp = cardWidth + cardSpacing

    val previousTickets = remember { mutableStateMapOf<String, Pair<OrderTicket, Int>>() }
    var prevServed by remember { mutableIntStateOf(ordersServedCount) }
    var prevFailed by remember { mutableIntStateOf(ordersFailedCount) }
    val exiting = remember { mutableStateListOf<ExitingReceiptItem>() }

    LaunchedEffect(orders, ordersServedCount, ordersFailedCount) {
        val currentIds = orders.map { it.id }.toSet()
        val servedDelta = ordersServedCount > prevServed
        val failedDelta = ordersFailedCount > prevFailed

        val removed = previousTickets.filterKeys { it !in currentIds }
        if (removed.isNotEmpty() && animationsEnabled) {
            removed.forEach { (_, pair) ->
                val isServed = servedDelta || !failedDelta
                if (exiting.none { it.ticket.id == pair.first.id }) {
                    exiting.add(ExitingReceiptItem(pair.first, pair.second, served = isServed))
                }
            }
        }
        previousTickets.clear()
        orders.forEachIndexed { idx, t ->
            previousTickets[t.id] = t to idx
        }
        prevServed = ordersServedCount
        prevFailed = ordersFailedCount
    }

    val totalVisualWidth = ((orders.size.coerceAtLeast(1) * stepDp) + 12f).dp

    Box(
        modifier = modifier
            .testTag("order_receipt_rail")
            .horizontalScroll(rememberScrollState())
    ) {
        Box(
            modifier = Modifier
                .widthIn(min = totalVisualWidth)
                .padding(top = 2.dp, bottom = 6.dp)
        ) {
            // Diner stainless / bronze ticket rail behind clip pins
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .align(Alignment.TopStart)
                    .offset(y = 2.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(
                        Brush.verticalGradient(
                            colors = if (highContrastHud) {
                                listOf(Color(0xFF423632), Color(0xFF1F1715))
                            } else {
                                listOf(Color(0xFF9E8A78), Color(0xFF5D4638))
                            }
                        )
                    )
                    .border(1.dp, CocoaOutline, RoundedCornerShape(3.dp))
            )

            // Exiting receipt cards (SERVED! or MISSED slide-up fade)
            exiting.forEach { item ->
                key("exit_${item.ticket.id}") {
                    ExitingReceiptCard(
                        item = item,
                        cardWidthDp = cardWidth.dp,
                        stepDp = stepDp.dp,
                        compactReceipts = compactReceipts,
                        largerText = largerText,
                        highContrastHud = highContrastHud,
                        onFinished = { exiting.remove(item) }
                    )
                }
            }

            // Active conveyor receipt cards sliding smoothly across rail
            orders.forEachIndexed { idx, ticket ->
                key(ticket.id) {
                    val readyMatch = matchedRecipeId == ticket.recipe.id
                    AnimatedConveyorReceipt(
                        ticket = ticket,
                        slotIndex = idx,
                        cardWidthDp = cardWidth.dp,
                        stepDp = stepDp.dp,
                        isFifoFront = (idx == 0),
                        isReadyToServe = readyMatch,
                        compactReceipts = compactReceipts,
                        largerText = largerText,
                        highContrastHud = highContrastHud,
                        animationsEnabled = animationsEnabled
                    )
                }
            }
        }
    }
}

@Composable
private fun AnimatedConveyorReceipt(
    ticket: OrderTicket,
    slotIndex: Int,
    cardWidthDp: Dp,
    stepDp: Dp,
    isFifoFront: Boolean,
    isReadyToServe: Boolean,
    compactReceipts: Boolean,
    largerText: Boolean,
    highContrastHud: Boolean,
    animationsEnabled: Boolean
) {
    var entered by remember(ticket.id) { mutableStateOf(!animationsEnabled) }
    LaunchedEffect(ticket.id, animationsEnabled) {
        if (animationsEnabled && !entered) {
            delay((slotIndex * 40L).coerceAtMost(140L))
            entered = true
        } else {
            entered = true
        }
    }

    val targetX = stepDp * slotIndex + if (entered) 0.dp else 96.dp
    val animatedX by animateDpAsState(
        targetValue = targetX,
        animationSpec = if (animationsEnabled) {
            spring(dampingRatio = 0.80f, stiffness = Spring.StiffnessMediumLow)
        } else {
            tween(durationMillis = 0)
        },
        label = "receipt_x_${ticket.id}"
    )

    val entryAlpha by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = if (animationsEnabled) tween(200) else tween(0),
        label = "receipt_alpha_${ticket.id}"
    )

    val tiltDeg = remember(ticket.id) {
        val raw = ((ticket.id.hashCode() % 23) / 10f) - 1.1f
        raw.coerceIn(-1.15f, 1.15f)
    }

    Box(
        modifier = Modifier
            .offset { IntOffset(animatedX.roundToPx(), 0) }
            .graphicsLayer {
                alpha = entryAlpha
                rotationZ = if (animationsEnabled) tiltDeg else 0f
            }
    ) {
        PhysicalReceiptPaperCard(
            ticket = ticket,
            receiptNumber = extractReceiptNumber(ticket.id, slotIndex),
            cardWidthDp = cardWidthDp,
            isFifoFront = isFifoFront,
            isReadyToServe = isReadyToServe,
            compactReceipts = compactReceipts,
            largerText = largerText,
            highContrastHud = highContrastHud
        )
    }
}

@Composable
private fun ExitingReceiptCard(
    item: ExitingReceiptItem,
    cardWidthDp: Dp,
    stepDp: Dp,
    compactReceipts: Boolean,
    largerText: Boolean,
    highContrastHud: Boolean,
    onFinished: () -> Unit
) {
    var exitingNow by remember { mutableStateOf(false) }
    LaunchedEffect(item.ticket.id) {
        exitingNow = true
        delay(320)
        onFinished()
    }
    val slideUp by animateDpAsState(
        targetValue = if (exitingNow) (-28).dp else 0.dp,
        animationSpec = tween(300),
        label = "exit_up"
    )
    val fade by animateFloatAsState(
        targetValue = if (exitingNow) 0f else 1f,
        animationSpec = tween(300),
        label = "exit_fade"
    )
    val xPos = stepDp * item.slotIdx

    Box(
        modifier = Modifier
            .offset { IntOffset(xPos.roundToPx(), slideUp.roundToPx()) }
            .graphicsLayer { alpha = fade }
    ) {
        PhysicalReceiptPaperCard(
            ticket = item.ticket,
            receiptNumber = extractReceiptNumber(item.ticket.id, item.slotIdx),
            cardWidthDp = cardWidthDp,
            isFifoFront = false,
            isReadyToServe = item.served,
            exitStampText = if (item.served) "SERVED!" else "MISSED",
            exitStampColor = if (item.served) BasilGreen else Color(0xFFD93025),
            compactReceipts = compactReceipts,
            largerText = largerText,
            highContrastHud = highContrastHud
        )
    }
}

@Composable
fun PhysicalReceiptPaperCard(
    ticket: OrderTicket,
    receiptNumber: String,
    cardWidthDp: Dp,
    isFifoFront: Boolean,
    isReadyToServe: Boolean,
    compactReceipts: Boolean,
    largerText: Boolean,
    highContrastHud: Boolean,
    exitStampText: String? = null,
    exitStampColor: Color = BasilGreen
) {
    val ratio = (ticket.remainingSec / ticket.maxSec).coerceIn(0f, 1f)
    val urgent = ratio < 0.25f
    val barColor = when {
        ratio > 0.50f -> BasilGreen
        ratio > 0.25f -> SaffronGold
        else -> Color(0xFFE63946)
    }

    val shape = remember(ticket.id) {
        TornReceiptShape(seed = ticket.id.hashCode())
    }
    val grouped = remember(ticket.recipe.id) {
        groupReceiptIngredients(ticket.recipe.requiredIngredients)
    }

    val paperBrush = when {
        isReadyToServe -> Brush.verticalGradient(listOf(Color(0xFFECFAEE), Color(0xFFD6F3DC)))
        urgent -> Brush.verticalGradient(listOf(Color(0xFFFFF4F2), Color(0xFFFADAD5)))
        highContrastHud -> Brush.verticalGradient(listOf(Color(0xFFFFFFFF), Color(0xFFFFF3DC)))
        else -> Brush.verticalGradient(listOf(Color(0xFFFFFDF7), Color(0xFFF3E7D0)))
    }

    val outlineColor = when {
        isReadyToServe -> BasilGreen
        urgent -> Color(0xFFD93025)
        isFifoFront -> SaffronGold
        highContrastHud -> Color(0xFF1A100D)
        else -> CocoaOutline.copy(alpha = 0.80f)
    }

    val textBoost = if (largerText) 1.5f else 0f

    Box(
        modifier = Modifier
            .width(cardWidthDp)
            .testTag("order_receipt_${ticket.id}")
            .shadow(elevation = if (isFifoFront) 6.dp else 3.dp, shape = shape)
            .clip(shape)
            .background(paperBrush)
            .border(
                BorderStroke(
                    width = if (isReadyToServe || isFifoFront || highContrastHud) 2.dp else 1.2.dp,
                    color = outlineColor
                ),
                shape = shape
            )
            .drawBehind {
                // Subtle horizontal paper fold crease
                val foldY = size.height * 0.42f
                drawLine(
                    color = Color(0x166B4423),
                    start = Offset(6f, foldY),
                    end = Offset(size.width - 6f, foldY),
                    strokeWidth = 1.dp.toPx()
                )
            }
            .padding(
                start = 7.dp,
                end = 7.dp,
                top = 4.dp,
                bottom = if (compactReceipts) 8.dp else 10.dp
            )
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(if (compactReceipts) 2.dp else 3.dp)
        ) {
            // Clip pin dot + order # + point badge
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = receiptNumber,
                    fontFamily = FontFamily.Monospace,
                    fontSize = (9.5f + textBoost).sp,
                    fontWeight = FontWeight.Bold,
                    color = CocoaMuted
                )

                // Brass pin dot anchored onto conveyor rail
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (isFifoFront) SaffronGold else Color(0xFF7B6352))
                        .border(1.dp, EspressoInk, CircleShape)
                )

                Surface(
                    color = if (isReadyToServe) BasilGreen else Color(0xFFEDE0C9),
                    shape = RoundedCornerShape(4.dp)
                ) {
                    Text(
                        text = when {
                            isReadyToServe -> "SERVE!"
                            isFifoFront -> "NEXT"
                            else -> "+${ticket.recipe.points}"
                        },
                        fontSize = (8.5f + textBoost).sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = if (isReadyToServe) Color.White else EspressoInk,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                        maxLines = 1
                    )
                }
            }

            // Thermal urgency timer bar
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color(0xFFE0D2BC))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction = ratio)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(barColor)
                )
            }

            // Printed Dish Name
            Text(
                text = ticket.recipe.name.uppercase(),
                fontSize = (10f + textBoost).sp,
                lineHeight = (11.5f + textBoost).sp,
                fontWeight = FontWeight.ExtraBold,
                color = if (highContrastHud) Color.Black else EspressoInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            // Dashed receipt perforation divider
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
            ) {
                val dash = 5f
                val gap = 4f
                var x = 0f
                while (x < size.width) {
                    drawLine(
                        color = Color(0x485D4037),
                        start = Offset(x, size.height * 0.5f),
                        end = Offset((x + dash).coerceAtMost(size.width), size.height * 0.5f),
                        strokeWidth = 1.4f
                    )
                    x += dash + gap
                }
            }

            // Grouped Ingredients row with ×count badges & prep pills
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(if (compactReceipts) 3.dp else 4.dp),
                verticalAlignment = Alignment.Top
            ) {
                val iconSize = if (compactReceipts) 20.dp else 23.dp
                grouped.forEach { group ->
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(1.5.dp),
                        modifier = Modifier.weight(1f, fill = false)
                    ) {
                        Box {
                            IngredientIconBadge(spec = group.spec, sizeDp = iconSize)
                            if (group.count > 1) {
                                Surface(
                                    color = EspressoInk,
                                    shape = RoundedCornerShape(4.dp),
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .offset(x = 2.dp, y = 2.dp)
                                ) {
                                    Text(
                                        text = "×${group.count}",
                                        fontSize = 8.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = SaffronGold,
                                        modifier = Modifier.padding(horizontal = 2.5.dp)
                                    )
                                }
                            }
                        }
                        if (!compactReceipts) {
                            PrepActionPill(spec = group.spec)
                        } else {
                            CompactPrepDot(spec = group.spec)
                        }
                    }
                }
            }
        }

        // Transient Stamp Overlay when served or missed
        if (exitStampText != null) {
            Surface(
                color = exitStampColor.copy(alpha = 0.94f),
                shape = RoundedCornerShape(6.dp),
                border = BorderStroke(1.5.dp, Color.White),
                modifier = Modifier
                    .align(Alignment.Center)
                    .graphicsLayer { rotationZ = -9f }
            ) {
                Text(
                    text = exitStampText,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                )
            }
        }
    }
}

@Composable
private fun CompactPrepDot(spec: IngredientSpec) {
    val (tag, color) = when {
        spec.state == ItemPrepState.CHOPPED -> "C" to Color(0xFF28965A)
        spec.state == ItemPrepState.COOKED -> when (spec.type.cookMethod) {
            CookMethod.POT, CookMethod.POT_OR_RAW, CookMethod.POT_OR_PAN, CookMethod.POT_OR_OVEN -> "P" to Color(0xFFD96B27)
            CookMethod.PAN, CookMethod.RAW_OR_PAN -> "F" to Color(0xFFE03E2D)
            CookMethod.OVEN, CookMethod.RAW_OR_OVEN -> "O" to Color(0xFF8C3B2B)
            CookMethod.STEAMER -> "S" to Color(0xFF2E9F8F)
            CookMethod.RAW_ONLY -> "R" to Color(0xFF6B5B56)
        }
        else -> "R" to Color(0xFF6B5B56)
    }
    Surface(color = color, shape = RoundedCornerShape(3.dp)) {
        Text(
            text = tag,
            fontSize = 8.sp,
            fontWeight = FontWeight.ExtraBold,
            color = Color.White,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 0.5.dp)
        )
    }
}
