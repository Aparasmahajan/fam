/**
 * Location upload (ARCHITECTURE §5.3 pushLocations; REQUIREMENTS TRK-02, TRK-05, TRK-09).
 * Points are stored once per user and tagged with `vis`: the groups allowed to see them.
 */

/** Group ids where the user is an active member with sharing on, in active groups. Sorted. Pure. */
function computeVis(memberships, groupsById) {
  return memberships
    .filter(m => m.status === 'active' && m.sharing && groupsById[m.group_id] && groupsById[m.group_id].status === 'active')
    .map(m => m.group_id)
    .sort();
}

/** "g_a,g_b" → ['g_a', 'g_b']. Pure. */
function visList(s) {
  return str(s).split(',').map(x => x.trim()).filter(Boolean);
}

/** Row of the user's Latest entry (0 if none). The cached index is verified before use. */
function latestRowIndex(t, uid) {
  const cache = CacheService.getScriptCache();
  const key = 'lr_' + uid;
  const col = t.col('user_id');
  const hint = Number(cache.get(key) || 0);
  if (hint && str(t.sheet.getRange(hint, col).getValue()) === uid) return hint;
  const n = t.sheet.getLastRow() - 1;
  if (n <= 0) return 0;
  const ids = t.sheet.getRange(2, col, n, 1).getValues();
  for (let i = 0; i < ids.length; i++) {
    if (str(ids[i][0]) === uid) {
      cache.put(key, String(i + 2), 21600);
      return i + 2;
    }
  }
  return 0;
}

function latestObj(uid, p, vis, now) {
  return {
    user_id: uid, ts: p.ts, lat: p.lat, lng: p.lng, acc: p.acc, spd: p.spd, brg: p.brg, alt: p.alt,
    bat: p.bat, chg: p.chg, act: p.act, net: p.net, vis: vis.join(','), enc: '', updated_at: now,
  };
}

/** Writes the newest point to Latest unless a newer fix is already stored; updated_at is always refreshed. */
function upsertLatest(uid, p, vis, now) {
  const t = table('Latest');
  const row = latestRowIndex(t, uid);
  if (!row) {
    t.append([latestObj(uid, p, vis, now)]);
    return;
  }
  const storedTs = num(t.sheet.getRange(row, t.col('ts')).getValue(), 0);
  if (p.ts > storedTs) t.write(row, latestObj(uid, p, vis, now));
  else t.update(row, { vis: vis.join(','), updated_at: now });
}

/** Stops a group from seeing the user's Latest point (leave, removal, sharing off). */
function removeFromLatestVis(uid, gid) {
  const t = table('Latest');
  const row = latestRowIndex(t, uid);
  if (!row) return;
  const vis = visList(t.sheet.getRange(row, t.col('vis')).getValue());
  if (vis.indexOf(gid) < 0) return;
  t.update(row, { vis: vis.filter(g => g !== gid).join(',') });
}

/**
 * pushLocations {points:[{ts,lat,lng,acc,spd,brg,alt,bat,chg,act,net,h}]}
 *   → {accepted, dropped, latestTs, paused?, boostUntil?}
 * On ok:true the client deletes every point it sent: invalid ones are dropped for good, and a paused
 * user's points are never stored. Only points with h:true go to history.
 */
function handlePushLocations(data, user, req, ctx) {
  const now = ctx.now();
  const v = validatePoints(data.points, now);
  if (user.paused_until > now) return { accepted: 0, dropped: data.points.length, latestTs: null, paused: true };

  const groups = {};
  allGroups().forEach(g => { groups[g.group_id] = g; });
  const vis = computeVis(membershipsOf(user.user_id), groups);
  if (!v.points.length || !vis.length) return { accepted: 0, dropped: data.points.length, latestTs: null };

  const newest = v.points.reduce((a, b) => (b.ts > a.ts ? b : a));
  const forHistory = v.points.filter(p => p.h);
  if (forHistory.length) appendHistory(user.user_id, forHistory, vis);
  upsertLatest(user.user_id, newest, vis, now);
  vis.forEach(invalidateGroupState);

  const out = { accepted: v.points.length, dropped: v.dropped, latestTs: newest.ts };
  const boost = Number(CacheService.getScriptCache().get('boost_' + user.user_id) || 0);
  if (boost > now) out.boostUntil = boost;
  return out;
}
