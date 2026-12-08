// End-to-end API flows against the fake Apps Script environment (test/gas.js).
const { createGas } = require('./gas');

const MIN = 60 * 1000;
const HOUR = 60 * MIN;

/** Fresh deployment: setup() has run; returns helpers bound to it. */
function deployment(opts) {
  const gas = createGas(opts);
  gas.run('setup()');
  const createCode = String(gas.tab('Config').objects().find(r => r.key === 'create_code').value);
  const ok = (action, data, auth) => {
    const res = gas.call(action, data, auth);
    if (!res.ok) throw new Error(`${action} failed: ${JSON.stringify(res.error)}`);
    return res.data;
  };
  const err = (action, data, auth) => {
    const res = gas.call(action, data, auth);
    if (res.ok) throw new Error(`${action} unexpectedly succeeded`);
    return res.error.code;
  };
  const authOf = r => ({ uid: r.user.uid, tok: r.user.tok });
  const point = (over = {}) => ({
    ts: gas.clock.t - 1000, lat: 28.6139, lng: 77.209, acc: 12, spd: 1.2, brg: 90, bat: 80,
    chg: false, act: 'WALKING', net: 'CELL', h: true, ...over,
  });
  /** A creates "Family"; B joins. */
  function family() {
    const a = ok('createGroup', { name: 'Family', createCode, profile: { name: 'Asha' } });
    const A = authOf(a);
    const b = ok('joinGroup', { code: a.inviteCode, profile: { name: 'Bala' } });
    const B = authOf(b);
    return { a, b, A, B, gid: a.group.groupId, code: a.inviteCode };
  }
  return { gas, createCode, ok, err, authOf, point, family };
}

describe('loading', () => {
  test('files work in any load order (no cross-file top-level dependencies)', () => {
    const d = deployment({ reverse: true });
    const { gid, A } = d.family();
    expect(d.ok('getGroupState', { groupId: gid }, A).members).toHaveLength(2);
  });
});

describe('createGroup', () => {
  test('a new user needs the create code', () => {
    const d = deployment();
    expect(d.err('createGroup', { name: 'Family', profile: { name: 'Asha' } })).toBe('FORBIDDEN');
    expect(d.err('createGroup', { name: 'Family', createCode: 'WRONG1', profile: { name: 'Asha' } })).toBe('FORBIDDEN');
    expect(d.gas.tab('Users').objects()).toHaveLength(0);
  });

  test('creates user, admin membership and a 48 h invite', () => {
    const d = deployment();
    const r = d.ok('createGroup', { name: ' Family ', createCode: d.createCode.toLowerCase(), profile: { name: 'Asha' } });
    expect(r.user.uid).toMatch(/^u_[a-z0-9]{12}$/);
    expect(r.user.tok.length).toBeGreaterThanOrEqual(40);
    expect(r.group).toMatchObject({ name: 'Family', myRole: 'admin', placesVersion: 0 });
    expect(r.group.groupId).toMatch(/^g_[a-z0-9]{10}$/);
    expect(r.inviteCode).toMatch(/^[ABCDEFGHJKMNPQRSTUVWXYZ23456789]{6}$/);
    expect(r.inviteExpires).toBe(d.gas.clock.t + 48 * HOUR);

    const users = d.gas.tab('Users').objects();
    expect(users).toHaveLength(1);
    expect(users[0].token_hash).toMatch(/^[0-9a-f]{64}$/);
    expect(JSON.stringify(users)).not.toContain(r.user.tok);
    expect(d.gas.tab('Members').objects()[0]).toMatchObject({ role: 'admin', sharing: true, status: 'active' });
  });

  test('an existing member creates more groups without the code, up to the limit', () => {
    const d = deployment();
    const { A } = d.family();
    expect(d.ok('createGroup', { name: 'Friends' }, A).group.myRole).toBe('admin');
    for (let i = 0; i < 8; i++) d.ok('createGroup', { name: 'G' + i }, A);
    expect(d.err('createGroup', { name: 'One too many' }, A)).toBe('LIMIT_REACHED');
  });

  test('validates the name', () => {
    const d = deployment();
    expect(d.err('createGroup', { name: '', createCode: d.createCode, profile: { name: 'A' } })).toBe('BAD_REQUEST');
    expect(d.err('createGroup', { name: 'x'.repeat(41), createCode: d.createCode, profile: { name: 'A' } })).toBe('BAD_REQUEST');
    expect(d.err('createGroup', { name: 'Fam', createCode: d.createCode, profile: {} })).toBe('BAD_REQUEST');
  });

  test('wrong create codes are rate-limited', () => {
    const d = deployment();
    for (let i = 0; i < 20; i++) d.err('createGroup', { name: 'F', createCode: 'NOPE' + i, profile: { name: 'A' } });
    expect(d.err('createGroup', { name: 'F', createCode: d.createCode, profile: { name: 'A' } })).toBe('RATE_LIMITED');
    d.gas.clock.t += HOUR;
    expect(d.ok('createGroup', { name: 'F', createCode: d.createCode, profile: { name: 'A' } }).group).toBeTruthy();
  });
});

