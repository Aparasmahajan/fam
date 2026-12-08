package com.fam.app.core.db

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * Local source of truth for the UI (ARCHITECTURE §4.3, decision D5).
 * v1 (Phase 0) never stored data, so v1 → v2 is a destructive rebuild (see DbModule).
 * Phase 2+ entities (events, geofence state, alert prefs, history cache) arrive with real migrations.
 */
@Database(
    entities = [
        EndpointEntity::class, GroupEntity::class, MemberEntity::class, LatestLocationEntity::class,
        PlaceEntity::class, AvatarEntity::class, PendingPointEntity::class,
    ],
    version = 2,
    exportSchema = true,
)
abstract class FamDatabase : RoomDatabase() {
    abstract fun endpointDao(): EndpointDao
    abstract fun groupDao(): GroupDao
    abstract fun stateDao(): StateDao
    abstract fun avatarDao(): AvatarDao
    abstract fun pendingPointDao(): PendingPointDao
}

/** One row per backend this device has an identity on. The token lives in SecretStore, keyed by url. */
@Entity(tableName = "endpoints")
data class EndpointEntity(
    @PrimaryKey val url: String,
    val userId: String,
)

@Entity(tableName = "groups", indices = [Index("endpointUrl")])
data class GroupEntity(
    @PrimaryKey val groupId: String,
    val endpointUrl: String,
    val name: String,
    val myRole: String,
    val mySharing: Boolean,
    val inviteCode: String,
    val inviteExpires: Long,
    val placesVersion: Long,
    val lastEventServerTs: Long,
    val joinedAt: Long,
)

@Entity(tableName = "members", primaryKeys = ["groupId", "userId"])
data class MemberEntity(
    val groupId: String,
    val userId: String,
    val name: String,
    val role: String,
    val color: String,
    val sharing: Boolean,
    val paused: Boolean,
    val avatarHash: String,
    val phone: String,
    val joinedAt: Long,
    val lastSeen: Long,
)

/** Latest location of a member as seen *by a group*: the same user can be visible in one group and not another. */
@Entity(tableName = "latest", primaryKeys = ["groupId", "userId"])
data class LatestLocationEntity(
    val groupId: String,
    val userId: String,
    val ts: Long,
    val lat: Double,
    val lng: Double,
    val acc: Double?,
    val spd: Double?,
    val brg: Double?,
    val bat: Int?,
    val chg: Boolean,
    val act: String,
    val updatedAt: Long,
)

@Entity(tableName = "places", indices = [Index("groupId")])
data class PlaceEntity(
    @PrimaryKey val placeId: String,
    val groupId: String,
    val name: String,
    val icon: String,
    val lat: Double,
    val lng: Double,
    val radiusM: Double,
)

@Entity(tableName = "avatars")
data class AvatarEntity(
    @PrimaryKey val userId: String,
    val hash: String,
    val jpeg: ByteArray,
) {
    override fun equals(other: Any?) = other is AvatarEntity && other.userId == userId && other.hash == hash
    override fun hashCode() = userId.hashCode() * 31 + hash.hashCode()
}

/** A fix waiting to be uploaded to one endpoint (TRK-06/07). */
@Entity(tableName = "pending_points", indices = [Index("endpointUrl", "ts")])
data class PendingPointEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val endpointUrl: String,
    val ts: Long,
    val lat: Double,
    val lng: Double,
    val acc: Double,
    val spd: Double?,
    val brg: Double?,
    val alt: Double?,
    val bat: Int?,
    val chg: Boolean,
    val act: String,
    val net: String?,
    val forHistory: Boolean,
)

@Dao
interface EndpointDao {
    @Query("SELECT * FROM endpoints")
    fun observeAll(): Flow<List<EndpointEntity>>

    @Query("SELECT * FROM endpoints")
    suspend fun all(): List<EndpointEntity>

    @Query("SELECT * FROM endpoints WHERE url = :url")
    suspend fun get(url: String): EndpointEntity?

    @Upsert
    suspend fun upsert(endpoint: EndpointEntity)

    @Query("DELETE FROM endpoints WHERE url = :url")
    suspend fun delete(url: String)
}

@Dao
interface GroupDao {
    @Query("SELECT * FROM groups ORDER BY joinedAt")
    fun observeAll(): Flow<List<GroupEntity>>

    @Query("SELECT * FROM groups ORDER BY joinedAt")
    suspend fun all(): List<GroupEntity>

    @Query("SELECT * FROM groups WHERE groupId = :groupId")
    fun observe(groupId: String): Flow<GroupEntity?>

    @Query("SELECT * FROM groups WHERE groupId = :groupId")
    suspend fun get(groupId: String): GroupEntity?

    @Upsert
    suspend fun upsert(group: GroupEntity)

    @Query("UPDATE groups SET mySharing = :sharing WHERE groupId = :groupId")
    suspend fun setSharing(groupId: String, sharing: Boolean)

