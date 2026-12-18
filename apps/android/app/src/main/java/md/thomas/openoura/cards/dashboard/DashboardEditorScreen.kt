package md.thomas.openoura.cards.dashboard

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.ObsTag
import md.thomas.openoura.ui.Rule
import md.thomas.openoura.ui.Segmented
import md.thomas.openoura.ui.Sheet
import md.thomas.openoura.ui.obsCard
import java.util.Locale

private enum class EditorMode {
    LAYOUT,
    ADD_WIDGETS,
}

private enum class PresetFormMode {
    CREATE_NEW,
    DUPLICATE,
    RENAME,
}

/**
 * Full-screen Quiet Ink editor for switching, creating, duplicating, renaming, deleting, and
 * resetting Dashboard presets, reordering pinned widgets, and browsing all 128 catalog widgets.
 */
@Composable
fun DashboardEditorScreen(
    config: DashboardConfig,
    onConfigChange: (DashboardConfig) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val active = DashboardPresetsEngine.activePreset(config)
    val isModifiedBuiltIn = active.builtIn && DashboardPresetsEngine.isBuiltInModified(active)
    val pinnedSet = remember(active.widgetIds) { active.widgetIds.toSet() }
    val dayOneCount = remember { DashboardWidgetCatalog.dayOneWidgets().size }

    var editorMode by remember { mutableStateOf(EditorMode.LAYOUT) }
    var formMode by remember { mutableStateOf<PresetFormMode?>(null) }
    var nameDraft by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf(false) }

    var searchQuery by remember { mutableStateOf("") }
    var selectedGroup by remember { mutableStateOf<WidgetGroup?>(null) }
    var dayOneOnly by remember { mutableStateOf(false) }

    val filteredWidgets = remember(searchQuery, selectedGroup, dayOneOnly) {
        DashboardWidgetCatalog.filter(
            query = searchQuery,
            group = selectedGroup,
            dayOneOnly = dayOneOnly,
        )
    }

    fun dismissInlineControls() {
        formMode = null
        nameDraft = ""
        confirmDelete = false
    }

    fun commitPresetForm() {
        val trimmed = nameDraft.trim()
        if (trimmed.isEmpty()) return
        val updated = when (formMode) {
            PresetFormMode.CREATE_NEW -> DashboardPresetsEngine.createCustomPreset(
                config = config,
                name = trimmed,
                widgetIds = active.widgetIds,
            )
            PresetFormMode.DUPLICATE -> DashboardPresetsEngine.duplicatePreset(
                config = config,
                sourcePresetId = active.id,
                newName = trimmed,
            )
            PresetFormMode.RENAME -> DashboardPresetsEngine.renamePreset(
                config = config,
                presetId = active.id,
                newName = trimmed,
            )
            null -> config
        }
        onConfigChange(updated)
        dismissInlineControls()
    }

    Box(modifier = modifier.fillMaxSize()) {
        Sheet("Customize Dashboard", onBack) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 44.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // ── 1. Preset Selector & Management Card ───────────────────────────────────────
                item(key = "preset-management-card") {
                    PresetManagementCard(
                        config = config,
                        active = active,
                        isModifiedBuiltIn = isModifiedBuiltIn,
                        formMode = formMode,
                        nameDraft = nameDraft,
                        confirmDelete = confirmDelete,
                        onSelectPreset = { presetId ->
                            dismissInlineControls()
                            onConfigChange(DashboardPresetsEngine.selectPreset(config, presetId))
                        },
                        onStartCreateNew = {
                            confirmDelete = false
                            formMode = PresetFormMode.CREATE_NEW
                            nameDraft = ""
                        },
                        onStartDuplicate = {
                            confirmDelete = false
                            formMode = PresetFormMode.DUPLICATE
                            nameDraft = "${active.name} copy".take(DashboardPresetsEngine.MAX_PRESET_NAME_LENGTH)
                        },
                        onStartRename = {
                            confirmDelete = false
                            formMode = PresetFormMode.RENAME
                            nameDraft = active.name.take(DashboardPresetsEngine.MAX_PRESET_NAME_LENGTH)
                        },
                        onRequestDelete = {
                            formMode = null
                            nameDraft = ""
                            confirmDelete = true
                        },
                        onConfirmDelete = {
                            onConfigChange(DashboardPresetsEngine.deletePreset(config, active.id))
                            dismissInlineControls()
                        },
                        onResetBuiltIn = {
                            dismissInlineControls()
                            onConfigChange(DashboardPresetsEngine.resetBuiltInPreset(config, active.id))
                        },
                        onNameDraftChange = { raw ->
                            nameDraft = raw
                                .replace('\n', ' ')
                                .take(DashboardPresetsEngine.MAX_PRESET_NAME_LENGTH)
                        },
                        onSubmitForm = ::commitPresetForm,
                        onDismissInline = ::dismissInlineControls,
                    )
                }

                // ── 2. Layout vs Add Widgets Segmented Control ─────────────────────────────────
                item(key = "editor-mode-segmented") {
                    Segmented(
                        options = listOf(
                            "Layout (${active.widgetIds.size})",
                            "Add Widgets (${DashboardWidgetCatalog.all.size})",
                        ),
                        selectedIndex = if (editorMode == EditorMode.LAYOUT) 0 else 1,
                        onSelect = { idx ->
                            editorMode = if (idx == 0) EditorMode.LAYOUT else EditorMode.ADD_WIDGETS
                        },
                    )
                }

                when (editorMode) {
                    EditorMode.LAYOUT -> {
                        if (active.widgetIds.isEmpty()) {
                            item(key = "layout-empty") {
                                Column(
                                    modifier = Modifier.fillMaxWidth().obsCard(),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    ObsTag("EMPTY PRESET")
                                    Text(
                                        text = "No widgets are pinned to \"${active.name}\" yet.",
                                        fontFamily = Obs.prose,
                                        fontSize = 14.sp,
                                        color = colors.ink2,
                                    )
                                    EditorActionChip(
                                        label = "+ browse ${DashboardWidgetCatalog.all.size} widgets",
                                        filled = true,
                                        onClick = { editorMode = EditorMode.ADD_WIDGETS },
                                    )
                                }
                            }
                        } else {
                            item(key = "layout-rule") {
                                Rule("pinned order (${active.widgetIds.size})")
                            }
                            itemsIndexed(
                                items = active.widgetIds,
                                key = { _, widgetId -> "layout:${active.id}:$widgetId" },
                            ) { index, widgetId ->
                                val spec = DashboardWidgetCatalog.byId(widgetId)
                                if (spec != null) {
                                    LayoutWidgetRow(
                                        orderIndex = index,
                                        totalCount = active.widgetIds.size,
                                        spec = spec,
                                        onMoveUp = {
                                            onConfigChange(
                                                DashboardPresetsEngine.moveWidget(
                                                    config = config,
                                                    presetId = active.id,
                                                    fromIndex = index,
                                                    toIndex = index - 1,
                                                )
                                            )
                                        },
                                        onMoveDown = {
                                            onConfigChange(
                                                DashboardPresetsEngine.moveWidget(
                                                    config = config,
                                                    presetId = active.id,
                                                    fromIndex = index,
                                                    toIndex = index + 1,
                                                )
                                            )
                                        },
                                        onRemove = {
                                            onConfigChange(
                                                DashboardPresetsEngine.removeWidget(
                                                    config = config,
                                                    presetId = active.id,
                                                    widgetId = widgetId,
                                                )
                                            )
                                        },
                                    )
                                }
                            }
                        }
                    }

                    EditorMode.ADD_WIDGETS -> {
                        item(key = "add-search-and-filters") {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                WidgetSearchBar(
                                    query = searchQuery,
                                    onQueryChange = { searchQuery = it },
                                    onClear = { searchQuery = "" },
                                )

                                WidgetFilterChipsRow(
                                    dayOneCount = dayOneCount,
                                    dayOneOnly = dayOneOnly,
                                    selectedGroup = selectedGroup,
                                    onToggleDayOne = { dayOneOnly = !dayOneOnly },
                                    onSelectGroup = { selectedGroup = it },
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    val countWord = if (filteredWidgets.size == 1) "widget" else "widgets"
                                    Text(
                                        text = "Showing ${filteredWidgets.size} $countWord",
                                        fontFamily = Obs.mono,
                                        fontSize = 11.sp,
                                        color = colors.muted,
                                    )
                                    if (searchQuery.isNotEmpty() || selectedGroup != null || dayOneOnly) {
                                        Text(
                                            text = "clear filters",
                                            modifier = Modifier.clickable {
                                                searchQuery = ""
                                                selectedGroup = null
                                                dayOneOnly = false
                                            },
                                            fontFamily = Obs.mono,
                                            fontSize = 11.sp,
                                            color = colors.link,
                                        )
                                    }
                                }
                            }
                        }

                        if (filteredWidgets.isEmpty()) {
                            item(key = "add-empty") {
                                Column(
                                    modifier = Modifier.fillMaxWidth().obsCard(),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    ObsTag("NO MATCHES")
                                    Text(
                                        text = "No widgets match the current search and category filters.",
                                        fontFamily = Obs.prose,
                                        fontSize = 13.sp,
                                        color = colors.ink2,
                                    )
                                    EditorActionChip(
                                        label = "reset filters",
                                        onClick = {
                                            searchQuery = ""
                                            selectedGroup = null
                                            dayOneOnly = false
                                        },
                                    )
                                }
                            }
                        } else {
                            items(
                                items = filteredWidgets,
                                key = { spec -> "catalog:${spec.id}" },
                            ) { spec ->
                                val pinned = spec.id in pinnedSet
                                CatalogWidgetRow(
                                    spec = spec,
                                    pinned = pinned,
                                    onToggle = {
                                        val updated = if (pinned) {
                                            DashboardPresetsEngine.removeWidget(config, active.id, spec.id)
                                        } else {
                                            DashboardPresetsEngine.addWidget(config, active.id, spec.id)
                                        }
                                        onConfigChange(updated)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PresetManagementCard(
    config: DashboardConfig,
    active: DashboardPreset,
    isModifiedBuiltIn: Boolean,
    formMode: PresetFormMode?,
    nameDraft: String,
    confirmDelete: Boolean,
    onSelectPreset: (String) -> Unit,
    onStartCreateNew: () -> Unit,
    onStartDuplicate: () -> Unit,
    onStartRename: () -> Unit,
    onRequestDelete: () -> Unit,
    onConfirmDelete: () -> Unit,
    onResetBuiltIn: () -> Unit,
    onNameDraftChange: (String) -> Unit,
    onSubmitForm: () -> Unit,
    onDismissInline: () -> Unit,
) {
    val colors = Obs.colors
    val pillShape = RoundedCornerShape(6.dp)
    val widgetWord = if (active.widgetIds.size == 1) "widget" else "widgets"

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .obsCard(padding = 16.dp)
            .animateContentSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ObsTag("PRESETS (${config.presets.size})")

        // Horizontal scrollable selector of all built-in + custom presets
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (preset in config.presets) {
                val selected = preset.id == active.id
                Text(
                    text = preset.name,
                    modifier = Modifier
                        .clip(pillShape)
                        .background(if (selected) colors.ink else colors.paper)
                        .border(
                            BorderStroke(1.dp, if (selected) colors.ink else colors.rule),
                            pillShape,
                        )
                        .clickable { onSelectPreset(preset.id) }
                        .padding(horizontal = 11.dp, vertical = 6.dp),
                    fontFamily = Obs.mono,
                    fontSize = 12.sp,
                    fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                    color = if (selected) colors.paper else colors.ink2,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }

        Box(Modifier.fillMaxWidth().height(0.5.dp).background(colors.rule))

        // Active preset metadata
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = active.name,
                fontFamily = Obs.serif,
                fontSize = 18.sp,
                fontWeight = FontWeight.Medium,
                color = colors.ink,
            )
            Text(
                text = active.tagline.ifBlank { "Custom preset" },
                fontFamily = Obs.prose,
                fontSize = 13.sp,
                color = colors.ink2,
            )
            Text(
                text = "${active.widgetIds.size} $widgetWord · ${if (active.builtIn) "built-in" else "custom"}",
                fontFamily = Obs.mono,
                fontSize = 11.sp,
                color = colors.muted,
            )
        }

        // Compact Quiet Ink action chips
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            EditorActionChip(
                label = "save as new",
                active = formMode == PresetFormMode.CREATE_NEW,
                onClick = {
                    if (formMode == PresetFormMode.CREATE_NEW) onDismissInline() else onStartCreateNew()
                },
            )
            EditorActionChip(
                label = "duplicate",
                active = formMode == PresetFormMode.DUPLICATE,
                onClick = {
                    if (formMode == PresetFormMode.DUPLICATE) onDismissInline() else onStartDuplicate()
                },
            )
            if (!active.builtIn) {
                EditorActionChip(
                    label = "rename",
                    active = formMode == PresetFormMode.RENAME,
                    onClick = {
                        if (formMode == PresetFormMode.RENAME) onDismissInline() else onStartRename()
                    },
                )
                EditorActionChip(
                    label = "delete",
                    accent = colors.bad,
                    active = confirmDelete,
                    onClick = {
                        if (confirmDelete) onDismissInline() else onRequestDelete()
                    },
                )
            }
            if (isModifiedBuiltIn) {
                EditorActionChip(
                    label = "reset default",
                    accent = colors.bad,
                    onClick = onResetBuiltIn,
                )
            }
        }

        // Inline name editor for save-as-new / duplicate / rename
        if (formMode != null) {
            val formLabel = when (formMode) {
                PresetFormMode.CREATE_NEW -> "NEW PRESET NAME"
                PresetFormMode.DUPLICATE -> "DUPLICATE PRESET AS"
                PresetFormMode.RENAME -> "RENAME CUSTOM PRESET"
            }
            val canSave = nameDraft.trim().isNotEmpty()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.rule.copy(alpha = 0.24f), RoundedCornerShape(8.dp))
                    .border(BorderStroke(1.dp, colors.rule), RoundedCornerShape(8.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ObsTag(formLabel)
                    Text(
                        text = "${nameDraft.length}/${DashboardPresetsEngine.MAX_PRESET_NAME_LENGTH}",
                        fontFamily = Obs.mono,
                        fontSize = 10.sp,
                        color = colors.muted,
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.paper, RoundedCornerShape(6.dp))
                        .border(BorderStroke(1.dp, colors.rule), RoundedCornerShape(6.dp))
                        .padding(horizontal = 10.dp, vertical = 9.dp),
                ) {
                    if (nameDraft.isEmpty()) {
                        Text(
                            text = "Preset name (e.g. Race Week)",
                            fontFamily = Obs.mono,
                            fontSize = 12.sp,
                            color = colors.muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = nameDraft,
                        onValueChange = onNameDraftChange,
                        singleLine = true,
                        textStyle = TextStyle(
                            fontFamily = Obs.mono,
                            fontSize = 13.sp,
                            color = colors.ink,
                        ),
                        cursorBrush = SolidColor(colors.ink),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { if (canSave) onSubmitForm() }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    EditorActionChip(
                        label = "Save",
                        filled = true,
                        enabled = canSave,
                        onClick = onSubmitForm,
                    )
                    EditorActionChip(
                        label = "Cancel",
                        onClick = onDismissInline,
                    )
                }
            }
        }

        // Inline 2-step delete confirmation for custom presets
        if (confirmDelete && !active.builtIn) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.bad.copy(alpha = 0.08f), RoundedCornerShape(8.dp))
                    .border(BorderStroke(1.dp, colors.bad.copy(alpha = 0.35f)), RoundedCornerShape(8.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Delete custom preset \"${active.name}\"?",
                    fontFamily = Obs.prose,
                    fontSize = 13.sp,
                    color = colors.ink,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    EditorActionChip(
                        label = "confirm delete",
                        accent = colors.alert,
                        filled = true,
                        onClick = onConfirmDelete,
                    )
                    EditorActionChip(
                        label = "cancel",
                        onClick = onDismissInline,
                    )
                }
            }
        }
    }
}

@Composable
private fun LayoutWidgetRow(
    orderIndex: Int,
    totalCount: Int,
    spec: DashboardWidgetSpec,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRemove: () -> Unit,
) {
    val colors = Obs.colors
    val canMoveUp = orderIndex > 0
    val canMoveDown = orderIndex < totalCount - 1

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .obsCard(padding = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "${orderIndex + 1}",
            modifier = Modifier.width(22.dp),
            fontFamily = Obs.mono,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = colors.muted,
        )

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                WidgetGroupBadge(spec.group.label)
                if (spec.dayOneLive) {
                    LiveDotBadge(label = "LIVE")
                }
            }
            Text(
                text = spec.title,
                fontFamily = Obs.serif,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = spec.subtitle,
                fontFamily = Obs.prose,
                fontSize = 12.sp,
                color = colors.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OrderControlButton(
                symbol = "↑",
                enabled = canMoveUp,
                tint = colors.ink,
                onClick = onMoveUp,
            )
            OrderControlButton(
                symbol = "↓",
                enabled = canMoveDown,
                tint = colors.ink,
                onClick = onMoveDown,
            )
            OrderControlButton(
                symbol = "×",
                enabled = true,
                tint = colors.bad,
                onClick = onRemove,
            )
        }
    }
}