describe('joinGroup', () => {
  test('joins with a new identity, distinct color, JOIN event, members + places in the response', () => {
    const d = deployment();
    const { a, b, gid } = d.family();
    expect(b.user.uid).not.toBe(a.user.uid);
    expect(b.group).toMatchObject({ groupId: gid, name: 'Family', myRole: 'member' });
    expect(b.members.map(m => m.name).sort()).toEqual(['Asha', 'Bala']);
    expect(new Set(b.members.map(m => m.color)).size).toBe(2);
    expect(b.places).toEqual([]);
    const ev = d.gas.tab('Events').objects();
    expect(ev).toHaveLength(1);
    expect(ev[0]).toMatchObject({ group_id: gid, user_id: b.user.uid, type: 'JOIN' });
  });

  test('code is case/space-insensitive; joining twice is a no-op', () => {
    const d = deployment();
    const { code, B, gid } = d.family();
    const again = d.ok('joinGroup', { code: ' ' + code.toLowerCase().slice(0, 3) + '-' + code.slice(3) }, B);
    expect(again.user).toBeUndefined();
    expect(again.group.groupId).toBe(gid);
    expect(d.gas.tab('Members').objects()).toHaveLength(2);
  });

  test('wrong, expired and full', () => {
    const d = deployment();
    const { code } = d.family();
    expect(d.err('joinGroup', { code: 'ZZZZZZ', profile: { name: 'X' } })).toBe('INVITE_INVALID');
    expect(d.err('joinGroup', { code: 'nope', profile: { name: 'X' } })).toBe('INVITE_INVALID');
    d.gas.clock.t += 48 * HOUR;
    expect(d.err('joinGroup', { code, profile: { name: 'X' } })).toBe('INVITE_EXPIRED');
    expect(d.gas.tab('Users').objects()).toHaveLength(2); // no orphan users
  });

  test('group full at max_members_per_group', () => {
    const d = deployment();
    const { code } = d.family();
    for (let i = 0; i < 18; i++) d.ok('joinGroup', { code, profile: { name: 'M' + i } });
    expect(d.err('joinGroup', { code, profile: { name: 'Late' } })).toBe('GROUP_FULL');
  });

  test('invite guessing is rate-limited across callers', () => {
    const d = deployment();
    const { code } = d.family();
    for (let i = 0; i < 50; i++) d.err('joinGroup', { code: 'ZZZZZZ', profile: { name: 'X' } });
    expect(d.err('joinGroup', { code, profile: { name: 'Real' } })).toBe('RATE_LIMITED');
  });
});

describe('auth', () => {
  test('wrong or missing token → AUTH_INVALID', () => {
    const d = deployment();
    const { A, gid } = d.family();
    expect(d.err('getGroupState', { groupId: gid })).toBe('AUTH_INVALID');
    expect(d.err('getGroupState', { groupId: gid }, { uid: A.uid, tok: A.tok.slice(0, -2) + 'xx' })).toBe('AUTH_INVALID');
    expect(d.err('getGroupState', { groupId: gid }, { uid: 'u_000000000000', tok: A.tok })).toBe('AUTH_INVALID');
  });

  test('per-user rate limit of 30/min', () => {
    const d = deployment();
    const { A, gid } = d.family();
    for (let i = 0; i < 30; i++) d.ok('getGroupState', { groupId: gid }, A);
    expect(d.err('getGroupState', { groupId: gid }, A)).toBe('RATE_LIMITED');
    d.gas.clock.t += MIN;
    expect(d.ok('getGroupState', { groupId: gid }, A)).toBeTruthy();
  });

  test('last_seen is refreshed at most every 5 min', () => {
    const d = deployment();
    const { A, gid } = d.family();
    const seen = () => d.gas.tab('Users').objects().find(u => u.user_id === A.uid).last_seen;
    const t0 = seen();
    d.gas.clock.t += MIN;
    d.ok('getGroupState', { groupId: gid }, A);
    expect(seen()).toBe(t0);
    d.gas.clock.t += 5 * MIN;
    d.ok('getGroupState', { groupId: gid }, A);
    expect(seen()).toBe(d.gas.clock.t);
  });
});

