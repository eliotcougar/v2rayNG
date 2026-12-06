package com.v2ray.ang.ui.tv.server

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.v2ray.ang.AppConfig
import com.v2ray.ang.R
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.ui.tv.compose.TvDeleteConfirmDialog
import com.v2ray.ang.ui.tv.compose.TvIconButton
import com.v2ray.ang.ui.tv.compose.dpadTopBarFocusNavigation
import com.v2ray.ang.ui.tv.compose.recordTvEditorState
import com.v2ray.ang.ui.tv.compose.requestFocusWhenReady
import com.v2ray.ang.ui.tv.compose.tvFormImeClearance
import com.v2ray.ang.vm.OutboundFieldErrors

@Composable
internal fun TvOutboundEditor(
    type: EConfigType, initial: ProfileItem?, busy: Boolean, canDelete: Boolean,
    onBack: () -> Unit, onSave: (ProfileItem) -> OutboundFieldErrors?, onDelete: () -> Unit,
    onFetchFingerprint: (ProfileItem, (Boolean) -> Unit, (String) -> Unit) -> Unit
) {
    val back = remember { FocusRequester() }
    val save = remember { FocusRequester() }
    val delete = remember { FocusRequester() }
    val savedFocus = rememberSaveable { mutableIntStateOf(R.string.action_back) }
    var focused by remember { mutableIntStateOf(savedFocus.intValue) }
    var restore by remember { mutableStateOf<Int?>(savedFocus.intValue) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val windowFocused = LocalWindowInfo.current.isWindowFocused

    fun Modifier.track(label: Int) = onFocusChanged { if (it.isFocused) focused = label }

    val fields = remember(back) { TvOutboundFieldFocus(back) }
    val toolbar = when {
        initial == null -> listOf(back)
        canDelete -> listOf(back, delete, save)
        else -> listOf(back, save)
    }
    recordTvEditorState(focused, savedFocus, enabled = windowFocused && !confirmDelete && restore == null)

    LaunchedEffect(windowFocused, initial != null, confirmDelete, restore) {
        val label = restore ?: return@LaunchedEffect
        if (!windowFocused || confirmDelete) return@LaunchedEffect
        if (initial == null) {
            // Keep the original restoration target until the profile has loaded.
            requestFocusWhenReady(back)
        } else {
            val target = when (label) {
                R.string.action_back -> back
                R.string.action_delete -> if (canDelete) delete else back
                R.string.menu_item_save_config -> save
                else -> fields.requester(label)
            }
            if (!fields.isEditing) requestFocusWhenReady(target, back)
            restore = null
        }
    }

    val draft = if (initial == null) null else rememberSaveable(saver = TvOutboundDraft.Saver) {
        TvOutboundDraft(initial).apply {
            if (type == EConfigType.MASQUE) {
                streamSecurity = AppConfig.TLS
                alpn = alpn.ifBlank { "h3" }
            }
        }
    }
    fun saveDraft() {
        if (draft == null || initial == null) return
        val errors = onSave(draft.toProfileItem(initial))
        draft.errors = errors ?: OutboundFieldErrors()
        if (errors == null) return
        restore = when {
            errors.remarks -> R.string.server_lab_remarks
            errors.address -> R.string.server_lab_address
            errors.port -> R.string.server_lab_port
            errors.password -> when (type) {
                EConfigType.VMESS, EConfigType.VLESS -> R.string.server_lab_id
                EConfigType.SHADOWSOCKS, EConfigType.TROJAN, EConfigType.HYSTERIA2 -> R.string.server_lab_id3
                else -> null
            }
            else -> null
        }
    }

    @Composable
    fun bar(label: Int, requester: FocusRequester) =
        Modifier.track(label).dpadTopBarFocusNavigation(requester, toolbar) {
            draft != null && fields.requester(R.string.server_lab_remarks).requestFocus()
        }

    BackHandler(enabled = busy) {}
    Scaffold(topBar = {
        Column(Modifier.statusBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 48.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TvIconButton(painterResource(R.drawable.ic_tv_arrow_back_24dp), stringResource(R.string.action_back),
                    onBack, bar(R.string.action_back, back), back, enabled = !busy, contentDescription = stringResource(R.string.acc_back))
                Text(type.toString(), Modifier.weight(1f).padding(start = 12.dp), style = MaterialTheme.typography.titleLarge,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (draft != null) {
                    if (canDelete) {
                        TvIconButton(painterResource(R.drawable.ic_delete_24dp), stringResource(R.string.action_delete),
                            { confirmDelete = true }, bar(R.string.action_delete, delete), delete, enabled = !busy,
                            contentDescription = stringResource(R.string.acc_delete))
                    }
                    TvIconButton(painterResource(R.drawable.ic_fab_check), stringResource(R.string.menu_item_save_config),
                        ::saveDraft, bar(R.string.menu_item_save_config, save), save, enabled = !busy, contentDescription = stringResource(R.string.acc_save))
                }
            }
            if (busy || initial == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }) { padding ->
        if (draft == null || initial == null) return@Scaffold
        Column(
            Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding().padding(bottom = tvFormImeClearance())
                .verticalScroll(rememberScrollState()).padding(start = 48.dp, end = 48.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TvOutboundFields(fields, enabled = !busy, onFocused = { focused = it }, onRestore = { restore = it })
                .ProtocolFields(draft) {
                    onFetchFingerprint(draft.toProfileItem(initial), { draft.isFetchingCert = it }, { draft.pinnedCA256 = it })
                }
        }
    }
    if (confirmDelete) {
        TvDeleteConfirmDialog(
            stringResource(R.string.confirm_delete_profile),
            onConfirm = { confirmDelete = false; onDelete() },
            onDismiss = { confirmDelete = false; restore = R.string.action_delete },
            itemName = initial?.remarks
        )
    }
}
