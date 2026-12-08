/**
 * Events tab (ARCHITECTURE §4.1): append-only, one row per target group.
 * Phase 1 writes server-side events (JOIN, LEAVE_GROUP, REMOVED). postEvents + push arrive in Phase 2.
 */

/** list: [{group_id, user_id, type, place_id?, ts?, payload?, event_id?}]. Clears the groups' cached state. */
function appendEvents(list, now) {
  if (!list.length) return;
  table('Events').append(list.map(e => ({
    event_id: e.event_id || newId('e_', 10),
    group_id: e.group_id,
    user_id: e.user_id,
    type: e.type,
    place_id: e.place_id || '',
    ts: e.ts || now,
    server_ts: now,
    payload: e.payload ? JSON.stringify(e.payload) : '',
  })));
  const groups = {};
  list.forEach(e => { groups[e.group_id] = true; });
  Object.keys(groups).forEach(invalidateGroupState);
}

function eventDto(r) {
  return {
    eventId: str(r.event_id),
    userId: str(r.user_id),
    type: str(r.type),
    placeId: str(r.place_id) || null,
    ts: num(r.ts, 0),
    serverTs: num(r.server_ts, 0),
    payload: parseJson(str(r.payload), {}),
  };
}

/** All events of a group, oldest first. */
function groupEvents(gid) {
  return table('Events').find(e => str(e.group_id) === gid)
    .map(eventDto)
    .sort((a, b) => a.serverTs - b.serverTs);
}