describe('pushLocations + getGroupState', () => {
  test('movement point → history day tab + Latest; others see it on the map', () => {
    const d = deployment();
    const { A, B, gid } = d.family();
    const r = d.ok('pushLocations', { points: [d.point({ lat: 28.61391234, h: true })] }, A);
    expect(r).toMatchObject({ accepted: 1, dropped: 0 });

    const latest = d.gas.tab('Latest').objects();
    expect(latest).toHaveLength(1);
    expect(latest[0]).toMatchObject({ user_id: A.uid, lat: 28.613912, vis: gid, act: 'WALKING' });

    const histFile = d.gas.files[d.gas.props.get('hist_202612')];
    expect(histFile.getName()).toBe('Fam History 2026-12');
    expect(histFile.getSheetByName('D07').objects()).toEqual([expect.objectContaining({ user_id: A.uid, vis: gid })]);

    const s = d.ok('getGroupState', { groupId: gid }, B);
    expect(s.latest).toEqual([expect.objectContaining({ userId: A.uid, lat: 28.613912, lng: 77.209, bat: 80, act: 'WALKING' })]);
    expect(s.group.myRole).toBe('member');
  });

  test('heartbeat (h:false) updates Latest only; older points never overwrite a newer fix', () => {
    const d = deployment();
    const { A } = d.family();
    const t = d.gas.clock.t;
    d.ok('pushLocations', { points: [d.point({ ts: t - 1000, h: false, lat: 1 })] }, A);
    expect(d.gas.props.get('hist_202612')).toBeUndefined();
    d.ok('pushLocations', { points: [d.point({ ts: t - 5000, h: false, lat: 2 })] }, A);
    expect(d.gas.tab('Latest').objects()[0].lat).toBe(1);
    d.ok('pushLocations', { points: [d.point({ ts: t, h: false, lat: 3 })] }, A);
    expect(d.gas.tab('Latest').objects()).toHaveLength(1);
    expect(d.gas.tab('Latest').objects()[0].lat).toBe(3);
  });

  test('a batch spanning two UTC days and two months goes to the right files and tabs', () => {
    const d = deployment();
    const { A } = d.family();
    d.gas.clock.t = Date.UTC(2027, 0, 1, 0, 2);
    const pts = [Date.UTC(2026, 11, 31, 23, 58), Date.UTC(2027, 0, 1, 0, 1), Date.UTC(2026, 11, 31, 23, 59)]
      .map(ts => d.point({ ts }));
    expect(d.ok('pushLocations', { points: pts }, A).latestTs).toBe(Date.UTC(2027, 0, 1, 0, 1));
    const dec = d.gas.files[d.gas.props.get('hist_202612')];
    const jan = d.gas.files[d.gas.props.get('hist_202701')];
    expect(dec.getSheetByName('D31').objects().map(r => r.ts)).toEqual([Date.UTC(2026, 11, 31, 23, 58), Date.UTC(2026, 11, 31, 23, 59)]);
    expect(jan.getSheets().map(s => s.getName())).toEqual(['D01']);
  });

  test('invalid points are dropped, not stored; > 200 points is a bad request', () => {
    const d = deployment();
    const { A } = d.family();
    const r = d.ok('pushLocations', { points: [
      d.point(), d.point({ lat: 91 }), d.point({ ts: d.gas.clock.t - 8 * 24 * HOUR }), d.point({ acc: -1 }), 'x',
    ] }, A);
    expect(r).toMatchObject({ accepted: 1, dropped: 4 });
    expect(d.err('pushLocations', { points: Array(201).fill(d.point()) }, A)).toBe('BAD_REQUEST');
    expect(d.err('pushLocations', { points: [] }, A)).toBe('BAD_REQUEST');
  });

  test('state is cached for 5 s but an upload invalidates it', () => {
    const d = deployment();
    const { A, B, gid } = d.family();
    expect(d.ok('getGroupState', { groupId: gid }, B).latest).toEqual([]);
    d.ok('pushLocations', { points: [d.point()] }, A);
    expect(d.ok('getGroupState', { groupId: gid }, B).latest).toHaveLength(1);
  });

  test('a non-member cannot read a group, even with a valid token', () => {
    const d = deployment();
    const { gid } = d.family();
    const other = d.authOf(d.ok('createGroup', { name: 'Other', createCode: d.createCode, profile: { name: 'Eve' } }));
    expect(d.err('getGroupState', { groupId: gid }, other)).toBe('NOT_MEMBER');
    expect(d.err('getGroupState', { groupId: 'g_0000000000' }, other)).toBe('NOT_MEMBER');
    expect(d.err('getGroupState', { groupId: 'nope' }, other)).toBe('BAD_REQUEST');
  });

  test('one upload serves every group with sharing on (TRK-09)', () => {
    const d = deployment();
    const { A, B, gid } = d.family();
    const f = d.ok('createGroup', { name: 'Friends' }, A);
    const C = d.authOf(d.ok('joinGroup', { code: f.inviteCode, profile: { name: 'Chen' } }));
    d.ok('pushLocations', { points: [d.point()] }, A);
    expect(d.gas.tab('Latest').objects()[0].vis.split(',').sort()).toEqual([gid, f.group.groupId].sort());
    expect(d.ok('getGroupState', { groupId: gid }, B).latest).toHaveLength(1);
    expect(d.ok('getGroupState', { groupId: f.group.groupId }, C).latest).toHaveLength(1);
  });
});