    @Query("UPDATE groups SET inviteCode = :code, inviteExpires = :expires WHERE groupId = :groupId")
    suspend fun setInvite(groupId: String, code: String, expires: Long)

    @Query("UPDATE groups SET name = :name WHERE groupId = :groupId")
    suspend fun rename(groupId: String, name: String)

    @Query("SELECT COUNT(*) FROM groups WHERE endpointUrl = :url")
    suspend fun countOn(url: String): Int

    @Query("SELECT DISTINCT endpointUrl FROM groups WHERE mySharing = 1")
    suspend fun sharingEndpoints(): List<String>

    @Query("DELETE FROM groups WHERE groupId = :groupId")
    suspend fun deleteRow(groupId: String)

    @Query("DELETE FROM members WHERE groupId = :groupId")
    suspend fun deleteMembers(groupId: String)

    @Query("DELETE FROM latest WHERE groupId = :groupId")
    suspend fun deleteLatest(groupId: String)

    @Query("DELETE FROM places WHERE groupId = :groupId")
    suspend fun deletePlaces(groupId: String)

    /** Removes a group and everything cached for it. */
    @Transaction
    suspend fun delete(groupId: String) {
        deleteMembers(groupId)
        deleteLatest(groupId)
        deletePlaces(groupId)
        deleteRow(groupId)
    }
}

@Dao
interface StateDao {
    @Query("SELECT * FROM members WHERE groupId = :groupId ORDER BY joinedAt")
    fun observeMembers(groupId: String): Flow<List<MemberEntity>>

    @Query("SELECT * FROM latest WHERE groupId = :groupId")
    fun observeLatest(groupId: String): Flow<List<LatestLocationEntity>>

    @Query("SELECT * FROM places WHERE groupId = :groupId")
    fun observePlaces(groupId: String): Flow<List<PlaceEntity>>

    @Query("DELETE FROM members WHERE groupId = :groupId")
    suspend fun clearMembers(groupId: String)

    @Query("DELETE FROM latest WHERE groupId = :groupId")
    suspend fun clearLatest(groupId: String)

    @Query("DELETE FROM places WHERE groupId = :groupId")
    suspend fun clearPlaces(groupId: String)

    @Upsert
    suspend fun upsertGroup(group: GroupEntity)

    @Insert
    suspend fun insertMembers(members: List<MemberEntity>)

    @Insert
    suspend fun insertLatest(latest: List<LatestLocationEntity>)

    @Insert
    suspend fun insertPlaces(places: List<PlaceEntity>)

    /** Replaces the group's cached state in one transaction, so the map never sees a half-written state. */
    @Transaction
    suspend fun replace(
        group: GroupEntity,
        members: List<MemberEntity>,
        latest: List<LatestLocationEntity>,
        places: List<PlaceEntity>?,
    ) {
        upsertGroup(group)
        clearMembers(group.groupId)
        insertMembers(members)
        clearLatest(group.groupId)
        insertLatest(latest)
        if (places != null) {
            clearPlaces(group.groupId)
            insertPlaces(places)
        }
    }
}

@Dao
interface AvatarDao {
    @Query("SELECT * FROM avatars")
    fun observeAll(): Flow<List<AvatarEntity>>

    @Query("SELECT userId, hash FROM avatars")
    suspend fun hashes(): List<AvatarHash>

    @Upsert
    suspend fun upsert(avatars: List<AvatarEntity>)
}

data class AvatarHash(val userId: String, val hash: String)

@Dao
interface PendingPointDao {
    @Insert
    suspend fun insert(points: List<PendingPointEntity>)

    @Query("SELECT * FROM pending_points WHERE endpointUrl = :url ORDER BY ts ASC LIMIT :limit")
    suspend fun oldest(url: String, limit: Int): List<PendingPointEntity>

    @Query("SELECT * FROM pending_points WHERE endpointUrl = :url ORDER BY ts DESC LIMIT 1")
    suspend fun newest(url: String): PendingPointEntity?

    @Query("SELECT DISTINCT endpointUrl FROM pending_points")
    suspend fun endpoints(): List<String>

    @Query("SELECT COUNT(*) FROM pending_points")
    suspend fun count(): Int

    @Query("DELETE FROM pending_points WHERE id IN (:ids)")
    suspend fun delete(ids: List<Long>)

    @Query("DELETE FROM pending_points WHERE endpointUrl = :url")
    suspend fun deleteFor(url: String)

    /** TRK-07: keep at most 7 days and [max] points, dropping the oldest first. */
    @Query(
        "DELETE FROM pending_points WHERE ts < :minTs OR id IN " +
            "(SELECT id FROM pending_points ORDER BY ts DESC LIMIT -1 OFFSET :max)",
    )
    suspend fun prune(minTs: Long, max: Int)
}
