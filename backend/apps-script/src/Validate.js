/**
 * Payload validation (ARCHITECTURE §3.3). Everything here is pure.
 * Top-level constants are literals only: Apps Script loads files in an unspecified order.
 */

const ACTIVITIES = ['STILL', 'WALKING', 'RUNNING', 'CYCLING', 'DRIVING', 'UNKNOWN'];
const NETWORKS = ['WIFI', 'CELL', 'NONE'];
const MAX_POINTS = 200;
const MAX_AVATAR_CHARS = 45000; // 128×128 JPEG ≈ 30 KB base64; a cell holds 50k chars
const PAUSE_FOREVER = 9e15;

function badRequest(message) {
  return new ApiError('BAD_REQUEST', message);
}

/** Required text: control characters removed, trimmed, length-checked. */
function vText(v, field, min, max) {
  if (typeof v !== 'string') throw badRequest(field + ' must be a string');
  const s = v.replace(/[\u0000-\u001f\u007f]/g, '').trim();
  if (s.length < min || s.length > max) throw badRequest(field + ' must be ' + min + '-' + max + ' characters');
  return s;
}

function vBool(v, field) {
  if (typeof v !== 'boolean') throw badRequest(field + ' must be true or false');
  return v;
}

function isGroupId(v) {
  return typeof v === 'string' && /^g_[a-z0-9]{10}$/.test(v);
}

function isUserId(v) {
  return typeof v === 'string' && /^u_[a-z0-9]{12}$/.test(v);
}

function vGroupId(v) {
  if (!isGroupId(v)) throw badRequest('groupId invalid');
  return v;
}

function vUserId(v) {
  if (!isUserId(v)) throw badRequest('userId invalid');
  return v;
}

/** '' clears the avatar. Otherwise base64 (standard or URL-safe alphabet) up to MAX_AVATAR_CHARS. */
function vAvatar(v) {
  if (v === '') return '';
  if (typeof v !== 'string' || v.length > MAX_AVATAR_CHARS || !/^[A-Za-z0-9+/_-]+=*$/.test(v)) {
    throw badRequest('avatar must be base64, at most ' + MAX_AVATAR_CHARS + ' characters');
  }
  return v;
}

/** '' clears the phone number. */
function vPhone(v) {
  if (v === '') return '';
  if (typeof v !== 'string' || !/^\+?[0-9 ()-]{3,20}$/.test(v.trim())) throw badRequest('phone invalid');
  return v.trim();
}

/** profile {name, avatar?, phone?}. `requireName` for new users. Returns only the given fields. */
function validateProfile(p, requireName) {
  const src = p && typeof p === 'object' && !Array.isArray(p) ? p : {};
  const out = {};
  if (src.name !== undefined || requireName) out.name = vText(src.name, 'name', 1, 30);
  if (src.avatar !== undefined) out.avatar = vAvatar(src.avatar);
  if (src.phone !== undefined) out.phone = vPhone(src.phone);
  return out;
}

/** 6-char invite code: case-insensitive, spaces and dashes ignored. Returns '' if malformed. */
function normalizeInviteCode(v) {
  if (typeof v !== 'string') return '';
  const c = v.toUpperCase().replace(/[\s-]/g, '');
  return /^[ABCDEFGHJKMNPQRSTUVWXYZ23456789]{6}$/.test(c) ? c : '';
}

function roundTo(v, digits) {
  const f = Math.pow(10, digits);
  return Math.round(v * f) / f;
}

function inRange(v, min, max) {
  return typeof v === 'number' && isFinite(v) && v >= min && v <= max;
}

/** Optional numeric field: rounded value, or '' (empty cell) when missing or out of range. */
function optNum(v, min, max, digits) {
  return inRange(v, min, max) ? roundTo(v, digits) : '';
}

/**
 * One uploaded point (TRK-02) → normalized point, or null if it must be dropped.
 * Required: ts within [now − 7 d, now + 5 min], lat, lng, acc 0..5000. Optional fields that are
 * missing or out of range become empty; unknown activity → UNKNOWN.
 */
function validatePoint(p, now) {
  if (!p || typeof p !== 'object' || Array.isArray(p)) return null;
  if (!inRange(p.ts, now - 7 * DAY, now + 5 * MINUTE)) return null;
  if (!inRange(p.lat, -90, 90) || !inRange(p.lng, -180, 180) || !inRange(p.acc, 0, 5000)) return null;
  return {
    ts: Math.round(p.ts),
    lat: roundTo(p.lat, 6),
    lng: roundTo(p.lng, 6),
    acc: roundTo(p.acc, 1),
    spd: optNum(p.spd, 0, 150, 1),
    brg: optNum(p.brg, 0, 360, 0),
    alt: optNum(p.alt, -1000, 10000, 0),
    bat: optNum(p.bat, 0, 100, 0),
    chg: p.chg === true,
    act: ACTIVITIES.indexOf(p.act) >= 0 ? p.act : 'UNKNOWN',
    net: NETWORKS.indexOf(p.net) >= 0 ? p.net : '',
    h: p.h === true,
  };
}

/** {points (valid, normalized), dropped (count)}. More than MAX_POINTS → BAD_REQUEST. */
function validatePoints(list, now) {
  if (!Array.isArray(list) || !list.length) throw badRequest('points must be a non-empty array');
  if (list.length > MAX_POINTS) throw badRequest('at most ' + MAX_POINTS + ' points per request');
  const points = [];
  list.forEach(p => {
    const v = validatePoint(p, now);
    if (v) points.push(v);
  });
  return { points, dropped: list.length - points.length };
}

/** pausedUntil: 0 (resume), a future time, or PAUSE_FOREVER. */
function vPausedUntil(v, now) {
  if (v === 0) return 0;
  if (!inRange(v, now, PAUSE_FOREVER)) throw badRequest('pausedUntil must be 0 or a future time');
  return Math.round(v);
}
