package com.lanvize.beauty.ui.beauty

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.lanvize.beauty.beauty.BeautyConfig
import com.lanvize.beauty.ui.common.debouncedClickable

/**
 * Shared collapsed bottom bar for camera/editor: icon+label entries on left/right halves,
 * center slot injected per page (camera=shutter, editor=save). Semi-transparent rounded bar per camera-main design.
 *
 * @param onOpenPanel Opens the panel for the tapped [BeautyConfig.PanelTab]
 * @param center Center button slot (shutter / save)
 * @param tools Entry list; default [BeautyConfig.cameraTools] (face / makeup / filter / sticker-effects)
 */
@Composable
fun BeautyEntryBar(
    onOpenPanel: (BeautyConfig.PanelTab) -> Unit,
    center: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    tools: List<BeautyConfig.CameraTool> = BeautyConfig.cameraTools,
) {
    val splitAt = tools.size / 2
    Row(
        modifier = modifier
            .background(
                Color(0xCC000000),
                RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
            )
            .navigationBarsPadding()
            .padding(start = 8.dp, end = 8.dp, top = 18.dp, bottom = 22.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        tools.take(splitAt).forEach { EntryItem(it, onOpenPanel) }
        center()
        tools.drop(splitAt).forEach { EntryItem(it, onOpenPanel) }
    }
}

@Composable
private fun EntryItem(tool: BeautyConfig.CameraTool, onOpenPanel: (BeautyConfig.PanelTab) -> Unit) {
    Column(
        modifier = Modifier
            .debouncedClickable { onOpenPanel(tool.tab) }
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            painter = painterResource(tool.icon),
            contentDescription = stringResource(tool.titleRes),
            tint = Color.White,
            modifier = Modifier.size(26.dp),
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = stringResource(tool.titleRes),
            color = Color.White,
            style = MaterialTheme.typography.labelMedium,
        )
    }
}
