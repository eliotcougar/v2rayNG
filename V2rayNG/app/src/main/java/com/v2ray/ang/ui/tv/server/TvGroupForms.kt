package com.v2ray.ang.ui.tv.server

import androidx.compose.foundation.border

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.v2ray.ang.AppConfig
import com.v2ray.ang.R
import com.v2ray.ang.enums.BalancerStrategyType
import com.v2ray.ang.ui.tv.compose.DpadReorderItem
import com.v2ray.ang.ui.tv.compose.TvDeleteConfirmDialog
import com.v2ray.ang.ui.tv.compose.TvIconButton
import com.v2ray.ang.ui.tv.compose.dpadFocusOutline
import com.v2ray.ang.ui.tv.compose.dpadLongPressToMove
import com.v2ray.ang.ui.tv.compose.rememberSyncedDpadReorderState
import com.v2ray.ang.ui.tv.compose.requestFocusWhenReady
import com.v2ray.ang.ui.tv.compose.verticalDpadReorderTarget
import com.v2ray.ang.vm.GroupEditorSource
import com.v2ray.ang.vm.PolicyGroupDraft
import java.util.UUID

@Composable
internal fun TvPolicyGroupForm(
    source: GroupEditorSource, groupId: String?, loading: Boolean,
    onBack: () -> Unit, onDelete: (() -> Unit)?, onSave: (PolicyGroupDraft) -> Unit
) {
    val profile = source.profile
    val strategies = stringArrayResource(R.array.policy_group_type)
    val remarks = rememberTextFieldState(profile?.remarks.orEmpty())
    val filter = rememberTextFieldState(profile?.policyGroupFilter.orEmpty())
    var type by rememberSaveable { mutableStateOf(profile?.policyGroupType?.toIntOrNull()?.takeIf { it in strategies.indices } ?: 0) }
    var subscription by rememberSaveable {
        val id = if (profile == null) groupId else profile.policyGroupSubscriptionId
        mutableStateOf(id?.takeIf { key -> source.subscriptions.any { it.first == key } }.orEmpty())
    }
    var testOutbounds by rememberSaveable {
        mutableStateOf(profile == null || profile.policyGroupTestOutbounds != false ||
            !BalancerStrategyType.from(profile.policyGroupType).supportsObservatory)
    }
    var fallback by rememberSaveable { mutableStateOf(profile?.policyGroupFallbackTag.orEmpty()) }
    var remarksError by rememberSaveable(remarks.text.toString()) { mutableStateOf(false) }
    val all = stringResource(R.string.filter_config_all)
    val pickMember = stringResource(R.string.server_proxy_chain_member_unselected)
    val fallbackOptions = remember(source.simpleProfileRemarks, pickMember) {
        listOf("" to pickMember) + (AppConfig.BUILTIN_OUTBOUND_TAGS + source.simpleProfileRemarks)
            .filter { it != AppConfig.TAG_PROXY }.distinct().map { it to it }
    }
    val remarksFocus = remember { FocusRequester() }
    TvGroupEditorLayout(
        title = stringResource(R.string.title_policy_group_type), loading = loading, onBack = onBack,
        onSave = {
            val value = remarks.text.toString()
            remarksError = value.isBlank()
            if (remarksError) remarksFocus.requestFocus()
            else onSave(PolicyGroupDraft(value, filter.text.toString(), type, subscription, testOutbounds, fallback))
        },
        onDelete = onDelete, deleteMessage = stringResource(R.string.confirm_delete_policy_group), itemName = profile?.remarks
    ) { back ->
        TvGroupTextField(stringResource(R.string.server_lab_remarks), remarks, back, remarksFocus, remarksError, "remarks")
        TvGroupChoice(
            stringResource(R.string.title_policy_group_type), strategies.mapIndexed { i, label -> i.toString() to label },
            type.toString(), { type = it.toInt() }, back, "strategy"
        )
        TvGroupChoice(
            stringResource(R.string.title_policy_group_subscription_id), listOf("" to all) + source.subscriptions,
            subscription, { subscription = it }, back, "subscription"
        )
        TvGroupTextField(stringResource(R.string.title_policy_group_subscription_filter), filter, back, focusId = "filter")
        if (BalancerStrategyType.from(type.toString()).supportsObservatory) {
            val test = remember { FocusRequester() }
            val tracking = LocalGroupEditorFocus.current?.track("test", test) ?: Modifier
            Row(
                tracking.fillMaxWidth().focusProperties { start = back }.dpadFocusOutline(test)
                    .toggleable(testOutbounds, role = Role.Switch, onValueChange = { testOutbounds = it })
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(stringResource(R.string.title_policy_group_test_outbounds))
                Switch(testOutbounds, onCheckedChange = null, modifier = Modifier.scale(0.65f).clearAndSetSemantics {})
            }
            if (testOutbounds) {
                TvGroupChoice(stringResource(R.string.title_policy_group_fallback), fallbackOptions, fallback, { fallback = it }, back, "fallback", searchable = true)
            }
        }
    }
}

