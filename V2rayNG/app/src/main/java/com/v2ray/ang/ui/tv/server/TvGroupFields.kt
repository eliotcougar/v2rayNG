package com.v2ray.ang.ui.tv.server

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.v2ray.ang.R
import com.v2ray.ang.ui.tv.compose.dpadFocusOutline
import com.v2ray.ang.ui.tv.compose.rememberTvTextFieldState
import com.v2ray.ang.ui.tv.compose.requestFocusWhenReady
import com.v2ray.ang.ui.tv.compose.tvTextFieldEditorFocus

@Composable
internal fun TvGroupTextField(
    label: String, value: String, onChange: (String) -> Unit, back: FocusRequester,
    requester: FocusRequester = remember { FocusRequester() }, isError: Boolean = false, focusId: String? = null
) {
    val state = rememberTvTextFieldState(requester)
    val focus = LocalGroupEditorFocus.current
    val target = if (state.isEditing) state.editorFocusRequester else requester
    val tracking = if (focusId != null && focus != null) focus.track(focusId, target) else Modifier
    if (state.isEditing) {
        OutlinedTextField(
            value = value, onValueChange = onChange, label = { Text(label) }, isError = isError, singleLine = true,
            modifier = tracking.fillMaxWidth().bringIntoViewRequester(state.bringIntoViewRequester)
                .onSizeChanged { state.measuredSize = it }.tvTextFieldEditorFocus(state)
        )
    } else {
        OutlinedButton(
            onClick = state::beginEditing,
            modifier = tracking.fillMaxWidth().focusProperties { start = back }.dpadFocusOutline(requester, 24.dp)
        ) {
            if (value.isBlank()) Text(label) else Text("$label: $value", maxLines = 2)
        }
    }
}

@Composable
internal fun TvGroupChoice(
    label: String, options: List<Pair<String, String>>, value: String, onSelected: (String) -> Unit, back: FocusRequester,
    focusId: String, searchable: Boolean = false
) {
    val origin = remember { FocusRequester() }
    val tracking = LocalGroupEditorFocus.current?.track(focusId, origin) ?: Modifier
    var open by rememberSaveable { mutableStateOf(false) }
    var restore by remember { mutableStateOf(false) }
    val selectedLabel = options.firstOrNull { it.first == value }?.second.orEmpty().ifEmpty { value }
    OutlinedButton(
        onClick = { open = true },
        modifier = tracking.fillMaxWidth().focusProperties { start = back }.dpadFocusOutline(origin, 24.dp)
    ) {
        if (selectedLabel.isBlank()) Text(label) else Text("$label: $selectedLabel", maxLines = 2)
    }
    if (open) {
        val close = { open = false; restore = true }
        TvGroupOptionsDialog(label, options, value, searchable, close) {
            onSelected(it)
            close()
        }
    }
    LaunchedEffect(restore) {
        if (restore) {
            requestFocusWhenReady(origin)
            restore = false
        }
    }
}

@Composable
internal fun TvGroupOptionsDialog(
    title: String, options: List<Pair<String, String>>, selected: String, searchable: Boolean,
    onDismiss: () -> Unit, onSelected: (String) -> Unit
) {
    var query by rememberSaveable { mutableStateOf("") }
    val filtered = remember(options, query) { options.filter { it.second.contains(query.trim(), ignoreCase = true) } }
    val initialIndex = remember { filtered.indexOfFirst { it.first == selected }.coerceAtLeast(0) }
    val initialKey = remember { filtered.getOrNull(initialIndex)?.first }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = initialIndex)
    val optionFocus = remember { FocusRequester() }
    val search = remember { FocusRequester() }
    val cancel = remember { FocusRequester() }
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(decorFitsSystemWindows = false),
        modifier = Modifier.navigationBarsPadding().imePadding(),
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (searchable) TvGroupTextField(stringResource(R.string.menu_item_search), query, { query = it }, cancel, search)
                LazyColumn(state = list, modifier = Modifier.weight(1f, fill = false)) {
                    items(filtered, key = { it.first }) { (key, label) ->
                        val checked = key == selected
                        Row(
                            Modifier.fillMaxWidth().dpadFocusOutline(optionFocus.takeIf { key == initialKey })
                                .selectable(checked, role = Role.RadioButton) { onSelected(key) }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            RadioButton(checked, onClick = null, modifier = Modifier.clearAndSetSemantics {})
                            Text(label)
                        }
                    }
                }
            }
            LaunchedEffect(Unit) {
                requestFocusWhenReady(if (initialKey != null) optionFocus else if (searchable) search else cancel)
            }
            LaunchedEffect(query) { if (query.isNotEmpty()) list.scrollToItem(0) }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.dpadFocusOutline(cancel, 24.dp)) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}
