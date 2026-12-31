package org.fossify.clock.helpers

import android.app.backup.BackupAgent
import android.app.backup.BackupDataInput
import android.app.backup.BackupDataOutput
import android.app.backup.FullBackupDataOutput
import android.content.Context
import android.os.ParcelFileDescriptor
import org.fossify.clock.App
import org.fossify.clock.databases.AppDatabase
import org.fossify.clock.extensions.alarmController
import org.fossify.clock.extensions.dbHelper
import org.fossify.clock.extensions.timerHelper

/**
 * Schedules the alarms the system has just restored, as the app may not be opened before they are due.
 * The backup itself is made of files (fullBackupOnly), which needs no code.
 *
 * The system runs this in a process of its own, without our application class (restricted mode, see the manifest).
 * Newer Android versions send BOOT_COMPLETED to that process while they are still writing the databases. Opening a
 * half written one crashes the app and with it the whole restore, so [postponeReschedule] makes receivers wait. It
 * cannot tell a restore from a backup, which starts the same kind of process.
 */
class RestoreAgent : BackupAgent() {

    override fun onFullBackup(data: FullBackupDataOutput?) {
        val postponedClockChange = endPostponing()
        try {
            dbHelper.withoutWrites {
                AppDatabase.getInstance(this).runInTransaction { super.onFullBackup(data) }
            }
        } finally {
            // The system ends the process after this, so whatever had to wait has to be written first.
            alarmController.awaitChanges()
            postponedClockChange?.let(::reschedule)
        }
    }

    override fun onRestoreFinished() {
        dbHelper.forgetBoot()
        timerHelper.forgetBoot()
        endPostponing()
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

        /** @return what was postponed until now */
        private fun endPostponing(): Boolean? = synchronized(lock) {
            areFilesComplete = true
            postponedClockChange.also { postponedClockChange = null }
        }

        /** @return whether the databases may be incomplete. The agent then reschedules when they are not any more. */
        fun postponeReschedule(context: Context, clockChanged: Boolean): Boolean = synchronized(lock) {
            val wait = context.applicationContext !is App && !areFilesComplete
            if (wait) postponedClockChange = clockChanged && postponedClockChange != false
            wait
        }
    }
}
