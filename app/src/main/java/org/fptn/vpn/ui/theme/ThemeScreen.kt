package org.fptn.vpn.ui.theme

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import org.fptn.vpn.ui.common.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.fptn.vpn.R
import org.fptn.vpn.ui.common.ClearFocusAfterDialog
import org.fptn.vpn.ui.common.LegacyPillButton
import org.fptn.vpn.ui.common.legacyDrawableBackground
import org.fptn.vpn.ui.common.textFieldFocusKeys
import org.fptn.vpn.ui.common.tvHideKeyboardOnFocus
import org.fptn.vpn.ui.common.tvTextFieldBackHandler
import org.fptn.vpn.ui.common.trackFocusHighlightNavKeys
import org.fptn.vpn.ui.common.trackFocusHighlightPointer
import org.fptn.vpn.ui.common.tvFocusHighlight
import org.fptn.vpn.utils.isTv

private enum class ThemeColorField(val labelRes: Int) {
    BACKGROUND(R.string.theme_color_background),
    CARD(R.string.theme_color_card),
    TEXT_PRIMARY(R.string.theme_color_text_primary),
    TEXT_SECONDARY(R.string.theme_color_text_secondary),
    HINT(R.string.theme_color_hint),
    ACCENT(R.string.theme_color_accent),
    ON_ACCENT(R.string.theme_color_button_text),
    FOCUS(R.string.theme_color_focus),
    INPUT_BACKGROUND(R.string.theme_color_input_background),
    INPUT_TEXT(R.string.theme_color_input_text),
    PLACEHOLDER(R.string.theme_color_placeholder),
    SECONDARY_BUTTON(R.string.theme_color_secondary_button);

    fun get(colors: ThemeColors): Color = when (this) {
        BACKGROUND -> colors.background
        CARD -> colors.card
        TEXT_PRIMARY -> colors.textPrimary
        TEXT_SECONDARY -> colors.textSecondary
        HINT -> colors.hint
        ACCENT -> colors.accent
        ON_ACCENT -> colors.onAccent
        FOCUS -> colors.focus
        INPUT_BACKGROUND -> colors.inputBackground
        INPUT_TEXT -> colors.inputText
        PLACEHOLDER -> colors.placeholder
        SECONDARY_BUTTON -> colors.secondaryButton
    }

    fun with(colors: ThemeColors, color: Color): ThemeColors = when (this) {
        BACKGROUND -> colors.copy(background = color)
        CARD -> colors.copy(card = color)
        TEXT_PRIMARY -> colors.copy(textPrimary = color)
        TEXT_SECONDARY -> colors.copy(textSecondary = color)
        HINT -> colors.copy(hint = color)
        ACCENT -> colors.copy(accent = color)
        ON_ACCENT -> colors.copy(onAccent = color)
        FOCUS -> colors.copy(focus = color)
        INPUT_BACKGROUND -> colors.copy(inputBackground = color)
        INPUT_TEXT -> colors.copy(inputText = color)
        PLACEHOLDER -> colors.copy(placeholder = color)
        SECONDARY_BUTTON -> colors.copy(secondaryButton = color)
    }
}

