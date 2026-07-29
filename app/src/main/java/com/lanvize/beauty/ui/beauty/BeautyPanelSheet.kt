package com.lanvize.beauty.ui.beauty

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.lanvize.beauty.R
import com.lanvize.beauty.beauty.BeautyConfig
import com.lanvize.beauty.ui.common.debouncedClickable
import com.qv.beauty.api.effects.BeautyEffectsType
import com.qv.beauty.api.style.BeautyStyleType
import com.qv.beauty.api.virtual.BeautyVirtualType
import java.io.File
import kotlin.math.roundToInt

private val PanelBg = Color(0xFF18181E)
private val PanelAccent = Color(0xFF8B5CFF)
private val PanelText = Color(0xFFEDEDF2)
private val PanelTextDim = Color(0xFF9A9AA6)
private val ChipBg = Color(0xFF2A2A33)

/**
 * Value/onChange for the intensity slider of the current selection (follows active tab).
 * When [label] is non-null, show it left of the slider (style has separate makeup/filter sliders).
 */
private data class SliderSpec(
    val value: Float,
    val onChange: (Float) -> Unit,
    val label: String? = null,
)

/**
 * Shared beauty panel (camera/editor, design-faithful):
 * floating intensity slider (value + compare) → panel card (sub-tabs + enable toggle + icon rows) → action row (reset / center / collapse).
 *
 * - [entry] drives sub-tabs and content groups (face basic/advanced, makeup single/style, effects sticker/effects/virtual).
 * - [center] action-row center slot: camera passes shutter, editor passes circular save.
 * - [trailing] right of slider row (compare / mirror); host page supplies behavior.
 */
