const { SCHEMA, HISTORY_HEADERS, CONFIG_DEFAULTS } = require('../src/Schema');
const { missingHeaders, missingConfigKeys, appendColumn, codeFromHex, CODE_ALPHABET } = require('../src/Setup');
const { parseConfigValue, configFromRows } = require('../src/Config');
const { headerIndex } = require('../src/Store');
const { idFromHex } = require('../src/Util');

describe('schema', () => {
  test('has every tab from ARCHITECTURE §4.1', () => {
    expect(Object.keys(SCHEMA).sort()).toEqual(
      ['Config', 'Events', 'Groups', 'Latest', 'Members', 'Places', 'Users']);
  });

  test.each(Object.entries(SCHEMA))('%s headers are unique', (_name, headers) => {
    expect(() => headerIndex(headers)).not.toThrow();
  });

  test('primary keys are the first column', () => {
    expect(SCHEMA.Users[0]).toBe('user_id');
    expect(SCHEMA.Groups[0]).toBe('group_id');
    expect(SCHEMA.Latest[0]).toBe('user_id');
    expect(SCHEMA.Places[0]).toBe('place_id');
    expect(SCHEMA.Events[0]).toBe('event_id');
  });

  test('history tabs have the 11 columns from §4.2', () => {
    expect(HISTORY_HEADERS).toHaveLength(11);
  });
});

describe('setup planning', () => {
  test('missingHeaders on an empty tab = all headers', () => {
    expect(missingHeaders([], SCHEMA.Members)).toEqual(SCHEMA.Members);
  });

  test('missingHeaders only appends new columns, whatever the existing order', () => {
    expect(missingHeaders(['status', 'group_id'], ['group_id', 'user_id', 'status'])).toEqual(['user_id']);
  });

  test('appendColumn goes after the last non-blank header, never into a gap', () => {
    expect(appendColumn([])).toBe(1);
    expect(appendColumn(['a', 'b'])).toBe(3);
    expect(appendColumn(['a', '', 'b'])).toBe(4);
    expect(appendColumn(['a', 'b', '', ''])).toBe(3);
  });

  test('missingHeaders ignores blank cells', () => {
    expect(missingHeaders(['a', '', 'b'], ['a', 'b', 'c'])).toEqual(['c']);
  });

  test('create code uses only unambiguous characters', () => {
    const code = codeFromHex('00ff7a3c9e12b4d6f8a1c3e5', 10);
    expect(code).toHaveLength(10);
    expect(code).toMatch(new RegExp('^[' + CODE_ALPHABET + ']+$'));
    expect(CODE_ALPHABET).not.toMatch(/[01OIL]/);
  });

  test('missingConfigKeys keeps owner-edited values', () => {
    const rows = [['retention_days', 60], ['create_code', 'ABC']];
    const missing = missingConfigKeys(rows, CONFIG_DEFAULTS);
    expect(missing).not.toContain('retention_days');
    expect(missing).not.toContain('create_code');
    expect(missing).toContain('app_min_version');
  });
});

describe('config', () => {
  test.each([
    ['30', 30], [30, 30], ['1.5', 1.5], ['-2', -2], ['TRUE', true], ['false', false],
    ['', ''], ['  ', ''], ['abc123', 'abc123'], ['007ABC', '007ABC'],
  ])('parseConfigValue(%p) → %p', (input, out) => {
    expect(parseConfigValue(input)).toEqual(out);
  });

  test('configFromRows overrides defaults and keeps the rest', () => {
    const c = configFromRows([['retention_days', '45'], ['', 'ignored']], CONFIG_DEFAULTS);
    expect(c.retention_days).toBe(45);
    expect(c.app_min_version).toBe(1);
    expect(c).not.toHaveProperty('');
  });
});

describe('ids', () => {
  test('idFromHex yields prefix + len chars from the id alphabet', () => {
    const id = idFromHex('u_', 'ff00a1b2c3d4e5f60718293a4b5c6d7e', 12);
    expect(id).toMatch(/^u_[a-z0-9]{12}$/);
  });

  test('idFromHex needs enough entropy', () => {
    expect(() => idFromHex('g_', 'abcd', 10)).toThrow('not enough entropy');
  });
});
