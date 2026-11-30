package com.v2ray.ang.ui.tv.server

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.v2ray.ang.R
import com.v2ray.ang.ui.tv.compose.dpadFocusOutline
import com.v2ray.ang.ui.tv.compose.isDpadActivationKey
import com.v2ray.ang.ui.tv.compose.recordTvEditorState
import com.v2ray.ang.ui.tv.compose.requestFocusWhenReady
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first

private enum class JsonMode { Browse, Cursor, Keyboard }
internal data class ImeHandoff(val text: String, val selection: TextRange)

internal val TvEditorSelectionSaver = listSaver<TextRange, Int>({ listOf(it.start, it.end) }, { TextRange(it[0], it[1]) })

@Composable
internal fun TvCustomJsonEditor(
    state: TextFieldState, requester: FocusRequester, back: FocusRequester, remarks: FocusRequester,
    imeVisible: Boolean, onFocus: () -> Unit, modifier: Modifier = Modifier
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val resources = LocalContext.current.applicationContext.resources
    val windowConfiguration = remember { Configuration(resources.configuration) }
    val savedMode = rememberSaveable { mutableStateOf(JsonMode.Browse) }
    val savedSelection = rememberSaveable(stateSaver = TvEditorSelectionSaver) { mutableStateOf(state.selection) }
    val restoredSelection = remember { savedSelection.value }
    var mode by remember { mutableStateOf(savedMode.value) }
    var handoff by remember { mutableStateOf(if (mode == JsonMode.Keyboard) ImeHandoff(state.text.toString(), restoredSelection) else null) }
    val imeShown = rememberUpdatedState(imeVisible)
    var restoreBrowse by remember { mutableStateOf(false) }
    var editorFocused by remember { mutableStateOf(false) }
    val label = stringResource(R.string.menu_item_edit_config)
    recordTvEditorState(mode, savedMode)
    recordTvEditorState(state.selection, savedSelection, enabled = handoff == null)
    LaunchedEffect(state) {
        if (mode != JsonMode.Browse && state.selection != restoredSelection) state.edit { selection = restoredSelection }
        if (mode == JsonMode.Cursor) requestFocusWhenReady(requester)
    }
    LaunchedEffect(mode) {
        when (mode) {
            JsonMode.Keyboard -> {
                requestFocusWhenReady(requester)
                keyboard?.show()
                snapshotFlow { imeShown.value }.first { it }
                restoreTvImeSelection(state) { handoff }
                handoff = null
                snapshotFlow { imeShown.value }.first { !it }
                mode = JsonMode.Cursor
            }
            JsonMode.Browse -> if (restoreBrowse) {
                requestFocusWhenReady(requester)
                restoreBrowse = false
            }
            JsonMode.Cursor -> Unit
        }
    }

    fun openKeyboard() {
        handoff = ImeHandoff(state.text.toString(), state.selection)
        mode = JsonMode.Keyboard
    }
    BackHandler(enabled = mode != JsonMode.Browse) {
        if (imeVisible) keyboard?.hide()
        else {
            handoff = null
            restoreBrowse = true
            mode = JsonMode.Browse
        }
    }

    val active = mode != JsonMode.Browse
    val focus = Modifier.focusRequester(requester).onFocusChanged { if (it.isFocused) onFocus() }
    val browse = if (active) Modifier else focus.focusProperties { start = back; up = remarks }.dpadFocusOutline()
        .semantics { contentDescription = label }
        .clickable(interactionSource = null, indication = null, role = Role.Button, onClick = ::openKeyboard)
    val editor = if (!active) Modifier.focusProperties { canFocus = false }.clearAndSetSemantics {} else focus
        .semantics { contentDescription = label }
        .focusProperties {
            up = FocusRequester.Cancel; down = FocusRequester.Cancel
            left = FocusRequester.Cancel; right = FocusRequester.Cancel
        }
        .onFocusChanged {
            if (editorFocused && !it.isFocused && lifecycle.currentState == Lifecycle.State.RESUMED &&
                windowConfiguration == resources.configuration
            ) {
                keyboard?.hide()
                handoff = null
                mode = JsonMode.Browse
            }
            editorFocused = it.isFocused
        }
        .onPreviewKeyEvent { event ->
            if (!imeVisible && event.key.isDpadActivationKey()) {
                if (event.type == KeyEventType.KeyUp && mode == JsonMode.Cursor) openKeyboard()
                true
            } else {
                if (event.type == KeyEventType.KeyDown) handoff = null
                false
            }
        }
    Box(modifier.fillMaxWidth().then(browse).padding(vertical = 4.dp)) {
        TvJsonDocument(state, editor, active, mode == JsonMode.Keyboard)
    }
}

