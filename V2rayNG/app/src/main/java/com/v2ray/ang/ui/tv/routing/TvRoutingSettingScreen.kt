package com.v2ray.ang.ui.tv.routing

import androidx.annotation.StringRes
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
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
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.v2ray.ang.R
import com.v2ray.ang.dto.entities.RulesetItem
import com.v2ray.ang.ui.tv.compose.DpadReorderItem
import com.v2ray.ang.ui.tv.compose.TvChoiceDialog
import com.v2ray.ang.ui.tv.compose.TvDeleteConfirmDialog
import com.v2ray.ang.ui.tv.compose.TvIconButton
import com.v2ray.ang.ui.tv.compose.TvListRowSwitch
import com.v2ray.ang.ui.tv.compose.dpadClickable
import com.v2ray.ang.ui.tv.compose.dpadFocusOutline
import com.v2ray.ang.ui.tv.compose.dpadLongPressToMove
import com.v2ray.ang.ui.tv.compose.dpadOrderedFocusNavigation
import com.v2ray.ang.ui.tv.compose.dpadPopupHorizontalNavigation
import com.v2ray.ang.ui.tv.compose.dpadTopBarFocusNavigation
import com.v2ray.ang.ui.tv.compose.dpadVerticalFocusNavigation
import com.v2ray.ang.ui.tv.compose.focusAfterRemoval
import com.v2ray.ang.ui.tv.compose.keepDpadReorderItemVisible
import com.v2ray.ang.ui.tv.compose.rememberDpadFocusTargets
import com.v2ray.ang.ui.tv.compose.rememberLazyDpadFocus
import com.v2ray.ang.ui.tv.compose.rememberSyncedDpadReorderState
import com.v2ray.ang.ui.tv.compose.requestFocusWhenReady
import com.v2ray.ang.ui.tv.compose.tvListRowDecoration
import com.v2ray.ang.ui.tv.compose.verticalDpadReorderTarget

private enum class RoutingControl { Back, Add, More, Strategy, Rule, Enable, Edit, Delete }

private enum class RoutingMenu(@StringRes val label: Int, val action: TvRoutingListAction?) {
    Presets(R.string.routing_settings_import_predefined_rulesets, null),
    Import(R.string.routing_settings_import_rulesets_from_clipboard, TvRoutingListAction.ImportClipboard),
    Scan(R.string.routing_settings_import_rulesets_from_qrcode, TvRoutingListAction.ImportQrCode),
    Export(R.string.routing_settings_export_rulesets_to_clipboard, TvRoutingListAction.ExportClipboard)
}

private val ruleControls = listOf(RoutingControl.Rule, RoutingControl.Enable, RoutingControl.Edit, RoutingControl.Delete)

