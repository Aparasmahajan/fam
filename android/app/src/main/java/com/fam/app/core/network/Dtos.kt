package com.fam.app.core.network

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

// Request/response bodies for each action (ARCHITECTURE §5.2). Field names match the backend exactly.
// Optional request fields are nullable and default to null: the client's Json omits nulls.

@Serializable
data class ProfileDto(val name: String? = null, val avatar: String? = null, val phone: String? = null)

/** Returned once, when an action registers a new user on an endpoint. */
@Serializable
data class CredentialsDto(val uid: String, val tok: String)

@Serializable
data class GroupSettingsDto(val placesAdminOnly: Boolean = false, val e2e: Boolean = false)

@Serializable
data class GroupDto(
    val groupId: String,
    val name: String,
    val inviteCode: String = "",
    val inviteExpires: Long = 0,
    val placesVersion: Long = 0,
    val settings: GroupSettingsDto = GroupSettingsDto(),
    val createdAt: Long = 0,
    val myRole: String? = null,
)

@Serializable
data class MemberDto(
    val userId: String,
    val name: String,
    val role: String,
    val color: String = "",
    val sharing: Boolean = true,
    val paused: Boolean = false,
    val avatarHash: String = "",
    val phone: String = "",
    val joinedAt: Long = 0,
    val lastSeen: Long = 0,
)

@Serializable
data class LatestDto(
    val userId: String,
    val ts: Long,
    val lat: Double? = null,
    val lng: Double? = null,
    val acc: Double? = null,
    val spd: Double? = null,
    val brg: Double? = null,
    val alt: Double? = null,
    val bat: Int? = null,
    val chg: Boolean = false,
    val act: String = "UNKNOWN",
    val net: String? = null,
    val updatedAt: Long = 0,
)

@Serializable
data class PlaceDto(
    val placeId: String,
    val name: String,
    val icon: String = "other",
    val lat: Double,
    val lng: Double,
    val radiusM: Double = 100.0,
    val updatedAt: Long = 0,
)

@Serializable
data class EventDto(
    val eventId: String,
    val userId: String,
    val type: String,
    val placeId: String? = null,
    val ts: Long = 0,
    val serverTs: Long = 0,
    val payload: JsonObject = JsonObject(emptyMap()),
)

@Serializable
class EmptyDto

// ---- groups ----

@Serializable
data class CreateGroupReq(val name: String, val createCode: String? = null, val profile: ProfileDto? = null)

@Serializable
data class CreateGroupRes(
    val user: CredentialsDto? = null,
    val group: GroupDto,
    val inviteCode: String,
    val inviteExpires: Long,
)

@Serializable
data class JoinGroupReq(val code: String, val profile: ProfileDto? = null)

@Serializable
data class JoinGroupRes(
    val user: CredentialsDto? = null,
    val group: GroupDto,
    val members: List<MemberDto> = emptyList(),
    val latest: List<LatestDto> = emptyList(),
    val places: List<PlaceDto> = emptyList(),
    val placesVersion: Long = 0,
)

@Serializable
data class GroupIdReq(val groupId: String)

@Serializable
data class UpdateGroupReq(val groupId: String, val name: String? = null)

@Serializable
data class UpdateGroupRes(val group: GroupDto)

@Serializable
data class InviteRes(val inviteCode: String, val inviteExpires: Long)

@Serializable
data class MemberReq(val groupId: String, val userId: String, val role: String? = null)

// ---- profile & sharing ----

@Serializable
data class UpdateProfileReq(
    val name: String? = null,
    val avatar: String? = null,
    val phone: String? = null,
    val fcmToken: String? = null,
)

@Serializable
data class UpdateProfileRes(val avatarHash: String = "")

@Serializable
data class SetSharingReq(val groupId: String? = null, val sharing: Boolean? = null, val pausedUntil: Long? = null)

// ---- locations & state ----

@Serializable
data class PointDto(
    val ts: Long,
    val lat: Double,
    val lng: Double,
    val acc: Double,
    val spd: Double? = null,
    val brg: Double? = null,
    val alt: Double? = null,
    val bat: Int? = null,
    val chg: Boolean = false,
    val act: String = "UNKNOWN",
    val net: String? = null,
    val h: Boolean = false,
)

@Serializable
data class PushLocationsReq(val points: List<PointDto>)

@Serializable
data class PushLocationsRes(
    val accepted: Int = 0,
    val dropped: Int = 0,
    val latestTs: Long? = null,
    val paused: Boolean = false,
    val boostUntil: Long? = null,
)

@Serializable
data class GroupStateReq(
    val groupId: String,
    val sinceEvent: Long = 0,
    val placesVersion: Long? = null,
    val avatarHashes: Map<String, String> = emptyMap(),
)

@Serializable
data class GroupStateRes(
    val group: GroupDto,
    val members: List<MemberDto> = emptyList(),
    val latest: List<LatestDto> = emptyList(),
    val events: List<EventDto> = emptyList(),
    val places: List<PlaceDto>? = null,
    val placesVersion: Long = 0,
    val avatars: Map<String, String>? = null,
)
