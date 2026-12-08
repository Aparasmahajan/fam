// A small fake of the Apps Script services the backend uses, plus a loader that runs every
// src/*.js file in one shared global scope (like Apps Script does), so whole API flows can be
// tested in Node. The fake mimics two Sheets behaviours that matter: unprefixed strings that look
// like numbers/booleans are converted, and a leading apostrophe forces text and is not stored.
const fs = require('fs');
const path = require('path');
const vm = require('vm');
const crypto = require('crypto');

const blank = v => v === '' || v === null || v === undefined;

function sheetsConvert(v) {
  if (v === null || v === undefined) return '';
  if (typeof v !== 'string') return v;
  if (v.startsWith("'")) return v.slice(1);
  if (/^-?\d+(\.\d+)?$/.test(v.trim())) return Number(v);
  if (/^(true|false)$/i.test(v)) return v.toUpperCase() === 'TRUE';
  return v;
}

class Range {
  constructor(sheet, row, col, nr, nc) {
    if (!(row >= 1 && col >= 1 && nr >= 1 && nc >= 1)) throw new Error(`bad range ${row},${col},${nr},${nc}`);
    Object.assign(this, { sheet, row, col, nr, nc });
  }
  getValues() {
    const out = [];
    for (let r = 0; r < this.nr; r++) {
      const row = [];
      for (let c = 0; c < this.nc; c++) row.push(this.sheet._get(this.row + r, this.col + c));
      out.push(row);
    }
    return out;
  }
  getValue() { return this.sheet._get(this.row, this.col); }
  setValues(v) {
    if (v.length !== this.nr || v.some(r => r.length !== this.nc)) {
      throw new Error('The number of rows or columns in the data does not match the range');
    }
    v.forEach((r, i) => r.forEach((x, j) => this.sheet._set(this.row + i, this.col + j, x)));
    return this;
  }
  setValue(x) { this.sheet._set(this.row, this.col, x); return this; }
  setFontWeight() { return this; }
  setNumberFormat() { return this; }
}

class Sheet {
  constructor(name) { this.name = name; this.cells = []; this.protections = []; }
  _get(r, c) {
    const v = (this.cells[r - 1] || [])[c - 1];
    return v === undefined ? '' : v;
  }
  _set(r, c, v) {
    const val = sheetsConvert(v);
    if (typeof val === 'string' && val.length > 50000) throw new Error('cell over 50000 characters');
    while (this.cells.length < r) this.cells.push([]);
    this.cells[r - 1][c - 1] = val;
  }
  getName() { return this.name; }
  setName(n) { this.name = n; return this; }
  getLastRow() {
    for (let r = this.cells.length; r > 0; r--) if ((this.cells[r - 1] || []).some(v => !blank(v))) return r;
    return 0;
  }
  getLastColumn() {
    let m = 0;
    this.cells.forEach(row => row.forEach((v, i) => { if (!blank(v)) m = Math.max(m, i + 1); }));
    return m;
  }
  getRange(r, c, nr = 1, nc = 1) { return new Range(this, r, c, nr, nc); }
  setFrozenRows() { return this; }
  getProtections() { return this.protections; }
  protect() {
    const p = {
      setDescription: () => p, removeEditors: () => p, getEditors: () => [],
      canDomainEdit: () => false, setDomainEdit: () => p,
    };
    this.protections.push(p);
    return p;
  }
  /** Rows as objects keyed by the header row (test helper). */
  objects() {
    const [h, ...rows] = this.cells;
    return rows.filter(r => r.some(v => !blank(v))).map(r => Object.fromEntries(h.map((k, i) => [k, r[i] === undefined ? '' : r[i]])));
  }
}

class Spreadsheet {
  constructor(id, name) { this.id = id; this.name = name; this.sheets = [new Sheet('Sheet1')]; }
  getId() { return this.id; }
  getName() { return this.name; }
  getSheetByName(n) { return this.sheets.find(s => s.name === n) || null; }
  getSheets() { return this.sheets.slice(); }
  insertSheet(n) {
    if (this.getSheetByName(n)) throw new Error('sheet exists: ' + n);
    const s = new Sheet(n);
    this.sheets.push(s);
    return s;
  }
  deleteSheet(s) { this.sheets = this.sheets.filter(x => x !== s); }
  setSpreadsheetTimeZone() {}
}

