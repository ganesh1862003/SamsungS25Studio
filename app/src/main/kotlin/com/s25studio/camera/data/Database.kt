package com.s25studio.camera.data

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
import androidx.room.Update
import com.s25studio.engine.preset.Preset
import com.s25studio.engine.preset.PresetManager
import com.s25studio.engine.preset.PresetStore
import kotlinx.coroutines.flow.Flow

/** A photo taken (or imported) by the app. The original is preserved; edits live in [recipeJson]. */
@Entity(tableName = "photos")
data class PhotoEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** Visible MediaStore item (JPEG with the look baked in). */
    val displayUri: String,
    /** Untouched camera JPEG in app-private storage (null for imports, where displayUri is the original). */
    val originalPath: String?,
    /** DNG in MediaStore when RAW was captured. */
    val rawUri: String? = null,
    val createdAt: Long,
    val width: Int,
    val height: Int,
    val mode: String,
    val presetId: String? = null,
    val look: String,
    val recipeJson: String,
    /** Short human-readable capture summary (ISO, shutter, lens, scene). */
    val summary: String = "",
    val favourite: Boolean = false,
    val imported: Boolean = false,
)

@Entity(tableName = "user_presets")
data class UserPresetEntity(@PrimaryKey val id: String, val json: String, val updatedAt: Long)

@Entity(tableName = "preset_favourites")
data class PresetFavouriteEntity(@PrimaryKey val presetId: String)

@Dao
interface PhotoDao {
    @Query("SELECT * FROM photos ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<PhotoEntity>>

    @Query("SELECT * FROM photos ORDER BY createdAt DESC LIMIT 1")
    suspend fun latest(): PhotoEntity?

    @Query("SELECT * FROM photos WHERE id = :id")
    suspend fun get(id: Long): PhotoEntity?

    @Insert
    suspend fun insert(p: PhotoEntity): Long

    @Update
    suspend fun update(p: PhotoEntity)

    @Query("DELETE FROM photos WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface PresetDao {
    @Query("SELECT * FROM user_presets ORDER BY updatedAt DESC")
    suspend fun all(): List<UserPresetEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(e: UserPresetEntity)

    @Query("DELETE FROM user_presets WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM user_presets")
    suspend fun clear()

    @Query("SELECT presetId FROM preset_favourites")
    suspend fun favourites(): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addFavourite(e: PresetFavouriteEntity)

    @Query("DELETE FROM preset_favourites WHERE presetId = :id")
    suspend fun removeFavourite(id: String)

    @Query("DELETE FROM preset_favourites")
    suspend fun clearFavourites()
}

@Database(entities = [PhotoEntity::class, UserPresetEntity::class, PresetFavouriteEntity::class], version = 1, exportSchema = true)
abstract class AppDatabase : RoomDatabase() {
    abstract fun photos(): PhotoDao
    abstract fun presets(): PresetDao

    companion object {
        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "s25studio.db").build()
    }
}

/** Room-backed implementation of the engine's [PresetStore]. */
class RoomPresetStore(private val dao: PresetDao) : PresetStore {
    override suspend fun userPresets(): List<Preset> = dao.all().mapNotNull {
        runCatching { PresetManager.json.decodeFromString(Preset.serializer(), it.json) }.getOrNull()
    }
    override suspend fun upsert(p: Preset) = dao.upsert(UserPresetEntity(p.id, PresetManager.json.encodeToString(Preset.serializer(), p), p.updatedAt))
    override suspend fun delete(id: String) { dao.delete(id); dao.removeFavourite(id) }
    override suspend fun favourites(): Set<String> = dao.favourites().toSet()
    override suspend fun setFavourite(id: String, fav: Boolean) { if (fav) dao.addFavourite(PresetFavouriteEntity(id)) else dao.removeFavourite(id) }
    override suspend fun clearUser() { dao.clear(); dao.clearFavourites() }
}
