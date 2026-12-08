package com.fam.app.data

import com.fam.app.core.db.GroupEntity
import com.fam.app.core.db.LatestLocationEntity
import com.fam.app.core.db.MemberEntity
import com.fam.app.core.db.PlaceEntity
import com.fam.app.core.network.GroupDto
import com.fam.app.core.network.LatestDto
import com.fam.app.core.network.MemberDto
import com.fam.app.core.network.PlaceDto

// Server DTO → Room entity. Pure.

fun GroupDto.toEntity(endpoint: String, previous: GroupEntity?, mySharing: Boolean?, joinedAt: Long) = GroupEntity(
    groupId = groupId,
    endpointUrl = endpoint,
    name = name,
    myRole = myRole ?: previous?.myRole ?: "member",
    mySharing = mySharing ?: previous?.mySharing ?: true,
    inviteCode = inviteCode,
    inviteExpires = inviteExpires,
    placesVersion = previous?.placesVersion ?: placesVersion,
    lastEventServerTs = previous?.lastEventServerTs ?: 0,
    joinedAt = previous?.joinedAt ?: joinedAt,
)

fun MemberDto.toEntity(groupId: String) = MemberEntity(
    groupId = groupId,
    userId = userId,
    name = name,
    role = role,
    color = color,
    sharing = sharing,
    paused = paused,
    avatarHash = avatarHash,
    phone = phone,
    joinedAt = joinedAt,
    lastSeen = lastSeen,
)

/** null when the point has no plaintext coordinates (E2E-only groups, Phase 4). */
fun LatestDto.toEntity(groupId: String): LatestLocationEntity? {
    val la = lat ?: return null
    val ln = lng ?: return null
    return LatestLocationEntity(
        groupId = groupId,
        userId = userId,
        ts = ts,
        lat = la,
        lng = ln,
        acc = acc,
        spd = spd,
        brg = brg,
        bat = bat,
        chg = chg,
        act = act,
        updatedAt = updatedAt,
    )
}

fun PlaceDto.toEntity(groupId: String) = PlaceEntity(
    placeId = placeId,
    groupId = groupId,
    name = name,
    icon = icon,
    lat = lat,
    lng = lng,
    radiusM = radiusM,
)