@Composable
internal fun TvRoutingSettingScreen(rules: List<RulesetItem>, loading: Boolean, strategy: String, onAction: (TvRoutingListAction) -> Unit) {
    val ids = remember(rules) { rules.map { it.id } }
    val rowFocus = rememberDpadFocusTargets(ids) { ruleControls.associateWith { FocusRequester() } }
    val toolbar = remember {
        listOf(RoutingControl.Back, RoutingControl.Add, RoutingControl.More, RoutingControl.Strategy).associateWith { FocusRequester() }
    }
    val back = toolbar.getValue(RoutingControl.Back)
    val add = toolbar.getValue(RoutingControl.Add)
    val more = toolbar.getValue(RoutingControl.More)
    val strategyFocus = toolbar.getValue(RoutingControl.Strategy)
    val listState = rememberLazyListState()
    val focusRows = remember(ids, strategyFocus) { listOf(listOf(strategyFocus)) + ids.map { rowFocus.getValue(it).values.toList() } }
    val requestRow = rememberLazyDpadFocus(focusRows) { listState.scrollToItem(it) }
    val reorder = rememberSyncedDpadReorderState(ids) { key, index ->
        val id = key as? String ?: return@rememberSyncedDpadReorderState
        listState.keepDpadReorderItemVisible(id, index + 1) // The strategy and heading share one lazy item.
        rowFocus[id]?.get(RoutingControl.Rule)?.requestFocus()
    }
    LaunchedEffect(loading) { if (loading) reorder.cancelInteraction() }

    var focusedRule by rememberSaveable { mutableStateOf<String?>(null) }
    var focusedControl by rememberSaveable { mutableStateOf(RoutingControl.Back) }
    var showMenu by remember { mutableStateOf(false) }
    var showStrategy by rememberSaveable { mutableStateOf(false) }
    var showPresets by rememberSaveable { mutableStateOf(false) }
    var deleteId by rememberSaveable { mutableStateOf<String?>(null) }
    var returnTarget by remember { mutableStateOf<FocusRequester?>(null) }
    val initialId = remember { focusedRule }
    val initialControl = remember { focusedControl }
    var restoreInitial by remember { mutableStateOf(true) }

    LaunchedEffect(ids, loading, showStrategy, showPresets, deleteId) {
        if (restoreInitial && !showStrategy && !showPresets && deleteId == null &&
            (initialId == null || initialId in rowFocus || !loading)
        ) {
            restoreInitial = false
            val target = rowFocus[initialId]?.get(initialControl)
            if (target == null || !requestRow(target)) requestFocusWhenReady(toolbar[initialControl] ?: back)
        }
    }
    LaunchedEffect(returnTarget) {
        returnTarget?.let { target ->
            if (!requestRow(target)) requestFocusWhenReady(target, back)
            returnTarget = null
        }
    }

    fun restore(target: FocusRequester) {
        restoreInitial = false
        returnTarget = target
    }

    fun track(control: RoutingControl, id: String? = null) = Modifier.onFocusChanged {
        if (it.isFocused) {
            focusedControl = control
            focusedRule = id
        }
    }

    val topOrder = listOf(back, add, more)
    @Composable
    fun topNavigation(control: RoutingControl) =
        track(control).dpadTopBarFocusNavigation(toolbar.getValue(control), topOrder) { requestRow(strategyFocus) }

    fun closeMenu(target: FocusRequester = more) {
        showMenu = false
        restore(target)
    }

    Scaffold(topBar = {
        Column(Modifier.statusBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 48.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically
            ) {
                TvIconButton(painterResource(R.drawable.ic_tv_arrow_back_24dp), stringResource(R.string.action_back),
                    { onAction(TvRoutingListAction.Back) }, topNavigation(RoutingControl.Back), back,
                    contentDescription = stringResource(R.string.acc_back))
                Text(stringResource(R.string.routing_settings_title), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                TvIconButton(painterResource(R.drawable.ic_add_24dp), stringResource(R.string.routing_settings_add_rule),
                    { if (!loading) onAction(TvRoutingListAction.Add) }, topNavigation(RoutingControl.Add), add,
                    contentDescription = stringResource(R.string.acc_add_rule))
                Box {
                    TvIconButton(painterResource(R.drawable.ic_more_vert_24dp), stringResource(R.string.action_more),
                        { if (!loading) showMenu = true }, topNavigation(RoutingControl.More), more,
                        contentDescription = stringResource(R.string.acc_more))
                    DropdownMenu(showMenu, { closeMenu() }, modifier = Modifier.dpadPopupHorizontalNavigation(
                        onMovePrevious = { closeMenu(add) }, onMoveNext = { closeMenu() })) {
                        val first = remember { FocusRequester() }
                        RoutingMenu.entries.forEach { entry ->
                            DropdownMenuItem(
                                text = { Text(stringResource(entry.label)) },
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                    .dpadFocusOutline(first.takeIf { entry == RoutingMenu.Presets }),
                                onClick = {
                                    if (entry.action == null) {
                                        showMenu = false
                                        showPresets = true
                                    } else {
                                        closeMenu()
                                        onAction(entry.action)
                                    }
                                }
                            )
                        }
                        LaunchedEffect(first) { requestFocusWhenReady(first) }
                    }
                }
            }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }) { padding ->
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).padding(horizontal = 48.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            item(key = RoutingControl.Strategy) {
                Column {
                    Row(
                        track(RoutingControl.Strategy).fillMaxWidth().heightIn(min = 48.dp)
                            .dpadOrderedFocusNavigation(strategyFocus, listOf(strategyFocus), onBeforeFirst = { back.requestFocus() })
                            .dpadVerticalFocusNavigation({ back.requestFocus() },
                                { rowFocus[ids.firstOrNull()]?.get(RoutingControl.Rule)?.let(requestRow) ?: true })
                            .dpadFocusOutline(strategyFocus).dpadClickable { if (!loading) showStrategy = true }.padding(16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(stringResource(R.string.routing_settings_domain_strategy))
                        Text(strategy, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(stringResource(R.string.routing_settings_rule_title), Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.titleMedium)
                }
            }
            itemsIndexed(rules, key = { _, rule -> rule.id }) { index, rule ->
                val targets = rowFocus.getValue(rule.id)
                val order = targets.values.toList()
                val previous = rowFocus[ids.getOrNull(index - 1)]
                val next = rowFocus[ids.getOrNull(index + 1)]
                val moving = reorder.isMoving(rule.id)
                val movement = if (loading) null else DpadReorderItem(reorder, rule.id, index, rules.size, ::verticalDpadReorderTarget) { _, to ->
                    ids.getOrNull(to)?.let { onAction(TvRoutingListAction.Move(rule.id, it)) }
                }
                val navigation: @Composable (RoutingControl) -> Modifier = { control ->
                    track(control, rule.id).dpadOrderedFocusNavigation(targets.getValue(control), order, onBeforeFirst = { back.requestFocus() })
                        .dpadVerticalFocusNavigation({ requestRow(previous?.get(control) ?: strategyFocus) },
                            { next?.get(control)?.let(requestRow) ?: true })
                }
                Column(Modifier.zIndex(if (moving) 1f else 0f)) {
                    TvRoutingRuleRow(rule, targets, navigation, moving, movement,
                        onEdit = { if (!loading) onAction(TvRoutingListAction.Edit(rule.id)) },
                        onEnable = { onAction(TvRoutingListAction.Enable(rule.id, it)) },
                        onDelete = { if (!loading) deleteId = rule.id })
                    HorizontalDivider(Modifier.padding(top = 4.dp))
                }
            }
        }
    }

    if (showStrategy) {
        TvChoiceDialog(
            stringResource(R.string.routing_settings_domain_strategy), stringArrayResource(R.array.routing_domain_strategy).toList(), strategy, { it },
            onSelect = { showStrategy = false; onAction(TvRoutingListAction.Strategy(it)); restore(strategyFocus) },
            onDismiss = { showStrategy = false; restore(strategyFocus) }
        )
    }
    if (showPresets) {
        TvChoiceDialog(
            stringResource(R.string.routing_settings_import_predefined_rulesets), TvRoutingPreset.entries, null, { stringResource(it.label) },
            onSelect = { showPresets = false; onAction(TvRoutingListAction.Preset(it)); restore(more) },
            onDismiss = { showPresets = false; restore(more) }
        )
    }
    deleteId?.let { id ->
        val rule = rules.find { it.id == id }
        if (rule != null) {
            TvDeleteConfirmDialog(
                stringResource(R.string.confirm_delete_routing_rule), itemName = rule.remarks,
                onConfirm = {
                    deleteId = null
                    val neighbor = focusAfterRemoval(ids, id)
                    onAction(TvRoutingListAction.Delete(id))
                    restore(rowFocus[neighbor]?.get(RoutingControl.Rule) ?: strategyFocus)
                },
                onDismiss = { deleteId = null; restore(rowFocus.getValue(id).getValue(RoutingControl.Delete)) }
            )
        } else if (!loading) {
            LaunchedEffect(id) { deleteId = null; restore(strategyFocus) }
        }
    }
}

@Composable
private fun TvRoutingRuleRow(
    rule: RulesetItem, targets: Map<RoutingControl, FocusRequester>, navigation: @Composable (RoutingControl) -> Modifier,
    moving: Boolean, movement: DpadReorderItem?, onEdit: () -> Unit, onEnable: (Boolean) -> Unit, onDelete: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().tvListRowDecoration(focused, moving).padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).heightIn(min = 56.dp)
            .then(navigation(RoutingControl.Rule)).focusRequester(targets.getValue(RoutingControl.Rule))
            .onFocusChanged { focused = it.isFocused }
            .then(if (movement == null) Modifier.focusable() else Modifier.dpadLongPressToMove(movement, onEdit))
            .padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.Center) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(rule.remarks.orEmpty(), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (rule.locked == true) Icon(painterResource(R.drawable.ic_lock_24dp), stringResource(R.string.acc_locked), Modifier.size(16.dp))
            }
            val detail = (rule.domain ?: rule.ip ?: rule.process ?: rule.port)?.toString().orEmpty()
            if (detail.isNotEmpty()) Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (rule.outboundTag.isNotEmpty()) Text(rule.outboundTag, color = MaterialTheme.colorScheme.tertiary,
                style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        TvListRowSwitch(stringResource(R.string.routing_settings_enable_rule), rule.enabled, onEnable,
            navigation(RoutingControl.Enable).focusRequester(targets.getValue(RoutingControl.Enable)))
        TvIconButton(painterResource(R.drawable.ic_edit_24dp), stringResource(R.string.action_edit), onEdit, navigation(RoutingControl.Edit),
            focusRequester = targets.getValue(RoutingControl.Edit), contentDescription = stringResource(R.string.acc_edit))
        TvIconButton(painterResource(R.drawable.ic_delete_24dp), stringResource(R.string.action_delete), onDelete, navigation(RoutingControl.Delete),
            focusRequester = targets.getValue(RoutingControl.Delete), contentDescription = stringResource(R.string.acc_delete))
    }
}
