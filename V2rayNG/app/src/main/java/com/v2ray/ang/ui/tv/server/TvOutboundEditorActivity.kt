package com.v2ray.ang.ui.tv.server

import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.ui.mobile.base.BaseComponentActivity
import com.v2ray.ang.ui.mobile.server.ProfileEditorResult.finishDeleted
import com.v2ray.ang.ui.mobile.server.ProfileEditorResult.finishSaved
import com.v2ray.ang.vm.ServerViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class TvOutboundEditorActivity : BaseComponentActivity() {
    private val viewModel: ServerViewModel by viewModels()

    @Composable
    override fun ScreenContent() {
        val type = EConfigType.fromInt(intent.getIntExtra("createConfigType", -1))
        if (type == null || !supports(type)) {
            LaunchedEffect(Unit) { finish() }
            return
        }
        val guid = intent.getStringExtra("guid").orEmpty()
        val loaded by produceState<Pair<ProfileItem, Boolean>?>(null, type, guid) {
            value = withContext(Dispatchers.IO) {
                val running = intent.getBooleanExtra("isRunning", false) &&
                        guid.isNotEmpty() && guid == MmkvManager.getSelectServer()
                viewModel.loadConfig(guid, type) to running
            }
        }
        val busy by viewModel.isLoading.collectAsStateWithLifecycle()
        LaunchedEffect(viewModel) {
            viewModel.viewModelEvent.collect { event ->
                when (event) {
                    is ServerViewModel.OutboundSaved -> finishSaved(event.guid, event.restartService)
                    is ServerViewModel.OutboundDeleted -> finishDeleted(event.guid)
                }
            }
        }
        val initial = loaded?.first
        val running = loaded?.second == true
        TvOutboundEditor(
            type = type,
            initial = initial,
            busy = busy,
            canDelete = guid.isNotEmpty() && !running,
            onBack = ::finish,
            onSave = { state ->
                initial != null && viewModel.saveOutbound(guid, running, intent.getStringExtra("subscriptionId"), state, initial)
            },
            onDelete = { viewModel.deleteOutbound(guid) },
            onFetchFingerprint = { state ->
                if (initial != null) viewModel.fetchCertificateFingerprint(state.toProfileItem(initial), state)
            }
        )
    }

    internal companion object {
        fun supports(type: EConfigType?): Boolean = when (type) {
            EConfigType.VMESS, EConfigType.VLESS, EConfigType.SHADOWSOCKS, EConfigType.SOCKS, EConfigType.HTTP,
            EConfigType.TROJAN, EConfigType.WIREGUARD, EConfigType.HYSTERIA2, EConfigType.MASQUE -> true
            else -> false
        }
    }
}
