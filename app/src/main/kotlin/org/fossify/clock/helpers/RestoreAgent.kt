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
import org.fossify.clock.extensions.config
import org.fossify.clock.extensions.dbHelper
import org.fossify.clock.extensions.timerHelper
import java.io.File

/**
 * Schedules the alarms the system has just restored, as the app may not be opened before they are due.
 * The backup itself is made of files (fullBackupOnly), which needs no code.
 *
 * The system runs this in a process of its own, without our application class (restricted mode, see the manifest).
 * Newer Android versions send BOOT_COMPLETED to that process while they are still writing the databases. Opening a
 * half written one crashes the app and with it the whole restore, so [rescheduleWhenComplete] makes them wait. It
 * cannot tell a restore from a backup, which starts the same kind of process.
 *
 * If our normal process is already running, the system uses that one, where the databases may be open.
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

    override fun onRestoreFile(
        data: ParcelFileDescriptor?,
        size: Long,
        destination: File?,
        type: Int,
        mode: Long,
        mtime: Long,
    ) {
        if (startRestoring()) {
            alarmController.cancelAllAlarms()
            TimerHelper.awaitChanges()
            dbHelper.close()
            AppDatabase.closeInstance()
        }
        super.onRestoreFile(data, size, destination, type, mode, mtime)
    }

    override fun onRestoreFinished() {
        config.forgetStopwatchBoot()
        runCatching { dbHelper.forgetBoot() } // the timers still count if this database is broken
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
        private var isRestoring = false

        /** Null if nothing was postponed, otherwise whether a postponed reschedule was for a changed clock. */
        private var postponedClockChange: Boolean? = null

        /** @return what was postponed until now */
        private fun endPostponing(): Boolean? = synchronized(lock) {
            areFilesComplete = true
            isRestoring = false
            postponedClockChange.also { postponedClockChange = null }
        }

        /** Waits for a running reschedule. @return whether this is the first file */
        private fun startRestoring(): Boolean = synchronized(lock) {
            !isRestoring.also { isRestoring = true }
        }

        /** Calls [reschedule], unless the databases may be incomplete. The agent then reschedules when they are not. */
        fun rescheduleWhenComplete(context: Context, clockChanged: Boolean, reschedule: () -> Unit) {
            synchronized(lock) {
                if (isRestoring || (context.applicationContext !is App && !areFilesComplete)) {
                    postponedClockChange = clockChanged && postponedClockChange != false
                } else {
                    reschedule()
                }
            }
        }
    }
}
