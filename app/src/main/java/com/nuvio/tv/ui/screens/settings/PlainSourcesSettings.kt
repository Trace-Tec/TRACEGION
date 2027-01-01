package com.nuvio.tv.ui.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R
import com.nuvio.tv.core.player.PlainSources

/** Settings > Playback > Stream Selection: what this TV plays by itself ([PlainSources]). */
@Composable
internal fun PlainSourcesRows(installedAddonNames: List<String>) {
    var on by remember { mutableStateOf(PlainSources.on) }
    var first by remember { mutableStateOf(PlainSources.first) }
    var choosing by remember { mutableStateOf(false) }
    SettingsToggleRow(
        title = stringResource(R.string.plain_sources_title),
        subtitle = stringResource(R.string.plain_sources_sub),
        checked = on,
        onToggle = { on = !on; PlainSources.change(on = on) },
        expandSubtitleOnFocus = true
    )
    val none = stringResource(R.string.plain_sources_first_none)
    if (on) SettingsActionRow(
        title = stringResource(R.string.plain_sources_first_title),
        subtitle = stringResource(R.string.plain_sources_first_sub),
        value = first.ifEmpty { none },
        onClick = { choosing = true }
    )
    if (choosing) SettingsSingleChoiceDialog(
        title = stringResource(R.string.plain_sources_first_title),
        options = (listOf(first, PlainSources.USUAL_FIRST) + installedAddonNames + "").distinct()
            .sortedBy { it.isEmpty() }.map { SettingsPickerOption(it, it.ifEmpty { none }) },
        selectedValue = first,
        onOptionSelected = { first = it; PlainSources.change(first = it); choosing = false },
        onDismiss = { choosing = false }
    )
}
