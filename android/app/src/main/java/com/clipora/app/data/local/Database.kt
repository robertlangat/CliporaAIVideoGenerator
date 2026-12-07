package com.clipora.app.data.local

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
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** A draft project. The full domain [com.clipora.core.model.Project] is stored as JSON in [payload]. */
@Entity(tableName = "projects")
data class ProjectEntity(
    @PrimaryKey val id: String,
    val title: String,
    val mode: String,
    val updatedAt: Long,
    val isDemo: Boolean,
    val payload: String,
)

@Entity(tableName = "characters")
data class CharacterEntity(
    @PrimaryKey val id: String,
    val name: String,
    val updatedAt: Long,
    val payload: String,
)

/**
 * Local record of every generation the user asked for. The primary key is the idempotency key, so
 * the same "Generate" intent can never produce two rows (or two paid jobs on the server).
 */
@Entity(tableName = "jobs", indices = [Index("projectId"), Index("remoteId")])
data class JobEntity(
    @PrimaryKey val idempotencyKey: String,
    val remoteId: String?,
    val projectId: String,
    val sceneId: String?,
    val characterId: String?,
    val kind: String,
    /** "submitting" until the server has accepted it, then a [com.clipora.core.jobs.JobStatus] wire value. */
    val status: String,
    val progress: Double?,
    val errorCode: String?,
    val errorMessage: String?,
    val retryable: Boolean,
    val outputUrl: String?,
    val localPath: String?,
    val outputWidth: Int?,
    val outputHeight: Int?,
    val outputDurationSec: Double?,
    val isDemo: Boolean,
    val isSample: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
    /** Frozen request so retries send byte-identical payloads. */
    val requestJson: String,
) {
    companion object {
        const val STATUS_SUBMITTING = "submitting"
        val ACTIVE = listOf(STATUS_SUBMITTING, "queued", "generating", "assembling")
    }
    val isActive: Boolean get() = status in ACTIVE || (status == "complete" && localPath == null)
}

/** Cache of uploaded local files so the same file is uploaded once and reuses its upload id. */
@Entity(tableName = "uploads")
data class UploadEntity(
    @PrimaryKey val localPath: String,
    val uploadId: String,
    val backend: String,
    val createdAt: Long,
)

@Dao
interface ProjectDao {
    @Query("SELECT * FROM projects ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<ProjectEntity>>

    @Query("SELECT * FROM projects WHERE id = :id")
    fun observe(id: String): Flow<ProjectEntity?>

    @Query("SELECT * FROM projects WHERE id = :id")
    suspend fun get(id: String): ProjectEntity?

    @Upsert
    suspend fun upsert(entity: ProjectEntity)

    @Query("DELETE FROM projects WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface CharacterDao {
    @Query("SELECT * FROM characters ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<CharacterEntity>>

    @Query("SELECT * FROM characters")
    suspend fun all(): List<CharacterEntity>

    @Query("SELECT * FROM characters WHERE id = :id")
    suspend fun get(id: String): CharacterEntity?

    @Upsert
    suspend fun upsert(entity: CharacterEntity)

    @Query("DELETE FROM characters WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface JobDao {
    @Query("SELECT * FROM jobs WHERE projectId = :projectId ORDER BY createdAt DESC")
    fun observeForProject(projectId: String): Flow<List<JobEntity>>

    @Query("SELECT * FROM jobs ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<JobEntity>>

    @Query("SELECT * FROM jobs WHERE idempotencyKey = :key")
    suspend fun get(key: String): JobEntity?

    @Query("SELECT * FROM jobs WHERE projectId = :projectId AND sceneId = :sceneId ORDER BY createdAt DESC")
    suspend fun forScene(projectId: String, sceneId: String): List<JobEntity>

    @Query("SELECT * FROM jobs WHERE projectId = :projectId AND kind = :kind ORDER BY createdAt DESC")
    suspend fun forKind(projectId: String, kind: String): List<JobEntity>

    @Query("SELECT * FROM jobs WHERE characterId = :characterId ORDER BY createdAt DESC")
    suspend fun forCharacter(characterId: String): List<JobEntity>

    @Query("SELECT * FROM jobs WHERE status IN ('submitting','queued','generating','assembling') OR (status = 'complete' AND localPath IS NULL)")
    suspend fun active(): List<JobEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(entity: JobEntity): Long

    @Upsert
    suspend fun upsert(entity: JobEntity)

    @Query("DELETE FROM jobs WHERE projectId = :projectId")
    suspend fun deleteForProject(projectId: String)
}

@Dao
interface UploadDao {
    @Query("SELECT * FROM uploads WHERE localPath = :path AND backend = :backend")
    suspend fun get(path: String, backend: String): UploadEntity?

    @Upsert
    suspend fun upsert(entity: UploadEntity)
}

@Database(
    entities = [ProjectEntity::class, CharacterEntity::class, JobEntity::class, UploadEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class CliporaDatabase : RoomDatabase() {
    abstract fun projects(): ProjectDao
    abstract fun characters(): CharacterDao
    abstract fun jobs(): JobDao
    abstract fun uploads(): UploadDao

    companion object {
        fun create(context: Context): CliporaDatabase =
            Room.databaseBuilder(context, CliporaDatabase::class.java, "clipora.db").build()
    }
}