@Composable
private fun WidgetSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    onClear: () -> Unit,
) {
    val colors = Obs.colors
    val shape = RoundedCornerShape(6.dp)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.rule.copy(alpha = 0.3f), shape)
            .border(BorderStroke(1.dp, colors.rule), shape)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(modifier = Modifier.weight(1f)) {
            if (query.isEmpty()) {
                Text(
                    text = "Search ${DashboardWidgetCatalog.all.size} widgets, graphs, metrics...",
                    fontFamily = Obs.mono,
                    fontSize = 12.sp,
                    color = colors.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = TextStyle(
                    fontFamily = Obs.mono,
                    fontSize = 13.sp,
                    color = colors.ink,
                ),
                cursorBrush = SolidColor(colors.ink),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (query.isNotEmpty()) {
            Text(
                text = "×",
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .clickable(onClick = onClear)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                fontFamily = Obs.mono,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                color = colors.ink2,
            )
        }
    }
}

@Composable
private fun WidgetFilterChipsRow(
    dayOneCount: Int,
    dayOneOnly: Boolean,
    selectedGroup: WidgetGroup?,
    onToggleDayOne: () -> Unit,
    onSelectGroup: (WidgetGroup?) -> Unit,
) {
    val colors = Obs.colors
    val chipShape = RoundedCornerShape(6.dp)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Live now toggle chip with semantic green accent when active
        Row(
            modifier = Modifier
                .clip(chipShape)
                .background(if (dayOneOnly) colors.good.copy(alpha = 0.14f) else colors.paper)
                .border(
                    BorderStroke(1.dp, if (dayOneOnly) colors.good else colors.rule),
                    chipShape,
                )
                .clickable(onClick = onToggleDayOne)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .background(if (dayOneOnly) colors.good else colors.muted.copy(alpha = 0.6f), CircleShape),
            )
            Text(
                text = "Live now ($dayOneCount)",
                fontFamily = Obs.mono,
                fontSize = 11.sp,
                fontWeight = if (dayOneOnly) FontWeight.Medium else FontWeight.Normal,
                color = if (dayOneOnly) colors.good else colors.ink2,
                maxLines = 1,
                softWrap = false,
            )
        }

        FilterGroupChip(
            label = "All",
            active = selectedGroup == null,
            onClick = { onSelectGroup(null) },
        )

        for (group in WidgetGroup.entries) {
            FilterGroupChip(
                label = group.label,
                active = selectedGroup == group,
                onClick = { onSelectGroup(group) },
            )
        }
    }
}

