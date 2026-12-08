/**
 * Shared helpers: errors, time constants, IDs.
 * Pure except newId()/newSecret(), which use Apps Script's Utilities.
 */

const API_VERSION = 1;

const SECOND = 1000;
const MINUTE = 60 * SECOND;
const HOUR = 60 * MINUTE;
const DAY = 24 * HOUR;

/** Error codes from ARCHITECTURE §5.1. */
const ERROR_CODES = [
  'BAD_REQUEST', 'AUTH_INVALID', 'NOT_MEMBER', 'FORBIDDEN', 'NOT_FOUND',
  'INVITE_INVALID', 'INVITE_EXPIRED', 'GROUP_FULL', 'LIMIT_REACHED',
  'RATE_LIMITED', 'LOCK_TIMEOUT', 'UPGRADE_REQUIRED', 'INTERNAL',
];

/** Thrown by handlers; the router turns it into an error envelope. */
class ApiError extends Error {
  constructor(code, message) {
    super(message || code);
    if (ERROR_CODES.indexOf(code) < 0) throw new Error('unknown error code: ' + code);
    this.code = code;
  }
}

const ID_ALPHABET = 'abcdefghijklmnopqrstuvwxyz0123456789';

/** Maps a hex string to `len` chars of ID_ALPHABET. Pure, so it can be tested. */
function idFromHex(prefix, hex, len) {
  if (hex.length < len * 2) throw new Error('not enough entropy');
  let s = '';
  for (let i = 0; i < len; i++) s += ID_ALPHABET[parseInt(hex.substr(i * 2, 2), 16) % ID_ALPHABET.length];
  return prefix + s;
}

/** Random ID such as `u_` + 12 chars. */
function newId(prefix, len) {
  const hex = Utilities.getUuid().replace(/-/g, '') + Utilities.getUuid().replace(/-/g, '');
  return idFromHex(prefix, hex, len);
}

/** 32 random bytes as base64url (used for the salt now and for user tokens in Phase 1). */
function newSecret() {
  const bytes = Utilities.computeDigest(
    Utilities.DigestAlgorithm.SHA_256,
    Utilities.getUuid() + Utilities.getUuid() + Date.now());
  return Utilities.base64EncodeWebSafe(bytes).replace(/=+$/, '');
}

/** SHA-256 of a UTF-8 string, as lowercase hex. */
function sha256Hex(s) {
  const bytes = Utilities.computeDigest(Utilities.DigestAlgorithm.SHA_256, String(s), Utilities.Charset.UTF_8);
  return bytes.map(b => ((b + 256) % 256).toString(16).padStart(2, '0')).join('');
}

/** String compare whose time doesn't depend on where the strings differ. Pure. */
function constantTimeEqual(a, b) {
  a = String(a);
  b = String(b);
  let diff = a.length ^ b.length;
  const n = Math.max(a.length, b.length);
  for (let i = 0; i < n; i++) diff |= (a.charCodeAt(i) || 0) ^ (b.charCodeAt(i) || 0);
  return diff === 0;
}

/** Cell → string ('' for empty). Pure. */
function str(v) {
  return v === null || v === undefined ? '' : String(v);
}

/** Cell → number, or `dflt` when empty/not numeric. Pure. */
function num(v, dflt) {
  if (v === '' || v === null || v === undefined) return dflt;
  const n = Number(v);
  return isFinite(n) ? n : dflt;
}

/** Cell → number or null (for optional numeric API fields). Pure. */
function numOrNull(v) {
  return num(v, null);
}

/** Sheet boolean (true / "TRUE") → boolean. Pure. */
function truthy(v) {
  return v === true || v === 'TRUE' || v === 'true';
}

function parseJson(s, dflt) {
  if (!s) return dflt;
  try { return JSON.parse(s); } catch (_) { return dflt; }
}

if (typeof module !== 'undefined') {
  module.exports = {
    API_VERSION, SECOND, MINUTE, HOUR, DAY, ERROR_CODES, ApiError, idFromHex,
    constantTimeEqual, str, num, numOrNull, truthy, parseJson,
  };
}
