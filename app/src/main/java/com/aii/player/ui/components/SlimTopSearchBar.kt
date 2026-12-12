package com.aii.player.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.aii.player.ui.theme.AccentCyan
import com.aii.player.ui.theme.BgDark
import com.aii.player.ui.theme.SurfaceHairline
import com.aii.player.ui.theme.TextPrimary
import com.aii.player.ui.theme.TextSecondary
import com.aii.player.ui.theme.VideoRed

private val SlimSearchShape = RoundedCornerShape(999.dp)

/**
 * Compact 34dp pure-OLED top bar:
 * [ 1/3-width Search pill ]  <space>  [ いいね icon ]  [ 非表示 icon ]  [ 一覧 icon ]  [ 設定 icon ]
 */
@Composable
fun SlimTopSearchBar(
    isFavoritesSelected: Boolean,
    hasFavorites: Boolean,
    isDenseGridMode: Boolean,
    hasHiddenItems: Boolean,
    onSearchClick: () -> Unit,
    onToggleFavorites: () -> Unit,
    onOpenHiddenManager: () -> Unit,
    onToggleDenseGrid: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val favBg by animateColorAsState(
        targetValue = when {
            isFavoritesSelected -> VideoRed.copy(alpha = 0.22f)
            hasFavorites -> VideoRed.copy(alpha = 0.12f)
            else -> BgDark
        },
        animationSpec = tween(150),
        label = "favBtnBg"
    )
    val favBorder by animateColorAsState(
        targetValue = when {
            isFavoritesSelected -> VideoRed
            hasFavorites -> VideoRed.copy(alpha = 0.55f)
            else -> SurfaceHairline
        },
        animationSpec = tween(150),
        label = "favBtnBorder"
    )
    val favTint by animateColorAsState(
        targetValue = if (isFavoritesSelected || hasFavorites) VideoRed else TextSecondary,
        animationSpec = tween(150),
        label = "favBtnTint"
    )
    val gridBg by animateColorAsState(
        targetValue = if (isDenseGridMode) AccentCyan.copy(alpha = 0.20f) else BgDark,
        animationSpec = tween(160),
        label = "gridBtnBg"
    )
    val gridBorder by animateColorAsState(
        targetValue = if (isDenseGridMode) AccentCyan else SurfaceHairline,
        animationSpec = tween(160),
        label = "gridBtnBorder"
    )
    val gridContent by animateColorAsState(
        targetValue = if (isDenseGridMode) AccentCyan else TextPrimary,
        animationSpec = tween(160),
        label = "gridBtnContent"
    )
    val hiddenTint by animateColorAsState(
        targetValue = if (hasHiddenItems) AccentCyan else TextSecondary,
        animationSpec = tween(160),
        label = "hiddenBtnTint"
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = 10.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Compact 1/3-width search trigger pill on the left
        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.CenterStart
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth(0.38f)
                    .widthIn(min = 82.dp)
                    .height(34.dp)
                    .clip(SlimSearchShape)
                    .background(BgDark)
                    .border(0.5.dp, SurfaceHairline, SlimSearchShape)
                    .clickable(onClick = onSearchClick)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = "検索",
                    tint = AccentCyan,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = "検索",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    maxLines = 1
                )
            }
        }

        Spacer(modifier = Modifier.width(6.dp))

        // Favorites (いいね) icon button placed immediately to the left of the Hide icon
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(favBg)
                .border(0.5.dp, favBorder, CircleShape)
                .clickable(onClick = onToggleFavorites),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (isFavoritesSelected || hasFavorites) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                contentDescription = "いいね",
                tint = favTint,
                modifier = Modifier.size(17.dp)
            )
        }

        Spacer(modifier = Modifier.width(5.dp))

        // Icon-only Hide Manager button placed immediately left of the Grid button
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(if (hasHiddenItems) AccentCyan.copy(alpha = 0.14f) else BgDark)
                .border(0.5.dp, if (hasHiddenItems) AccentCyan.copy(alpha = 0.55f) else SurfaceHairline, CircleShape)
                .clickable(onClick = onOpenHiddenManager),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.VisibilityOff,
                contentDescription = "非表示",
                tint = hiddenTint,
                modifier = Modifier.size(17.dp)
            )
        }

        Spacer(modifier = Modifier.width(5.dp))

        // Icon-only 36-item Grid / List view toggle button (no text)
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(gridBg)
                .border(0.5.dp, gridBorder, CircleShape)
                .clickable(onClick = onToggleDenseGrid),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (isDenseGridMode) Icons.Rounded.GridView else Icons.Rounded.ViewAgenda,
                contentDescription = "一覧",
                tint = gridContent,
                modifier = Modifier.size(17.dp)
            )
        }

        Spacer(modifier = Modifier.width(4.dp))

        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .clickable(onClick = onOpenSettings),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Settings,
                contentDescription = "設定",
                tint = AccentCyan,
                modifier = Modifier.size(19.dp)
            )
        }
    }
}
