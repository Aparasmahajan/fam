/**
 * Users: registration (only through createGroup/joinGroup, §3.2), profile, sharing and pause.
 */

function avatarHash(avatar) {
  return avatar ? sha256Hex(avatar).slice(0, 12) : '';
}

/** Appends a user. Returns {user (auth record), tok}; the raw token is never stored. */
function createUser(profile, now, appVersion) {
  const tok = newSecret();
  const uid = newId('u_', 12);
  const avatar = profile.avatar || '';
  const row = {
    user_id: uid,
    name: profile.name,
    avatar,
    avatar_hash: avatarHash(avatar),
    phone: profile.phone || '',
    token_hash: hashToken(tok, tokenSalt()),
    fcm_token: '',
    paused_until: 0,
    app_version: typeof appVersion === 'number' ? appVersion : '',
    created_at: now,
    last_seen: now,
    status: 'active',
  };
  const first = table('Users').append([row]);
  return { user: userRecord(Object.assign({}, row, { _row: first })), tok };
}

/** Group state caches that show this user. */
function userChanged(uid) {
  forgetUserRecord(uid);
  membershipsOf(uid).forEach(m => invalidateGroupState(m.group_id));
}

/** updateProfile {name?, avatar?, phone?, fcmToken?} → {avatarHash} */
function handleUpdateProfile(data, user) {
  const p = validateProfile(data, false);
  const patch = {};
  if (p.name !== undefined) patch.name = p.name;
  if (p.phone !== undefined) patch.phone = p.phone;
  if (p.avatar !== undefined) {
    patch.avatar = p.avatar;
    patch.avatar_hash = avatarHash(p.avatar);
  }
  if (data.fcmToken !== undefined) {
    patch.fcm_token = data.fcmToken === '' ? '' : vText(data.fcmToken, 'fcmToken', 1, 500);
  }
  const t = table('Users');
  const row = userRow(user.user_id, user._row);
  if (Object.keys(patch).length) {
    t.update(row, patch);
    userChanged(user.user_id);
  }
  const hash = patch.avatar_hash !== undefined
    ? patch.avatar_hash
    : str(t.sheet.getRange(row, t.col('avatar_hash')).getValue());
  return { avatarHash: hash };
}

/**
 * setSharing {groupId?, sharing?, pausedUntil?} → {}
 * - groupId + sharing: per-group toggle. Off removes the group from the stored Latest `vis` right away.
 *   On takes effect with the next upload (the client sends a fresh point), so an old point is never revealed.
 * - pausedUntil: global pause (0 = resume, PAUSE_FOREVER = until resumed).
 */
function handleSetSharing(data, user, req, ctx) {
  const now = ctx.now();
  const perGroup = data.groupId !== undefined || data.sharing !== undefined;
  const pause = data.pausedUntil !== undefined;
  if (!perGroup && !pause) throw badRequest('nothing to change');
  let changed = false;
  if (perGroup) {
    const c = requireMember(user, data.groupId);
    const sharing = vBool(data.sharing, 'sharing');
    if (c.me.sharing !== sharing) {
      table('Members').update(c.me._row, { sharing });
      if (!sharing) removeFromLatestVis(user.user_id, c.group.group_id);
      changed = true;
    }
  }
  if (pause) {
    const until = vPausedUntil(data.pausedUntil, now);
    table('Users').update(userRow(user.user_id, user._row), { paused_until: until });
    changed = true;
  }
  if (changed) userChanged(user.user_id);
  return {};
}