describe('sharing and pause', () => {
  test('per-group sharing off hides the user from that group only, immediately', () => {
    const d = deployment();
    const { A, B, gid } = d.family();
    const f = d.ok('createGroup', { name: 'Friends' }, A);
    const C = d.authOf(d.ok('joinGroup', { code: f.inviteCode, profile: { name: 'Chen' } }));
    d.ok('pushLocations', { points: [d.point()] }, A);
    d.ok('setSharing', { groupId: gid, sharing: false }, A);
    expect(d.ok('getGroupState', { groupId: gid }, B).latest).toEqual([]);
    expect(d.ok('getGroupState', { groupId: gid }, B).members.find(m => m.userId === A.uid).sharing).toBe(false);
    expect(d.ok('getGroupState', { groupId: f.group.groupId }, C).latest).toHaveLength(1);
    d.ok('pushLocations', { points: [d.point()] }, A);
    expect(d.gas.tab('Latest').objects()[0].vis).toBe(f.group.groupId);
  });

  test('turning sharing back on shows nothing until a fresh upload', () => {
    const d = deployment();
    const { A, B, gid } = d.family();
    d.ok('pushLocations', { points: [d.point()] }, A);
    d.ok('setSharing', { groupId: gid, sharing: false }, A);
    d.ok('setSharing', { groupId: gid, sharing: true }, A);
    expect(d.ok('getGroupState', { groupId: gid }, B).latest).toEqual([]);
    d.ok('pushLocations', { points: [d.point()] }, A);
    expect(d.ok('getGroupState', { groupId: gid }, B).latest).toHaveLength(1);
  });

  test('global pause hides the user everywhere and drops uploads; resume restores', () => {
    const d = deployment();
    const { A, B, gid } = d.family();
    d.ok('pushLocations', { points: [d.point()] }, A);
    d.ok('setSharing', { pausedUntil: d.gas.clock.t + HOUR }, A);
    const s = d.ok('getGroupState', { groupId: gid }, B);
    expect(s.latest).toEqual([]);
    expect(s.members.find(m => m.userId === A.uid).paused).toBe(true);
    expect(d.ok('pushLocations', { points: [d.point()] }, A)).toMatchObject({ accepted: 0, paused: true });
    d.ok('setSharing', { pausedUntil: 0 }, A);
    expect(d.ok('getGroupState', { groupId: gid }, B).latest).toHaveLength(1);
  });

  test('pause ends by itself', () => {
    const d = deployment();
    const { A, B, gid } = d.family();
    d.ok('setSharing', { pausedUntil: d.gas.clock.t + 10 * MIN }, A);
    d.gas.clock.t += 11 * MIN;
    expect(d.ok('pushLocations', { points: [d.point()] }, A).accepted).toBe(1);
    expect(d.ok('getGroupState', { groupId: gid }, B).latest).toHaveLength(1);
  });

  test('validation', () => {
    const d = deployment();
    const { A } = d.family();
    expect(d.err('setSharing', {}, A)).toBe('BAD_REQUEST');
    expect(d.err('setSharing', { pausedUntil: d.gas.clock.t - 1 }, A)).toBe('BAD_REQUEST');
    expect(d.err('setSharing', { groupId: 'g_0000000000', sharing: false }, A)).toBe('NOT_MEMBER');
  });
});

