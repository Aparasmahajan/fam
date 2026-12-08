/**
 * Groups and memberships (ARCHITECTURE §3.2, §5.2, §5.3; REQUIREMENTS GRP-01..10).
 * Every handler here runs inside the script lock (route flag `lock`), so read-then-write is safe.
 */

const INVITE_TTL_MS = 172800000; // 48 h (GRP-02)
const PALETTE = [
  '#E53935', '#1E88E5', '#43A047', '#FB8C00', '#8E24AA', '#00ACC1',
  '#F4511E', '#3949AB', '#7CB342', '#D81B60', '#6D4C41', '#00897B',
];
const DEFAULT_GROUP_SETTINGS = { placesAdminOnly: false, e2e: false };

// ---------- pure rules ----------

/** First palette color no active member uses, else a stable color from the user id. */
function pickColor(usedColors, uid) {
  const used = {};
  usedColors.forEach(c => { used[String(c).toUpperCase()] = true; });
  const free = PALETTE.find(c => !used[c]);
  if (free) return free;
  let h = 0;
  for (let i = 0; i < uid.length; i++) h = (h * 31 + uid.charCodeAt(i)) >>> 0;
  return PALETTE[h % PALETTE.length];
}

/**
 * GRP-08: when `leavingUid` goes, who must become admin so the group keeps one?
 * null if another admin remains or nobody is left. Otherwise the longest-tenured member.
 */
function adminToPromote(activeMembers, leavingUid) {
  const rest = activeMembers.filter(m => m.user_id !== leavingUid);
  if (!rest.length || rest.some(m => m.role === 'admin')) return null;
  rest.sort((a, b) => (a.joined_at - b.joined_at) || (a.user_id < b.user_id ? -1 : 1));
  return rest[0].user_id;
}

/** True if giving `targetUid` the role `newRole` would leave the group without an admin. */
function leavesNoAdmin(activeMembers, targetUid, newRole) {
  if (newRole === 'admin') return false;
  return !activeMembers.some(m => m.user_id !== targetUid && m.role === 'admin');
}

/** Settings an admin may change; unknown keys are ignored. e2e is fixed at creation (Phase 4). */
function mergeSettings(current, input) {
  const out = Object.assign({}, DEFAULT_GROUP_SETTINGS, current || {});
  if (input && typeof input === 'object' && input.placesAdminOnly !== undefined) {
    out.placesAdminOnly = vBool(input.placesAdminOnly, 'settings.placesAdminOnly');
  }
  return out;
}

/** Random invite code that `isTaken` doesn't reject. */
function newInviteCode(isTaken) {
  for (let i = 0; i < 20; i++) {
    const c = codeFromHex(Utilities.getUuid().replace(/-/g, ''), 6);
    if (!isTaken(c)) return c;
  }
  throw new Error('could not generate a unique invite code');
}

// ---------- rows ----------

function groupObj(r) {
  return {
    group_id: str(r.group_id),
    name: str(r.name),
    invite_code: str(r.invite_code),
    invite_expires: num(r.invite_expires, 0),
    created_by: str(r.created_by),
    created_at: num(r.created_at, 0),
    places_version: num(r.places_version, 0),
    settings: mergeSettings(parseJson(str(r.settings), {}), null),
    status: str(r.status),
    _row: r._row,
  };
}

function memberObj(r) {
  return {
    group_id: str(r.group_id),
    user_id: str(r.user_id),
    role: str(r.role),
    sharing: truthy(r.sharing),
    color: str(r.color),
    joined_at: num(r.joined_at, 0),
    status: str(r.status),
    _row: r._row,
  };
}

function groupDto(g, myRole) {
  const out = {
    groupId: g.group_id,
    name: g.name,
    inviteCode: g.invite_code,
    inviteExpires: g.invite_expires,
    placesVersion: g.places_version,
    settings: g.settings,
    createdAt: g.created_at,
  };
  if (myRole) out.myRole = myRole;
  return out;
}

function allGroups() {
  return table('Groups').rows().map(groupObj);
}

function findGroup(gid) {
  const r = table('Groups').findOne(g => str(g.group_id) === gid);
  return r ? groupObj(r) : null;
}

function membersOf(gid) {
  return table('Members').find(m => str(m.group_id) === gid).map(memberObj);
}

function membershipsOf(uid) {
  return table('Members').find(m => str(m.user_id) === uid).map(memberObj);
}

/** Active memberships of `uid` in active groups. */
function activeMembershipsOf(uid) {
  const groups = {};
  allGroups().forEach(g => { groups[g.group_id] = g; });
  return membershipsOf(uid).filter(m => m.status === 'active' && groups[m.group_id] && groups[m.group_id].status === 'active');
}

