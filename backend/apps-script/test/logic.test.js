// Pure rules, run inside the same script scope as production (test/gas.js).
const { createGas } = require('./gas');

const gas = createGas();
const fn = name => (...args) => gas.plain(gas.run(name)(...args));

describe('invite codes', () => {
  const normalize = fn('normalizeInviteCode');
  test('normalize: case, spaces, dashes; rejects ambiguous chars and wrong length', () => {
    expect(normalize(' ab3-k7q ')).toBe('AB3K7Q');
    expect(normalize('AB3K7O')).toBe(''); // O
    expect(normalize('AB3K71')).toBe(''); // 1
    expect(normalize('ABC')).toBe('');
    expect(normalize(42)).toBe('');
  });
  test('newInviteCode avoids taken codes', () => {
    const seen = new Set();
    for (let i = 0; i < 50; i++) seen.add(gas.run('newInviteCode')(() => false));
    expect([...seen].every(c => normalize(c) === c)).toBe(true);
    let calls = 0;
    gas.run('newInviteCode')(() => ++calls < 3);
    expect(calls).toBe(3);
  });
});

describe('roles', () => {
  const m = (user_id, role, joined_at) => ({ user_id, role, joined_at });
  const promote = fn('adminToPromote');
  const noAdmin = fn('leavesNoAdmin');
  test('promote the longest-tenured member when the last admin leaves', () => {
    expect(promote([m('a', 'admin', 1), m('c', 'member', 9), m('b', 'member', 5)], 'a')).toBe('b');
    expect(promote([m('a', 'admin', 1), m('b', 'admin', 5)], 'a')).toBe(null);
    expect(promote([m('a', 'admin', 1)], 'a')).toBe(null);
    expect(promote([m('a', 'admin', 1), m('b', 'member', 5)], 'b')).toBe(null);
  });
  test('demoting the only admin is refused', () => {
    expect(noAdmin([m('a', 'admin', 1), m('b', 'member', 2)], 'a', 'member')).toBe(true);
    expect(noAdmin([m('a', 'admin', 1), m('b', 'admin', 2)], 'a', 'member')).toBe(false);
    expect(noAdmin([m('a', 'admin', 1)], 'b', 'admin')).toBe(false);
  });
});

describe('colors', () => {
  const pick = fn('pickColor');
  const palette = gas.plain(gas.run('PALETTE'));
  test('first free palette color, case-insensitive; stable fallback when all are used', () => {
    expect(pick([], 'u_a')).toBe(palette[0]);
    expect(pick([palette[0].toLowerCase(), palette[1]], 'u_a')).toBe(palette[2]);
    expect(pick(palette, 'u_abc')).toBe(pick(palette, 'u_abc'));
    expect(palette).toContain(pick(palette, 'u_abc'));
  });
});

describe('vis', () => {
  const vis = fn('computeVis');
  test('active memberships with sharing on, in active groups, sorted', () => {
    const groups = { g_b: { status: 'active' }, g_a: { status: 'active' }, g_x: { status: 'deleted' } };
    expect(vis([
      { group_id: 'g_b', status: 'active', sharing: true },
      { group_id: 'g_a', status: 'active', sharing: true },
      { group_id: 'g_c', status: 'active', sharing: true },  // unknown group
      { group_id: 'g_x', status: 'active', sharing: true },  // deleted group
      { group_id: 'g_d', status: 'left', sharing: true },
    ], groups)).toEqual(['g_a', 'g_b']);
    expect(vis([{ group_id: 'g_a', status: 'active', sharing: false }], groups)).toEqual([]);
  });
  test('visList parses the stored column', () => {
    expect(fn('visList')('g_a, g_b,,')).toEqual(['g_a', 'g_b']);
    expect(fn('visList')('')).toEqual([]);
  });
});

describe('points', () => {
  const now = Date.UTC(2026, 11, 7, 12);
  const v = p => fn('validatePoint')(p, now);
  const base = { ts: now - 1000, lat: 12.3456789, lng: 77.1234567, acc: 8.26 };
  test('normalizes and rounds; optional fields default', () => {
    expect(v(base)).toEqual({
      ts: now - 1000, lat: 12.345679, lng: 77.123457, acc: 8.3,
      spd: '', brg: '', alt: '', bat: '', chg: false, act: 'UNKNOWN', net: '', h: false,
    });
    expect(v({ ...base, act: 'DRIVING', net: 'WIFI', bat: 55.4, spd: 13.37, h: true, chg: true }))
      .toMatchObject({ act: 'DRIVING', net: 'WIFI', bat: 55, spd: 13.4, h: true, chg: true });
    expect(v({ ...base, act: 'FLYING', bat: 120 })).toMatchObject({ act: 'UNKNOWN', bat: '' });
  });
  test('drops out-of-range or malformed points', () => {
    expect(v({ ...base, ts: now + 6 * 60 * 1000 })).toBeNull();
    expect(v({ ...base, ts: now - 8 * 86400000 })).toBeNull();
    expect(v({ ...base, lat: -90.1 })).toBeNull();
    expect(v({ ...base, lng: '77' })).toBeNull();
    expect(v({ ...base, acc: 5001 })).toBeNull();
    expect(v({ ...base, lat: NaN })).toBeNull();
    expect(v(null)).toBeNull();
  });
});

describe('UTC day partitioning', () => {
  test('month key, day tab and grouping use UTC, not local time', () => {
    const t = Date.UTC(2026, 0, 31, 23, 59, 59);
    expect(fn('monthKey')(t)).toBe('202601');
    expect(fn('dayTabName')(t)).toBe('D31');
    expect(fn('dayTabName')(t + 1000)).toBe('D01');
    const days = fn('groupByUtcDay')([{ ts: t + 1000 }, { ts: t }, { ts: t - 1000 }]);
    expect(days.map(d => [d.month, d.tab, d.points.length])).toEqual([['202601', 'D31', 2], ['202602', 'D01', 1]]);
  });
  test('history row follows HISTORY_HEADERS', () => {
    const row = fn('historyRow')({ ts: 1, lat: 2, lng: 3, acc: 4, spd: 5, brg: 6, bat: 7, act: 'STILL' }, 'u_1', ['g_a', 'g_b']);
    expect(row).toEqual(['u_1', 1, 2, 3, 4, 5, 6, 7, 'STILL', 'g_a,g_b', '']);
  });
});

describe('auth helpers', () => {
  test('constantTimeEqual', () => {
    const eq = fn('constantTimeEqual');
    expect(eq('abc', 'abc')).toBe(true);
    expect(eq('abc', 'abd')).toBe(false);
    expect(eq('abc', 'abcd')).toBe(false);
    expect(eq('', '')).toBe(true);
  });
  test('sha256Hex matches Node', () => {
    expect(fn('sha256Hex')('fam')).toBe(require('crypto').createHash('sha256').update('fam').digest('hex'));
  });
});