/**
 * createGas({reverse}) → {ctx, clock, main, files, logs, run(expr), call(action, data, auth)}
 * clock.t is the fake "now" (ms); Date.now() inside the scripts and cache TTLs follow it.
 */
function createGas(opts = {}) {
  const clock = { t: Date.UTC(2026, 11, 7, 10, 0, 0) };
  const files = {};
  let nextId = 1;
  const main = new Spreadsheet('ss_main', 'Fam DB');
  files[main.id] = main;
  const cacheStore = new Map();
  const props = new Map();
  const logs = [];
  const lock = { held: false };

  const cache = {
    get: k => {
      const e = cacheStore.get(k);
      return e && e.exp > clock.t ? e.v : null;
    },
    put: (k, v, ttl = 600) => {
      if (String(v).length > 100000) throw new Error('cache value too large');
      cacheStore.set(k, { v: String(v), exp: clock.t + ttl * 1000 });
    },
    remove: k => { cacheStore.delete(k); },
  };

  const sandbox = {
    console: { log: (...a) => logs.push(a.join(' ')), warn: () => {}, error: (...a) => logs.push(a.join(' ')) },
    SpreadsheetApp: {
      getActiveSpreadsheet: () => main,
      openById: id => { if (!files[id]) throw new Error('no file ' + id); return files[id]; },
      create: name => { const s = new Spreadsheet('ss_' + nextId++, name); files[s.id] = s; return s; },
      ProtectionType: { SHEET: 'SHEET', RANGE: 'RANGE' },
    },
    CacheService: { getScriptCache: () => cache },
    LockService: {
      getScriptLock: () => ({
        tryLock: () => { if (lock.held) return false; lock.held = true; return true; },
        waitLock: () => { lock.held = true; },
        releaseLock: () => { lock.held = false; },
      }),
    },
    PropertiesService: {
      getScriptProperties: () => ({
        getProperty: k => (props.has(k) ? props.get(k) : null),
        setProperty: (k, v) => { props.set(k, String(v)); },
        deleteProperty: k => { props.delete(k); },
      }),
    },
    Utilities: {
      getUuid: () => crypto.randomUUID(),
      DigestAlgorithm: { SHA_256: 'sha256' },
      Charset: { UTF_8: 'utf8' },
      computeDigest: (alg, value) => Array.from(crypto.createHash(alg).update(String(value), 'utf8').digest())
        .map(b => (b > 127 ? b - 256 : b)),
      base64EncodeWebSafe: bytes => Buffer.from(bytes.map(b => b & 255)).toString('base64')
        .replace(/\+/g, '-').replace(/\//g, '_'),
    },
    ContentService: {
      createTextOutput: s => ({ setMimeType() { return this; }, getContent: () => s }),
      MimeType: { JSON: 'JSON' },
    },
    ScriptApp: {
      getProjectTriggers: () => [],
      deleteTrigger: () => {},
      newTrigger: () => {
        const b = { timeBased: () => b, everyDays: () => b, everyHours: () => b, atHour: () => b, inTimezone: () => b, create: () => ({}) };
        return b;
      },
    },
  };
  const ctx = vm.createContext(sandbox);
  vm.runInContext('Date.now = () => __clock.t;', Object.assign(ctx, { __clock: clock }));

  const dir = path.join(__dirname, '..', 'src');
  const names = fs.readdirSync(dir).filter(f => f.endsWith('.js')).sort();
  if (opts.reverse) names.reverse();
  names.forEach(f => new vm.Script(fs.readFileSync(path.join(dir, f), 'utf8'), { filename: f }).runInContext(ctx));

  const run = expr => vm.runInContext(expr, ctx);
  let reqN = 0;

  return {
    ctx, clock, main, files, logs, props, lock, cacheStore, run,
    /** Plain-JS copy of a value from the script realm. */
    plain: v => (v === undefined ? v : JSON.parse(JSON.stringify(v))),
    tab: name => main.getSheetByName(name),
    /** One HTTP request through doPost; returns the parsed envelope. */
    call(action, data, auth) {
      const body = JSON.stringify({ v: 1, action, reqId: 'req-' + ++reqN, app: 1, auth, data });
      const out = ctx.doPost({ postData: { contents: body } });
      if (lock.held) throw new Error('lock still held after ' + action);
      return JSON.parse(out.getContent());
    },
  };
}

module.exports = { createGas, sheetsConvert };