describe('membership changes', () => {
  test('last admin leaving promotes the longest-tenured member (GRP-08)', () => {
    const d = deployment();
    const { A, B, gid, code } = d.family();
    d.gas.clock.t += MIN;
    const C = d.authOf(d.ok('joinGroup', { code, profile: { name: 'Chen' } }));
    d.ok('pushLocations', { points: [d.point()] }, A);
    d.ok('leaveGroup', { groupId: gid }, A);
    const s = d.ok('getGroupState', { groupId: gid }, C);
    expect(s.members.map(m => [m.name, m.role])).toEqual([['Bala', 'admin'], ['Chen', 'member']]);
    expect(s.latest).toEqual([]);
    expect(d.gas.tab('Latest').objects()[0].vis).toBe('');
    expect(s.events.map(e => e.type)).toEqual(['JOIN', 'JOIN', 'LEAVE_GROUP']);
    expect(d.err('getGroupState', { groupId: gid }, A)).toBe('NOT_MEMBER');
    expect(d.ok('getGroupState', { groupId: gid }, B).group.myRole).toBe('admin');
  });

  test('the last member leaving deletes the group', () => {
    const d = deployment();
    const { A, B, gid, code } = d.family();
    d.ok('leaveGroup', { groupId: gid }, B);
    d.ok('leaveGroup', { groupId: gid }, A);
    expect(d.gas.tab('Groups').objects()[0].status).toBe('deleted');
    expect(d.err('joinGroup', { code, profile: { name: 'X' } })).toBe('INVITE_INVALID');
  });

  test('admin removes a member: they lose access, others stop seeing them, REMOVED event', () => {
    const d = deployment();
    const { A, B, gid, b } = d.family();
    d.ok('pushLocations', { points: [d.point()] }, B);
    expect(d.err('removeMember', { groupId: gid, userId: A.uid }, B)).toBe('FORBIDDEN');
    d.ok('removeMember', { groupId: gid, userId: b.user.uid }, A);
    expect(d.err('getGroupState', { groupId: gid }, B)).toBe('NOT_MEMBER');
    const s = d.ok('getGroupState', { groupId: gid }, A);
    expect(s.members.map(m => m.userId)).toEqual([A.uid]);
    expect(s.latest).toEqual([]);
    expect(s.events.pop()).toMatchObject({ type: 'REMOVED', userId: A.uid, payload: { userId: b.user.uid } });
    expect(d.err('removeMember', { groupId: gid, userId: A.uid }, A)).toBe('BAD_REQUEST');
  });

  test('a removed member can rejoin with a fresh invite (same membership row)', () => {
    const d = deployment();
    const { A, B, gid, b } = d.family();
    d.ok('removeMember', { groupId: gid, userId: b.user.uid }, A);
    const inv = d.ok('regenerateInvite', { groupId: gid }, A);
    d.ok('joinGroup', { code: inv.inviteCode }, B);
    expect(d.gas.tab('Members').objects()).toHaveLength(2);
    expect(d.ok('getGroupState', { groupId: gid }, B).group.myRole).toBe('member');
  });

  test('roles: promote, cannot demote the last admin, only admins change roles', () => {
    const d = deployment();
    const { A, B, gid, b, a } = d.family();
    expect(d.err('setRole', { groupId: gid, userId: a.user.uid, role: 'member' }, A)).toBe('FORBIDDEN');
    expect(d.err('setRole', { groupId: gid, userId: a.user.uid, role: 'member' }, B)).toBe('FORBIDDEN');
    d.ok('setRole', { groupId: gid, userId: b.user.uid, role: 'admin' }, A);
    d.ok('setRole', { groupId: gid, userId: a.user.uid, role: 'member' }, B);
    expect(d.ok('getGroupState', { groupId: gid }, A).group.myRole).toBe('member');
    expect(d.err('setRole', { groupId: gid, userId: b.user.uid, role: 'boss' }, B)).toBe('BAD_REQUEST');
  });

  test('regenerate invite: admin only, old code stops working', () => {
    const d = deployment();
    const { A, B, gid, code } = d.family();
    expect(d.err('regenerateInvite', { groupId: gid }, B)).toBe('FORBIDDEN');
    const r = d.ok('regenerateInvite', { groupId: gid }, A);
    expect(r.inviteCode).not.toBe(code);
    expect(d.err('joinGroup', { code, profile: { name: 'X' } })).toBe('INVITE_INVALID');
    expect(d.ok('joinGroup', { code: r.inviteCode, profile: { name: 'X' } }).group.groupId).toBe(gid);
  });

  test('rename and settings', () => {
    const d = deployment();
    const { A, B, gid } = d.family();
    expect(d.err('updateGroup', { groupId: gid, name: 'X' }, B)).toBe('FORBIDDEN');
    const r = d.ok('updateGroup', { groupId: gid, name: 'Home', settings: { placesAdminOnly: true, e2e: true } }, A);
    expect(r.group).toMatchObject({ name: 'Home', settings: { placesAdminOnly: true, e2e: false } });
    expect(d.ok('getGroupState', { groupId: gid }, B).group.name).toBe('Home');
  });

  test('delete group: everyone loses access', () => {
    const d = deployment();
    const { A, B, gid } = d.family();
    expect(d.err('deleteGroup', { groupId: gid }, B)).toBe('FORBIDDEN');
    d.ok('deleteGroup', { groupId: gid }, A);
    expect(d.err('getGroupState', { groupId: gid }, A)).toBe('NOT_MEMBER');
    expect(d.err('getGroupState', { groupId: gid }, B)).toBe('NOT_MEMBER');
  });
});

