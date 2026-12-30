package org.fossify.clock.extensions

import androidx.compose.runtime.snapshotFlow
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.fossify.clock.activities.MainActivity

/**
 * Runs [block] while the page of a tab is on screen, from the first moment of a swipe on. The pager keeps hidden pages
 * started. Call it in onViewCreated.
 */
fun Fragment.whileTabVisible(page: Int, block: suspend () -> Unit) {
    val activity = requireActivity() as MainActivity
    val owner = viewLifecycleOwner
    owner.lifecycleScope.launch {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            snapshotFlow { activity.isTabVisible(page) }.collectLatest { visible -> if (visible) block() }
        }
    }
}