@Composable
fun ThemeScreen(
    onNavigateBack: () -> Unit,
) {
    val context = LocalContext.current
    val dialogDensity = LocalDensity.current
    val dialogColors = AppTheme.colors
    var editingThemeId by remember { mutableStateOf<String?>(null) }
    var draftColors by remember { mutableStateOf<ThemeColors?>(null) }
    var focusNameOnOpen by remember { mutableStateOf(false) }
    var colorPickerField by remember { mutableStateOf<ThemeColorField?>(null) }
    var colorPickerOriginal by remember { mutableStateOf<Color?>(null) }
    var deleteCandidate by remember { mutableStateOf<ThemeDefinition?>(null) }

    fun finishEditing() {
        val id = editingThemeId
        val colors = draftColors
        if (id != null && colors != null) {
            ThemeState.updateCustomColors(context, id, colors)
        }
        colorPickerField = null
        colorPickerOriginal = null
        draftColors = null
        editingThemeId = null
    }

    BackHandler(enabled = editingThemeId != null) {
        finishEditing()
    }

    val previewColors = if (editingThemeId != null) draftColors ?: dialogColors else dialogColors

    CompositionLocalProvider(LocalThemeColors provides previewColors) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .legacyDrawableBackground(R.drawable.application_background)
                .safeDrawingPadding(),
        ) {
            ThemeHeader(
                editing = editingThemeId != null,
                onBack = {
                    if (editingThemeId != null) {
                        finishEditing()
                    } else {
                        onNavigateBack()
                    }
                },
            )

            val editId = editingThemeId
            if (editId == null) {
                ThemeListContent(
                    onOpenEditor = { id, focusName ->
                        focusNameOnOpen = focusName
                        draftColors = ThemeState.customThemes.firstOrNull { it.id == id }?.colors
                        editingThemeId = id
                    },
                    onDelete = { deleteCandidate = it },
                )
            } else {
                val theme = ThemeState.customThemes.firstOrNull { it.id == editId }
                val colors = draftColors
                if (theme == null || colors == null) {
                    LaunchedEffect(editId) {
                        editingThemeId = null
                        draftColors = null
                    }
                } else {
                    key(editId) {
                        ThemeEditorContent(
                            theme = theme,
                            colors = colors,
                            focusNameInitially = focusNameOnOpen,
                            onDone = { finishEditing() },
                            onPickColor = { field, color ->
                                colorPickerField = field
                                colorPickerOriginal = color
                            },
                            onReset = { draftColors = DefaultThemeColors },
                        )
                    }
                }
            }
        }
    }

    ClearFocusAfterDialog(dialogOpen = colorPickerField != null || deleteCandidate != null)

    val field = colorPickerField
    if (field != null && editingThemeId != null) {
        val currentColors = draftColors
        if (currentColors != null) {
            CompositionLocalProvider(LocalThemeColors provides previewColors) {
                ThemeColorPickerDialog(
                    fieldLabel = stringResource(field.labelRes),
                    isHintField = field == ThemeColorField.HINT,
                    themeHintColor = currentColors.hint,
                    initialColor = colorPickerOriginal ?: field.get(currentColors),
                    onPreview = { newColor ->
                        val latest = draftColors ?: currentColors
                        draftColors = field.with(latest, newColor)
                    },
                    onCancel = {
                        val original = colorPickerOriginal
                        if (original != null) {
                            val latest = draftColors ?: currentColors
                            draftColors = field.with(latest, original)
                        }
                        colorPickerField = null
                        colorPickerOriginal = null
                    },
                    onDone = {
                        colorPickerField = null
                        colorPickerOriginal = null
                    },
                )
            }
        } else {
            LaunchedEffect(editingThemeId) {
                colorPickerField = null
                colorPickerOriginal = null
            }
        }
    }

    val toDelete = deleteCandidate
    if (toDelete != null) {
        AlertDialog(
            modifier = Modifier
                .trackFocusHighlightNavKeys()
                .trackFocusHighlightPointer(),
            onDismissRequest = { deleteCandidate = null },
            title = {
                CompositionLocalProvider(
                    LocalDensity provides dialogDensity,
                    LocalThemeColors provides dialogColors,
                ) {
                    Text(
                        text = stringResource(R.string.theme_delete_title),
                        color = AppTheme.colors.textPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        lineHeight = 22.sp,
                    )
                }
            },
            text = {
                CompositionLocalProvider(
                    LocalDensity provides dialogDensity,
                    LocalThemeColors provides dialogColors,
                ) {
                    Text(
                        text = stringResource(R.string.theme_delete_message, toDelete.customName.orEmpty()),
                        color = AppTheme.colors.textPrimary,
                        fontSize = 14.sp,
                        lineHeight = 17.sp,
                    )
                }
            },
            confirmButton = {
                CompositionLocalProvider(
                    LocalDensity provides dialogDensity,
                    LocalThemeColors provides dialogColors,
                ) {
                    TextButton(onClick = {
                        ThemeState.deleteCustom(context, toDelete.id)
                        deleteCandidate = null
                    },
                        modifier = Modifier.tvFocusHighlight(cornerRadius = 20.dp),
                    ) {
                        Text(stringResource(R.string.theme_delete_confirm), color = AppTheme.colors.hint)
                    }
                }
            },
            dismissButton = {
                CompositionLocalProvider(
                    LocalDensity provides dialogDensity,
                    LocalThemeColors provides dialogColors,
                ) {
                    TextButton(onClick = { deleteCandidate = null }, modifier = Modifier.tvFocusHighlight(cornerRadius = 20.dp)) {
                        Text(stringResource(R.string.cancel_button), color = AppTheme.colors.textSecondary)
                    }
                }
            },
        )
    }
}