describe('profile, avatars, events', () => {
  test('text that looks like a number or boolean stays text', () => {
    const d = deployment();
    const a = d.ok('createGroup', { name: '2024', createCode: d.createCode, profile: { name: 'TRUE', phone: '+91 98765 43210' } });
    const A = d.authOf(a);
    d.ok('updateProfile', { phone: '0123456789' }, A);
    const s = d.ok('getGroupState', { groupId: a.group.groupId }, A);
    expect(s.group.name).toBe('2024');
    expect(s.members[0]).toMatchObject({ name: 'TRUE', phone: '0123456789' });
  });

  test('avatar: hash returned, sent only when the client hash is stale, never cached', () => {
    const d = deployment();
    const { A, B, gid } = d.family();
    const avatar = Buffer.alloc(20000, 7).toString('base64');
    const { avatarHash } = d.ok('updateProfile', { avatar }, A);
    expect(avatarHash).toMatch(/^[0-9a-f]{12}$/);
    const first = d.ok('getGroupState', { groupId: gid, avatarHashes: {} }, B);
    expect(first.avatars).toEqual({ [A.uid]: avatar });
    const next = d.ok('getGroupState', { groupId: gid, avatarHashes: { [A.uid]: avatarHash } }, B);
    expect(next.avatars).toBeUndefined();
    for (const [k, e] of d.gas.cacheStore) if (k.startsWith('gs_')) expect(e.v).not.toContain(avatar);
    expect(d.err('updateProfile', { avatar: 'not base64!' }, A)).toBe('BAD_REQUEST');
    expect(d.ok('updateProfile', { avatar: '' }, A).avatarHash).toBe('');
  });

  test('events since + places only when the version differs', () => {
    const d = deployment();
    const { A, gid, code } = d.family();
    const s1 = d.ok('getGroupState', { groupId: gid }, A);
    expect(s1.events).toHaveLength(1);
    expect(s1.places).toEqual([]);
    const since = s1.events[0].serverTs;
    d.gas.clock.t += 1000;
    d.ok('joinGroup', { code, profile: { name: 'Chen' } });
    const s2 = d.ok('getGroupState', { groupId: gid, sinceEvent: since, placesVersion: s1.placesVersion }, A);
    expect(s2.events.map(e => e.payload.name)).toEqual(['Chen']);
    expect(s2.places).toBeUndefined();
  });

  test('events beyond the cached window are read from the sheet', () => {
    const d = deployment();
    const { A, gid } = d.family();
    d.gas.run(`appendEvents(Array.from({length: 150}, (_, i) => ({group_id: '${gid}', user_id: 'u_x', type: 'CHECKIN'})), Date.now() + 10)`);
    const all = d.ok('getGroupState', { groupId: gid, sinceEvent: 0 }, A).events;
    expect(all).toHaveLength(151);
  });
});

describe('logs', () => {
  test('no tokens or coordinates in logs', () => {
    const d = deployment();
    const { A } = d.family();
    d.ok('pushLocations', { points: [d.point({ lat: 12.345678 })] }, A);
    const text = d.gas.logs.join('\n');
    expect(text).not.toContain(A.tok);
    expect(text).not.toContain('12.345678');
    expect(text).toContain('pushLocations');
  });
});
