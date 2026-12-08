/**
 * getGroupState (ARCHITECTURE §5.3): what the live map polls every ~12 s.
 * The group's state is cached for 5 s, so many viewers polling the same group cost one set of sheet reads.
 * Avatars are never cached (too big); they are sent only to clients whose avatar hash is out of date.
 */

const STATE_CACHE_SECONDS = 5;
const STATE_CACHE_MAX_CHARS = 90000; // CacheService values are limited to 100 KB
const EVENTS_CACHED = 100;
const EVENTS_PER_RESPONSE = 200;
const AVATARS_PER_RESPONSE = 5;

function stateKey(gid) {
  return 'gs_' + gid;
}

function invalidateGroupState(gid) {
  CacheService.getScriptCache().remove(stateKey(gid));
}

function memberDto(m, u, now) {
  return {
    userId: m.user_id,
    name: str(u.name),
    role: m.role,
    color: m.color,
    sharing: m.sharing,
    paused: num(u.paused_until, 0) > now,
    avatarHash: str(u.avatar_hash),
    phone: str(u.phone),
    joinedAt: m.joined_at,
    lastSeen: num(u.last_seen, 0),
  };
}

function latestDto(r) {
  return {
    userId: str(r.user_id),
    ts: num(r.ts, 0),
    lat: numOrNull(r.lat),
    lng: numOrNull(r.lng),
    acc: numOrNull(r.acc),
    spd: numOrNull(r.spd),
    brg: numOrNull(r.brg),
    alt: numOrNull(r.alt),
    bat: numOrNull(r.bat),
    chg: truthy(r.chg),
    act: str(r.act) || 'UNKNOWN',
    net: str(r.net) || null,
    updatedAt: num(r.updated_at, 0),
  };
}

function placeDto(r) {
  return {
    placeId: str(r.place_id),
    name: str(r.name),
    icon: str(r.icon) || 'other',
    lat: num(r.lat, 0),
    lng: num(r.lng, 0),
    radiusM: num(r.radius_m, 100),
    updatedAt: num(r.updated_at, 0),
  };
}

/**
 * Reads a group's state from the sheet. {group: null} if the group is gone.
 * latest: only members with sharing on for this group, not paused, and whose point lists the group in `vis`.
 */
function buildGroupState(gid, now) {
  const g = findGroup(gid);
  if (!g || g.status !== 'active') return { group: null };
  const active = membersOf(gid).filter(m => m.status === 'active');
  const ids = {};
  active.forEach(m => { ids[m.user_id] = m; });

  const users = {};
  table('Users').find(u => ids[str(u.user_id)], { exclude: ['avatar'] }).forEach(u => { users[str(u.user_id)] = u; });
  const members = active.filter(m => users[m.user_id] && str(users[m.user_id].status) === 'active')
    .map(m => memberDto(m, users[m.user_id], now));
  const visible = {};
  members.forEach(m => { if (m.sharing && !m.paused) visible[m.userId] = true; });

  const latest = table('Latest')
    .find(r => visible[str(r.user_id)] && visList(r.vis).indexOf(gid) >= 0)
    .map(latestDto);

  const all = groupEvents(gid);
  const places = table('Places').find(p => str(p.group_id) === gid && str(p.status) === 'active').map(placeDto);

  return {
    group: groupDto(g),
    members,
    latest,
    places,
    events: all.slice(-EVENTS_CACHED),
    eventsComplete: all.length <= EVENTS_CACHED,
  };
}

/** Cached group state (5 s). */
function groupState(gid, now) {
  const cache = CacheService.getScriptCache();
  const hit = cache.get(stateKey(gid));
  if (hit) return JSON.parse(hit);
  const state = buildGroupState(gid, now);
  const json = JSON.stringify(state);
  if (json.length <= STATE_CACHE_MAX_CHARS) cache.put(stateKey(gid), json, STATE_CACHE_SECONDS);
  return state;
}

/** Events after `since`: from the cached window when it covers `since`, else from the sheet. */
function eventsSince(state, gid, since) {
  const cached = state.events;
  const covered = state.eventsComplete || (cached.length && cached[0].serverTs <= since);
  const src = covered ? cached : groupEvents(gid);
  return src.filter(e => e.serverTs > since).slice(0, EVENTS_PER_RESPONSE);
}

/** {userId: base64} for members whose avatar the client doesn't have yet (hash differs). */
function staleAvatars(members, known) {
  const want = {};
  let n = 0;
  members.forEach(m => {
    if (m.avatarHash && known[m.userId] !== m.avatarHash && n < AVATARS_PER_RESPONSE) {
      want[m.userId] = true;
      n++;
    }
  });
  if (!n) return undefined;
  const out = {};
  table('Users').find(u => want[str(u.user_id)]).forEach(u => { out[str(u.user_id)] = str(u.avatar); });
  return out;
}

/**
 * getGroupState {groupId, sinceEvent?, placesVersion?, avatarHashes?}
 *   → {group (with myRole), members, latest, events, places?, placesVersion, avatars?}
 * places is sent only when the client's placesVersion differs. avatars: at most 5 per response;
 * the client sends its known hashes and gets the rest on later polls.
 */
function handleGetGroupState(data, user, req, ctx) {
  const now = ctx.now();
  const gid = vGroupId(data.groupId);
  const state = groupState(gid, now);
  if (!state.group) throw new ApiError('NOT_MEMBER');
  const me = state.members.find(m => m.userId === user.user_id);
  if (!me) throw new ApiError('NOT_MEMBER');

  const known = data.avatarHashes && typeof data.avatarHashes === 'object' ? data.avatarHashes : {};
  return {
    group: Object.assign({}, state.group, { myRole: me.role }),
    members: state.members,
    latest: state.latest,
    events: eventsSince(state, gid, num(data.sinceEvent, 0)),
    places: data.placesVersion === state.group.placesVersion ? undefined : state.places,
    placesVersion: state.group.placesVersion,
    avatars: staleAvatars(state.members, known),
  };
}
