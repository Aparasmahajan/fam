require('./helpers');
const { ApiError } = require('../src/Util');
const { dispatch, handleHealth } = require('../src/Main');

function ctx(overrides = {}) {
  let t = 1_000;
  return {
    routes: { health: { auth: 'none', fn: handleHealth } },
    withLock: fn => fn(),
    cfg: k => ({ app_min_version: 5 }[k]),
    now: () => (t += 10),
    authenticate: () => { throw new ApiError('AUTH_INVALID'); },
    rateLimit: () => {},
    ...overrides,
  };
}

const body = o => JSON.stringify(o);

describe('dispatch', () => {
  test('health returns versions in an ok envelope', () => {
    const { envelope, log } = dispatch(body({ v: 1, action: 'health', reqId: 'r1', app: 7 }), ctx());
    expect(envelope).toEqual({
      ok: true, v: 1, serverTime: expect.any(Number),
      data: { apiVersion: 1, appMinVersion: 5 },
    });
    expect(log).toMatchObject({ reqId: 'r1', action: 'health', ok: true, code: null });
    expect(log.ms).toBeGreaterThan(0);
  });

  test('invalid JSON → BAD_REQUEST', () => {
    const { envelope } = dispatch('{nope', ctx());
    expect(envelope.ok).toBe(false);
    expect(envelope.error.code).toBe('BAD_REQUEST');
  });

  test.each(['null', '42', '[]', '"x"'])('non-object body %s → BAD_REQUEST', b => {
    expect(dispatch(b, ctx()).envelope.error.code).toBe('BAD_REQUEST');
  });

  test('unknown action → BAD_REQUEST', () => {
    const { envelope } = dispatch(body({ action: 'dropTables' }), ctx());
    expect(envelope.error).toEqual({ code: 'BAD_REQUEST', message: 'unknown action' });
  });

  test('prototype keys are not routable', () => {
    expect(dispatch(body({ action: 'constructor' }), ctx()).envelope.error.code).toBe('BAD_REQUEST');
    expect(dispatch(body({ action: 'toString' }), ctx()).envelope.error.code).toBe('BAD_REQUEST');
  });

  test('old app version → UPGRADE_REQUIRED', () => {
    expect(dispatch(body({ action: 'health', app: 4 }), ctx()).envelope.error.code).toBe('UPGRADE_REQUIRED');
  });

  test('auth:none routes never call authenticate', () => {
    const authenticate = jest.fn();
    dispatch(body({ action: 'health' }), ctx({ authenticate }));
    expect(authenticate).not.toHaveBeenCalled();
  });

  test('authenticated routes authenticate, then rate-limit, then run the handler', () => {
    const calls = [];
    const user = { user_id: 'u_abc' };
    const routes = { me: { auth: 'required', fn: (d, u) => { calls.push('fn'); return { id: u.user_id, d }; } } };
    const { envelope } = dispatch(body({ action: 'me', auth: { uid: 'u_abc', tok: 'secret' }, data: { x: 1 } }), ctx({
      routes,
      authenticate: (a, optional) => { calls.push(['auth', optional]); return user; },
      rateLimit: u => calls.push(['rl', u.user_id]),
    }));
    expect(calls).toEqual([['auth', false], ['rl', 'u_abc'], 'fn']);
    expect(envelope.data).toEqual({ id: 'u_abc', d: { x: 1 } });
  });

  test('lock routes run inside withLock, others do not', () => {
    const seen = [];
    const routes = {
      w: { auth: 'none', lock: true, fn: () => seen.push('w') },
      r: { auth: 'none', fn: () => seen.push('r') },
    };
    const withLock = jest.fn(fn => { seen.push('lock'); return fn(); });
    dispatch(body({ action: 'w' }), ctx({ routes, withLock }));
    dispatch(body({ action: 'r' }), ctx({ routes, withLock }));
    expect(seen).toEqual(['lock', 'w', 'r']);
  });

  test('array data is treated as an empty object', () => {
    const routes = { x: { auth: 'none', fn: d => ({ got: d }) } };
    expect(dispatch(body({ action: 'x', data: [1, 2] }), ctx({ routes })).envelope.data).toEqual({ got: {} });
  });

  test('ApiError from a handler maps to its code', () => {
    const routes = { x: { auth: 'none', fn: () => { throw new ApiError('NOT_MEMBER', 'no'); } } };
    expect(dispatch(body({ action: 'x' }), ctx({ routes })).envelope.error).toEqual({ code: 'NOT_MEMBER', message: 'no' });
  });

  test('unexpected errors → INTERNAL without leaking details', () => {
    const routes = { x: { auth: 'none', fn: () => { throw new Error('Range A1:B2 secret'); } } };
    const { envelope, log } = dispatch(body({ action: 'x' }), ctx({ routes }));
    expect(envelope.error).toEqual({ code: 'INTERNAL', message: 'internal error' });
    expect(log.internal).toContain('Range');
  });

  test('log never contains the token or data', () => {
    const routes = { x: { auth: 'optional', fn: () => ({}) } };
    const { log } = dispatch(body({
      action: 'x', auth: { uid: 'u_1', tok: 'TOPSECRET' }, data: { lat: 12.34 },
    }), ctx({ routes, authenticate: () => null }));
    const s = JSON.stringify(log);
    expect(s).not.toContain('TOPSECRET');
    expect(s).not.toContain('12.34');
    expect(log.uid).toBe('u_1');
  });
});

describe('ApiError', () => {
  test('rejects unknown codes', () => {
    expect(() => new ApiError('NOPE')).toThrow('unknown error code');
  });
});
