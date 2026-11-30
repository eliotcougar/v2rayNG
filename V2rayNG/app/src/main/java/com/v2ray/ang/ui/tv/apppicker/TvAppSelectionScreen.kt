package com.v2ray.ang.ui.tv.apppicker

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.v2ray.ang.R
import com.v2ray.ang.dto.AppInfo
import com.v2ray.ang.ui.tv.compose.DpadHorizontalDirection
import com.v2ray.ang.ui.tv.compose.ImeHandoff
import com.v2ray.ang.ui.tv.compose.TvEditorSelectionSaver
import com.v2ray.ang.ui.tv.compose.TvIconButton
import com.v2ray.ang.ui.tv.compose.adjacentDpadFocusTarget
import com.v2ray.ang.ui.tv.compose.dpadFocusOutline
import com.v2ray.ang.ui.tv.compose.dpadOrderedFocusNavigation
import com.v2ray.ang.ui.tv.compose.dpadPopupHorizontalNavigation
import com.v2ray.ang.ui.tv.compose.dpadTopBarFocusNavigation
import com.v2ray.ang.ui.tv.compose.dpadVerticalFocusNavigation
import com.v2ray.ang.ui.tv.compose.recordTvEditorState
import com.v2ray.ang.ui.tv.compose.rememberTvTextFieldState
import com.v2ray.ang.ui.tv.compose.requestFocusWhenReady
import com.v2ray.ang.ui.tv.compose.restoreTvImeSelection
import com.v2ray.ang.ui.tv.compose.tvSearchFieldFocus
import com.v2ray.ang.ui.tv.compose.tvTextFieldEditorFocus
import kotlinx.coroutines.flow.first

internal enum class PickerControl {
    Back, Search, Input, Clear, More;

    companion object {
        fun visible(searchOpen: Boolean, hasQuery: Boolean): List<PickerControl> = when {
            !searchOpen -> listOf(Back, Search, More)
            hasQuery -> listOf(Back, Input, Clear, More)
            else -> listOf(Back, Input, More)
        }
    }
}

internal class TvAppMenuAction(@StringRes val label: Int, val run: () -> Unit)

internal class TvAppSelectionHeader(
    val controls: Map<String, FocusRequester>,
    val content: @Composable (navigation: @Composable (String) -> Modifier) -> Unit
)

