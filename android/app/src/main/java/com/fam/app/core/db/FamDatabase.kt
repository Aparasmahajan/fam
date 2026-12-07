package com.fam.app.core.db

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * Schema v1. Room requires at least one entity, so Phase 0 starts with EndpointEntity (ARCHITECTURE §4.3).
 * The other entities are added in Phase 1+ with migrations.
 */
@Database(entities = [EndpointEntity::class], version = 1, exportSchema = true)
abstract class FamDatabase : RoomDatabase() {
    abstract fun endpointDao(): EndpointDao
}

/** One row per backend this device has joined. The token itself lives in SecretStore (Phase 1); this holds only its alias. */
@Entity(tableName = "endpoints")
data class EndpointEntity(
    @PrimaryKey val url: String,
    val userId: String?,
    val tokenRef: String?,
    val createCode: String?,
)

@Dao
interface EndpointDao {
    @Query("SELECT * FROM endpoints")
    fun observeAll(): Flow<List<EndpointEntity>>

    @Upsert
    suspend fun upsert(endpoint: EndpointEntity)
}
