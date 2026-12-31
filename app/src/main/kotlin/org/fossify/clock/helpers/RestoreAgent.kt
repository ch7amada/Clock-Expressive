package org.fossify.clock.helpers

import android.app.backup.BackupAgent
import android.app.backup.BackupDataInput
import android.app.backup.BackupDataOutput
import android.app.backup.FullBackupDataOutput
import android.content.Context
import android.os.ParcelFileDescriptor
import org.fossify.clock.App
import org.fossify.clock.extensions.alarmController
import org.fossify.clock.extensions.config
import org.fossify.clock.extensions.timerHelper

/**
 * Schedules the alarms the system has just restored, as the app may not be opened before they are due.
 * The backup itself is made of files (fullBackupOnly), which needs no code.
 *
 * The system runs this in a process of its own, without our application class (restricted mode, see the manifest).
 * Newer Android versions send BOOT_COMPLETED to that process while they are still writing the databases. Opening a
 * half written one crashes the app and with it the whole restore, so [postponeReschedule] makes receivers wait.
 */
class RestoreAgent : BackupAgent() {

    override fun onFullBackup(data: FullBackupDataOutput?) {
        val clockChanged = synchronized(lock) {
            areFilesComplete = true
            postponedClockChange.also { postponedClockChange = null }
        }
        if (clockChanged != null) reschedule(clockChanged)
        super.onFullBackup(data)
    }

    override fun onRestoreFinished() {
        config.forgetStopwatchBoot()
        synchronized(lock) { areFilesComplete = true }
        reschedule(clockChanged = false)
    }

    private fun reschedule(clockChanged: Boolean) {
        alarmController.rescheduleEnabledAlarms(clockChanged)
        timerHelper.reconcile()
    }

    override fun onBackup(
        oldState: ParcelFileDescriptor?,
        data: BackupDataOutput?,
        newState: ParcelFileDescriptor?,
    ) = Unit

    override fun onRestore(data: BackupDataInput?, appVersionCode: Int, newState: ParcelFileDescriptor?) = Unit

    companion object {
        private val lock = Any()
        private var areFilesComplete = false

        /** Null if nothing was postponed, otherwise whether a postponed reschedule was for a changed clock. */
        private var postponedClockChange: Boolean? = null

        /** @return whether the databases may be incomplete. The agent then reschedules when they are not any more. */
        fun postponeReschedule(context: Context, clockChanged: Boolean): Boolean = synchronized(lock) {
            val wait = context.applicationContext !is App && !areFilesComplete
            if (wait) postponedClockChange = clockChanged || postponedClockChange == true
            wait
        }
    }
}
