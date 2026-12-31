package org.fossify.clock.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.fossify.commons.R as CommonsR

/** What was just deleted. [undo] brings it back. */
internal class Deletion(val text: String, val undo: () -> Unit)

/** Offers for some seconds after a [deletion] to undo it. It belongs on top of a [ListScreen], above its add button. */
@Composable
internal fun UndoBar(deletion: Deletion?, onDone: () -> Unit) {
    val hostState = remember { SnackbarHostState() }
    var used by remember { mutableStateOf(false) }
    val undoLabel = stringResource(CommonsR.string.undo)
    val currentOnDone by rememberUpdatedState(onDone)
    LaunchedEffect(deletion) {
        if (deletion != null) {
            used = true
            val result = hostState.showSnackbar(deletion.text, undoLabel, duration = SnackbarDuration.Long)
            if (result == SnackbarResult.ActionPerformed) deletion.undo()
            currentOnDone()
        }
    }
    // Mostly nothing is deleted, so there is no layout until then.
    if (!used) return
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val besideButton = maxHeight < 400.dp && maxWidth >= 480.dp
        SnackbarHost(
            hostState = hostState,
            modifier = Modifier
                .align(if (besideButton) Alignment.BottomStart else Alignment.BottomCenter)
                .padding(
                    start = 16.dp,
                    end = if (besideButton) 112.dp else 16.dp,
                    bottom = if (besideButton) 16.dp else 104.dp,
                )
                .widthIn(max = 600.dp),
        ) { data -> DeletionSnackbar(data.visuals.message, undoLabel, data::performAction) }
    }
}

@Composable
private fun DeletionSnackbar(text: String, undoLabel: String, onUndo: () -> Unit) {
    Snackbar(
        action = {
            TextButton(onUndo, colors = ButtonDefaults.textButtonColors(contentColor = SnackbarDefaults.actionColor)) {
                Text(undoLabel)
            }
        },
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(CommonsR.drawable.ic_delete_vector), stringResource(CommonsR.string.delete))
            Text(text, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
