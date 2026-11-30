package com.v2ray.ang.ui.tv.server

import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.v2ray.ang.R
import com.v2ray.ang.ui.mobile.base.BaseComponentActivity
import com.v2ray.ang.ui.mobile.server.ProfileEditorResult
import com.v2ray.ang.ui.tv.compose.TvDeleteConfirmDialog
import com.v2ray.ang.ui.tv.compose.TvIconButton
import com.v2ray.ang.ui.tv.compose.dpadFocusOutline
import com.v2ray.ang.ui.tv.compose.recordTvEditorState
import com.v2ray.ang.ui.tv.compose.rememberTvTextFieldState
import com.v2ray.ang.ui.tv.compose.requestFocusWhenReady
import com.v2ray.ang.ui.tv.compose.tvImeVisible
import com.v2ray.ang.ui.tv.compose.tvTextFieldEditorFocus
import com.v2ray.ang.vm.CustomEditorResult
import com.v2ray.ang.vm.CustomEditorSource
import com.v2ray.ang.vm.CustomEditorViewModel
import kotlinx.coroutines.flow.first

class TvCustomEditorActivity : BaseComponentActivity() {
    private val viewModel: CustomEditorViewModel by viewModels()
    private val guid by lazy { intent.getStringExtra("guid").orEmpty() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        viewModel.load(guid, intent.getBooleanExtra("isRunning", false))
    }

    @Composable
    override fun ScreenContent() {
        val source by viewModel.source.collectAsStateWithLifecycle()
        val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
        val result by viewModel.result.collectAsStateWithLifecycle()
        val editor = source
        LaunchedEffect(result) {
            ProfileEditorResult.run {
                when (result) {
                    CustomEditorResult.Saved -> finishSaved(guid, editor?.isRunning == true)
                    CustomEditorResult.Deleted -> finishDeleted(guid)
                    null -> Unit
                }
            }
        }
        TvCustomEditorScreen(editor, isLoading, ::finish, { viewModel.delete(guid) }) { remarks, raw ->
            viewModel.save(guid, remarks, raw)
        }
    }
}

private enum class EditorTarget { Back, Save, Delete, Remarks, Json }

