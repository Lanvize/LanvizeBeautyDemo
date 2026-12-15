package com.lanvize.beauty.ui.home

import android.content.Intent
import android.net.Uri

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.paint
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lanvize.beauty.R
import com.lanvize.beauty.beauty.BeautyConfig
import com.lanvize.beauty.ui.common.LanguageSwitcher
import com.lanvize.beauty.ui.common.noRippleDebouncedClickable
import com.qv.beauty.api.style.BeautyStyleType

/** Ripple-free click: no default ripple rectangle/block background; only the debounced click callback. */
@Composable
private fun Modifier.noRippleClickable(onClick: () -> Unit): Modifier =
    noRippleDebouncedClickable(onClick = onClick)

private val CameraPurple = Color(0xFF7C5CFC)
private val EditPhotoBlack = Color(0xFF17171C)
private val GridIconBg = Color(0xFFF7F6FC)
private val ThumbPlaceholder = Color(0xFFEDE8F5)

/**
 * Home screen (light brand look): Banner + two main entries + 8-grid + fun stickers / style makeup horizontal sections.
 *
 * Display-only with navigation callbacks (no ViewModel). All entry points (grid / fun stickers / style makeup) deep-link to matching camera panels.
 * Icons and Banner come from project res (design assets) to match the mockups.
 */
@Composable
fun HomeScreen(
    onOpenCamera: () -> Unit,
    onOpenEditor: () -> Unit,
    onOpenPanel: (BeautyConfig.PanelTab) -> Unit,
    onOpenStyle: (BeautyStyleType) -> Unit,
) {
    // Lower-half background (lavender→white gradient) as a full-screen fixed base; Banner stacks on top.
    // Matches design: lavender gradient continues under Banner through main entries / grid / horizontal sections.
    Box(
        modifier = Modifier
            .fillMaxSize()
            .paint(
                painter = painterResource(R.drawable.ic_main_bottom_bg),
                contentScale = ContentScale.FillBounds,
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
        ) {
            Banner()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp, bottom = 32.dp),
            ) {
                MainEntries(
                    onOpenCamera = onOpenCamera,
                    onEditPhoto = onOpenEditor,
                )
                Spacer(Modifier.height(20.dp))
                FunctionGrid(onOpenPanel = onOpenPanel)
                Spacer(Modifier.height(24.dp))
                SectionTitle(stringResource(R.string.home_section_stickers))
                FunStickerRow(onOpenSticker = { onOpenPanel(BeautyConfig.PanelTab.Sticker) })
                Spacer(Modifier.height(24.dp))
                SectionTitle(stringResource(R.string.home_section_style))
                StyleRow(onOpenStyle = onOpenStyle)
            }
        }
        // Top-right actions: WhatsApp marketing contact + language switch (Simplified Chinese / English).
        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(top = 8.dp, end = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WhatsAppContactButton()
            LanguageSwitcher()
        }
    }
}

@Composable
private fun Banner() {
    // Full design Banner (title, tagline, comparison samples). Original aspect ~1.29; FillWidth is too tall and pushes content off-screen.
    // Use a wider aspect + Crop to reduce height, TopCenter-aligned: keep top edge, crop bottom padding for one-screen layout.
    Image(
        painter = painterResource(R.drawable.ic_main_top_bg),
        contentDescription = stringResource(R.string.home_banner_desc),
        contentScale = ContentScale.Crop,
        alignment = Alignment.TopCenter,
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1.6f),
    )
}

@Composable
private fun MainEntries(onOpenCamera: () -> Unit, onEditPhoto: () -> Unit) {
    val cameraCd = stringResource(R.string.home_sem_camera_entry)
    val editorCd = stringResource(R.string.home_sem_editor_entry)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        EntryCard(
            title = stringResource(R.string.home_entry_camera),
            icon = R.drawable.ic_home_camera,
            container = CameraPurple,
            modifier = Modifier
                .weight(1f)
                .semantics { contentDescription = cameraCd }
                .noRippleClickable(onClick = onOpenCamera),
        )
        EntryCard(
            title = stringResource(R.string.home_entry_editor),
            icon = R.drawable.ic_home_add,
            container = EditPhotoBlack,
            modifier = Modifier
                .weight(1f)
                .semantics { contentDescription = editorCd }
                .noRippleClickable(onClick = onEditPhoto),
        )
    }
}

