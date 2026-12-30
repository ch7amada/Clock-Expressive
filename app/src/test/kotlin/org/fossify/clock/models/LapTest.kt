package org.fossify.clock.models

import org.fossify.clock.helpers.SORT_BY_LAP
import org.fossify.clock.helpers.SORT_BY_LAP_TIME
import org.fossify.clock.helpers.SORT_BY_TOTAL_TIME
import org.fossify.clock.helpers.STOPWATCH_LIVE_LAP_ID
import org.fossify.commons.helpers.SORT_DESCENDING
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

class LapTest {
    @After
    fun resetSorting() {
        Lap.sorting = 0
    }

    @Test
    fun `the live lap is placed like in a full sort`() {
        val random = Random(1)
        repeat(200) { count ->
            var total = 0L
            // Few distinct lap times, so that there are many ties.
            val laps = (1..count).map { id ->
                val lapTime = random.nextLong(10)
                total += lapTime
                Lap(id, lapTime, total)
            }.reversed()
            val lapTime = random.nextLong(12)
            val live = Lap(STOPWATCH_LIVE_LAP_ID, lapTime, total + lapTime)
            for (column in listOf(SORT_BY_LAP, SORT_BY_LAP_TIME, SORT_BY_TOTAL_TIME)) {
                for (order in listOf(0, SORT_DESCENDING)) {
                    Lap.sorting = column or order
                    val completed = laps.sorted()
                    assertEquals((laps + live).sorted().indexOf(live), liveLapIndex(completed, live))
                }
            }
        }
    }
}
