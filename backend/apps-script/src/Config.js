/**
 * Config tab (key/value, owner-editable). Cached for 60 s so each request
 * doesn't re-read the tab.
 */

const CONFIG_CACHE_KEY = 'cfg_v1';
const CONFIG_CACHE_SECONDS = 60;

/** Turns sheet cells into typed values; numeric strings become numbers. */
function parseConfigValue(v) {
  if (typeof v === 'number' || typeof v === 'boolean') return v;
  const s = String(v).trim();
  if (s === '') return '';
  if (s === 'TRUE' || s === 'true') return true;
  if (s === 'FALSE' || s === 'false') return false;
  if (/^-?\d+(\.\d+)?$/.test(s)) return Number(s);
  return s;
}

/** Builds {key: value} from Config rows, falling back to defaults for missing keys. */
function configFromRows(rows, defaults) {
  const out = Object.assign({}, defaults);
  rows.forEach(r => {
    const k = String(r[0]).trim();
    if (k) out[k] = parseConfigValue(r[1]);
  });
  return out;
}

function loadConfig() {
  const cache = CacheService.getScriptCache();
  const hit = cache.get(CONFIG_CACHE_KEY);
  if (hit) return JSON.parse(hit);
  const sh = sheet('Config');
  const n = sh.getLastRow() - 1;
  const rows = n > 0 ? sh.getRange(2, 1, n, 2).getValues() : [];
  const conf = configFromRows(rows, CONFIG_DEFAULTS);
  cache.put(CONFIG_CACHE_KEY, JSON.stringify(conf), CONFIG_CACHE_SECONDS);
  return conf;
}

/** cfg('retention_days') → 30 */
function cfg(key) {
  const conf = loadConfig();
  if (!Object.prototype.hasOwnProperty.call(conf, key)) throw new Error('unknown config key: ' + key);
  return conf[key];
}

function clearConfigCache() {
  CacheService.getScriptCache().remove(CONFIG_CACHE_KEY);
}

if (typeof module !== 'undefined') {
  module.exports = { parseConfigValue, configFromRows };
}
