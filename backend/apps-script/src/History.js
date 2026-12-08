/**
 * History storage (ARCHITECTURE §4.2): one spreadsheet per UTC month ("Fam History YYYY-MM"),
 * one tab per UTC day (D01…D31), created lazily. File ids live in Script Properties as hist_YYYYMM.
 * Callers hold the script lock, so two requests never create the same file or tab.
 * Config history_folder_id is not used yet: moving files needs the full Drive scope.
 */

function pad2(n) {
  return (n < 10 ? '0' : '') + n;
}

/** 'YYYYMM' of a UTC timestamp. Pure. */
function monthKey(ts) {
  const d = new Date(ts);
  return d.getUTCFullYear() + pad2(d.getUTCMonth() + 1);
}

/** 'D01'…'D31' for the UTC day of a timestamp. Pure. */
function dayTabName(ts) {
  return 'D' + pad2(new Date(ts).getUTCDate());
}

/** Points → [{month, tab, points}] in time order, one entry per UTC day. Pure. */
function groupByUtcDay(points) {
  const out = [];
  const byKey = {};
  points.slice().sort((a, b) => a.ts - b.ts).forEach(p => {
    const month = monthKey(p.ts);
    const tab = dayTabName(p.ts);
    const key = month + tab;
    if (!byKey[key]) {
      byKey[key] = { month, tab, points: [] };
      out.push(byKey[key]);
    }
    byKey[key].points.push(p);
  });
  return out;
}

/** History row (HISTORY_HEADERS order) for a point. Pure. */
function historyRow(p, uid, vis) {
  const o = {
    user_id: uid, ts: p.ts, lat: p.lat, lng: p.lng, acc: p.acc, spd: p.spd, brg: p.brg,
    bat: p.bat, act: p.act, vis: vis.join(','), enc: '',
  };
  return HISTORY_HEADERS.map(h => o[h]);
}

/** The month's history spreadsheet; created on first use when `create`. null if absent. */
function historySpreadsheet(month, create) {
  const props = PropertiesService.getScriptProperties();
  const key = 'hist_' + month;
  const id = props.getProperty(key);
  if (id) return SpreadsheetApp.openById(id);
  if (!create) return null;
  const ss = SpreadsheetApp.create('Fam History ' + month.slice(0, 4) + '-' + month.slice(4));
  ss.setSpreadsheetTimeZone('Etc/UTC');
  props.setProperty(key, ss.getId());
  return ss;
}

/** Day tab for a UTC timestamp, with headers. The new file's default tab is reused for the first day. */
function historyTab(ts, create) {
  const ss = historySpreadsheet(monthKey(ts), create);
  if (!ss) return null;
  const name = dayTabName(ts);
  let sh = ss.getSheetByName(name);
  if (sh || !create) return sh;
  const sheets = ss.getSheets();
  const blank = sheets.length === 1 && /^Sheet ?1$/.test(sheets[0].getName()) && sheets[0].getLastRow() === 0;
  sh = blank ? sheets[0].setName(name) : ss.insertSheet(name);
  sh.getRange(1, 1, 1, HISTORY_HEADERS.length).setValues([HISTORY_HEADERS]);
  sh.setFrozenRows(1);
  return sh;
}

/** Appends movement points to their day tabs: one write per day. */
function appendHistory(uid, points, vis) {
  groupByUtcDay(points).forEach(day => {
    const sh = historyTab(day.points[0].ts, true);
    const rows = day.points.map(p => historyRow(p, uid, vis).map(toCell));
    sh.getRange(sh.getLastRow() + 1, 1, rows.length, HISTORY_HEADERS.length).setValues(rows);
  });
}
