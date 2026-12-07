/**
 * One-time (and safe to re-run) setup for the "Fam DB" spreadsheet.
 * Run `setup` from the Apps Script editor as the sheet owner.
 *
 * - creates missing tabs and appends missing header columns (never removes or reorders)
 * - writes missing Config keys with defaults; generates create_code
 * - generates the token salt in Script Properties
 * - protects every tab (owner-only edit)
 * - (re)installs the nightly + hourly triggers
 */

/** Headers in `wanted` that are not yet present in `existing` (in order). Pure. */
function missingHeaders(existing, wanted) {
  const have = {};
  existing.forEach(h => { have[String(h).trim()] = true; });
  return wanted.filter(h => !have[h]);
}

/** 1-based column where new headers go: right after the last non-blank header. Pure. */
function appendColumn(existing) {
  let last = 0;
  existing.forEach((h, i) => { if (String(h).trim() !== '') last = i + 1; });
  return last + 1;
}

/** Code that people type: unambiguous alphabet (no 0 O 1 I L), same as invite codes. Pure. */
const CODE_ALPHABET = 'ABCDEFGHJKMNPQRSTUVWXYZ23456789';
function codeFromHex(hex, len) {
  if (hex.length < len * 2) throw new Error('not enough entropy');
  let c = '';
  for (let i = 0; i < len; i++) c += CODE_ALPHABET[parseInt(hex.substr(i * 2, 2), 16) % CODE_ALPHABET.length];
  return c;
}

/** Config keys from `defaults` that are not yet in the Config rows. Pure. */
function missingConfigKeys(rows, defaults) {
  const have = {};
  rows.forEach(r => { have[String(r[0]).trim()] = true; });
  return Object.keys(defaults).filter(k => !have[k]);
}

function ensureTab_(ss, name, headers) {
  let sh = ss.getSheetByName(name);
  if (!sh) sh = ss.insertSheet(name);
  const lastCol = sh.getLastColumn();
  const existing = lastCol > 0 ? sh.getRange(1, 1, 1, lastCol).getValues()[0] : [];
  const add = missingHeaders(existing, headers);
  if (add.length) {
    // Append after the last used column so a blank header cell in the middle is never overwritten.
    sh.getRange(1, appendColumn(existing), 1, add.length).setValues([add]);
  }
  sh.setFrozenRows(1);
  sh.getRange(1, 1, 1, sh.getLastColumn()).setFontWeight('bold');
  return { sheet: sh, added: add };
}

function ensureConfig_(sh) {
  const n = sh.getLastRow() - 1;
  const rows = n > 0 ? sh.getRange(2, 1, n, 2).getValues() : [];
  const add = missingConfigKeys(rows, CONFIG_DEFAULTS).map(k => [k, CONFIG_DEFAULTS[k]]);
  if (add.length) sh.getRange(sh.getLastRow() + 1, 1, add.length, 2).setValues(add);

  // create_code: generate if blank.
  const all = sh.getRange(2, 1, sh.getLastRow() - 1, 2).getValues();
  const i = all.findIndex(r => String(r[0]).trim() === 'create_code');
  if (i >= 0 && String(all[i][1]).trim() === '') {
    sh.getRange(i + 2, 2).setValue(codeFromHex(Utilities.getUuid().replace(/-/g, ''), 10));
  }
  return add.map(r => r[0]);
}

function protect_(sh) {
  if (sh.getProtections(SpreadsheetApp.ProtectionType.SHEET).length) return;
  const p = sh.protect().setDescription('Fam: edited by the script only');
  p.removeEditors(p.getEditors());
  if (p.canDomainEdit()) p.setDomainEdit(false);
}

function installTriggers_() {
  const wanted = ['nightly', 'hourly'];
  ScriptApp.getProjectTriggers()
    .filter(t => wanted.indexOf(t.getHandlerFunction()) >= 0)
    .forEach(t => ScriptApp.deleteTrigger(t));
  ScriptApp.newTrigger('nightly').timeBased().everyDays(1).atHour(3).inTimezone('Etc/UTC').create();
  ScriptApp.newTrigger('hourly').timeBased().everyHours(1).create();
}

function setup() {
  const ss = db();
  const report = { tabs: {}, configAdded: [], salt: 'kept' };

  Object.keys(SCHEMA).forEach(name => {
    const r = ensureTab_(ss, name, SCHEMA[name]);
    report.tabs[name] = r.added.length ? 'added ' + r.added.join(',') : 'ok';
  });

  // Remove the default empty tab a new spreadsheet comes with.
  ['Sheet1', 'Sheet 1'].forEach(n => {
    const sh = ss.getSheetByName(n);
    if (sh && sh.getLastRow() === 0 && ss.getSheets().length > 1) ss.deleteSheet(sh);
  });

  report.configAdded = ensureConfig_(sheet('Config', ss));

  const props = PropertiesService.getScriptProperties();
  if (!props.getProperty('salt')) {
    props.setProperty('salt', newSecret());
    report.salt = 'created';
  }

  Object.keys(SCHEMA).forEach(name => protect_(sheet(name, ss)));
  installTriggers_();
  clearConfigCache();

  // create_code and salt are deliberately not logged; the owner can read create_code in the Config tab.
  console.log(JSON.stringify({ setup: report }));
  return report;
}

if (typeof module !== 'undefined') {
  module.exports = { missingHeaders, missingConfigKeys, appendColumn, codeFromHex, CODE_ALPHABET };
}
