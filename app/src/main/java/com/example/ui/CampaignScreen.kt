package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.model.LevelCatalog
import com.example.model.LevelConfig
import com.example.model.LevelProgress
import com.example.model.WorldTheme
import com.example.ui.theme.BasilGreen
import com.example.ui.theme.CocoaMuted
import com.example.ui.theme.CocoaOutline
import com.example.ui.theme.EspressoInk
import com.example.ui.theme.SaffronGold
import com.example.ui.theme.WarmCardLight

@Composable
fun CampaignScreen(viewModel: KitchenViewModel) {
    BackHandler { viewModel.navigateTo(AppScreen.MENU) }

    var selectedWorld by rememberSaveable { mutableIntStateOf(0) }
    val progressMap by viewModel.levelProgressMap.collectAsStateWithLifecycle()
    val worldTheme = WorldTheme.entries[selectedWorld]
    val levels = LevelCatalog.forWorld(selectedWorld)

    OvercookedBackdrop {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Compact Top Bar + World Selector Tabs
            Row(
                modifier = Modifier.fillMaxWidth(),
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
                        modifier = Modifier.testTag("campaign_back_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = EspressoInk)
                    }
                }
                Text(
                    text = "Campaign",
                    style = MaterialTheme.typography.titleLarge,
                    color = EspressoInk
                )
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    WorldTheme.entries.forEachIndexed { index, world ->
                        FilterChip(
                            selected = selectedWorld == index,
                            onClick = { selectedWorld = index },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Color(world.accentHex),
                                selectedLabelColor = Color.White,
                                containerColor = WarmCardLight
                            ),
                            label = {
                                Text(
                                    text = "W${index + 1} ${world.title.substringBefore(" ")}",
                                    fontWeight = FontWeight.Bold
                                )
                            },
                            modifier = Modifier.testTag("world_tab_$index")
                        )
                    }
                }
            }

            // Landscape Split: World Diorama Card (Left) + 2x2 Level Grid (Right)
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                val drawableRes = when (selectedWorld) {
                    0 -> R.drawable.img_world_bistro
                    1 -> R.drawable.img_world_sushi
                    2 -> R.drawable.img_world_volcano
                    3 -> R.drawable.img_world_space
                    4 -> R.drawable.img_world_glacier
                    else -> R.drawable.img_world_candy
                }
                val worldStars = levels.sumOf { (progressMap[it.id]?.stars ?: 0L).toInt() }
                val worldMaxStars = levels.size * 3

                Surface(
                    modifier = Modifier
                        .weight(0.68f)
                        .fillMaxHeight(),
                    shape = RoundedCornerShape(20.dp),
                    border = BorderStroke(2.5.dp, CocoaOutline),
                    shadowElevation = 4.dp
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        Image(
                            painter = painterResource(id = drawableRes),
                            contentDescription = worldTheme.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        listOf(Color(0x14000000), Color(0xDC140B09))
                                    )
                                )
                        )
                        Surface(
                            color = Color(0xCC261712),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.5.dp, SaffronGold),
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(Icons.Filled.Star, contentDescription = null, tint = SaffronGold, modifier = Modifier.size(14.dp))
                                Text(
                                    text = "$worldStars/$worldMaxStars",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = Color.White
                                )
                            }
                        }
                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(14.dp)
                        ) {
                            Surface(
                                color = Color(worldTheme.accentHex),
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    text = "WORLD ${selectedWorld + 1}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = worldTheme.title,
                                style = MaterialTheme.typography.titleLarge,
                                color = Color.White
                            )
                            Text(
                                text = worldTheme.subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFFE8DCD4)
                            )
                        }
                    }
                }

                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    modifier = Modifier
                        .weight(1.32f)
                        .fillMaxHeight(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(levels, key = { it.id }) { level ->
                        LandscapeLevelCard(
                            level = level,
                            progress = progressMap[level.id],
                            onPlay = { viewModel.startSoloLevel(level) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LandscapeLevelCard(
    level: LevelConfig,
    progress: LevelProgress?,
    onPlay: () -> Unit
) {
    val stars = (progress?.stars ?: 0L).toInt().coerceIn(0, 3)
    val highScore = (progress?.highScore ?: 0L).toInt()

    OvercookedPanel(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onPlay)
            .testTag("level_card_${level.id}"),
        cornerRadius = 16.dp
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = level.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.ExtraBold,
                    color = EspressoInk,
                    modifier = Modifier.weight(1f),
                    maxLines = 1
                )
                Row {
                    repeat(3) { idx ->
                        Icon(
                            imageVector = if (idx < stars) Icons.Filled.Star else Icons.Outlined.StarOutline,
                            contentDescription = null,
                            tint = if (idx < stars) SaffronGold else CocoaMuted,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            // Recipe Badges
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                level.recipes.forEach { rec ->
                    Surface(
                        color = Color(rec.badgeColorHex).copy(alpha = 0.18f),
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = rec.name,
                            style = MaterialTheme.typography.labelSmall,
                            color = EspressoInk,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (level.hazardWarning != null) {
                        Icon(
                            imageVector = Icons.Filled.Warning,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                    }
                    Text(
                        text = if (highScore > 0) "Best $highScore" else "${level.shiftSeconds}s • 3★ ${level.starThresholds.third}",
                        style = MaterialTheme.typography.labelSmall,
                        color = CocoaMuted
                    )
                }

                OvercookedTactileButton(
                    text = "Cook",
                    color = BasilGreen,
                    height = 36.dp,
                    tag = "play_level_${level.id}",
                    leadingContent = {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                    },
                    onClick = onPlay
                )
            }
        }
    }
}