@Composable
private fun EntryCard(
    title: String,
    icon: Int,
    container: Color,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .height(64.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(container),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Image(
            painter = painterResource(icon),
            contentDescription = null,
            modifier = Modifier.size(24.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = title,
            color = Color.White,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun SectionTitle(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onBackground,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
private fun FunctionGrid(
    onOpenPanel: (BeautyConfig.PanelTab) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        HomeContent.gridItems.chunked(4).forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                rowItems.forEach { item ->
                    GridCell(
                        item = item,
                        onClick = { item.panel?.let(onOpenPanel) },
                        modifier = Modifier.weight(1f),
                    )
                }
                repeat(4 - rowItems.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun GridCell(
    item: HomeContent.GridItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val nameCd = stringResource(item.nameRes)
    Column(
        modifier = modifier
            .semantics { contentDescription = nameCd }
            .noRippleClickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .shadow(2.dp, CircleShape)
                    .clip(CircleShape)
                    .background(GridIconBg),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    painter = painterResource(item.icon),
                    contentDescription = null,
                    modifier = Modifier.size(28.dp),
                )
            }
            if (item.badgeRes != null) {
                Text(
                    text = stringResource(item.badgeRes),
                    color = Color.White,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 6.dp, y = (-4).dp)
                        .clip(RoundedCornerShape(50))
                        .background(CameraPurple)
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
        }
        Text(
            text = stringResource(item.nameRes),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
    }
}

@Composable
private fun FunStickerRow(onOpenSticker: () -> Unit) {
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        items(HomeContent.funStickers) { sticker ->
            val stickerName = stringResource(sticker.nameRes)
            ThumbCard(
                name = stickerName,
                onClick = onOpenSticker,
                contentDesc = stickerName,
                image = sticker.image,
            )
        }
    }
}

@Composable
private fun StyleRow(onOpenStyle: (BeautyStyleType) -> Unit) {
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        items(HomeContent.styleEntries) { entry ->
            val entryName = stringResource(entry.nameRes)
            ThumbCard(
                name = entryName,
                onClick = { onOpenStyle(entry.type) },
                contentDesc = entryName,
                image = entry.icon,
            )
        }
    }
}

/**
 * Horizontal-section thumbnail card: shows sample [image] when non-null (fun stickers); otherwise a text placeholder (style makeup has no samples yet).
 */
@Composable
private fun ThumbCard(
    name: String,
    onClick: () -> Unit,
    contentDesc: String,
    @DrawableRes image: Int? = null,
) {
    Column(
        modifier = Modifier
            .width(76.dp)
            .semantics { contentDescription = contentDesc }
            .noRippleClickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.82f)
                .clip(RoundedCornerShape(14.dp))
                .background(ThumbPlaceholder),
            contentAlignment = Alignment.Center,
        ) {
            if (image != null) {
                Image(
                    painter = painterResource(image),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Text(
                    text = name,
                    color = CameraPurple,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Text(
            text = name,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
    }
}

/** Opens the WhatsApp marketing chat link in the system browser. */
@Composable
private fun WhatsAppContactButton() {
    val context = LocalContext.current
    val whatsappCd = stringResource(R.string.whatsapp_contact_cd)
    Surface(
        onClick = {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/8619183991981"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(intent) }
        },
        shape = CircleShape,
        color = Color.White.copy(alpha = 0.88f),
        shadowElevation = 2.dp,
        modifier = Modifier
            .size(32.dp)
            .semantics { contentDescription = whatsappCd },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.Outlined.ChatBubbleOutline,
                contentDescription = null,
                tint = Color(0xFF17171C),
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
