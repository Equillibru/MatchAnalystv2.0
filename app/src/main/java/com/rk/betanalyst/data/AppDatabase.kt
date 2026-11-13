package com.rk.betanalyst.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        TournamentEntity::class,
        BetEntity::class,
        ScanRequestEntity::class,
        SuggestionSetEntity::class,
        ScheduleEntity::class,
        SettledEntity::class,
        LearnedParamsEntity::class,
        ApiCacheEntity::class,
        ApiUsageEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun tournamentDao(): TournamentDao
    abstract fun betDao(): BetDao
    abstract fun scanDao(): ScanDao
    abstract fun apiDao(): ApiDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun get(context: Context): AppDatabase {
            val existing = INSTANCE
            if (existing != null) return existing
            return synchronized(this) {
                val again = INSTANCE
                if (again != null) {
                    again
                } else {
                    val created = Room.databaseBuilder(
                        context.applicationContext,
                        AppDatabase::class.java,
                        "betanalyst.db",
                    )
                        // NOT fallbackToDestructiveMigration(): the user's tournaments and bets live here. A future
                        // version bump without a Migration must fail loudly in testing rather than silently wipe data.
                        // Only a downgrade (installing an older APK over a newer DB) may reset the database.
                        .fallbackToDestructiveMigrationOnDowngrade()
                        .build()
                    INSTANCE = created
                    created
                }
            }
        }

        /**
         * The already-opened instance, if any. Used by the network gateway (whose contract constructor
         * has no Context) for the response cache and quota counters. AppContainer opens the DB first.
         */
        fun peek(): AppDatabase? = INSTANCE
    }
}
