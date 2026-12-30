package org.fossify.clock.ui.components

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.staticCompositionLocalOf

/** What a list hands to the header above the tabs while some of its items are selected. */
@Immutable
internal data class ListSelection(
    val count: Int,
    val onClear: () -> Unit,
    val onDelete: () -> Unit,
)

/** Written by the [ListScreen] of a tab and read by the header, which then shows a [SelectionBar] as its only bar. */
internal val LocalListSelection = staticCompositionLocalOf { mutableStateOf<ListSelection?>(null) }
