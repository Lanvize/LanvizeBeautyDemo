package com.lanvize.beauty.ui.beauty

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lanvize.beauty.ui.common.debouncedClickable

/**
 * Generic option row: horizontal scroll of icon thumbnail + text label. Icons from [icon] (`@DrawableRes`).
 */
@Composable
fun <T> OptionRow(
    items: List<T>,
    label: @Composable (T) -> String,
    icon: (T) -> Int,
    selected: (T) -> Boolean,
    onClick: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
    ) {
        items(items) { item ->
            OptionChip(
                name = label(item),
                icon = icon(item),
                selected = selected(item),
                onClick = { onClick(item) },
            )
        }
    }
}

private val OptionAccent = Color(0xFF8B5CFF)
private val OptionChipBg = Color(0xFF2A2A33)
private val OptionLabel = Color(0xFFC8C8D0)

@Composable
fun OptionChip(
    name: String,
    @DrawableRes icon: Int,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.width(54.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(46.dp)
                .clip(CircleShape)
                .background(OptionChipBg)
                .then(
                    if (selected) Modifier.border(1.5.dp, OptionAccent, CircleShape) else Modifier
                )
                .debouncedClickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painterResource(icon),
                contentDescription = name,
                contentScale = ContentScale.Fit,
                modifier = Modifier.size(26.dp),
            )
        }
        Text(
            text = name,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = if (selected) OptionAccent else OptionLabel,
        )
    }
}

/**
 * Makeup/style option row: horizontal scroll of rounded-rect thumbnail + text label.
 * Thumbnails are square rounded rects with crop fill; None item shows a centered icon.
 */
@Composable
fun <T> ThumbOptionRow(
    items: List<T>,
    label: @Composable (T) -> String,
    icon: (T) -> Int,
    isNone: (T) -> Boolean,
    selected: (T) -> Boolean,
    onClick: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
    ) {
        items(items) { item ->
            ThumbOptionChip(
                name = label(item),
                icon = icon(item),
                isNone = isNone(item),
                selected = selected(item),
                onClick = { onClick(item) },
            )
        }
    }
}

private val ThumbChipCorner = RoundedCornerShape(12.dp)

@Composable
fun ThumbOptionChip(
    name: String,
    @DrawableRes icon: Int,
    isNone: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.width(52.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(ThumbChipCorner)
                .background(OptionChipBg)
                .then(
                    if (selected) Modifier.border(2.dp, OptionAccent, ThumbChipCorner) else Modifier
                )
                .debouncedClickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            if (isNone) {
                Image(
                    painter = painterResource(icon),
                    contentDescription = name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(28.dp),
                )
            } else {
                Image(
                    painter = painterResource(icon),
                    contentDescription = name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Text(
            text = name,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = if (selected) OptionAccent else OptionLabel,
        )
    }
}

/**
 * Intensity slider (0~1).
 */
@Composable
fun IntensitySlider(
    label: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.width(48.dp),
        )
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = 0f..1f,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = "${(value * 100).toInt()}",
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.width(32.dp),
        )
    }
}
