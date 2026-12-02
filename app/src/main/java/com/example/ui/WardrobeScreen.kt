package com.example.ui

import android.opengl.GLSurfaceView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Checkroom
import androidx.compose.material.icons.filled.Diamond
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MonetizationOn
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.engine.ChefPreviewRenderer
import com.example.model.ChefOutfit
import com.example.model.ChefSkin
import com.example.model.ChefTrail
import com.example.model.EconomyCatalog
import com.example.ui.theme.BasilGreen
import com.example.ui.theme.BerryChef
import com.example.ui.theme.CocoaMuted
import com.example.ui.theme.CocoaOutline
import com.example.ui.theme.EspressoInk
import com.example.ui.theme.FlameTerracotta
import com.example.ui.theme.SaffronGold
import com.example.ui.theme.SkyChef
import com.example.ui.theme.WarmCardLight

@Composable
fun WardrobeScreen(viewModel: KitchenViewModel) {
    BackHandler { viewModel.navigateTo(AppScreen.MENU) }

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val profileUi by viewModel.profileState.collectAsStateWithLifecycle()
    val prof = (profileUi as? UiState.Success)?.data ?: viewModel.currentProfile()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val statusMsg by viewModel.statusMessage.collectAsStateWithLifecycle()

    var displayName by remember(prof.displayName) { mutableStateOf(prof.displayName) }
    var selectedSkinId by remember(prof.chefSkinId) { mutableStateOf(prof.chefSkinId) }
    var selectedOutfitId by remember(prof.equippedOutfitId) { mutableStateOf(prof.equippedOutfitId) }
    var selectedTrailId by remember(prof.equippedTrailId) { mutableStateOf(prof.equippedTrailId) }

    var previewSkinId by remember(prof.chefSkinId) { mutableStateOf(prof.chefSkinId) }
    var previewOutfitId by remember(prof.equippedOutfitId) { mutableStateOf(prof.equippedOutfitId) }
    var previewTrailId by remember(prof.equippedTrailId) { mutableStateOf(prof.equippedTrailId) }

    var activeTab by rememberSaveable { mutableIntStateOf(0) } // 0 Hats, 1 Outfits, 2 Trails, 3 Daily Quests

    val unlockedSet = remember(prof.unlockedCosmetics) {
        prof.unlockedCosmetics.toSet() + setOf("classic_toque", "onion_cap", "classic_apron", "trail_flour")
    }

    val previewRenderer = remember {
        ChefPreviewRenderer(
            assetManager = context.assets,
            skinProvider = { ChefSkin.fromId(previewSkinId) },
            outfitProvider = { ChefOutfit.fromId(previewOutfitId) },
            trailProvider = { ChefTrail.fromId(previewTrailId) }
        )
    }

    val previewView = remember {
        GLSurfaceView(context).apply {
            setEGLContextClientVersion(2)
            setRenderer(previewRenderer)
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        }
    }

    DisposableEffect(lifecycleOwner, previewView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> previewView.onResume()
                Lifecycle.Event.ON_PAUSE -> previewView.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    OvercookedBackdrop {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Top Bar: Back + Title + Wallet (Coins & Gems) + Save CTA
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Surface(
                        color = WarmCardLight,
                        shape = CircleShape,
                        border = BorderStroke(2.dp, CocoaOutline),
                        modifier = Modifier.size(44.dp)
                    ) {
                        IconButton(
                            onClick = { viewModel.navigateTo(AppScreen.MENU) },
                            modifier = Modifier.testTag("wardrobe_back_button")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = EspressoInk)
                        }
                    }
                    Text("Chef Shop & Style", style = MaterialTheme.typography.titleLarge, color = EspressoInk)
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    WalletPill(coins = prof.coins, gems = prof.gems)
                    OvercookedTactileButton(
                        text = if (busy) "Saving..." else "Save & Equip",
                        color = BasilGreen,
                        enabled = !busy && displayName.isNotBlank(),
                        height = 42.dp,
                        tag = "save_wardrobe_button",
                        onClick = {
                            viewModel.equipChefLoadout(
                                skinId = selectedSkinId,
                                outfitId = selectedOutfitId,
                                trailId = selectedTrailId,
                                displayName = displayName,
                                exitAfterSave = true
                            )
                        }
                    )
                }
            }

            if (statusMsg != null) {
                OvercookedPanel(
                    backgroundColor = Color(0xFFFFECB3),
                    cornerRadius = 10.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { viewModel.clearStatusMessage() }
                ) {
                    Text(
                        text = statusMsg ?: "",
                        style = MaterialTheme.typography.bodyMedium,
                        color = EspressoInk,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                    )
                }
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Left: Live 3D Chef Preview + Equipped Summary + Name Input
                Column(
                    modifier = Modifier
                        .weight(0.76f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        border = BorderStroke(2.5.dp, CocoaOutline)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(previewRenderer) {
                                    detectHorizontalDragGestures { _, dragAmount ->
                                        previewRenderer.userSpinOffsetDeg =
                                            (previewRenderer.userSpinOffsetDeg + dragAmount * 0.65f) % 360f
                                    }
                                }
                        ) {
                            AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
                            Surface(
                                color = Color(0xB8261712),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(8.dp)
                            ) {
                                Text(
                                    text = "Drag to spin",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                            Surface(
                                color = Color(0xCC261712),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(8.dp)
                            ) {
                                Text(
                                    text = "${ChefSkin.fromId(previewSkinId).displayName} • ${ChefOutfit.fromId(previewOutfitId).displayName} • ${ChefTrail.fromId(previewTrailId).displayName}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = SaffronGold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    maxLines = 1
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = displayName,
                        onValueChange = { if (it.length <= 32) displayName = it },
                        label = { Text("Chef Name") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("chef_name_input")
                    )
                }

                // Right: 4 Boutique Tabs + Cosmetic Grid / Quests
                Column(
                    modifier = Modifier
                        .weight(1.24f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        BoutiqueTabChip(
                            label = "Hats (${ChefSkin.entries.size})",
                            selected = activeTab == 0,
                            accent = FlameTerracotta,
                            tag = "shop_tab_hats",
                            onClick = { activeTab = 0 }
                        )
                        BoutiqueTabChip(
                            label = "Outfits (${ChefOutfit.entries.size})",
                            selected = activeTab == 1,
                            accent = SkyChef,
                            tag = "shop_tab_outfits",
                            onClick = { activeTab = 1 }
                        )
                        BoutiqueTabChip(
                            label = "Trails (${ChefTrail.entries.size})",
                            selected = activeTab == 2,
                            accent = BerryChef,
                            tag = "shop_tab_trails",
                            onClick = { activeTab = 2 }
                        )
                        val claimableCount = EconomyCatalog.dailyChallenges.count { ch ->
                            val prog = if (ch.isOrdersChallenge) prof.dailyOrdersProgress else prof.dailyShiftsProgress
                            prog >= ch.targetCount && ch.id !in prof.dailyClaimedIds
                        }
                        BoutiqueTabChip(
                            label = if (claimableCount > 0) "Quests ($claimableCount!)" else "Daily Quests",
                            selected = activeTab == 3,
                            accent = BasilGreen,
                            tag = "shop_tab_quests",
                            onClick = { activeTab = 3 }
                        )
                    }

                    when (activeTab) {
                        0 -> {
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(2),
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items(ChefSkin.entries) { skin ->
                                    val unlocked = skin.id in unlockedSet || (skin.coinCost == 0 && skin.gemCost == 0)
                                    val isEquipped = selectedSkinId == skin.id
                                    val isPreviewing = previewSkinId == skin.id
                                    CosmeticCard(
                                        title = skin.displayName,
                                        swatchColor = Color(skin.accentHex),
                                        icon = Icons.Filled.Face,
                                        unlocked = unlocked,
                                        isEquipped = isEquipped,
                                        isPreviewing = isPreviewing,
                                        coinCost = skin.coinCost,
                                        gemCost = skin.gemCost,
                                        canAfford = prof.coins >= skin.coinCost && prof.gems >= skin.gemCost,
                                        busy = busy,
                                        tag = "skin_option_${skin.id}",
                                        onCardClick = {
                                            previewSkinId = skin.id
                                            if (unlocked) selectedSkinId = skin.id
                                        },
                                        onBuyClick = {
                                            viewModel.purchaseAndEquipCosmetic(
                                                cosmeticId = skin.id,
                                                coinCost = skin.coinCost,
                                                gemCost = skin.gemCost,
                                                category = "skin",
                                                displayName = displayName
                                            )
                                        }
                                    )
                                }
                            }
                        }

                        1 -> {
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(2),
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items(ChefOutfit.entries) { outfit ->
                                    val unlocked = outfit.id in unlockedSet || (outfit.coinCost == 0 && outfit.gemCost == 0)
                                    val isEquipped = selectedOutfitId == outfit.id
                                    val isPreviewing = previewOutfitId == outfit.id
                                    CosmeticCard(
                                        title = outfit.displayName,
                                        swatchColor = Color(outfit.trimHex),
                                        icon = Icons.Filled.Checkroom,
                                        unlocked = unlocked,
                                        isEquipped = isEquipped,
                                        isPreviewing = isPreviewing,
                                        coinCost = outfit.coinCost,
                                        gemCost = outfit.gemCost,
                                        canAfford = prof.coins >= outfit.coinCost && prof.gems >= outfit.gemCost,
                                        busy = busy,
                                        tag = "outfit_option_${outfit.id}",
                                        onCardClick = {
                                            previewOutfitId = outfit.id
                                            if (unlocked) selectedOutfitId = outfit.id
                                        },
                                        onBuyClick = {
                                            viewModel.purchaseAndEquipCosmetic(
                                                cosmeticId = outfit.id,
                                                coinCost = outfit.coinCost,
                                                gemCost = outfit.gemCost,
                                                category = "outfit",
                                                displayName = displayName
                                            )
                                        }
                                    )
                                }
                            }
                        }

                        2 -> {
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(2),
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items(ChefTrail.entries) { trail ->
                                    val unlocked = trail.id in unlockedSet || (trail.coinCost == 0 && trail.gemCost == 0)
                                    val isEquipped = selectedTrailId == trail.id
                                    val isPreviewing = previewTrailId == trail.id
                                    CosmeticCard(
                                        title = trail.displayName,
                                        swatchColor = Color(trail.colorHex),
                                        icon = Icons.Filled.AutoAwesome,
                                        unlocked = unlocked,
                                        isEquipped = isEquipped,
                                        isPreviewing = isPreviewing,
                                        coinCost = trail.coinCost,
                                        gemCost = trail.gemCost,
                                        canAfford = prof.coins >= trail.coinCost && prof.gems >= trail.gemCost,
                                        busy = busy,
                                        tag = "trail_option_${trail.id}",
                                        onCardClick = {
                                            previewTrailId = trail.id
                                            if (unlocked) selectedTrailId = trail.id
                                        },
                                        onBuyClick = {
                                            viewModel.purchaseAndEquipCosmetic(
                                                cosmeticId = trail.id,
                                                coinCost = trail.coinCost,
                                                gemCost = trail.gemCost,
                                                category = "trail",
                                                displayName = displayName
                                            )
                                        }
                                    )
                                }
                            }
                        }

                        else -> {
                            LazyColumn(
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items(EconomyCatalog.dailyChallenges, key = { it.id }) { ch ->
                                    val rawProgress = if (ch.isOrdersChallenge) prof.dailyOrdersProgress.toInt() else prof.dailyShiftsProgress.toInt()
                                    val clamped = rawProgress.coerceAtMost(ch.targetCount)
                                    val claimed = ch.id in prof.dailyClaimedIds
                                    val ready = rawProgress >= ch.targetCount && !claimed

                                    OvercookedPanel(
                                        backgroundColor = if (ready) Color(0xFFE7F9EC) else WarmCardLight,
                                        cornerRadius = 14.dp,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Surface(
                                                color = if (ready) BasilGreen else SaffronGold,
                                                shape = CircleShape,
                                                border = BorderStroke(1.5.dp, CocoaOutline),
                                                modifier = Modifier.size(40.dp)
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Icon(
                                                        imageVector = Icons.Filled.EmojiEvents,
                                                        contentDescription = null,
                                                        tint = if (ready) Color.White else EspressoInk,
                                                        modifier = Modifier.size(20.dp)
                                                    )
                                                }
                                            }
                                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                                Text(ch.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = EspressoInk)
                                                Text("${ch.description} ($clamped/${ch.targetCount})", style = MaterialTheme.typography.labelSmall, color = CocoaMuted)
                                                LinearProgressIndicator(
                                                    progress = { clamped.toFloat() / ch.targetCount.toFloat() },
                                                    color = if (ready || claimed) BasilGreen else FlameTerracotta,
                                                    trackColor = Color(0xFFE4D5C7),
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .height(6.dp)
                                                        .clip(RoundedCornerShape(3.dp))
                                                )
                                                Text(
                                                    text = "Reward: +${ch.rewardCoins} Coins • +${ch.rewardGems} Gems",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = FlameTerracotta
                                                )
                                            }
                                            OvercookedTactileButton(
                                                text = when {
                                                    claimed -> "Claimed"
                                                    ready -> "Claim!"
                                                    else -> "$clamped/${ch.targetCount}"
                                                },
                                                color = when {
                                                    claimed -> Color(0xFF8C7D77)
                                                    ready -> BasilGreen
                                                    else -> SaffronGold
                                                },
                                                textColor = if (ready || claimed) Color.White else EspressoInk,
                                                enabled = ready && !busy,
                                                height = 38.dp,
                                                tag = "claim_quest_${ch.id}",
                                                onClick = { viewModel.claimDailyChallenge(ch) }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun WalletPill(coins: Long, gems: Long) {
    Surface(
        color = WarmCardLight,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(2.dp, CocoaOutline)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(Icons.Filled.MonetizationOn, contentDescription = "Coins", tint = SaffronGold, modifier = Modifier.size(18.dp))
                Text("$coins", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.ExtraBold, color = EspressoInk)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(Icons.Filled.Diamond, contentDescription = "Gems", tint = SkyChef, modifier = Modifier.size(17.dp))
                Text("$gems", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.ExtraBold, color = EspressoInk)
            }
        }
    }
}

@Composable
private fun BoutiqueTabChip(
    label: String,
    selected: Boolean,
    accent: Color,
    tag: String,
    onClick: () -> Unit
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, fontWeight = FontWeight.Bold) },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = accent,
            selectedLabelColor = Color.White,
            containerColor = WarmCardLight
        ),
        modifier = Modifier.testTag(tag)
    )
}

@Composable
private fun CosmeticCard(
    title: String,
    swatchColor: Color,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    unlocked: Boolean,
    isEquipped: Boolean,
    isPreviewing: Boolean,
    coinCost: Int,
    gemCost: Int,
    canAfford: Boolean,
    busy: Boolean,
    tag: String,
    onCardClick: () -> Unit,
    onBuyClick: () -> Unit
) {
    OvercookedPanel(
        backgroundColor = when {
            isEquipped -> Color(0xFFFFE7D1)
            isPreviewing -> Color(0xFFFFF3E0)
            else -> WarmCardLight
        },
        borderWidth = if (isEquipped || isPreviewing) 2.5.dp else 1.5.dp,
        cornerRadius = 14.dp,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onCardClick)
            .testTag(tag)
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    color = swatchColor,
                    shape = CircleShape,
                    border = BorderStroke(1.5.dp, CocoaOutline),
                    modifier = Modifier.size(34.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(icon, contentDescription = null, tint = EspressoInk, modifier = Modifier.size(18.dp))
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = EspressoInk,
                    modifier = Modifier.weight(1f),
                    maxLines = 1
                )
                when {
                    isEquipped -> Icon(Icons.Filled.Check, contentDescription = "Equipped", tint = FlameTerracotta, modifier = Modifier.size(18.dp))
                    !unlocked -> Icon(Icons.Filled.Lock, contentDescription = "Locked", tint = CocoaMuted, modifier = Modifier.size(16.dp))
                }
            }

            if (!unlocked) {
                val priceLabel = if (gemCost > 0) "Unlock $gemCost Gems" else "Unlock $coinCost Coins"
                OvercookedTactileButton(
                    text = priceLabel,
                    color = if (canAfford) (if (gemCost > 0) SkyChef else SaffronGold) else Color(0xFFB5A7A1),
                    textColor = if (canAfford && gemCost == 0) EspressoInk else Color.White,
                    enabled = canAfford && !busy,
                    height = 32.dp,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onBuyClick
                )
            } else {
                Text(
                    text = if (isEquipped) "Equipped" else "Tap to equip",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (isEquipped) FlameTerracotta else BasilGreen
                )
            }
        }
    }
}