@Composable
internal fun TvProxyChainForm(
    source: GroupEditorSource, loading: Boolean, onBack: () -> Unit, onDelete: (() -> Unit)?,
    onSave: (String, List<String>) -> Unit
) {
    val profile = source.profile
    val remarks = rememberTextFieldState(profile?.remarks.orEmpty())
    var remarksError by rememberSaveable(remarks.text.toString()) { mutableStateOf(false) }
    var members by rememberSaveable {
        mutableStateOf(ArrayList(profile?.proxyChainProfileList?.map(String::trim)?.filter(String::isNotEmpty) ?: listOf("", "")))
    }
    // Repeated remarks are valid. Each occurrence needs its own stable draft row ID.
    var rowIds by rememberSaveable { mutableStateOf(ArrayList(List(members.size) { UUID.randomUUID().toString() })) }
    var pickerId by rememberSaveable { mutableStateOf<String?>(null) }
    var removeId by rememberSaveable { mutableStateOf<String?>(null) }
    var returnId by remember { mutableStateOf<String?>(null) }
    val remarksFocus = remember { FocusRequester() }
    val add = remember { FocusRequester() }
    val targets = remember { mutableMapOf<String, ChainFocus>() }
    val reorder = rememberSyncedDpadReorderState(rowIds) { id, _ ->
        if (id is String) targets[id]?.bringIntoView?.bringIntoView()
    }
    BackHandler(reorder.isMoving, onBack = reorder::cancelInteraction)
    LaunchedEffect(returnId) {
        val id = returnId ?: return@LaunchedEffect
        requestFocusWhenReady(targets[id]?.member ?: add)
        returnId = null
    }

    TvGroupEditorLayout(
        title = stringResource(R.string.server_proxy_chain_members), loading = loading, onBack = onBack,
        onSave = {
            val value = remarks.text.toString()
            remarksError = value.isBlank()
            if (remarksError) remarksFocus.requestFocus() else onSave(value, members.toList())
        },
        onDelete = onDelete, deleteMessage = stringResource(R.string.confirm_delete_profile), itemName = profile?.remarks
    ) { back ->
        val focus = checkNotNull(LocalGroupEditorFocus.current)
        TvGroupTextField(stringResource(R.string.server_lab_remarks), remarks, back, remarksFocus, remarksError, "remarks")
        rowIds.forEachIndexed { index, id ->
            key(id) {
                val row = targets.getOrPut(id, ::ChainFocus)
                val previous = rowIds.getOrNull(index - 1)?.let { targets.getOrPut(it, ::ChainFocus) }
                val next = rowIds.getOrNull(index + 1)?.let { targets.getOrPut(it, ::ChainFocus) }
                val moving = reorder.isMoving(id)
                val drag = DpadReorderItem(reorder, id, index, rowIds.size, ::verticalDpadReorderTarget) { from, to ->
                    rowIds = ArrayList(rowIds).apply { add(to, removeAt(from)) }
                    members = ArrayList(members).apply { add(to, removeAt(from)) }
                }
                val shape = RoundedCornerShape(12.dp)
                val moveOutline = if (moving) Modifier.border(4.dp, MaterialTheme.colorScheme.secondary, shape) else Modifier
                Surface(
                    modifier = Modifier.fillMaxWidth().zIndex(if (moving) 1f else 0f).bringIntoViewRequester(row.bringIntoView).then(moveOutline),
                    shape = shape,
                    color = if (moving) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                    shadowElevation = if (moving) 8.dp else 0.dp
                ) {
                    Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            members[index].ifBlank { stringResource(R.string.server_proxy_chain_member_unselected) },
                            Modifier.weight(1f).then(focus.track(id, row.member)).focusRequester(row.member)
                                .focusProperties { start = back; end = row.remove; up = previous?.member ?: remarksFocus; down = next?.member ?: add }
                                .dpadFocusOutline(showFocus = !moving).dpadLongPressToMove(drag, onClick = { pickerId = id })
                                .padding(horizontal = 16.dp, vertical = 12.dp)
                        )
                        TvIconButton(
                            painterResource(R.drawable.ic_delete_24dp), stringResource(R.string.action_delete), { removeId = id },
                            modifier = focus.track("$id:remove", row.remove)
                                .focusProperties { start = row.member; up = previous?.remove ?: remarksFocus; down = next?.remove ?: add },
                            focusRequester = row.remove, contentDescription = stringResource(R.string.acc_remove)
                        )
                    }
                }
            }
        }
        OutlinedButton(
            onClick = {
                val id = UUID.randomUUID().toString()
                members = ArrayList(members).apply { add("") }
                rowIds = ArrayList(rowIds).apply { add(id) }
                returnId = id
            },
            modifier = focus.track("add", add).fillMaxWidth().heightIn(min = 48.dp).focusProperties { start = back }.dpadFocusOutline(add, 24.dp),
            shape = RoundedCornerShape(24.dp)
        ) { Text(stringResource(R.string.tv_add_chain_member)) }
    }

    pickerId?.let { id ->
        val index = rowIds.indexOf(id)
        if (index != -1) {
            val close = { pickerId = null; returnId = id }
            TvGroupOptionsDialog(stringResource(R.string.server_proxy_chain_member_unselected),
                remember(source.simpleProfileRemarks) { source.simpleProfileRemarks.map { it to it } },
                members[index], true, close) { selected ->
                members = ArrayList(members).apply { set(index, selected) }
                close()
            }
        }
    }
    removeId?.let { id ->
        val index = rowIds.indexOf(id)
        if (index != -1) TvDeleteConfirmDialog(
            stringResource(R.string.confirm_delete_proxy_chain_member),
            onConfirm = {
                val next = rowIds.getOrNull(index + 1) ?: rowIds.getOrNull(index - 1)
                rowIds = ArrayList(rowIds).apply { removeAt(index) }
                members = ArrayList(members).apply { removeAt(index) }
                targets.remove(id)
                removeId = null
                if (next == null) add.requestFocus() else returnId = next
            },
            onDismiss = { removeId = null; returnId = id },
            itemName = members[index]
        )
    }
}

private class ChainFocus {
    val member = FocusRequester()
    val remove = FocusRequester()
    val bringIntoView = BringIntoViewRequester()
}
