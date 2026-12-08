/**
 * Identity and request hardening (ARCHITECTURE §3.1, §3.3).
 * token_hash = SHA-256(salt + token); the salt lives in Script Properties.
 */

const RATE_LIMIT_PER_MINUTE = 30;
const JOIN_FAILURES_PER_HOUR = 50;   // all wrong invite codes, every caller together
const CREATE_FAILURES_PER_HOUR = 20; // all wrong create codes, every caller together
const AUTH_CACHE_SECONDS = 300;
const LAST_SEEN_EVERY_MS = 300000;   // write Users.last_seen at most every 5 min per user

function tokenSalt() {
  const salt = PropertiesService.getScriptProperties().getProperty('salt');
  if (!salt) throw new Error('salt missing (run setup())');
  return salt;
}

function hashToken(tok, salt) {
  return sha256Hex(salt + tok);
}

function authCacheKey(uid) {
  return 'au_' + uid;
}

/** Fields of a Users row that requests need (never the avatar or the token hash's input). */
function userRecord(r) {
  return {
    user_id: str(r.user_id),
    name: str(r.name),
    token_hash: str(r.token_hash),
    status: str(r.status),
    paused_until: num(r.paused_until, 0),
    last_seen: num(r.last_seen, 0),
    _row: r._row,
  };
}

/** The user's auth record, cached for 5 min. null if unknown. */
function loadUserRecord(uid) {
  const cache = CacheService.getScriptCache();
  const hit = cache.get(authCacheKey(uid));
  if (hit) return JSON.parse(hit);
  const r = table('Users').findOne(u => str(u.user_id) === uid, { exclude: ['avatar'] });
  if (!r) return null;
  const rec = userRecord(r);
  cache.put(authCacheKey(uid), JSON.stringify(rec), AUTH_CACHE_SECONDS);
  return rec;
}

/** Call after any change to a user's row (pause, status, …). */
function forgetUserRecord(uid) {
  CacheService.getScriptCache().remove(authCacheKey(uid));
}

/** Sheet row of a user, checking the remembered row first (rows can move if a later job deletes rows). */
function userRow(uid, hint) {
  const t = table('Users');
  if (hint && str(t.sheet.getRange(hint, t.col('user_id')).getValue()) === uid) return hint;
  const r = t.findOne(u => str(u.user_id) === uid, { exclude: ['avatar'] });
  return r ? r._row : 0;
}

/**
 * auth {uid, tok} → user record. Missing auth with `optional` → null.
 * Anything wrong (unknown user, bad token, deleted user) → AUTH_INVALID, without saying which.
 */
function authenticate(auth, optional, now) {
  const empty = !auth || typeof auth !== 'object' || (auth.uid === undefined && auth.tok === undefined);
  if (empty) {
    if (optional) return null;
    throw new ApiError('AUTH_INVALID');
  }
  if (!isUserId(auth.uid) || typeof auth.tok !== 'string' || auth.tok.length < 20 || auth.tok.length > 100) {
    throw new ApiError('AUTH_INVALID');
  }
  const user = loadUserRecord(auth.uid);
  if (!user || user.status !== 'active' || !constantTimeEqual(hashToken(auth.tok, tokenSalt()), user.token_hash)) {
    throw new ApiError('AUTH_INVALID');
  }
  if (now - user.last_seen >= LAST_SEEN_EVERY_MS) {
    const row = userRow(user.user_id, user._row);
    if (row) table('Users').update(row, { last_seen: now });
    user.last_seen = now;
    user._row = row;
    CacheService.getScriptCache().put(authCacheKey(user.user_id), JSON.stringify(user), AUTH_CACHE_SECONDS);
  }
  return user;
}

/** Adds 1 to a per-window cache counter and returns the new count. Not atomic; good enough here. */
function bumpCounter(key, seconds) {
  const cache = CacheService.getScriptCache();
  const n = Number(cache.get(key) || 0) + 1;
  cache.put(key, String(n), seconds);
  return n;
}

function counterValue(key) {
  return Number(CacheService.getScriptCache().get(key) || 0);
}

/** ≤ 30 requests per user per minute. */
function rateLimit(user, now) {
  if (bumpCounter('rl_' + user.user_id + '_' + Math.floor(now / MINUTE), 120) > RATE_LIMIT_PER_MINUTE) {
    throw new ApiError('RATE_LIMITED', 'too many requests');
  }
}

/** Invite-code guessing guard: counts wrong codes across all callers per hour. */
function checkJoinFailures(now) {
  if (counterValue('jf_' + Math.floor(now / HOUR)) >= JOIN_FAILURES_PER_HOUR) {
    throw new ApiError('RATE_LIMITED', 'too many wrong codes, try again later');
  }
}

function noteJoinFailure(now) {
  bumpCounter('jf_' + Math.floor(now / HOUR), 3600);
}

/** Throws unless `code` equals Config create_code (case-insensitive). Wrong guesses are rate-limited. */
function requireCreateCode(code, now) {
  const key = 'cf_' + Math.floor(now / HOUR);
  if (counterValue(key) >= CREATE_FAILURES_PER_HOUR) {
    throw new ApiError('RATE_LIMITED', 'too many wrong create codes, try again later');
  }
  const expected = str(cfg('create_code')).trim().toUpperCase();
  const given = typeof code === 'string' ? code.trim().toUpperCase() : '';
  if (!expected || !given || !constantTimeEqual(given, expected)) {
    if (given) bumpCounter(key, 3600);
    throw new ApiError('FORBIDDEN', 'create code required');
  }
}