/** {group, members (all rows), active, me}; NOT_MEMBER unless the caller is an active member of an active group. */
function requireMember(user, gid) {
  vGroupId(gid);
  const group = findGroup(gid);
  if (!group || group.status !== 'active') throw new ApiError('NOT_MEMBER');
  const members = membersOf(gid);
  const active = members.filter(m => m.status === 'active');
  const me = active.find(m => m.user_id === user.user_id);
  if (!me) throw new ApiError('NOT_MEMBER');
  return { group, members, active, me };
}

function requireAdmin(user, gid) {
  const c = requireMember(user, gid);
  if (c.me.role !== 'admin') throw new ApiError('FORBIDDEN', 'admins only');
  return c;
}

function takenInviteCodes(now) {
  const taken = {};
  allGroups().forEach(g => {
    if (g.status === 'active' && g.invite_expires > now) taken[g.invite_code] = true;
  });
  return c => !!taken[c];
}

/** Everything about a group change that other readers cache. */
function groupChanged(gid) {
  invalidateGroupState(gid);
}

// ---------- handlers ----------

/** createGroup {name, createCode?, profile?} → {user?, group, inviteCode, inviteExpires} */
function handleCreateGroup(data, user, req, ctx) {
  const now = ctx.now();
  const name = vText(data.name, 'name', 1, 40);
  let created = null;
  if (!user) {
    requireCreateCode(data.createCode, now);
    const profile = validateProfile(data.profile, true);
    created = createUser(profile, now, req.app);
    user = created.user;
  } else {
    const mine = activeMembershipsOf(user.user_id);
    if (!mine.length) requireCreateCode(data.createCode, now);
    if (mine.length >= cfg('max_groups_per_user')) throw new ApiError('LIMIT_REACHED', 'too many groups');
  }

  const g = {
    group_id: newId('g_', 10),
    name,
    invite_code: newInviteCode(takenInviteCodes(now)),
    invite_expires: now + INVITE_TTL_MS,
    created_by: user.user_id,
    created_at: now,
    places_version: 0,
    settings: Object.assign({}, DEFAULT_GROUP_SETTINGS),
    status: 'active',
  };
  table('Groups').append([Object.assign({}, g, { settings: JSON.stringify(g.settings) })]);
  table('Members').append([{
    group_id: g.group_id, user_id: user.user_id, role: 'admin', sharing: true,
    color: PALETTE[0], joined_at: now, status: 'active',
  }]);

  return {
    user: created ? { uid: created.user.user_id, tok: created.tok } : undefined,
    group: groupDto(g, 'admin'),
    inviteCode: g.invite_code,
    inviteExpires: g.invite_expires,
  };
}

/**
 * joinGroup {code, profile?} → {user?, group, members, latest, places, placesVersion}
 * Joining a group you're already in is a no-op that returns the same shape.
 */
function handleJoinGroup(data, user, req, ctx) {
  const now = ctx.now();
  checkJoinFailures(now);
  const code = normalizeInviteCode(data.code);
  const g = code ? allGroups().find(x => x.status === 'active' && x.invite_code === code) : null;
  if (!g) {
    noteJoinFailure(now);
    throw new ApiError('INVITE_INVALID');
  }
  if (g.invite_expires <= now) throw new ApiError('INVITE_EXPIRED');

  const members = membersOf(g.group_id);
  const active = members.filter(m => m.status === 'active');
  const existing = user ? members.find(m => m.user_id === user.user_id) : null;

  if (!(existing && existing.status === 'active')) {
    if (active.length >= cfg('max_members_per_group')) throw new ApiError('GROUP_FULL');
    let created = null;
    if (user) {
      if (activeMembershipsOf(user.user_id).length >= cfg('max_groups_per_user')) {
        throw new ApiError('LIMIT_REACHED', 'too many groups');
      }
    } else {
      created = createUser(validateProfile(data.profile, true), now, req.app);
      user = created.user;
    }
    const row = {
      group_id: g.group_id, user_id: user.user_id, role: 'member', sharing: true,
      color: pickColor(active.map(m => m.color), user.user_id), joined_at: now, status: 'active',
    };
    if (existing) table('Members').write(existing._row, row); // rejoin after leaving or removal
    else table('Members').append([row]);
    appendEvents([{ group_id: g.group_id, user_id: user.user_id, type: 'JOIN', payload: { name: user.name } }], now);
    groupChanged(g.group_id);
    return joinResult(g.group_id, user, created, now);
  }
  return joinResult(g.group_id, user, null, now);
}

