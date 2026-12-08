/**
 * Web app entry point and request router (ARCHITECTURE §5.1, PHASES Phase 0).
 *
 * Request:  {v, action, reqId, app, auth{uid,tok}, data}
 * Response: {ok, v, serverTime, data | error{code,message}}   (always HTTP 200)
 */

/**
 * Route table. auth: 'none' | 'optional' | 'required'. lock: run inside the script lock (all writes).
 * A function, not a constant: Apps Script loads files in no guaranteed order, so the handlers
 * (defined in other files) may not exist yet while this file is being loaded.
 */
function routes() {
  return {
    health: { auth: 'none', fn: handleHealth },
    createGroup: { auth: 'optional', lock: true, fn: handleCreateGroup },
    joinGroup: { auth: 'optional', lock: true, fn: handleJoinGroup },
    leaveGroup: { auth: 'required', lock: true, fn: handleLeaveGroup },
    updateGroup: { auth: 'required', lock: true, fn: handleUpdateGroup },
    regenerateInvite: { auth: 'required', lock: true, fn: handleRegenerateInvite },
    setRole: { auth: 'required', lock: true, fn: handleSetRole },
    removeMember: { auth: 'required', lock: true, fn: handleRemoveMember },
    deleteGroup: { auth: 'required', lock: true, fn: handleDeleteGroup },
    updateProfile: { auth: 'required', lock: true, fn: handleUpdateProfile },
    setSharing: { auth: 'required', lock: true, fn: handleSetSharing },
    pushLocations: { auth: 'required', lock: true, fn: handlePushLocations },
    getGroupState: { auth: 'required', fn: handleGetGroupState },
  };
}

function handleHealth(_data, _user, _req, ctx) {
  return { apiVersion: API_VERSION, appMinVersion: ctx.cfg('app_min_version') };
}

function okEnvelope(data, now) {
  return { ok: true, v: API_VERSION, serverTime: now, data: data === undefined ? {} : data };
}

function errEnvelope(code, message, now) {
  return { ok: false, v: API_VERSION, serverTime: now, error: { code, message: message || code } };
}

/**
 * Pure routing core, so it can be unit-tested without Apps Script.
 * ctx = {routes, cfg(key), now(), authenticate(auth, optional), rateLimit(user), withLock(fn)}
 * Returns {envelope, log}. `log` never contains coordinates or tokens.
 */
function dispatch(body, ctx) {
  const started = ctx.now();
  let req = null;
  const log = { reqId: null, action: null, uid: null, ok: false, code: null, ms: 0 };
  const finish = env => {
    log.ok = env.ok;
    log.code = env.ok ? null : env.error.code;
    log.ms = ctx.now() - started;
    return { envelope: env, log };
  };

  try {
    req = JSON.parse(body);
  } catch (_) {
    return finish(errEnvelope('BAD_REQUEST', 'invalid json', ctx.now()));
  }
  if (!req || typeof req !== 'object' || Array.isArray(req)) {
    return finish(errEnvelope('BAD_REQUEST', 'body must be an object', ctx.now()));
  }
  log.reqId = typeof req.reqId === 'string' ? req.reqId.slice(0, 64) : null;
  log.action = typeof req.action === 'string' ? req.action.slice(0, 40) : null;
  log.uid = req.auth && typeof req.auth.uid === 'string' ? req.auth.uid.slice(0, 20) : null;

  try {
    const route = Object.prototype.hasOwnProperty.call(ctx.routes, req.action) ? ctx.routes[req.action] : null;
    if (!route) throw new ApiError('BAD_REQUEST', 'unknown action');
    if (typeof req.app === 'number' && req.app < ctx.cfg('app_min_version')) {
      throw new ApiError('UPGRADE_REQUIRED');
    }
    let user = null;
    if (route.auth !== 'none') {
      user = ctx.authenticate(req.auth, route.auth === 'optional');
      if (user) ctx.rateLimit(user);
    }
    const data = (req.data && typeof req.data === 'object' && !Array.isArray(req.data)) ? req.data : {};
    const run = () => route.fn(data, user, req, ctx);
    const result = route.lock ? ctx.withLock(run) : run();
    return finish(okEnvelope(result, ctx.now()));
  } catch (ex) {
    if (ex instanceof ApiError) return finish(errEnvelope(ex.code, ex.message, ctx.now()));
    log.internal = String(ex && ex.message || ex).slice(0, 200);
    return finish(errEnvelope('INTERNAL', 'internal error', ctx.now()));
  }
}

const LOCK_WAIT_MS = 10000;

/** Runs fn while holding the script lock; LOCK_TIMEOUT (retryable) if it can't be had in 10 s. */
function withScriptLock(fn) {
  const lock = LockService.getScriptLock();
  if (!lock.tryLock(LOCK_WAIT_MS)) throw new ApiError('LOCK_TIMEOUT');
  try {
    return fn();
  } finally {
    lock.releaseLock();
  }
}

/** Real Apps Script context. */
function liveContext() {
  const ctx = {
    routes: routes(),
    cfg: cfg,
    now: () => Date.now(),
    authenticate: (auth, optional) => authenticate(auth, optional, ctx.now()),
    rateLimit: user => rateLimit(user, ctx.now()),
    withLock: withScriptLock,
  };
  return ctx;
}

function doPost(e) {
  resetTableCache();
  const body = e && e.postData ? e.postData.contents : '';
  const res = dispatch(body, liveContext());
  console.log(JSON.stringify(res.log));
  return ContentService.createTextOutput(JSON.stringify(res.envelope))
    .setMimeType(ContentService.MimeType.JSON);
}

/** GET is not part of the API; answer so a browser visit confirms the deployment is live. */
function doGet() {
  return ContentService.createTextOutput(JSON.stringify(
    errEnvelope('BAD_REQUEST', 'use POST', Date.now()))).setMimeType(ContentService.MimeType.JSON);
}

if (typeof module !== 'undefined') {
  module.exports = { dispatch, okEnvelope, errEnvelope, handleHealth };
}
