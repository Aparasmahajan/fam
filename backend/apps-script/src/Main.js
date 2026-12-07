/**
 * Web app entry point and request router (ARCHITECTURE §5.1, PHASES Phase 0).
 *
 * Request:  {v, action, reqId, app, auth{uid,tok}, data}
 * Response: {ok, v, serverTime, data | error{code,message}}   (always HTTP 200)
 */

/**
 * Route table. auth: 'none' | 'optional' | 'required'.
 * Later phases add handlers here (createGroup, joinGroup, pushLocations, ...).
 */
const ROUTES = {
  health: { auth: 'none', fn: handleHealth },
};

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
 * ctx = {routes, cfg(key), now(), authenticate(auth, optional), rateLimit(user)}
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
    const result = route.fn(data, user, req, ctx);
    return finish(okEnvelope(result, ctx.now()));
  } catch (ex) {
    if (ex instanceof ApiError) return finish(errEnvelope(ex.code, ex.message, ctx.now()));
    log.internal = String(ex && ex.message || ex).slice(0, 200);
    return finish(errEnvelope('INTERNAL', 'internal error', ctx.now()));
  }
}

/** Real Apps Script context. Auth/rate limiting arrive in Phase 1 (Auth.js). */
function liveContext() {
  return {
    routes: ROUTES,
    cfg: cfg,
    now: () => Date.now(),
    authenticate: (auth, optional) => {
      if (typeof authenticate === 'function') return authenticate(auth, optional);
      throw new ApiError('INTERNAL', 'auth not implemented');
    },
    rateLimit: user => { if (typeof rateLimit === 'function') rateLimit(user); },
  };
}

function doPost(e) {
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
  module.exports = { ROUTES, dispatch, okEnvelope, errEnvelope, handleHealth };
}