@Composable
private fun TvCustomEditorScreen(
    source: CustomEditorSource?, loading: Boolean, onBack: () -> Unit, onDelete: () -> Unit, onSave: (String, String) -> Unit
) {
    val back = remember { FocusRequester() }
    val save = remember { FocusRequester() }
    val delete = remember { FocusRequester() }
    val remarksFocus = remember { FocusRequester() }
    val json = remember { FocusRequester() }
    var focused by rememberSaveable { mutableStateOf(EditorTarget.Back) }
    val restoreTarget = remember { focused }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val canDelete = source != null && !source.isRunning
    val imeVisible = tvImeVisible()
    // Android 11 TV overlay keyboards can be visible without returning a bottom inset.
    // Remove this fallback once supported TV IMEs consistently report their occupied height.
    val clearance = if (imeVisible && WindowInsets.ime.getBottom(LocalDensity.current) == 0) 240.dp else 0.dp
    var remarksError by rememberSaveable { mutableStateOf(false) }
    val remarks = if (source != null) rememberTextFieldState(initialText = source.remarks) else null
    val remarksEditor = if (remarks != null) rememberTvTextFieldState(remarksFocus, restoreEditing = true) else null
    val raw = if (source != null) rememberTextFieldState(initialText = source.raw, initialSelection = TextRange.Zero) else null
    fun Modifier.track(target: EditorTarget) = onFocusChanged { if (it.isFocused) focused = target }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing),
        topBar = {
            Column {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 48.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically
                ) {
                    TvIconButton(
                        painterResource(R.drawable.ic_tv_arrow_back_24dp), stringResource(R.string.action_back), onBack,
                        modifier = Modifier.track(EditorTarget.Back).focusProperties { if (source != null) end = save },
                        focusRequester = back, contentDescription = stringResource(R.string.acc_back)
                    )
                    Text(stringResource(R.string.server_customize_config), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    if (source != null) {
                        TvIconButton(
                            painterResource(R.drawable.ic_fab_check), stringResource(R.string.menu_item_save_config),
                            {
                                val value = remarks?.text?.toString().orEmpty()
                                remarksError = value.isBlank()
                                if (remarksError) remarksFocus.requestFocus() else raw?.let { onSave(value, it.text.toString()) }
                            }, modifier = Modifier.track(EditorTarget.Save).focusProperties {
                                start = back
                                if (canDelete) end = delete
                            }, focusRequester = save, enabled = !loading, contentDescription = stringResource(R.string.acc_save)
                        )
                    }
                    if (canDelete) {
                        TvIconButton(
                            painterResource(R.drawable.ic_delete_24dp), stringResource(R.string.action_delete), { confirmDelete = true },
                            modifier = Modifier.track(EditorTarget.Delete).focusProperties { start = save },
                            focusRequester = delete, enabled = !loading, contentDescription = stringResource(R.string.acc_delete)
                        )
                    }
                }
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
    ) { innerPadding ->
        if (raw != null && remarks != null && remarksEditor != null) {
            val label = stringResource(R.string.server_lab_remarks)
            val savedSelection = rememberSaveable(stateSaver = TvEditorSelectionSaver) { mutableStateOf(remarks.selection) }
            var handoff by remember {
                mutableStateOf(if (remarksEditor.isEditing) ImeHandoff(remarks.text.toString(), savedSelection.value) else null)
            }
            recordTvEditorState(remarks.selection, savedSelection, enabled = handoff == null)
            Column(
                Modifier.fillMaxSize().padding(innerPadding).consumeWindowInsets(innerPadding).imePadding()
                    .padding(start = 48.dp, end = 48.dp, top = 8.dp, bottom = 8.dp + clearance),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (remarksEditor.isEditing) {
                    LaunchedEffect(remarksEditor) {
                        handoff?.let { before -> if (remarks.selection != before.selection) remarks.edit { selection = before.selection } }
                        snapshotFlow { remarksEditor.imeWasVisible }.first { it }
                        restoreTvImeSelection(remarks) { handoff }
                        handoff = null
                    }
                    OutlinedTextField(
                        state = remarks, label = { Text(label) }, lineLimits = TextFieldLineLimits.SingleLine,
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false), isError = remarksError && remarks.text.isBlank(),
                        modifier = Modifier.fillMaxWidth().track(EditorTarget.Remarks).bringIntoViewRequester(remarksEditor.bringIntoViewRequester)
                            .onPreviewKeyEvent { if (it.type == KeyEventType.KeyDown) handoff = null; false }
                            .onSizeChanged { remarksEditor.measuredSize = it }.tvTextFieldEditorFocus(remarksEditor)
                    )
                } else {
                    OutlinedButton(
                        {
                            handoff = ImeHandoff(remarks.text.toString(), remarks.selection)
                            remarksEditor.beginEditing()
                        }, Modifier.fillMaxWidth().track(EditorTarget.Remarks)
                            .focusProperties { start = back; down = json }.dpadFocusOutline(remarksFocus, 24.dp)
                    ) {
                        val color = if (remarksError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                        Text(if (remarks.text.isBlank()) label else "$label: ${remarks.text}", color = color, maxLines = 2)
                    }
                }
                TvCustomJsonEditor(raw, json, back, remarksFocus, imeVisible, { focused = EditorTarget.Json }, Modifier.weight(1f))
            }
        }
    }
    LaunchedEffect(source != null) {
        val requester = if (source == null) back else when (restoreTarget) {
            EditorTarget.Back -> back
            EditorTarget.Save -> save
            EditorTarget.Delete -> if (canDelete) delete else back
            EditorTarget.Remarks -> remarksFocus
            EditorTarget.Json -> json
        }
        if (!confirmDelete && !(restoreTarget == EditorTarget.Remarks && remarksEditor?.isEditing == true)) {
            requestFocusWhenReady(requester, back)
        }
    }
    if (canDelete && confirmDelete) {
        TvDeleteConfirmDialog(stringResource(R.string.confirm_delete_profile),
            { confirmDelete = false; onDelete() }, { confirmDelete = false; delete.requestFocus() }, source.remarks)
    }
}