@Composable
private fun ThemeHeader(editing: Boolean, onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .tvFocusHighlight(cornerRadius = 24.dp)
                .clickable(onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_arrow_back_24),
                contentDescription = stringResource(R.string.theme_back),
                tint = AppTheme.colors.textPrimary,
                modifier = Modifier.size(24.dp),
            )
        }
        Icon(
            painter = painterResource(R.drawable.ic_palette_24),
            contentDescription = null,
            tint = AppTheme.colors.textPrimary,
            modifier = Modifier
                .padding(start = 4.dp)
                .size(28.dp),
        )
        Text(
            text = stringResource(if (editing) R.string.theme_editor_title else R.string.themes_title),
            color = AppTheme.colors.textPrimary,
            fontSize = 20.sp,
            lineHeight = 26.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .weight(1f)
                .padding(start = 10.dp),
        )
    }
}

@Composable
private fun ThemeListContent(
    onOpenEditor: (String, Boolean) -> Unit,
    onDelete: (ThemeDefinition) -> Unit,
) {
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Text(
            text = stringResource(R.string.themes_subtitle),
            color = AppTheme.colors.textSecondary,
            fontSize = 14.sp,
            lineHeight = 19.sp,
            modifier = Modifier.padding(bottom = 12.dp),
        )
        LegacyPillButton(
            text = stringResource(R.string.theme_create_new),
            backgroundDrawable = R.drawable.round_back_secondary_100,
            textColor = AppTheme.colors.onAccent,
            bold = true,
            contentPadding = 12.dp,
            onClick = {
                val id = ThemeState.createNewFromCurrent(context)
                onOpenEditor(id, false)
            },
        )
        Spacer(modifier = Modifier.height(14.dp))
        ThemeSectionTitle(stringResource(R.string.theme_section_builtin))
        BuiltInThemes.forEach { theme ->
            val displayName = theme.displayName()
            ThemeCard(
                theme = theme,
                selected = theme.id == ThemeState.selectedThemeId,
                onSelect = { ThemeState.select(context, theme.id) },
                actions = {
                    ThemeActionButton(text = stringResource(R.string.theme_copy)) {
                        val id = ThemeState.copyBuiltIn(context, theme, displayName)
                        onOpenEditor(id, false)
                    }
                },
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
        ThemeSectionTitle(stringResource(R.string.theme_section_custom))
        val customThemes = ThemeState.customThemes
        if (customThemes.isEmpty()) {
            Text(
                text = stringResource(R.string.theme_no_custom),
                color = AppTheme.colors.textSecondary,
                fontSize = 14.sp,
                lineHeight = 19.sp,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        } else {
            customThemes.forEach { theme ->
                ThemeCard(
                    theme = theme,
                    selected = theme.id == ThemeState.selectedThemeId,
                    onSelect = { ThemeState.select(context, theme.id) },
                    actions = {
                        ThemeActionButton(text = stringResource(R.string.theme_edit)) {
                            onOpenEditor(theme.id, false)
                        }
                        ThemeActionButton(text = stringResource(R.string.theme_rename)) {
                            onOpenEditor(theme.id, true)
                        }
                        ThemeActionButton(text = stringResource(R.string.theme_delete)) {
                            onDelete(theme)
                        }
                    },
                )
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun ThemeSectionTitle(text: String) {
    Text(
        text = text,
        color = AppTheme.colors.textPrimary,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 6.dp, bottom = 4.dp),
    )
}

@Composable
private fun ThemeCard(
    theme: ThemeDefinition,
    selected: Boolean,
    onSelect: () -> Unit,
    actions: @Composable RowScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .legacyDrawableBackground(R.drawable.round_settings_back_white10_20)
            .padding(12.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .tvFocusHighlight(cornerRadius = 12.dp)
                .clickable(onClick = onSelect)
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ThemePreviewSwatch(
                colors = theme.colors,
                modifier = Modifier
                    .width(68.dp)
                    .height(52.dp),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp),
            ) {
                Text(
                    text = theme.displayName(),
                    color = AppTheme.colors.textPrimary,
                    fontSize = 16.sp,
                    lineHeight = 22.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = stringResource(
                        if (theme.isCustom) R.string.theme_custom_badge else R.string.theme_builtin_badge,
                    ),
                    color = AppTheme.colors.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
            }
            if (selected) {
                Icon(
                    painter = painterResource(R.drawable.ic_check_circle_24),
                    contentDescription = stringResource(R.string.theme_selected),
                    tint = AppTheme.colors.accent,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            content = actions,
        )
    }
}

@Composable
private fun RowScope.ThemeActionButton(text: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .weight(1f)
            .tvFocusHighlight(cornerRadius = 8.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = AppTheme.colors.accent,
            fontSize = 13.sp,
            lineHeight = 17.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ThemePreviewSwatch(colors: ThemeColors, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(colors.background)
            .border(1.dp, colors.textSecondary.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
            .padding(6.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(9.dp)
                    .background(colors.card, RoundedCornerShape(3.dp)),
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .width(20.dp)
                        .height(7.dp)
                        .background(colors.accent, RoundedCornerShape(4.dp)),
                )
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .background(colors.hint, RoundedCornerShape(3.dp)),
                )
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .background(colors.focus, RoundedCornerShape(3.dp)),
                )
            }
            Box(
                modifier = Modifier
                    .width(32.dp)
                    .height(4.dp)
                    .background(colors.textPrimary, RoundedCornerShape(2.dp)),
            )
            Box(
                modifier = Modifier
                    .width(20.dp)
                    .height(3.dp)
                    .background(colors.textSecondary, RoundedCornerShape(2.dp)),
            )
        }
    }
}

@Composable
private fun ThemeEditorContent(
    theme: ThemeDefinition,
    colors: ThemeColors,
    focusNameInitially: Boolean,
    onDone: () -> Unit,
    onPickColor: (ThemeColorField, Color) -> Unit,
    onReset: () -> Unit,
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val isTv = remember { context.isTv() }
    val keyboardController = LocalSoftwareKeyboardController.current
    var nameInput by remember(theme.id) { mutableStateOf(theme.customName.orEmpty()) }
    var nameError by remember(theme.id) { mutableStateOf(false) }
    val nameFocusRequester = remember { FocusRequester() }
    val nameInteractions = remember { MutableInteractionSource() }

    LaunchedEffect(theme.id) {
        if (focusNameInitially) {
            delay(80)
            runCatching { nameFocusRequester.requestFocus() }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .tvTextFieldBackHandler(onDone)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        ThemePreviewSwatch(
            colors = colors,
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp),
        )
        Text(
            text = stringResource(R.string.theme_name_label),
            color = AppTheme.colors.textSecondary,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .legacyDrawableBackground(R.drawable.round_back_white10_20)
                .tvFocusHighlight(interactionSource = nameInteractions, cornerRadius = 8.dp)
                .onPreviewKeyEvent { event ->
                    if (isTv && event.type == KeyEventType.KeyDown) {
                        when (event.key) {
                            Key.DirectionDown -> focusManager.moveFocus(FocusDirection.Down)
                            Key.DirectionUp -> focusManager.moveFocus(FocusDirection.Up)
                            Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                                keyboardController?.show()
                                true
                            }
                            Key.Back, Key.Escape -> {
                                onDone()
                                true
                            }
                            else -> false
                        }
                    } else {
                        false
                    }
                }
                .padding(12.dp),
        ) {
            BasicTextField(
                value = nameInput,
                interactionSource = nameInteractions,
                onValueChange = { raw ->
                    val limited = ThemeState.limitThemeNameInput(raw)
                    nameInput = limited
                    val normalized = ThemeState.normalizeThemeName(limited)
                    if (normalized.isEmpty()) {
                        nameError = true
                    } else {
                        nameError = false
                        ThemeState.renameCustom(context, theme.id, normalized)
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(nameFocusRequester)
                    .tvHideKeyboardOnFocus()
                    .textFieldFocusKeys(verticalArrows = !isTv),
                textStyle = TextStyle(
                    color = AppTheme.colors.inputText,
                    fontSize = 16.sp,
                    lineHeight = 22.sp,
                ),
                cursorBrush = SolidColor(AppTheme.colors.accent),
                maxLines = 3,
                decorationBox = { innerTextField ->
                    Box {
                        if (nameInput.isEmpty()) {
                            Text(
                                text = stringResource(R.string.theme_name_hint),
                                color = AppTheme.colors.placeholder,
                                fontSize = 16.sp,
                                lineHeight = 22.sp,
                            )
                        }
                        innerTextField()
                    }
                },
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (nameError) {
                    stringResource(R.string.theme_name_empty_error)
                } else {
                    stringResource(R.string.theme_name_length_hint, ThemeState.MAX_THEME_NAME_LENGTH)
                },
                color = if (nameError) AppTheme.colors.hint else AppTheme.colors.textSecondary,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(
                    R.string.theme_name_counter,
                    nameInput.codePointCount(0, nameInput.length),
                    ThemeState.MAX_THEME_NAME_LENGTH,
                ),
                color = AppTheme.colors.textSecondary,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
        Text(
            text = stringResource(R.string.theme_colors_section),
            color = AppTheme.colors.textPrimary,
            fontSize = 16.sp,
            lineHeight = 22.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 18.dp, bottom = 6.dp),
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .legacyDrawableBackground(R.drawable.round_settings_back_white10_20)
                .padding(4.dp),
        ) {
            ThemeColorField.entries.forEach { field ->
                ThemeColorRow(
                    label = stringResource(field.labelRes),
                    color = field.get(colors),
                    onClick = { onPickColor(field, field.get(colors)) },
                )
            }
        }
        LegacyPillButton(
            text = stringResource(R.string.theme_reset_colors),
            backgroundDrawable = R.drawable.round_back_secondary_cancel_100,
            textColor = AppTheme.colors.onAccent,
            onClick = onReset,
            modifier = Modifier.padding(top = 12.dp),
        )
        LegacyPillButton(
            text = stringResource(R.string.theme_done),
            backgroundDrawable = R.drawable.round_back_secondary_100,
            textColor = AppTheme.colors.onAccent,
            bold = true,
            contentPadding = 12.dp,
            onClick = onDone,
            modifier = Modifier.padding(top = 12.dp),
        )
        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun ThemeColorRow(
    label: String,
    color: Color,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .tvFocusHighlight(cornerRadius = 12.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = AppTheme.colors.textPrimary,
            fontSize = 14.sp,
            lineHeight = 17.sp,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = color.toHexString(),
            color = AppTheme.colors.textSecondary,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            style = TextStyle(textDirection = TextDirection.Ltr),
            modifier = Modifier.padding(end = 8.dp),
        )
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(color)
                .border(1.dp, AppTheme.colors.textSecondary.copy(alpha = 0.5f), RoundedCornerShape(8.dp)),
        )
    }
}

@Composable
private fun ThemeColorPickerDialog(
    fieldLabel: String,
    isHintField: Boolean,
    themeHintColor: Color,
    initialColor: Color,
    onPreview: (Color) -> Unit,
    onCancel: () -> Unit,
    onDone: () -> Unit,
) {
    val dialogDensity = LocalDensity.current
    val context = LocalContext.current
    val isTv = remember { context.isTv() }
    val colors = AppTheme.colors
    val applyRequester = remember { FocusRequester() }
    val hexRequester = remember { FocusRequester() }
    val firstSwatchRequester = remember { FocusRequester() }
    var selectedColor by remember { mutableStateOf(initialColor) }
    var hexInput by remember { mutableStateOf(initialColor.toHexString()) }
    var hexError by remember { mutableStateOf(false) }
    var swatchFocusedOnce by remember { mutableStateOf(false) }
    val hexInteractions = remember { MutableInteractionSource() }
    val scrollState = rememberScrollState()
    val hintColor = if (isHintField) selectedColor else themeHintColor

    LaunchedEffect(swatchFocusedOnce) {
        if (swatchFocusedOnce) {
            delay(60)
            scrollState.scrollTo(0)
        }
    }

    fun applyColor(color: Color) {
        selectedColor = color
        hexInput = color.toHexString()
        hexError = false
        onPreview(color)
    }

    AlertDialog(
        modifier = Modifier
            .trackFocusHighlightNavKeys()
            .trackFocusHighlightPointer(),
        onDismissRequest = onCancel,
        title = {
            CompositionLocalProvider(
                LocalDensity provides dialogDensity,
                LocalThemeColors provides colors,
            ) {
                Text(
                    text = stringResource(R.string.theme_color_picker_title, fieldLabel),
                    color = AppTheme.colors.textPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    lineHeight = 22.sp,
                )
            }
        },
        text = {
            CompositionLocalProvider(
                LocalDensity provides dialogDensity,
                LocalThemeColors provides colors,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 600.dp)
                        .verticalScroll(scrollState),
                ) {
                    Row(
                        modifier = Modifier
                            .padding(bottom = 8.dp)
                            .then(if (!isTv) Modifier.tvFocusHighlight(cornerRadius = 8.dp).focusable() else Modifier),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(selectedColor)
                                .border(1.dp, AppTheme.colors.textSecondary.copy(alpha = 0.5f), RoundedCornerShape(10.dp)),
                        )
                        Text(
                            text = selectedColor.toHexString(),
                            color = AppTheme.colors.textPrimary,
                            fontSize = 16.sp,
                            lineHeight = 22.sp,
                            fontWeight = FontWeight.Bold,
                            style = TextStyle(textDirection = TextDirection.Ltr),
                            modifier = Modifier.padding(start = 12.dp),
                        )
                    }
                    Text(
                        text = if (hexError) {
                            stringResource(R.string.theme_color_hex_invalid)
                        } else {
                            stringResource(R.string.theme_color_format_hint)
                        },
                        color = hintColor,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .legacyDrawableBackground(R.drawable.round_back_white10_20)
                                .tvFocusHighlight(interactionSource = hexInteractions, cornerRadius = 8.dp)
                                .padding(10.dp),
                        ) {
                            BasicTextField(
                                value = hexInput,
                                interactionSource = hexInteractions,
                                onValueChange = { raw ->
                                    hexInput = raw.uppercase()
                                        .filter { it == '#' || it.isDigit() || it in 'A'..'F' }
                                        .take(9)
                                    hexError = false
                                },
                                modifier = Modifier
                                    .focusRequester(hexRequester)
                                    .tvHideKeyboardOnFocus()
                                    .tvTextFieldBackHandler(onCancel)
                                    .onPreviewKeyEvent { event ->
                                        if (event.type == KeyEventType.KeyDown) {
                                            when (event.key) {
                                                Key.DirectionDown -> {
                                                    runCatching { applyRequester.requestFocus() }
                                                    true
                                                }
                                                Key.DirectionUp -> {
                                                    runCatching { firstSwatchRequester.requestFocus() }
                                                    true
                                                }
                                                else -> false
                                            }
                                        } else {
                                            false
                                        }
                                    }
                                    .focusProperties {
                                        canFocus = !isTv || swatchFocusedOnce
                                        up = firstSwatchRequester
                                        down = applyRequester
                                    },
                                singleLine = true,
                                textStyle = TextStyle(
                                    color = AppTheme.colors.inputText,
                                    fontSize = 14.sp,
                                    lineHeight = 17.sp,
                                    textDirection = TextDirection.Ltr,
                                ),
                                cursorBrush = SolidColor(AppTheme.colors.accent),
                                decorationBox = { innerTextField ->
                                    Box {
                                        if (hexInput.isEmpty()) {
                                            Text(
                                                text = stringResource(R.string.theme_color_hex_hint),
                                                color = AppTheme.colors.placeholder,
                                                fontSize = 14.sp,
                                                lineHeight = 17.sp,
                                                style = TextStyle(textDirection = TextDirection.Ltr),
                                            )
                                        }
                                        innerTextField()
                                    }
                                },
                            )
                        }
                        TextButton(
                            onClick = {
                                val parsed = parseHexColor(hexInput)
                                if (parsed == null) {
                                    hexError = true
                                } else {
                                    applyColor(parsed)
                                }
                            },
                            modifier = Modifier
                                .focusRequester(applyRequester)
                                .focusProperties { canFocus = !isTv || swatchFocusedOnce }
                                .tvFocusHighlight(cornerRadius = 20.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.theme_color_apply),
                                color = AppTheme.colors.accent,
                            )
                        }
                    }
                    ThemeColorPalette.chunked(6).forEachIndexed { rowIndex, rowColors ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            rowColors.forEachIndexed { colIndex, color ->
                                val selected = color.toArgb() == selectedColor.toArgb()
                                var swatchFocused by remember { mutableStateOf(false) }
                                val isFirst = rowIndex == 0 && colIndex == 0
                                val focusColor = AppTheme.colors.focus
                                val focusBorderColor = if (focusColor.contrastRatio(color) >= 2f) {
                                    focusColor
                                } else if (color.luminance() > 0.5f) {
                                    Color.Black
                                } else {
                                    Color.White
                                }
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .aspectRatio(1f)
                                        .padding(2.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(color)
                                        .onFocusChanged {
                                            swatchFocused = it.isFocused
                                            if (it.isFocused) swatchFocusedOnce = true
                                        }
                                        .border(
                                            width = when {
                                                swatchFocused -> 3.dp
                                                selected -> 2.dp
                                                else -> 1.dp
                                            },
                                            color = when {
                                                swatchFocused -> focusBorderColor
                                                selected -> AppTheme.colors.textPrimary
                                                else -> AppTheme.colors.textSecondary.copy(alpha = 0.35f)
                                            },
                                            shape = RoundedCornerShape(8.dp),
                                        )
                                        .tvFocusHighlight(
                                            cornerRadius = 8.dp,
                                            requester = if (isFirst) firstSwatchRequester else null,
                                        )
                                        .focusProperties { up = hexRequester }
                                        .clickable { applyColor(color) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (selected) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_check_16),
                                            contentDescription = stringResource(R.string.theme_selected),
                                            tint = if (color.luminance() > 0.5f) Color.Black else Color.White,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                            }
                            repeat(6 - rowColors.size) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            CompositionLocalProvider(
                LocalDensity provides dialogDensity,
                LocalThemeColors provides colors,
            ) {
                TextButton(
                    onClick = onDone,
                    modifier = Modifier.tvFocusHighlight(cornerRadius = 20.dp),
                ) {
                    Text(
                        text = stringResource(R.string.theme_done),
                        color = AppTheme.colors.accent,
                    )
                }
            }
        },
        dismissButton = {
            CompositionLocalProvider(
                LocalDensity provides dialogDensity,
                LocalThemeColors provides colors,
            ) {
                TextButton(
                    onClick = onCancel,
                    modifier = Modifier.tvFocusHighlight(cornerRadius = 20.dp),
                ) {
                    Text(
                        text = stringResource(R.string.cancel_button),
                        color = AppTheme.colors.textSecondary,
                    )
                }
            }
        },
    )
}