@Composable
private fun FilterGroupChip(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val colors = Obs.colors
    val shape = RoundedCornerShape(6.dp)
    Text(
        text = label,
        modifier = Modifier
            .clip(shape)
            .background(if (active) colors.ink else colors.paper)
            .border(BorderStroke(1.dp, if (active) colors.ink else colors.rule), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        fontFamily = Obs.mono,
        fontSize = 11.sp,
        fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
        color = if (active) colors.paper else colors.ink2,
        maxLines = 1,
        softWrap = false,
    )
}

@Composable
private fun CatalogWidgetRow(
    spec: DashboardWidgetSpec,
    pinned: Boolean,
    onToggle: () -> Unit,
) {
    val colors = Obs.colors
    val toggleShape = RoundedCornerShape(6.dp)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .obsCard(padding = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                WidgetGroupBadge(spec.group.label)
                if (spec.dayOneLive) {
                    LiveDotBadge(label = "day 1")
                }
            }
            Text(
                text = spec.title,
                fontFamily = Obs.serif,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = spec.subtitle,
                fontFamily = Obs.prose,
                fontSize = 12.sp,
                color = colors.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Text(
            text = if (pinned) "✓ added" else "+ add",
            modifier = Modifier
                .clip(toggleShape)
                .background(if (pinned) colors.good.copy(alpha = 0.14f) else colors.paper)
                .border(
                    BorderStroke(1.dp, if (pinned) colors.good.copy(alpha = 0.55f) else colors.ink2.copy(alpha = 0.45f)),
                    toggleShape,
                )
                .clickable(onClick = onToggle)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            fontFamily = Obs.mono,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = if (pinned) colors.good else colors.ink,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun WidgetGroupBadge(label: String) {
    val colors = Obs.colors
    val shape = RoundedCornerShape(4.dp)
    Text(
        text = label.uppercase(Locale.US),
        modifier = Modifier
            .background(colors.rule.copy(alpha = 0.35f), shape)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        fontFamily = Obs.mono,
        fontSize = 9.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.8.sp,
        color = colors.ink2,
        maxLines = 1,
        softWrap = false,
    )
}

@Composable
private fun LiveDotBadge(label: String) {
    val colors = Obs.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .background(colors.good, CircleShape),
        )
        Text(
            text = label,
            fontFamily = Obs.mono,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
            color = colors.good,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun OrderControlButton(
    symbol: String,
    enabled: Boolean,
    tint: Color,
    onClick: () -> Unit,
) {
    val colors = Obs.colors
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier = Modifier
            .size(30.dp)
            .clip(shape)
            .background(if (enabled) colors.rule.copy(alpha = 0.25f) else colors.paper)
            .border(
                BorderStroke(1.dp, if (enabled) colors.rule else colors.rule.copy(alpha = 0.45f)),
                shape,
            )
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = symbol,
            fontFamily = Obs.mono,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            color = if (enabled) tint else colors.muted.copy(alpha = 0.35f),
        )
    }
}

@Composable
private fun EditorActionChip(
    label: String,
    onClick: () -> Unit,
    accent: Color = Obs.colors.ink,
    active: Boolean = false,
    filled: Boolean = false,
    enabled: Boolean = true,
) {
    val colors = Obs.colors
    val shape = RoundedCornerShape(6.dp)
    val bg = when {
        !enabled -> colors.rule.copy(alpha = 0.2f)
        filled -> accent
        active -> accent.copy(alpha = 0.12f)
        else -> colors.paper
    }
    val borderColor = when {
        !enabled -> colors.rule.copy(alpha = 0.5f)
        filled || active -> accent
        else -> colors.rule
    }
    val textColor = when {
        !enabled -> colors.muted.copy(alpha = 0.5f)
        filled -> colors.paper
        else -> accent
    }

    Text(
        text = label,
        modifier = Modifier
            .clip(shape)
            .background(bg)
            .border(BorderStroke(1.dp, borderColor), shape)
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        fontFamily = Obs.mono,
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        color = textColor,
        maxLines = 1,
        softWrap = false,
    )
}
