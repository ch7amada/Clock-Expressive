package org.fossify.clock.interfaces

import androidx.room.*
import org.fossify.clock.models.Timer
import org.fossify.clock.models.TimerState

@Dao
interface TimerDao {

    @Query("SELECT * FROM timers ORDER BY createdAt ASC")
    fun getTimers(): List<Timer>

    @Query("SELECT * FROM timers WHERE id=:id")
    fun getTimer(id: Int): Timer?

    @Query("SELECT * FROM timers WHERE seconds=:seconds AND label=:label")
    fun findTimers(seconds: Int, label: String): List<Timer>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertOrUpdateTimer(timer: Timer): Long

    @Query("UPDATE timers SET state=:state WHERE id=:id")
    fun updateState(id: Int, state: TimerState)

    @Query("DELETE FROM timers WHERE id=:id")
    fun deleteTimer(id: Int)
}
