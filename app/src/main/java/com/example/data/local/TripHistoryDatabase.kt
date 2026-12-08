package com.example.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "trip_history")
data class TripHistoryEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val destination: String,
  val startedAtMs: Long,
  val durationMinutes: Int,
  val distanceKm: Double,
  val avgSpeedKmh: Int,
  val isSimulated: Boolean,
)

@Dao
interface TripHistoryDao {
  @Query("SELECT * FROM trip_history ORDER BY startedAtMs DESC LIMIT 50")
  fun observeAllTrips(): Flow<List<TripHistoryEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertTrip(trip: TripHistoryEntity)

  @Query("DELETE FROM trip_history WHERE id = :id")
  suspend fun deleteById(id: Long)

  @Query("DELETE FROM trip_history")
  suspend fun clearAll()
}

@Database(entities = [TripHistoryEntity::class], version = 1, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
  abstract fun tripHistoryDao(): TripHistoryDao

  companion object {
    @Volatile private var instance: AppDatabase? = null

    fun getInstance(context: Context): AppDatabase {
      return instance
        ?: synchronized(this) {
          instance
            ?: Room.databaseBuilder(
                context.applicationContext,
                AppDatabase::class.java,
                "fenix_hud_trips.db",
              )
              .build()
              .also { instance = it }
        }
    }
  }
}

class TripHistoryRepository(private val dao: TripHistoryDao) {
  val allTrips: Flow<List<TripHistoryEntity>> = dao.observeAllTrips()

  suspend fun saveTrip(trip: TripHistoryEntity) = dao.insertTrip(trip)

  suspend fun deleteTrip(id: Long) = dao.deleteById(id)

  suspend fun clearAll() = dao.clearAll()
}