internal suspend fun restoreTvImeSelection(state: TextFieldState, handoff: () -> ImeHandoff?) {
    // Gboard TV and Android 11 Leanback IME may rewrite selection during input
    // attachment. Wait for layout to settle, then restore once if nothing was typed.
    // Remove this correction when supported keyboards honor initial selection.
    repeat(3) { withFrameNanos { } }
    handoff()?.let { before ->
        if (state.text.contentEquals(before.text) && state.selection != before.selection) {
            state.edit { selection = before.selection }
        }
    }
}

@Composable
private fun TvJsonDocument(state: TextFieldState, editor: Modifier, active: Boolean, keyboardMode: Boolean) {
    val vertical = rememberScrollState()
    val horizontal = rememberScrollState()
    val density = LocalDensity.current
    val color = MaterialTheme.colorScheme.onSurface
    val gutterColor = MaterialTheme.colorScheme.onSurfaceVariant
    val cursorColor = MaterialTheme.colorScheme.secondary
    val style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 14.sp, lineHeight = 20.sp, color = color)
    val measurer = rememberTextMeasurer()
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val result = layout
    val lineCount = result?.lineCount ?: 1
    val gutterWidth = with(density) { measurer.measure(lineCount.toString(), style).size.width.toDp() } + 24.dp

    if (active) {
        LaunchedEffect(state, vertical, horizontal) {
            val margin = with(density) { 28.dp.roundToPx() }
            snapshotFlow { CursorViewport(layout, state.selection.start, vertical.viewportSize, horizontal.viewportSize) }
                .collectLatest { (current, offset, height, width) ->
                    if (current == null || offset !in 0..current.layoutInput.text.length) return@collectLatest
                    val cursor = current.getCursorRect(offset)
                    val y = scrollToShowCursor(vertical.value, height, cursor.top.toInt(), cursor.bottom.toInt(), margin, vertical.maxValue)
                    if (y != vertical.value) vertical.scrollTo(y)
                    val x = scrollToShowCursor(horizontal.value, width, cursor.left.toInt(), cursor.right.toInt(), margin, horizontal.maxValue)
                    if (x != horizontal.value) horizontal.scrollTo(x)
                }
        }
    }

    Row(Modifier.fillMaxSize().verticalScroll(vertical)) {
        if (result == null) Box(Modifier.width(gutterWidth))
        else Canvas(Modifier.width(gutterWidth).height(with(density) { result.size.height.toDp() }).clearAndSetSemantics {}) {
            val first = result.getLineForVerticalPosition(vertical.value.toFloat())
            val last = result.getLineForVerticalPosition((vertical.value + vertical.viewportSize).toFloat())
            for (line in first..last) {
                val number = measurer.measure((line + 1).toString(), style.copy(color = gutterColor))
                drawText(number, topLeft = Offset(
                    size.width - 12.dp.toPx() - number.size.width,
                    result.getLineBaseline(line) - number.firstBaseline
                ))
            }
        }
        BasicTextField(
            state = state,
            modifier = Modifier.weight(1f).horizontalScroll(horizontal).padding(end = 24.dp, bottom = 24.dp).then(editor),
            enabled = active,
            textStyle = style,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false, showKeyboardOnFocus = keyboardMode),
            lineLimits = TextFieldLineLimits.MultiLine(),
            cursorBrush = SolidColor(cursorColor),
            onTextLayout = { layout = it() }
        )
    }
}

private data class CursorViewport(val layout: TextLayoutResult?, val offset: Int, val height: Int, val width: Int)

internal fun scrollToShowCursor(value: Int, viewport: Int, start: Int, end: Int, margin: Int, maxScroll: Int): Int {
    if (viewport <= 0) return value
    val inset = margin.coerceAtMost((viewport - (end - start)).coerceAtLeast(0) / 2)
    return when {
        start < value + inset -> start - inset
        end > value + viewport - inset -> end - viewport + inset
        else -> value
    }.coerceIn(0, maxScroll)
}
