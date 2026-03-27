package com.robin_des_barres.timemyrun

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.robin_des_barres.timemyrun.TimerDao
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.UUID

@Database(entities = [TimerEntity::class], version = 4, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun timerDao(): TimerDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE timers ADD COLUMN musicStartTimeMillis INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE timers ADD COLUMN additionalSounds TEXT NOT NULL DEFAULT ''")
            }
        }
        
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // No schema changes
            }
        }

        @OptIn(UnstableApi::class)
        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "timer_database"
                )
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                .fallbackToDestructiveMigration()
                .addCallback(object : RoomDatabase.Callback() {
                    override fun onOpen(db: SupportSQLiteDatabase) {
                        super.onOpen(db)
                        INSTANCE?.let { database ->
                            CoroutineScope(Dispatchers.IO).launch {
                                try {
                                    val timers = database.timerDao().getAllTimers().first()
                                    if (timers.isEmpty()) {
                                        val additionalSounds = mutableListOf<AdditionalSound>()
                                        
                                        val startResId = context.resources.getIdentifier("start", "raw", context.packageName)
                                        if (startResId != 0) {
                                            additionalSounds.add(AdditionalSound(
                                                id = UUID.randomUUID().toString(),
                                                name = "start.mp3",
                                                uri = "android.resource://${context.packageName}/$startResId",
                                                triggerTimeMillis = 4000L
                                            ))
                                        }
                                        
                                        val s10ResId = context.resources.getIdentifier("s10", "raw", context.packageName)
                                        if (s10ResId != 0) {
                                            additionalSounds.add(AdditionalSound(
                                                id = UUID.randomUUID().toString(),
                                                name = "s10.mp3",
                                                uri = "android.resource://${context.packageName}/$s10ResId",
                                                triggerTimeMillis = 40000L
                                            ))
                                        }
                                        
                                        val endResId = context.resources.getIdentifier("end", "raw", context.packageName)
                                        if (endResId != 0) {
                                            additionalSounds.add(AdditionalSound(
                                                id = UUID.randomUUID().toString(),
                                                name = "end.mp3",
                                                uri = "android.resource://${context.packageName}/$endResId",
                                                triggerTimeMillis = 44000L
                                            ))
                                        }

                                        database.timerDao().insertTimer(
                                            TimerEntity(
                                                name = "Example timer: SWUB",
                                                minutes = 0,
                                                seconds = 50,
                                                musicUri = "android.resource://${context.packageName}/raw/swub_music",
                                                musicName = "main track (tap to change)",
                                                musicStartTimeMillis = 5000L,
                                                additionalSounds = additionalSounds
                                            )
                                        )
                                    }
                                } catch (e: Exception) { }
                            }
                        }
                    }
                })
                .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