@Composable
internal fun TvAppSelectionScreen(
    title: String,
    apps: List<AppInfo>,
    loading: Boolean,
    selection: Set<String>,
    onBack: () -> Unit,
    onFilter: (String) -> Unit,
    onToggle: (String) -> Unit,
    menuActions: List<TvAppMenuAction>,
    header: TvAppSelectionHeader? = null,
    dialogOpen: Boolean = false
) {
    var showSearch by rememberSaveable { mutableStateOf(false) }
    val query = rememberTextFieldState()
    val savedSelection = rememberSaveable(stateSaver = TvEditorSelectionSaver) { mutableStateOf(query.selection) }
    var beginSearch by remember { mutableStateOf(false) }
    val toolbar = remember { PickerControl.entries.associateWith { FocusRequester() } }
    val back = toolbar.getValue(PickerControl.Back)
    val input = toolbar.getValue(PickerControl.Input)
    val editor = rememberTvTextFieldState(input, restoreEditing = true)
    var handoff by remember(editor.isEditing) {
        mutableStateOf(if (editor.isEditing) ImeHandoff(query.text.toString(), savedSelection.value) else null)
    }
    recordTvEditorState(query.selection, savedSelection, enabled = handoff == null)
    val appFocus = rememberTvAppListFocus(apps)
    val visibleControls = PickerControl.visible(showSearch, query.text.isNotEmpty())
    val order = visibleControls.map(toolbar::getValue)
    val headerOrder = header?.controls?.values.orEmpty().toList()
    val headerEntry = headerOrder.firstOrNull()
    val toolbarEntry = if (showSearch) input else back
    val moveDown = { headerEntry?.requestFocus() ?: appFocus.requestAt(0) }
    var lastControl by rememberSaveable { mutableStateOf(PickerControl.Back) }
    var lastPackage by rememberSaveable { mutableStateOf<String?>(null) }
    var lastHeader by rememberSaveable { mutableStateOf<String?>(null) }
    val restoreHeader = remember { lastHeader }
    val restoreControl = remember { lastControl }
    val restorePackage = remember { lastPackage }
    var restorePending by remember { mutableStateOf(!editor.isEditing && !dialogOpen) }

    fun closeSearch() {
        editor.finishEditing()
        query.clearText()
        showSearch = false
        back.requestFocus()
    }

    fun track(control: PickerControl) = Modifier.onFocusChanged {
        if (it.hasFocus) {
            lastControl = control
            lastPackage = null
            lastHeader = null
        }
    }

    @Composable
    fun headerNavigation(key: String): Modifier {
        val target = requireNotNull(header).controls.getValue(key)
        return Modifier.onFocusChanged {
            if (it.isFocused) {
                lastPackage = null
                lastHeader = key
            }
        }.dpadOrderedFocusNavigation(target, headerOrder, onBeforeFirst = { back.requestFocus() })
            .dpadVerticalFocusNavigation(
                onMoveUp = { toolbarEntry.requestFocus() },
                onMoveDown = { appFocus.requestAt(0); true }
            )
    }

    @Composable
    fun controlModifier(control: PickerControl) =
        track(control).dpadTopBarFocusNavigation(toolbar.getValue(control), order, moveDown)

    BackHandler(enabled = showSearch, onBack = ::closeSearch)
    LaunchedEffect(query) { snapshotFlow { query.text.toString() }.collect(onFilter) }
    LaunchedEffect(showSearch) {
        if (showSearch && beginSearch) {
            beginSearch = false
            editor.beginEditing()
        }
    }
    LaunchedEffect(editor.isEditing) {
        val initial = handoff ?: return@LaunchedEffect
        if (query.selection != initial.selection) query.edit { this.selection = initial.selection }
        snapshotFlow { editor.imeWasVisible }.first { it }
        restoreTvImeSelection(query) { handoff }
        handoff = null
    }
    LaunchedEffect(appFocus, loading) {
        if (restorePending && !(restorePackage != null && restorePackage !in appFocus.targets && loading)) {
            restorePending = false
            if (restorePackage?.let(appFocus::request) != true) {
                val target = restoreControl.takeIf { it in visibleControls } ?: PickerControl.Back
                val mode = restoreHeader?.let { header?.controls?.get(it) }
                requestFocusWhenReady(mode ?: toolbar.getValue(target), back)
            }
        }
    }

    Scaffold(topBar = {
        Column(Modifier.statusBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 48.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically
            ) {
                TvIconButton(
                    painterResource(R.drawable.ic_tv_arrow_back_24dp), stringResource(R.string.action_back),
                    if (showSearch) ::closeSearch else onBack, controlModifier(PickerControl.Back), back,
                    contentDescription = stringResource(R.string.acc_back)
                )
                if (showSearch) {
                    Box(Modifier.weight(1f).then(track(PickerControl.Input)).dpadFocusOutline()
                        .tvSearchFieldFocus(editor, order, moveDown)) {
                        OutlinedTextField(
                            state = query,
                            modifier = Modifier.fillMaxWidth().tvTextFieldEditorFocus(editor).onPreviewKeyEvent {
                                if (it.type == KeyEventType.KeyDown) handoff = null
                                false
                            },
                            readOnly = !editor.isEditing, lineLimits = TextFieldLineLimits.SingleLine, interactionSource = editor.interactionSource,
                            placeholder = { Text(stringResource(R.string.menu_item_search)) },
                            shape = RoundedCornerShape(12.dp),
                            colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = Color.Transparent),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search)
                        )
                    }
                    if (query.text.isNotEmpty()) {
                        TvIconButton(
                            painterResource(android.R.drawable.ic_menu_close_clear_cancel), stringResource(R.string.action_clear),
                            { query.clearText(); input.requestFocus() },
                            controlModifier(PickerControl.Clear), toolbar.getValue(PickerControl.Clear)
                        )
                    }
                } else {
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    TvIconButton(
                        painterResource(R.drawable.ic_search_24dp), stringResource(R.string.menu_item_search),
                        { beginSearch = true; showSearch = true },
                        controlModifier(PickerControl.Search), toolbar.getValue(PickerControl.Search),
                        contentDescription = stringResource(R.string.acc_search)
                    )
                }
                val more = toolbar.getValue(PickerControl.More)
                PickerMenu(controlModifier(PickerControl.More), more,
                    adjacentDpadFocusTarget(more, order, DpadHorizontalDirection.Previous), menuActions)
            }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }) { innerPadding ->
        Column(
            Modifier.fillMaxSize().padding(innerPadding).consumeWindowInsets(innerPadding)
                .imePadding().padding(horizontal = 48.dp)
        ) {
            header?.content?.invoke { headerNavigation(it) }
            TvAppList(
                apps, selection, appFocus, back,
                onMoveAboveList = { (headerEntry ?: toolbarEntry).requestFocus() },
                onAppFocused = { lastPackage = it; lastHeader = null },
                onToggle = onToggle,
                modifier = Modifier.weight(1f).fillMaxWidth()
            )
        }
    }
}

@Composable
private fun PickerMenu(
    modifier: Modifier,
    more: FocusRequester,
    previous: FocusRequester?,
    actions: List<TvAppMenuAction>
) {
    var open by remember { mutableStateOf(false) }
    var returnTo by remember { mutableStateOf<FocusRequester?>(null) }
    val first = remember { FocusRequester() }
    fun close(target: FocusRequester = more) {
        returnTo = target
        open = false
    }
    LaunchedEffect(open, returnTo) {
        if (!open) returnTo?.let { requestFocusWhenReady(it); returnTo = null }
    }
    Box {
        TvIconButton(
            painterResource(R.drawable.ic_more_vert_24dp), stringResource(R.string.action_more),
            { open = true }, modifier, more, contentDescription = stringResource(R.string.acc_more)
        )
        DropdownMenu(
            expanded = open, onDismissRequest = { close() },
            modifier = Modifier.dpadPopupHorizontalNavigation(onMovePrevious = { close(previous ?: more) }, onMoveNext = { close() })
        ) {
            actions.forEachIndexed { index, action ->
                DropdownMenuItem(
                    text = { Text(stringResource(action.label)) },
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        .dpadFocusOutline(first.takeIf { index == 0 }),
                    onClick = { close(); action.run() }
                )
            }
            LaunchedEffect(Unit) { requestFocusWhenReady(first) }
        }
    }
}
