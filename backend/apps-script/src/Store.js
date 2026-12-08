/**
 * Table helper: header-name ↔ column mapping over a sheet tab.
 * Never hard-code column numbers elsewhere; go through table(name).
 */

/** {header: zeroBasedIndex}. Throws on duplicate or empty headers. */
function headerIndex(headers) {
  const idx = {};
  headers.forEach((h, i) => {
    const name = String(h).trim();
    if (!name) return; // trailing blank columns are allowed
    if (Object.prototype.hasOwnProperty.call(idx, name)) throw new Error('duplicate header: ' + name);
    idx[name] = i;
  });
  return idx;
}

function rowToObj(headers, row) {
  const o = {};
  headers.forEach((h, i) => { if (h) o[h] = row[i]; });
  return o;
}

/** Builds a full-width row; keys that are not headers are ignored, missing ones become ''. */
function objToRow(headers, obj) {
  return headers.map(h => (h && obj[h] !== undefined && obj[h] !== null ? obj[h] : ''));
}

/**
 * Value as written to a cell. Non-empty strings get a quote prefix so Sheets keeps them as text:
 * otherwise "0123", "+91 98…", "TRUE" or "1/2" would be turned into numbers, booleans or dates.
 * The prefix is not part of the stored value; getValues() returns the plain string. Pure.
 */
function toCell(v) {
  if (v === null || v === undefined) return '';
  if (typeof v === 'string') return v === '' ? '' : "'" + v;
  return v;
}

/** Contiguous [start, end] (0-based, inclusive) runs of the columns to read, skipping `exclude`. Pure. */
function columnRuns(headers, exclude) {
  const skip = {};
  (exclude || []).forEach(h => { skip[h] = true; });
  const runs = [];
  headers.forEach((h, i) => {
    if (!h || skip[h]) return;
    const last = runs[runs.length - 1];
    if (last && last[1] === i - 1) last[1] = i;
    else runs.push([i, i]);
  });
  return runs;
}

/** Spreadsheet that this script is bound to ("Fam DB"). */
function db() {
  return SpreadsheetApp.getActiveSpreadsheet();
}

function sheet(name, ss) {
  const sh = (ss || db()).getSheetByName(name);
  if (!sh) throw new Error('missing tab: ' + name + ' (run setup())');
  return sh;
}

/** Tables opened in this execution (each web request is a fresh execution). */
let TABLE_CACHE = {};

function resetTableCache() {
  TABLE_CACHE = {};
}

/**
 * table('Users') →
 *   headers, sheet, col(name) (1-based), rows({exclude}), find(pred, opts), findOne(pred, opts),
 *   append(objs) → first new row number, update(row, patch), write(row, obj)
 * `_row` on each row object is the 1-based sheet row number, usable with update()/write().
 * rows({exclude: ['avatar']}) skips big columns (it reads the remaining runs of columns).
 */
function table(name, ss) {
  if (!ss && TABLE_CACHE[name]) return TABLE_CACHE[name];
  const sh = sheet(name, ss);
  const lastCol = sh.getLastColumn();
  const headers = sh.getRange(1, 1, 1, lastCol).getValues()[0].map(h => String(h).trim());
  const idx = headerIndex(headers);

  function col(h) {
    if (!Object.prototype.hasOwnProperty.call(idx, h)) throw new Error('unknown column: ' + name + '.' + h);
    return idx[h] + 1;
  }

  function rows(opts) {
    const n = sh.getLastRow() - 1;
    if (n <= 0) return [];
    const out = [];
    for (let i = 0; i < n; i++) out.push({ _row: i + 2 });
    columnRuns(headers, opts && opts.exclude).forEach(([a, b]) => {
      const values = sh.getRange(2, a + 1, n, b - a + 1).getValues();
      values.forEach((r, i) => { for (let j = a; j <= b; j++) out[i][headers[j]] = r[j - a]; });
    });
    return out;
  }

  const t = {
    headers,
    sheet: sh,
    col,
    rows,
    find(pred, opts) { return rows(opts).filter(pred); },
    findOne(pred, opts) { return rows(opts).find(pred) || null; },
    append(objs) {
      if (!objs.length) return 0;
      const first = sh.getLastRow() + 1;
      const values = objs.map(o => objToRow(headers, o).map(toCell));
      sh.getRange(first, 1, values.length, headers.length).setValues(values);
      return first;
    },
    /** Writes only the patched cells, so concurrent updates to other columns of the row survive. */
    update(rowNumber, patch) {
      Object.keys(patch).forEach(k => sh.getRange(rowNumber, col(k)).setValue(toCell(patch[k])));
    },
    write(rowNumber, obj) {
      sh.getRange(rowNumber, 1, 1, headers.length).setValues([objToRow(headers, obj).map(toCell)]);
    },
  };
  if (!ss) TABLE_CACHE[name] = t;
  return t;
}

if (typeof module !== 'undefined') {
  module.exports = { headerIndex, rowToObj, objToRow, toCell, columnRuns };
}
