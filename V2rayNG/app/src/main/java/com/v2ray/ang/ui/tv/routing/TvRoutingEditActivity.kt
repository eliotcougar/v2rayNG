package com.v2ray.ang.ui.tv.routing

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.v2ray.ang.ui.mobile.base.BaseComponentActivity
import com.v2ray.ang.vm.RoutingEditViewModel

class TvRoutingEditActivity : BaseComponentActivity() {
    private val viewModel: RoutingEditViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        viewModel.loadRule(intent.getStringExtra(EXTRA_RULE_ID))
    }

    @Composable
    override fun ScreenContent() {
        val state by viewModel.ruleEditor.collectAsStateWithLifecycle()
        TvRoutingRuleEditor(state, ::finish, viewModel::saveRule, viewModel::removeRule)
        LaunchedEffect(state.finished) { if (state.finished) finish() }
    }

    companion object {
        private const val EXTRA_RULE_ID = "rule_id"

        internal fun createIntent(context: Context, id: String?): Intent =
            Intent(context, TvRoutingEditActivity::class.java).putExtra(EXTRA_RULE_ID, id)
    }
}
