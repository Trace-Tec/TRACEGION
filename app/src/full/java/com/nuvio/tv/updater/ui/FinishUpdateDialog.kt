package com.nuvio.tv.updater.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R
import com.nuvio.tv.ui.components.LoadingIndicator
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.components.NuvioMenuRow
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.updater.UpdateFinish

/** [UpdateFinish]: one question after an update, then what is going on until Android closes the app. */
@Composable
internal fun FinishUpdateDialog() {
    val step by UpdateFinish.step.collectAsState()
    when (step) {
        UpdateFinish.Step.NONE -> Unit
        UpdateFinish.Step.ASK -> NuvioDialog(
            onDismiss = UpdateFinish::later,
            title = stringResource(R.string.update_finish_title),
            subtitle = stringResource(R.string.update_finish_sub),
            contentSpacing = NuvioTheme.spacing.md
        ) {
            val first = remember { FocusRequester() }
            LaunchedEffect(Unit) { first.requestFocusAfterFrames() }
            NuvioMenuRow(stringResource(R.string.update_finish_now), onClick = UpdateFinish::now, modifier = Modifier.focusRequester(first))
            NuvioMenuRow(stringResource(R.string.update_finish_later), onClick = UpdateFinish::later)
        }
        UpdateFinish.Step.WORKING -> NuvioDialog(
            onDismiss = {},
            title = stringResource(R.string.update_finish_working),
            subtitle = stringResource(R.string.update_finish_working_sub)
        ) { LoadingIndicator() }
    }
}
