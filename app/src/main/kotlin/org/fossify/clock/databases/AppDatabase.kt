package org.fossify.clock.databases

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import org.fossify.clock.extensions.createNewTimer
import org.fossify.clock.helpers.Converters
import org.fossify.clock.interfaces.TimerDao
import org.fossify.clock.models.Timer

@Database(entities = [Timer::class], version = 2)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {

    abstract fun TimerDao(): TimerDao

    companion object {
        private var db: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            if (db == null) {
                synchronized(AppDatabase::class) {
                    if (db == null) {
                        db = Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "app.db")
                            .fallbackToDestructiveMigration()
                            .addMigrations(MIGRATION_1_2)
                            .addCallback(object : Callback() {
                                override fun onCreate(db: SupportSQLiteDatabase) {
                                    super.onCreate(db)
                                    insertDefaultTimer(context, db)
                                }
                            })
                            .build()
                    }
                }
            }
            return db!!
        }

        /** The next use opens it again. */
        fun closeInstance() = synchronized(AppDatabase::class) {
            db?.close()
            db = null
        }

        private fun insertDefaultTimer(context: Context, db: SupportSQLiteDatabase) {
            val timer = context.createNewTimer()
            db.execSQL(
                "INSERT INTO timers (seconds, state, vibrate, soundUri, soundTitle, label, createdAt, channelId, " +
                    "oneShot) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 0)",
                arrayOf<Any?>(
                    timer.seconds,
                    Converters().timerStateToJson(timer.state),
                    if (timer.vibrate) 1 else 0,
                    timer.soundUri,
                    timer.soundTitle,
                    timer.label,
                    timer.createdAt,
                    timer.channelId,
                ),
            )
        }

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `timers` ADD COLUMN `oneShot` INTEGER NOT NULL DEFAULT 0")
            }
        }
    }
}