function joinResult(gid, user, created, now) {
  const state = groupState(gid, now);
  const me = state.members.find(m => m.userId === user.user_id);
  return {
    user: created ? { uid: user.user_id, tok: created.tok } : undefined,
    group: Object.assign({}, state.group, { myRole: me ? me.role : 'member' }),
    members: state.members,
    latest: state.latest,
    places: state.places,
    placesVersion: state.group.placesVersion,
  };
}

/** leaveGroup {groupId} → {} (GRP-08, GRP-09) */
function handleLeaveGroup(data, user, req, ctx) {
  const now = ctx.now();
  const c = requireMember(user, data.groupId);
  const t = table('Members');
  t.update(c.me._row, { status: 'left' });
  const promote = adminToPromote(c.active, user.user_id);
  if (promote) t.update(c.active.find(m => m.user_id === promote)._row, { role: 'admin' });
  if (c.active.length === 1) {
    table('Groups').update(c.group._row, { status: 'deleted' }); // nobody left
  } else {
    appendEvents([{ group_id: c.group.group_id, user_id: user.user_id, type: 'LEAVE_GROUP', payload: { name: user.name } }], now);
  }
  removeFromLatestVis(user.user_id, c.group.group_id);
  groupChanged(c.group.group_id);
  return {};
}

/** updateGroup {groupId, name?, settings?} → {group} */
function handleUpdateGroup(data, user) {
  const c = requireAdmin(user, data.groupId);
  const patch = {};
  if (data.name !== undefined) patch.name = vText(data.name, 'name', 1, 40);
  if (data.settings !== undefined) patch.settings = JSON.stringify(mergeSettings(c.group.settings, data.settings));
  if (Object.keys(patch).length) {
    table('Groups').update(c.group._row, patch);
    groupChanged(c.group.group_id);
  }
  const g = Object.assign({}, c.group, patch.name ? { name: patch.name } : {},
    patch.settings ? { settings: JSON.parse(patch.settings) } : {});
  return { group: groupDto(g, 'admin') };
}

/** regenerateInvite {groupId} → {inviteCode, inviteExpires}. The old code stops working. */
function handleRegenerateInvite(data, user, req, ctx) {
  const now = ctx.now();
  const c = requireAdmin(user, data.groupId);
  const code = newInviteCode(takenInviteCodes(now));
  const expires = now + INVITE_TTL_MS;
  table('Groups').update(c.group._row, { invite_code: code, invite_expires: expires });
  groupChanged(c.group.group_id);
  return { inviteCode: code, inviteExpires: expires };
}

/** setRole {groupId, userId, role} → {} */
function handleSetRole(data, user) {
  const c = requireAdmin(user, data.groupId);
  const target = c.active.find(m => m.user_id === vUserId(data.userId));
  if (!target) throw new ApiError('NOT_FOUND', 'not a member');
  if (data.role !== 'admin' && data.role !== 'member') throw badRequest('role must be admin or member');
  if (leavesNoAdmin(c.active, target.user_id, data.role)) throw new ApiError('FORBIDDEN', 'a group needs an admin');
  if (target.role !== data.role) {
    table('Members').update(target._row, { role: data.role });
    groupChanged(c.group.group_id);
  }
  return {};
}

/** removeMember {groupId, userId} → {} */
function handleRemoveMember(data, user, req, ctx) {
  const now = ctx.now();
  const c = requireAdmin(user, data.groupId);
  const uid = vUserId(data.userId);
  if (uid === user.user_id) throw badRequest('use leaveGroup to leave');
  const target = c.active.find(m => m.user_id === uid);
  if (!target) throw new ApiError('NOT_FOUND', 'not a member');
  table('Members').update(target._row, { status: 'removed' });
  appendEvents([{ group_id: c.group.group_id, user_id: user.user_id, type: 'REMOVED', payload: { userId: uid } }], now);
  removeFromLatestVis(uid, c.group.group_id);
  groupChanged(c.group.group_id);
  return {};
}

/** deleteGroup {groupId} → {}. Members get NOT_MEMBER on their next request and drop the group. */
function handleDeleteGroup(data, user) {
  const c = requireAdmin(user, data.groupId);
  const t = table('Members');
  c.active.forEach(m => t.update(m._row, { status: 'removed' }));
  table('Groups').update(c.group._row, { status: 'deleted' });
  c.active.forEach(m => removeFromLatestVis(m.user_id, c.group.group_id));
  groupChanged(c.group.group_id);
  return {};
}
