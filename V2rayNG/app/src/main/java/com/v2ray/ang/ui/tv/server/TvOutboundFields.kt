package com.v2ray.ang.ui.tv.server

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.v2ray.ang.R
import com.v2ray.ang.ui.tv.compose.TvChoiceDialog
import com.v2ray.ang.ui.tv.compose.TvFormTextField
import com.v2ray.ang.ui.tv.compose.TvTextFieldState
import com.v2ray.ang.ui.tv.compose.dpadClickable
import com.v2ray.ang.ui.tv.compose.dpadFocusOutline
import com.v2ray.ang.ui.tv.compose.rememberTvTextFieldState
import kotlin.reflect.KMutableProperty0
import kotlinx.coroutines.flow.drop

internal class TvOutboundFieldFocus(val back: FocusRequester) {
    private val requesters = mutableMapOf<Int, FocusRequester>()
    val editors = mutableMapOf<Int, TvTextFieldState>()
    val isEditing get() = editors.values.any { it.isEditing }
    fun requester(label: Int): FocusRequester = requesters.getOrPut(label, ::FocusRequester)
}

internal class TvOutboundFields(
    private val focus: TvOutboundFieldFocus, private val enabled: Boolean,
    private val onFocused: (Int) -> Unit, private val onRestore: (Int) -> Unit
) {
    private fun Modifier.track(label: Int) = onFocusChanged { if (it.isFocused) onFocused(label) }
    private fun Modifier.previous() = focusProperties { start = focus.back }

    @Composable
    fun Input(
        label: Int, field: KMutableProperty0<String>, numeric: Boolean = false, isError: Boolean = false,
        announceValue: Boolean = true, multiline: Boolean = false, supportingText: String? = null
    ) = key(label) {
        val value = field.get()
        val write by rememberUpdatedState(field)
        val input = rememberTextFieldState(value)
        val editor = rememberTvTextFieldState(focus.requester(label), restoreEditing = true)
        DisposableEffect(editor) {
            focus.editors[label] = editor
            onDispose { focus.editors.remove(label) }
        }
        LaunchedEffect(input) { snapshotFlow { input.text.toString() }.drop(1).collect { write.set(it) } }
        LaunchedEffect(value) {
            // Fingerprint fetching can fill an otherwise passive field.
            if (!editor.isEditing && !input.text.contentEquals(value)) input.setTextAndPlaceCursorAtEnd(value)
        }
        TvFormTextField(
            stringResource(label), input, editor, Modifier.track(label), Modifier.previous(), enabled = enabled,
            singleLine = !multiline, isError = isError, announceValue = announceValue,
            keyboardOptions = if (numeric) KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default,
            supportingText = supportingText
        )
    }

    @Composable
    fun Choice(label: Int, field: KMutableProperty0<String>, options: List<String>) =
        Choice(label, field.get(), options, field::set)

    @Composable
    fun Choice(label: Int, value: String, options: List<String>, onChoice: (String) -> Unit) = key(label) {
        var open by rememberSaveable { mutableStateOf(false) }
        val title = stringResource(label)
        val unset = stringResource(R.string.tv_option_unset)
        Action(label, subtitle = value.ifBlank { unset }) { open = true }
        if (open) {
            fun close() { open = false; onRestore(label) }
            TvChoiceDialog(title, options, value, { it.ifBlank { unset } }, { onChoice(it); close() }, ::close)
        }
    }

    @Composable
    fun Toggle(label: Int, field: KMutableProperty0<Boolean>) {
        val checked = field.get()
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).track(label).previous()
                .dpadFocusOutline(focus.requester(label)).toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = field::set)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically
        ) {
            Text(stringResource(label), style = MaterialTheme.typography.bodyLarge)
            Switch(checked, onCheckedChange = null, enabled = enabled, modifier = Modifier.scale(0.65f).clearAndSetSemantics {})
        }
    }

    @Composable
    fun Action(label: Int, subtitle: String? = null, actionEnabled: Boolean = true, onClick: () -> Unit) {
        val active = enabled && actionEnabled
        Column(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).track(label).previous().dpadFocusOutline(focus.requester(label))
                .then(if (active) Modifier.dpadClickable(onClick) else Modifier).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.Center
        ) {
            Text(stringResource(label), style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (active) 1f else 0.38f))
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
