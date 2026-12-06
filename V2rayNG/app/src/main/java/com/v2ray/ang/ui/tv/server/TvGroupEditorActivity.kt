package com.v2ray.ang.ui.tv.server

import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.v2ray.ang.R
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.ui.mobile.base.BaseComponentActivity
import com.v2ray.ang.ui.mobile.server.ProfileEditorResult
import com.v2ray.ang.ui.tv.compose.TvDeleteConfirmDialog
import com.v2ray.ang.ui.tv.compose.TvIconButton
import com.v2ray.ang.ui.tv.compose.requestFocusWhenReady
import com.v2ray.ang.vm.GroupEditorViewModel

class TvGroupEditorActivity : BaseComponentActivity() {
    private val viewModel: GroupEditorViewModel by viewModels()
    private val guid by lazy { intent.getStringExtra("guid").orEmpty() }
    private val targetGroupId by lazy { intent.getStringExtra("subscriptionId") }
    private val kind by lazy {
        if (intent.getIntExtra("createConfigType", 0) == EConfigType.PROXYCHAIN.value) EConfigType.PROXYCHAIN
        else EConfigType.POLICYGROUP
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        viewModel.load(guid, kind, intent.getBooleanExtra("isRunning", false))
    }

    @Composable
    override fun ScreenContent() {
        val source by viewModel.source.collectAsStateWithLifecycle()
        val loading by viewModel.isLoading.collectAsStateWithLifecycle()
        val result by viewModel.result.collectAsStateWithLifecycle()
        val editor = source
        val canDelete = editor != null && guid.isNotEmpty() && !editor.isRunning
        val onDelete = if (canDelete) ({ viewModel.delete(guid) }) else null
        LaunchedEffect(result) {
            val completed = result ?: return@LaunchedEffect
            ProfileEditorResult.run {
                if (completed.deleted) finishDeleted(completed.guid)
                else finishSaved(completed.guid, editor?.isRunning == true)
            }
        }
        when {
            editor == null -> TvGroupEditorLayout(
                title = stringResource(if (kind == EConfigType.PROXYCHAIN) R.string.server_proxy_chain_members else R.string.title_policy_group_type),
                loading = loading,
                onBack = ::finish
            ) {}
            kind == EConfigType.POLICYGROUP -> TvPolicyGroupForm(editor, targetGroupId, loading, ::finish, onDelete) {
                viewModel.savePolicyGroup(guid, targetGroupId, it)
            }
            else -> TvProxyChainForm(editor, loading, ::finish, onDelete) { remarks, members ->
                viewModel.saveProxyChain(guid, targetGroupId, remarks, members)
            }
        }
    }
}

@Composable
internal fun TvGroupEditorLayout(
    title: String,
    loading: Boolean,
    onBack: () -> Unit,
    onSave: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    deleteMessage: String = "",
    itemName: String? = null,
    content: @Composable ColumnScope.(FocusRequester) -> Unit
) {
    val back = remember { FocusRequester() }
    val save = remember { FocusRequester() }
    val delete = remember { FocusRequester() }
    var focusId by rememberSaveable { mutableStateOf<String?>(null) }
    val restoreId = remember { focusId }
    val focus = remember { GroupEditorFocus { focusId = it } }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    Scaffold(
        contentWindowInsets = WindowInsets(0),
        modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing),
        topBar = {
            Column {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 48.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TvIconButton(
                        painterResource(R.drawable.ic_tv_arrow_back_24dp), stringResource(R.string.action_back), onBack,
                        focusRequester = back, contentDescription = stringResource(R.string.acc_back),
                        modifier = focus.track("back", back).focusProperties { if (onSave != null) end = save }
                    )
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    if (onSave != null) {
                        TvIconButton(
                            painterResource(R.drawable.ic_fab_check), stringResource(R.string.menu_item_save_config), onSave,
                            modifier = focus.track("save", save).focusProperties { start = back; if (onDelete != null) end = delete },
                            focusRequester = save, enabled = !loading, contentDescription = stringResource(R.string.acc_save)
                        )
                    }
                    if (onDelete != null) {
                        TvIconButton(
                            painterResource(R.drawable.ic_delete_24dp), stringResource(R.string.action_delete), { confirmDelete = true },
                            modifier = focus.track("delete", delete).focusProperties { start = save }, focusRequester = delete, enabled = !loading,
                            contentDescription = stringResource(R.string.acc_delete)
                        )
                    }
                }
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
    ) { innerPadding ->
        Column(
            Modifier.fillMaxSize().padding(innerPadding).consumeWindowInsets(innerPadding).imePadding()
                .padding(horizontal = 48.dp).verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) { CompositionLocalProvider(LocalGroupEditorFocus provides focus) { content(back) } }
    }
    LaunchedEffect(Unit) { requestFocusWhenReady(focus.requesters[restoreId] ?: back, back) }
    if (confirmDelete && onDelete != null) {
        TvDeleteConfirmDialog(deleteMessage, { confirmDelete = false; onDelete() }, { confirmDelete = false; delete.requestFocus() }, itemName)
    }
}

internal val LocalGroupEditorFocus = staticCompositionLocalOf<GroupEditorFocus?> { null }

internal class GroupEditorFocus(private val onFocused: (String) -> Unit) {
    val requesters = mutableMapOf<String, FocusRequester>()

    @Composable
    fun track(id: String, requester: FocusRequester): Modifier {
        DisposableEffect(id, requester) {
            requesters[id] = requester
            onDispose { if (requesters[id] === requester) requesters.remove(id) }
        }
        return Modifier.onFocusChanged { if (it.isFocused) onFocused(id) }
    }
}
