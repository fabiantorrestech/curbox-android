package neth.iecal.curbox.data.db.notificationfilter

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

/**
 * One notification the filter took away. [key] is the system notification key, so an app that
 * updates a notification replaces its entry instead of adding a second one.
 */
@Entity(tableName = "filtered_notifications", indices = [Index(value = ["key"], unique = true)])
data class FilteredNotificationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val key: String,
    val packageName: String,
    val channelId: String,
    val title: String,
    val text: String,
    val postedAtMs: Long,
    val isRead: Boolean = false
)

/**
 * How many notifications one channel posted on one day. Only counts are kept, never content.
 * [day] is yyyy-MM-dd in local time.
 */
@Entity(tableName = "notification_counts", primaryKeys = ["day", "packageName", "channelId"])
data class NotificationCountEntity(
    val day: String,
    val packageName: String,
    val channelId: String,
    val channelName: String,
    /** 0 to 5, from NotificationManager.IMPORTANCE_*. 3 and up make a sound. */
    val importance: Int,
    val newCount: Int,
    val updateCount: Int,
    val filteredCount: Int
)

/**
 * The latest copy of an ongoing notification Curbox moved out of the shade into the strip. The
 * real one is snoozed and comes back every hour, which refreshes [updatedAtMs].
 */
@Entity(tableName = "strip_notifications")
data class StripNotificationEntity(
    @PrimaryKey val key: String,
    val packageName: String,
    val channelId: String,
    val title: String,
    val text: String,
    val updatedAtMs: Long
)

/** Sum over several days, for the channels screen and the export. */
data class ChannelTotal(
    val packageName: String,
    val channelId: String,
    val channelName: String,
    val importance: Int,
    val newCount: Int,
    val updateCount: Int,
    val filteredCount: Int
)

@Dao
interface NotificationFilterDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFiltered(entry: FilteredNotificationEntity)

    @Query("SELECT * FROM filtered_notifications ORDER BY postedAtMs DESC")
    fun observeFiltered(): Flow<List<FilteredNotificationEntity>>

    @Query("SELECT COUNT(*) FROM filtered_notifications WHERE isRead = 0")
    fun observeUnreadCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM filtered_notifications WHERE isRead = 0")
    suspend fun unreadCount(): Int

    @Query("UPDATE filtered_notifications SET isRead = 1 WHERE isRead = 0")
    suspend fun markAllRead()

    @Query("DELETE FROM filtered_notifications WHERE id = :id")
    suspend fun deleteFiltered(id: Long)

    @Query("DELETE FROM filtered_notifications")
    suspend fun clearFiltered()

    @Query(
        "DELETE FROM filtered_notifications WHERE postedAtMs < :olderThanMs OR id NOT IN " +
            "(SELECT id FROM filtered_notifications ORDER BY postedAtMs DESC LIMIT :keep)"
    )
    suspend fun pruneFiltered(olderThanMs: Long, keep: Int)

    @Query("SELECT * FROM notification_counts WHERE day = :day AND packageName = :packageName AND channelId = :channelId")
    suspend fun count(day: String, packageName: String, channelId: String): NotificationCountEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCount(count: NotificationCountEntity)

    @Query(
        "SELECT packageName, channelId, MAX(channelName) AS channelName, MAX(importance) AS importance, " +
            "SUM(newCount) AS newCount, SUM(updateCount) AS updateCount, SUM(filteredCount) AS filteredCount " +
            "FROM notification_counts WHERE day >= :fromDay GROUP BY packageName, channelId " +
            "ORDER BY SUM(newCount) DESC"
    )
    fun observeTotalsSince(fromDay: String): Flow<List<ChannelTotal>>

    @Query("SELECT * FROM notification_counts ORDER BY day, packageName, channelId")
    suspend fun allCounts(): List<NotificationCountEntity>

    @Query("DELETE FROM notification_counts WHERE day < :beforeDay")
    suspend fun pruneCounts(beforeDay: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertStrip(entry: StripNotificationEntity)

    @Query("SELECT * FROM strip_notifications ORDER BY packageName, key")
    fun observeStrip(): Flow<List<StripNotificationEntity>>

    @Query("DELETE FROM strip_notifications WHERE updatedAtMs < :olderThanMs")
    suspend fun pruneStrip(olderThanMs: Long)

    @Query("DELETE FROM strip_notifications WHERE packageName = :packageName")
    suspend fun deleteStripFor(packageName: String)
}

/**
 * Its own small database so Curbox's main database never needs a version change for this
 * feature. Written by the notification listener in the blocker process, read by the screens
 * in the main process.
 */
@Database(
    entities = [FilteredNotificationEntity::class, NotificationCountEntity::class, StripNotificationEntity::class],
    version = 2,
    exportSchema = false
)
abstract class NotificationFilterDatabase : RoomDatabase() {

    abstract fun dao(): NotificationFilterDao

    companion object {
        @Volatile
        private var INSTANCE: NotificationFilterDatabase? = null

        /** Adds the strip table and keeps the filtered list and counts. */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `strip_notifications` (`key` TEXT NOT NULL, " +
                        "`packageName` TEXT NOT NULL, `channelId` TEXT NOT NULL, `title` TEXT NOT NULL, " +
                        "`text` TEXT NOT NULL, `updatedAtMs` INTEGER NOT NULL, PRIMARY KEY(`key`))"
                )
            }
        }

        fun getInstance(context: Context): NotificationFilterDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    NotificationFilterDatabase::class.java,
                    "notification_filter.db"
                ).enableMultiInstanceInvalidation()
                    .addMigrations(MIGRATION_1_2)
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