@Composable
fun BeautyPanel(
    state: BeautyPanelUiState,
    entry: BeautyConfig.PanelEntry,
    controller: BeautyPanelController,
    onCollapse: () -> Unit,
    center: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    // Face basic/advanced sub-tabs are local UI state (both map to PanelTab.Face)
    var faceAdvanced by remember(entry) { mutableStateOf(false) }
    val subTabs = BeautyConfig.subTabsOf(entry)
    val activeSubTab = currentSubTab(entry, state.tab, faceAdvanced)

    val sliders = computeSliders(state, controller)

    Column(modifier = modifier.fillMaxWidth()) {
        // Floating slider above panel card, over image bottom.
        // Style has makeup + filter sliders; compare/mirror button vertically centered across the column.
        if (sliders.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    // Consume taps on slider row padding (including track vertical inset) so they stay in-panel
                    // and do not pass through to the dimmer below and collapse the panel while dragging.
                    // Before padding: hit target includes padded row including top/bottom inset.
                    .pointerInput(Unit) { detectTapGestures {} }
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    sliders.forEach { slider ->
                        FloatingSlider(
                            value = slider.value,
                            onValueChange = slider.onChange,
                            label = slider.label,
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                if (trailing != null) {
                    trailing()
                } else {
                    Icon(
                        Icons.Filled.CompareArrows,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                .background(PanelBg)
                // Consume taps on empty panel card area so they do not pass through to full-screen dimmer
                .pointerInput(Unit) { detectTapGestures {} }
                // Animate card height from bottom when content height changes between features
                .animateContentSize(
                    animationSpec = tween(280),
                    alignment = Alignment.BottomCenter,
                )
                // Background reaches screen bottom; inset content for nav bar only, avoid hollow gap
                .navigationBarsPadding()
                .padding(top = 12.dp, bottom = 10.dp)
                .heightIn(min = 150.dp),
        ) {
            if (subTabs.isNotEmpty()) {
                SubTabRow(
                    subTabs = subTabs,
                    active = activeSubTab,
                    onSelect = { sub ->
                        when (sub) {
                            BeautyConfig.PanelSubTab.FaceBasic -> faceAdvanced = false
                            BeautyConfig.PanelSubTab.FaceAdvanced -> faceAdvanced = true
                            BeautyConfig.PanelSubTab.MakeupSingle -> controller.selectTab(BeautyConfig.PanelTab.Makeup)
                            BeautyConfig.PanelSubTab.MakeupStyle -> controller.selectTab(BeautyConfig.PanelTab.Style)
                            BeautyConfig.PanelSubTab.Filter -> controller.selectTab(BeautyConfig.PanelTab.Filter)
                            BeautyConfig.PanelSubTab.Color -> controller.selectTab(BeautyConfig.PanelTab.Color)
                            BeautyConfig.PanelSubTab.Sticker -> controller.selectTab(BeautyConfig.PanelTab.Sticker)
                            BeautyConfig.PanelSubTab.Effects -> controller.selectTab(BeautyConfig.PanelTab.Effects)
                            BeautyConfig.PanelSubTab.Virtual -> controller.selectTab(BeautyConfig.PanelTab.Virtual)
                        }
                    },
                )
                Spacer(Modifier.height(8.dp))
            }

            Box(modifier = Modifier.fillMaxWidth().heightIn(min = 88.dp)) {
                PanelContent(activeSubTab, state, controller)
            }

            Spacer(Modifier.height(8.dp))
            ActionRow(
                onReset = { resetCurrent(state.tab, controller) },
                onCollapse = onCollapse,
                center = center,
            )
        }
    }
}

@Composable
private fun SubTabRow(
    subTabs: List<BeautyConfig.PanelSubTab>,
    active: BeautyConfig.PanelSubTab?,
    onSelect: (BeautyConfig.PanelSubTab) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        subTabs.forEach { sub ->
            val selected = sub == active
            Text(
                text = stringResource(sub.titleRes),
                color = if (selected) PanelText else PanelTextDim,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .then(if (selected) Modifier.background(ChipBg) else Modifier)
                    .debouncedClickable { onSelect(sub) }
                    .padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun PanelContent(
    subTab: BeautyConfig.PanelSubTab?,
    state: BeautyPanelUiState,
    controller: BeautyPanelController,
) {
    when (subTab) {
        BeautyConfig.PanelSubTab.FaceBasic ->
            FaceOptions(BeautyConfig.faceBasicOptions, state, controller)
        BeautyConfig.PanelSubTab.FaceAdvanced ->
            FaceOptions(BeautyConfig.faceAdvancedOptions, state, controller)
        BeautyConfig.PanelSubTab.MakeupSingle -> MakeupSingleContent(state, controller)
        BeautyConfig.PanelSubTab.MakeupStyle -> StyleContent(state, controller)
        BeautyConfig.PanelSubTab.Filter -> FilterContent(state, controller)
        BeautyConfig.PanelSubTab.Color -> ColorContent(state, controller)
        BeautyConfig.PanelSubTab.Sticker -> StickerContent(state, controller)
        BeautyConfig.PanelSubTab.Effects -> EffectsContent(state, controller)
        BeautyConfig.PanelSubTab.Virtual -> VirtualContent(state, controller)
        null -> when (state.tab) {
            BeautyConfig.PanelTab.Filter -> FilterContent(state, controller)
            BeautyConfig.PanelTab.Color -> ColorContent(state, controller)
            else -> Unit
        }
    }
}

// ---- Per-capability content (toggle + icon rows) ----

@Composable
private fun FaceOptions(
    options: List<BeautyConfig.FaceOption>,
    state: BeautyPanelUiState,
    controller: BeautyPanelController,
) {
    ToggleAndOptions(
        enabled = state.faceEnabled,
        onEnabledChange = controller::setFaceEnabled,
        items = options,
        label = { stringResource(it.nameRes) },
        icon = { it.icon },
        selected = { it.type == state.selectedFace },
        onClick = { controller.selectFace(it.type) },
    )
}

/**
 * Filter: left toggle + horizontal thumb row (None first + remote thumbs; corner badge = undownloaded/downloading).
 * Network asset like stickers; fetch on enter ([BeautyPanelController.loadFilters] idempotent, cached).
 * Intensity slider above panel when a non-None filter is selected (see [computeSliders]).
 */
@Composable
private fun FilterContent(state: BeautyPanelUiState, controller: BeautyPanelController) {
    LaunchedEffect(Unit) { controller.loadFilters() }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EnableToggleChip(state.filterEnabled, controller::setFilterEnabled)
        when {
            state.filtersLoading && state.filters.isEmpty() ->
                StickerHint(stringResource(R.string.panel_loading), Modifier.weight(1f))
            state.filters.isEmpty() ->
                StickerHint(stringResource(R.string.panel_no_filters), Modifier.weight(1f))
            else -> LazyRow(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            ) {
                item {
                    FilterNoneChip(
                        selected = state.filterEnabled && state.selectedFilterId == null,
                        onClick = { controller.selectFilter(null) },
                    )
                }
                items(state.filters, key = { it.id }) { filter ->
                    FilterChip(
                        filter = filter,
                        selected = state.filterEnabled && filter.id == state.selectedFilterId,
                        onClick = { controller.selectFilter(filter.id) },
                    )
                }
            }
        }
    }
}

private val FilterChipShape = RoundedCornerShape(10.dp)

@Composable
private fun FilterChipFrame(
    name: String,
    selected: Boolean,
    onClick: () -> Unit,
    thumb: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier.width(52.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .width(52.dp)
                .height(64.dp)
                .clip(FilterChipShape)
                .background(ChipBg)
                .debouncedClickable(onClick = onClick)
                .then(if (selected) Modifier.border(2.dp, PanelAccent, FilterChipShape) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            thumb()
        }
        Text(
            text = name,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) PanelAccent else PanelTextDim,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun FilterNoneChip(selected: Boolean, onClick: () -> Unit) {
    val noneText = stringResource(R.string.cfg_common_none)
    FilterChipFrame(name = noneText, selected = selected, onClick = onClick) {
        Image(
            painter = painterResource(R.drawable.ic_none),
            contentDescription = noneText,
            contentScale = ContentScale.Fit,
            modifier = Modifier.size(28.dp),
        )
    }
}

@Composable
private fun FilterChip(filter: FilterUi, selected: Boolean, onClick: () -> Unit) {
    FilterChipFrame(name = filter.name, selected = selected, onClick = onClick) {
        Box(modifier = Modifier.fillMaxSize()) {
            AsyncImage(
                model = filter.thumb,
                contentDescription = filter.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().clip(FilterChipShape),
            )
            when {
                filter.downloading -> StickerStatusBadge {
                    CircularProgressIndicator(
                        color = androidx.compose.ui.graphics.Color.White,
                        strokeWidth = 1.5.dp,
                        modifier = Modifier.size(12.dp),
                    )
                }
                !filter.downloaded -> StickerStatusBadge {
                    Icon(
                        imageVector = Icons.Filled.FileDownload,
                        contentDescription = stringResource(R.string.panel_undownloaded),
                        tint = androidx.compose.ui.graphics.Color.White,
                        modifier = Modifier.size(12.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun StyleContent(state: BeautyPanelUiState, controller: BeautyPanelController) {
    ToggleAndThumbOptions(
        enabled = state.styleEnabled,
        onEnabledChange = controller::setStyleEnabled,
        items = BeautyConfig.styleOptions,
        label = { stringResource(it.nameRes) },
        icon = { it.icon },
        isNone = { it.type.isNone() },
        selected = { it.type == state.selectedStyle },
        onClick = { controller.selectStyle(it.type) },
    )
}

@Composable
private fun EffectsContent(state: BeautyPanelUiState, controller: BeautyPanelController) {
    ToggleAndOptions(
        enabled = state.effectsEnabled,
        onEnabledChange = controller::setEffectsEnabled,
        items = BeautyConfig.effectsOptions,
        label = { stringResource(it.nameRes) },
        icon = { it.icon },
        selected = { it.type == state.selectedEffects },
        onClick = { controller.selectEffects(it.type) },
    )
}

@Composable
private fun ColorContent(state: BeautyPanelUiState, controller: BeautyPanelController) {
    ToggleAndOptions(
        enabled = state.colorEnabled,
        onEnabledChange = controller::setColorEnabled,
        items = BeautyConfig.colorOptions,
        label = { stringResource(it.nameRes) },
        icon = { it.icon },
        selected = { it.type == state.selectedColor },
        onClick = { controller.selectColor(it.type) },
    )
}

/**
 * Virtual background: header enable toggle + horizontal options (built-in + custom), Add / Edit actions at row end.
 * Loads persisted custom backgrounds on enter; Add opens picker; Edit toggles delete mode (custom items only).
 */
@Composable
private fun VirtualContent(state: BeautyPanelUiState, controller: BeautyPanelController) {
    val context = LocalContext.current
    var editMode by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { controller.loadCustomVirtuals(context) }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) controller.addCustomVirtual(context, uri)
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EnableToggleChip(state.virtualEnabled, controller::setVirtualEnabled)
        LazyRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        ) {
            items(state.virtualOptions, key = { it.id }) { option ->
                VirtualOptionChip(
                    option = option,
                    selected = state.virtualEnabled && option.id == state.selectedVirtualId,
                    editing = editMode && option.deletable,
                    onClick = { controller.selectVirtual(option) },
                    onDelete = { controller.removeCustomVirtual(context, option) },
                )
            }
            item(key = "__add__") {
                VirtualActionChip(
                    name = stringResource(R.string.panel_virtual_add),
                    icon = Icons.Filled.Add,
                    onClick = {
                        picker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                )
            }
            item(key = "__edit__") {
                VirtualActionChip(
                    name = stringResource(R.string.panel_virtual_edit),
                    icon = Icons.Filled.Edit,
                    active = editMode,
                    onClick = { editMode = !editMode },
                )
            }
        }
    }
}

@Composable
private fun MakeupSingleContent(state: BeautyPanelUiState, controller: BeautyPanelController) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            BeautyConfig.makeupCategories.forEach { category ->
                val selected = category.mainType == state.makeupMainType
                Text(
                    text = stringResource(category.nameRes),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    color = if (selected) PanelText else PanelTextDim,
                    modifier = Modifier
                        .debouncedClickable { controller.selectMakeupCategory(category.mainType) }
                        .padding(vertical = 4.dp),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        val current = BeautyConfig.makeupCategories.first { it.mainType == state.makeupMainType }
        val selectedSub = state.makeupSelected[state.makeupMainType]
        ToggleAndThumbOptions(
            enabled = state.makeupEnabled,
            onEnabledChange = controller::setMakeupEnabled,
            items = current.options,
            label = { stringResource(it.nameRes) },
            icon = { it.icon },
            isNone = { it.subType.isNone() },
            selected = { it.subType == selectedSub },
            onClick = { controller.selectMakeupSub(state.makeupMainType, it.subType) },
        )
    }
}

/**
 * Sticker: left toggle + rounded square vertical grid (None + remote thumbs; corner badge if undownloaded/downloading).
 * Fetch on enter ([BeautyPanelController.loadStickers] idempotent, cached).
 */
@Composable
private fun StickerContent(state: BeautyPanelUiState, controller: BeautyPanelController) {
    LaunchedEffect(Unit) { controller.loadStickers() }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EnableToggleChip(state.stickerEnabled, controller::setStickerEnabled)
        when {
            state.stickersLoading && state.stickers.isEmpty() ->
                StickerHint(stringResource(R.string.panel_loading), Modifier.weight(1f))
            state.stickers.isEmpty() ->
                StickerHint(stringResource(R.string.panel_no_stickers), Modifier.weight(1f))
            else -> LazyVerticalGrid(
                columns = GridCells.Fixed(4),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(max = 168.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
            ) {
                item {
                    StickerNoneChip(
                        selected = state.stickerEnabled && state.selectedStickerId == null,
                        onClick = { controller.selectSticker(null) },
                    )
                }
                gridItems(state.stickers) { sticker ->
                    StickerChip(
                        sticker = sticker,
                        selected = state.stickerEnabled && sticker.id == state.selectedStickerId,
                        onClick = { controller.selectSticker(sticker.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun StickerHint(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.heightIn(min = 88.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = PanelTextDim, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun StickerNoneChip(selected: Boolean, onClick: () -> Unit) {
    val noneText = stringResource(R.string.cfg_common_none)
    StickerChipFrame(name = noneText, showName = true, selected = selected, onClick = onClick) {
        Image(
            painter = painterResource(R.drawable.ic_none),
            contentDescription = noneText,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(56.dp).clip(StickerChipShape),
        )
    }
}

@Composable
private fun StickerChip(sticker: StickerUi, selected: Boolean, onClick: () -> Unit) {
    StickerChipFrame(name = sticker.name, showName = true, selected = selected, onClick = onClick) {
        Box(modifier = Modifier.fillMaxSize()) {
            AsyncImage(
                model = sticker.thumb,
                contentDescription = sticker.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().clip(StickerChipShape),
            )
            when {
                sticker.downloading -> StickerStatusBadge {
                    CircularProgressIndicator(
                        color = androidx.compose.ui.graphics.Color.White,
                        strokeWidth = 1.5.dp,
                        modifier = Modifier.size(12.dp),
                    )
                }
                !sticker.downloaded -> StickerStatusBadge {
                    Icon(
                        imageVector = Icons.Filled.FileDownload,
                        contentDescription = stringResource(R.string.panel_undownloaded),
                        tint = androidx.compose.ui.graphics.Color.White,
                        modifier = Modifier.size(12.dp),
                    )
                }
            }
        }
    }
}

/**
 * Sticker top-right badge: undownloaded (download icon) / downloading (progress ring). Omitted when downloaded.
 */
@Composable
private fun BoxScope.StickerStatusBadge(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .align(Alignment.TopEnd)
            .padding(2.dp)
            .size(16.dp)
            .clip(CircleShape)
            .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.45f)),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

private val StickerChipShape = RoundedCornerShape(12.dp)

@Composable
private fun StickerChipFrame(
    name: String,
    showName: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    thumb: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier.width(64.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(StickerChipShape)
                .background(ChipBg)
                .debouncedClickable(onClick = onClick)
                .then(if (selected) Modifier.border(2.dp, PanelAccent, StickerChipShape) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            thumb()
        }
        if (showName) {
            Text(
                text = name,
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) PanelAccent else PanelTextDim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Virtual background option chip: 46dp circle. When [BeautyConfig.VirtualOption.filled]=true, thumb fills with crop
 * (built-in via `painterResource`, custom via Coil local file); else centered symbol icon (e.g. None).
 * When [editing]=true (custom only), top-right close deletes on tap.
 */
@Composable
private fun VirtualOptionChip(
    option: BeautyConfig.VirtualOption,
    selected: Boolean,
    editing: Boolean,
    onClick: () -> Unit,
    onDelete: () -> Unit,
) {
    val optionName = if (option.nameRes != 0) stringResource(option.nameRes) else option.name
    Column(
        modifier = Modifier.width(54.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(modifier = Modifier.size(50.dp), contentAlignment = Alignment.Center) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(ChipBg)
                    .then(if (selected) Modifier.border(1.5.dp, PanelAccent, CircleShape) else Modifier)
                    .debouncedClickable(onClick = onClick),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    option.thumbFile != null -> AsyncImage(
                        model = File(option.thumbFile),
                        contentDescription = optionName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    option.icon != null && option.filled -> Image(
                        painter = painterResource(option.icon),
                        contentDescription = optionName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    option.icon != null -> Image(
                        painter = painterResource(option.icon),
                        contentDescription = optionName,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.size(26.dp),
                    )
                }
            }
            if (editing) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(Color(0xE6000000))
                        .border(1.dp, Color.White, CircleShape)
                        .debouncedClickable(onClick = onDelete),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = stringResource(R.string.panel_virtual_delete, optionName),
                        tint = Color.White,
                        modifier = Modifier.size(12.dp),
                    )
                }
            }
        }
        Text(
            text = optionName,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = if (selected) PanelAccent else PanelTextDim,
        )
    }
}

/** Row-end action chip (Add / Edit): 46dp circle outline + centered icon. [active] highlights edit mode. */
@Composable
private fun VirtualActionChip(
    name: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier.width(54.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(46.dp)
                .clip(CircleShape)
                .background(ChipBg)
                .then(if (active) Modifier.border(1.5.dp, PanelAccent, CircleShape) else Modifier)
                .debouncedClickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                contentDescription = name,
                tint = if (active) PanelAccent else PanelText,
                modifier = Modifier.size(22.dp),
            )
        }
        Text(
            text = name,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = if (active) PanelAccent else PanelTextDim,
        )
    }
}

/** Row-start enable toggle + horizontal icon option row. */
@Composable
private fun <T> ToggleAndOptions(
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    items: List<T>,
    label: @Composable (T) -> String,
    icon: (T) -> Int,
    selected: (T) -> Boolean,
    onClick: (T) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EnableToggleChip(enabled, onEnabledChange)
        OptionRow(
            items = items,
            label = label,
            icon = icon,
            // When off, highlight nothing (clear selection UI); when on, highlight actual selection
            selected = { enabled && selected(it) },
            onClick = onClick,
            modifier = Modifier.weight(1f),
        )
    }
}

/** Row-start enable toggle + horizontal rounded-rect thumb row (makeup/style). */
@Composable
private fun <T> ToggleAndThumbOptions(
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    items: List<T>,
    label: @Composable (T) -> String,
    icon: (T) -> Int,
    isNone: (T) -> Boolean,
    selected: (T) -> Boolean,
    onClick: (T) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EnableToggleChip(enabled, onEnabledChange)
        ThumbOptionRow(
            items = items,
            label = label,
            icon = icon,
            isNone = isNone,
            // When off, highlight nothing (clear selection UI); when on, highlight actual selection
            selected = { enabled && selected(it) },
            onClick = onClick,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun EnableToggleChip(enabled: Boolean, onEnabledChange: (Boolean) -> Unit) {
    Column(
        modifier = Modifier
            .width(64.dp)
            .padding(start = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Switch(
            checked = enabled,
            onCheckedChange = onEnabledChange,
            modifier = Modifier.scale(0.7f),
            colors = SwitchDefaults.colors(
                checkedTrackColor = PanelAccent,
                checkedThumbColor = Color.White,
                uncheckedTrackColor = Color(0xFF3A3A44),
                uncheckedBorderColor = Color(0xFF55555F),
                uncheckedThumbColor = Color.White,
            ),
        )
        Text(
            text = stringResource(if (enabled) R.string.panel_enabled else R.string.panel_disabled),
            style = MaterialTheme.typography.labelSmall,
            color = PanelTextDim,
        )
    }
}

@Composable
private fun ActionRow(
    onReset: () -> Unit,
    onCollapse: () -> Unit,
    center: @Composable () -> Unit,
) {
    val resetText = stringResource(R.string.panel_action_reset)
    val collapseText = stringResource(R.string.panel_action_collapse)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.width(72.dp).debouncedClickable(onClick = onReset),
        ) {
            Icon(
                Icons.Filled.Refresh,
                contentDescription = resetText,
                tint = PanelText,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(resetText, color = PanelText, style = MaterialTheme.typography.labelMedium)
        }

        center()

        Box(modifier = Modifier.width(72.dp), contentAlignment = Alignment.CenterEnd) {
            Icon(
                Icons.Filled.KeyboardArrowDown,
                contentDescription = collapseText,
                tint = PanelText,
                modifier = Modifier
                    .size(28.dp)
                    .debouncedClickable(onClick = onCollapse),
            )
        }
    }
}

/**
 * Floating large slider (single track): thin white track + small thumb; value above thumb; optional [label] on the left.
 * Compare/mirror button lives in outer Row so multiple sliders share one vertically centered button.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FloatingSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    label: String? = null,
) {
    val thumbSize = 16.dp
    val fraction = value.coerceIn(0f, 1f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (label != null) {
            Text(
                text = label,
                color = Color.White,
                fontSize = 13.sp,
                modifier = Modifier.padding(end = 12.dp),
            )
        }
        // Value text overlays above slider (excluded from height) so row height equals track;
        // outer Row vertically centers compare button across the slider column (per design).
        BoxWithConstraints(modifier = Modifier.weight(1f)) {
            val trackWidth = maxWidth
            Slider(
                value = value,
                onValueChange = onValueChange,
                valueRange = 0f..1f,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(20.dp),
                colors = SliderDefaults.colors(
                    thumbColor = Color.White,
                    activeTrackColor = Color.White,
                    inactiveTrackColor = Color(0x59FFFFFF),
                ),
                thumb = {
                    Box(
                        modifier = Modifier
                            .size(thumbSize)
                            .clip(CircleShape)
                            .background(Color.White),
                    )
                },
                track = { sliderState ->
                    val range = sliderState.valueRange
                    val trackFraction = ((sliderState.value - range.start) /
                        (range.endInclusive - range.start)).coerceIn(0f, 1f)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.dp)
                                .clip(CircleShape)
                                .background(Color(0x59FFFFFF)),
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(trackFraction)
                                .height(3.dp)
                                .clip(CircleShape)
                                .background(Color.White),
                        )
                    }
                },
            )
            // Value follows thumb horizontally, centered and clamped to track; negative offset floats above, no row height.
            Text(
                text = "${(value * 100).toInt()}",
                color = Color.White,
                fontSize = 14.sp,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset(y = (-18).dp)
                    .layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints)
                        val centerX = (thumbSize / 2 + (trackWidth - thumbSize) * fraction).toPx()
                        val maxX = (trackWidth.toPx() - placeable.width).coerceAtLeast(0f)
                        val x = (centerX - placeable.width / 2f).coerceIn(0f, maxX).roundToInt()
                        // Report 0 size so value is pure overlay; otherwise text height skews Row centering vs track.
                        layout(0, 0) {
                            placeable.place(x, 0)
                        }
                    },
            )
        }
    }
}

// ---- Pure logic helpers ----

private fun currentSubTab(
    entry: BeautyConfig.PanelEntry,
    tab: BeautyConfig.PanelTab,
    faceAdvanced: Boolean,
): BeautyConfig.PanelSubTab? = when (entry) {
    BeautyConfig.PanelEntry.Face ->
        if (faceAdvanced) BeautyConfig.PanelSubTab.FaceAdvanced else BeautyConfig.PanelSubTab.FaceBasic
    BeautyConfig.PanelEntry.Makeup ->
        if (tab == BeautyConfig.PanelTab.Style) BeautyConfig.PanelSubTab.MakeupStyle
        else BeautyConfig.PanelSubTab.MakeupSingle
    BeautyConfig.PanelEntry.Effects -> when (tab) {
        BeautyConfig.PanelTab.Virtual -> BeautyConfig.PanelSubTab.Virtual
        BeautyConfig.PanelTab.Sticker -> BeautyConfig.PanelSubTab.Sticker
        else -> BeautyConfig.PanelSubTab.Effects
    }
    BeautyConfig.PanelEntry.Filter, BeautyConfig.PanelEntry.Color ->
        if (tab == BeautyConfig.PanelTab.Color) BeautyConfig.PanelSubTab.Color
        else BeautyConfig.PanelSubTab.Filter
}

@Composable
private fun computeSliders(
    state: BeautyPanelUiState,
    controller: BeautyPanelController,
): List<SliderSpec> = when (state.tab) {
    BeautyConfig.PanelTab.Face ->
        if (state.faceEnabled && state.selectedFace != null)
            listOf(SliderSpec(state.selectedFaceLevel, controller::setFaceLevel)) else emptyList()

    BeautyConfig.PanelTab.Filter ->
        if (state.filterEnabled && state.selectedFilterId != null)
            listOf(SliderSpec(state.filterIntensity, controller::setFilterIntensity)) else emptyList()

    // Style exposes both makeup and filter intensity sliders
    BeautyConfig.PanelTab.Style ->
        if (state.styleEnabled && !state.selectedStyle.isNone())
            listOf(
                SliderSpec(state.styleMakeupIntensity, controller::setStyleMakeupIntensity,
                    label = stringResource(R.string.panel_slider_makeup)),
                SliderSpec(state.styleFilterIntensity, controller::setStyleFilterIntensity,
                    label = stringResource(R.string.panel_slider_filter)),
            ) else emptyList()

    BeautyConfig.PanelTab.Effects -> emptyList()

    BeautyConfig.PanelTab.Sticker -> emptyList()

    BeautyConfig.PanelTab.Makeup -> {
        val sub = state.makeupSelected[state.makeupMainType]
        if (state.makeupEnabled && sub != null && !sub.isNone())
            listOf(SliderSpec(state.makeupLevels[state.makeupMainType] ?: 0.6f, controller::setMakeupLevel))
        else emptyList()
    }

    BeautyConfig.PanelTab.Color ->
        if (state.colorEnabled && state.selectedColor != null)
            listOf(SliderSpec(state.selectedColorLevel, controller::setColorLevel)) else emptyList()

    BeautyConfig.PanelTab.Virtual ->
        if (state.virtualEnabled && state.selectedVirtual.makeType(state.virtualBlurIntensity) is BeautyVirtualType.Blur)
            listOf(SliderSpec(state.virtualBlurIntensity, controller::setVirtualBlurIntensity)) else emptyList()
}

private fun resetCurrent(tab: BeautyConfig.PanelTab, controller: BeautyPanelController) {
    when (tab) {
        BeautyConfig.PanelTab.Face -> controller.resetFace()
        BeautyConfig.PanelTab.Filter -> controller.selectFilter(null)
        BeautyConfig.PanelTab.Style -> controller.selectStyle(BeautyStyleType.None)
        BeautyConfig.PanelTab.Effects -> controller.selectEffects(BeautyEffectsType.None)
        BeautyConfig.PanelTab.Sticker -> controller.selectSticker(null)
        BeautyConfig.PanelTab.Makeup -> controller.resetMakeup()
        BeautyConfig.PanelTab.Color -> controller.resetColor()
        BeautyConfig.PanelTab.Virtual -> controller.selectVirtual(BeautyConfig.builtinVirtualOptions.first())
    }
}
