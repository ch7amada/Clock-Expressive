package org.fossify.clock.helpers

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabase.CursorFactory
import android.database.sqlite.SQLiteException
import android.util.Log
import androidx.core.content.edit
import org.fossify.commons.extensions.isCredentialStorageAvailable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/*
 * After a restart Android keeps the usual files of an app encrypted until the phone is unlocked for the first time.
 * Alarms have to ring before that, for example after an update at night. So their database lies where it can always be
 * read, and the settings, which mostly belong to the open app, have a copy there. Timers and the stopwatch wait.
 */

/** Settings as far as they can be read. While the phone is still locked that is the copy, and changes are lost. */
open class ReadableSettings(base: Context?) : ContextWrapper(base) {
    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
        baseContext.getReadablePreferences(name, mode)
}

internal fun Context.getReadablePreferences(name: String, mode: Int): SharedPreferences =
    (if (isCredentialStorageAvailable) this else createDeviceProtectedStorageContext()).getSharedPreferences(name, mode)

/** Updates the copy of the settings [names]. Has to be called when they may have changed, but not while it is used. */
internal fun Context.copySettingsForLockedPhone(vararg names: String) {
    if (!isCredentialStorageAvailable) return
    val protected = createDeviceProtectedStorageContext()
    for (name in names) {
        val settings = getSharedPreferences(name, Context.MODE_PRIVATE).all
        val copy = protected.getSharedPreferences(name, Context.MODE_PRIVATE)
        if (copy.all != settings) copy.edit { replaceAll(settings) }
    }
}

private fun SharedPreferences.Editor.replaceAll(settings: Map<String, *>) {
    clear()
    settings.forEach { (key, value) ->
        when (value) {
            is Boolean -> putBoolean(key, value)
            is Int -> putInt(key, value)
            is Long -> putLong(key, value)
            is Float -> putFloat(key, value)
            is String -> putString(key, value)
            is Set<*> -> putStringSet(key, value.filterIsInstance<String>().toSet())
        }
    }
}

/** Whether the alarms can be read. Only an app that was not started since its update has them in the old place. */
internal fun Context.areAlarmsReadable() =
    isCredentialStorageAvailable || createDeviceProtectedStorageContext().getDatabasePath(DBHelper.DB_NAME).exists()

/**
 * Lets a database be opened where it can always be read. One in the usual place, which is from an older version or its
 * backup, is moved first. If that fails, for example because the storage is full, it is used where it is.
 */
internal class AlwaysReadableDatabases(base: Context) : ContextWrapper(base) {
    private val protected = base.createDeviceProtectedStorageContext()

    override fun getDatabasePath(name: String): File = choose(name).getDatabasePath(name)

    // Android 8 opens databases with these.
    override fun openOrCreateDatabase(name: String, mode: Int, factory: CursorFactory?): SQLiteDatabase =
        choose(name).openOrCreateDatabase(name, mode, factory)

    override fun openOrCreateDatabase(
        name: String,
        mode: Int,
        factory: CursorFactory?,
        errorHandler: DatabaseErrorHandler?,
    ): SQLiteDatabase = choose(name).openOrCreateDatabase(name, mode, factory, errorHandler)

    private fun choose(name: String): Context {
        if (!baseContext.isCredentialStorageAvailable) return protected
        val old = baseContext.getDatabasePath(name)
        return if (!old.exists() || move(old, name)) protected else baseContext
    }

    /** The old file stays until the new one is complete, so nothing is lost whenever the process dies. */
    private fun move(old: File, name: String): Boolean {
        val new = protected.getDatabasePath(name)
        val part = File(new.parentFile, "$name.part")
        return try {
            // This writes what is still in its log into the file itself. A broken one is not touched.
            SQLiteDatabase.openDatabase(old.path, null, SQLiteDatabase.OPEN_READWRITE) {}.close()
            if (File("${old.path}-wal").length() > 0) throw IOException("$name is in use")
            new.parentFile?.mkdirs()
            FileOutputStream(part).use { output ->
                old.inputStream().use { it.copyTo(output) }
                output.fd.sync()
            }
            protected.deleteDatabase(name)
            if (!part.renameTo(new)) throw IOException("Could not rename $part")
            baseContext.deleteDatabase(name)
            true
        } catch (e: IOException) {
            giveUp(part, e)
        } catch (e: SQLiteException) {
            giveUp(part, e)
        }
    }

    private fun giveUp(part: File, reason: Exception): Boolean {
        Log.w("AlwaysReadableDatabases", "Not moved", reason)
        part.delete()
        return false
    }
}
