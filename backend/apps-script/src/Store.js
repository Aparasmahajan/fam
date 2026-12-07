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

/** Merges `patch` into an existing row array (only the given keys change). */
function patchRow(headers, row, patch) {
  const idx = headerIndex(headers);
  const out = row.slice();
  Object.keys(patch).forEach(k => {
    if (!Object.prototype.hasOwnProperty.call(idx, k)) throw new Error('unknown column: ' + k);
    out[idx[k]] = patch[k];
  });
  return out;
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

/**
 * table('Users') →
 *   headers, rows() → [{...obj, _row}], find(pred), append(objs), update(rowNumber, patch)
 * `_row` is the 1-based sheet row number, usable with update().
 */
function table(name, ss) {
  const sh = sheet(name, ss);
  const lastCol = sh.getLastColumn();
  const headers = sh.getRange(1, 1, 1, lastCol).getValues()[0].map(h => String(h).trim());
  headerIndex(headers); // validates

  function rows() {
    const n = sh.getLastRow() - 1;
    if (n <= 0) return [];
    return sh.getRange(2, 1, n, headers.length).getValues()
      .map((r, i) => Object.assign(rowToObj(headers, r), { _row: i + 2 }));
  }

  return {
    headers,
    sheet: sh,
    rows,
    find(pred) { return rows().filter(pred); },
    findOne(pred) { return rows().find(pred) || null; },
    append(objs) {
      if (!objs.length) return;
      const values = objs.map(o => objToRow(headers, o));
      sh.getRange(sh.getLastRow() + 1, 1, values.length, headers.length).setValues(values);
    },
    update(rowNumber, patch) {
      const range = sh.getRange(rowNumber, 1, 1, headers.length);
      range.setValues([patchRow(headers, range.getValues()[0], patch)]);
    },
  };
}

if (typeof module !== 'undefined') {
  module.exports = { headerIndex, rowToObj, objToRow, patchRow };
}
