# Fam — Phase-wise Implementation Plan

Related: [REQUIREMENTS.md](REQUIREMENTS.md) · [ARCHITECTURE.md](ARCHITECTURE.md) · [../context.md](../context.md)

Each phase ends with a **working, testable app**. Requirement IDs (e.g. `GRP-01`) refer to REQUIREMENTS.md. Section references (e.g. `§7.2`) refer to ARCHITECTURE.md.

| Phase | Theme | Outcome |
|---|---|---|
| **0** | Foundations | Repo, Firebase, sheet template, Apps Script skeleton deployed, Android skeleton that calls `health` |
| **1** | Core MVP | Create/join groups, background tracking, live map |
| **2** | Places, alerts & safety | Geofence alerts, events feed, FCM push, SOS, check-in, low battery, pause, delete data |
| **3** | History & smart tracking | Timeline with stops/trips, activity-based tracking, drive events, ping, inactive alerts, OEM guide |
| **4** | Privacy & release | E2E encryption, app lock, export, Play Store compliance, localization, performance tuning |

Rule for every phase: **backend first** (handler + validation + test), then the Android repository, then the UI.

---

## Phase 0 — Foundations

**Goal:** everything needed to build features exists and talks end-to-end.

### Tasks
**Accounts & config**
- [ ] Create the Firebase project (Spark). Add the Android app `com.fam.app` (debug + release SHA-1). Download `google-services.json` (gitignored).
- [ ] Enable the Maps SDK for Android. Create an API key restricted to the package + SHA-1. Store it in `local.properties` (gitignored) → `BuildConfig`/manifest placeholder.

**Repo**
- [ ] Create the folder layout from [context.md](../context.md#repository-layout). `git init`. Add a `.gitignore` (Android, `.clasp.json`, `google-services.json`, `local.properties`, keystores).

**Backend (`backend/apps-script/`)**
- [ ] `npm i -g @google/clasp` → `clasp login` → `clasp create --type sheets --title "Fam DB"` (creates the spreadsheet + bound script).
- [ ] `appsscript.json`: `timeZone: "Etc/UTC"`, `runtimeVersion: "V8"`, `webapp: {executeAs: "USER_DEPLOYING", access: "ANYONE_ANONYMOUS"}`, scopes from §5.4.
- [ ] `Store.js`: table helper: `table(name)` → `{headers, rows(), find(pred), append(objs), update(rowIdx, obj)}` that maps header names ↔ columns.
- [ ] `Main.js`: `doPost(e)` → parse → version check → route by `action` → wrap the result in the envelope → `ContentService.createTextOutput(JSON.stringify(res)).setMimeType(JSON)`. Catch all errors → `INTERNAL`.
- [ ] `Setup.js`: `setup()` creates the tabs with the headers from §4.1, writes Config defaults, generates `salt` + `create_code` into Script Properties/Config, protects the tabs, installs the triggers.
- [ ] `health` action.
- [ ] Deploy the web app and note the `/exec` URL + deployment ID in `backend/DEPLOY.md` (URL only, no secrets).
- [ ] Jest setup for the pure-logic modules (`backend/apps-script/test/`).

**Android (`android/`)**
- [ ] New Compose project: min SDK 26, target 35, Kotlin 2.x, version catalog.
- [ ] Dependencies (§6.1). Hilt application class. Room database (empty schema v1). Timber.
- [ ] `FamApi` with Retrofit + kotlinx.serialization. `Envelope<T>` DTO. `ApiResult` sealed class. `ErrorMapper` (error code → typed error).
- [ ] `BuildConfig.DEFAULT_ENDPOINT`.
- [ ] Debug screen: "Test connection" → `health` → shows the API version.

### Key logic — request router
```js
function doPost(e) {
  const started = Date.now();
  let req;
  try { req = JSON.parse(e.postData.contents); } catch (_) { return out(err('BAD_REQUEST', 'invalid json')); }
  try {
    if (req.app && req.app < cfg('app_min_version')) return out(err('UPGRADE_REQUIRED'));
    const h = ROUTES[req.action]; if (!h) return out(err('BAD_REQUEST', 'unknown action'));
    const user = h.auth === 'none' ? null : authenticate(req.auth, h.auth === 'optional');
    rateLimit(user);
    const data = h.fn(req.data || {}, user, req);
    return out({ ok: true, data });
  } catch (ex) {
    return out(ex.code ? err(ex.code, ex.message) : err('INTERNAL'));
  } finally {
    console.log(JSON.stringify({ reqId: req && req.reqId, action: req && req.action, ms: Date.now() - started }));
  }
}
```

### Exit criteria
- `setup()` creates the full schema in an empty spreadsheet.
- The Android debug screen gets `{ok:true}` from `health` on a real device over mobile data.
- `npm test` passes in the backend; `./gradlew test` passes in Android.

---

## Phase 1 — Core MVP: groups, tracking, live map

**Covers:** ONB-01..05, GRP-01..10, TRK-01, 02, 04..09, MAP-01..08, BKD-01, 02, 05, 06, DAT-01..06, SET-01, 03, 04.

### Backend tasks
1. `Auth.js`: `authenticate()`, `hashToken()`, `newToken()`, rate limiting (§3.3).
2. `Users.js`: `createUser(profile)`, `updateProfile`.
3. `Groups.js`: `createGroup`, `joinGroup`, `leaveGroup`, `updateGroup`, `regenerateInvite`, `setRole`, `removeMember`, `deleteGroup` (with the rules in §3.2 and GRP-08).
4. `Locations.js`: `pushLocations` (§5.3), Latest upsert with a cached row index, `vis` computation.
5. `History.js`: `historyTab(dayTs)`, which lazily creates the month file + day tab (stores `hist_YYYYMM` in Script Properties).
6. `State.js`: `getGroupState` (§5.3) with the 5 s cache.
7. `setSharing` (per-group toggle + `paused_until`).
8. Jest tests: invite code generator, validation, `vis` computation, UTC day partitioning, role rules.

### Android tasks
1. **Onboarding:** intro slides → profile (name/avatar, resized to 128 px) → permission flow with rationale screens (ONB-04/05). Store "onboarded" in DataStore.
2. **Secure identity:** `SecretStore` (Keystore AES-GCM). Save `{endpoint, uid, tok}` on create/join.
3. **Create group:** name → `createGroup` (first-time users enter the create code) → Invite screen (big code, QR via ZXing, Share button with the invite string).
4. **Join group:** code field / QR scan (ML Kit) / clipboard detection of `FAM1.` strings → confirmation "Members of *Family* will see your location" → `joinGroup`.
5. **TrackingService (basic):** fixed policy for now: BALANCED 60 s / 25 m while moving, 15-min heartbeat. `PointFilter` (§7.2), `PendingPoint` queue, `flush()`, `UploadWorker`, `BootReceiver`.
6. **StateRepository + map polling:** `getGroupState` every 12 s while the map is visible → Room.
7. **Map screen:** markers with avatar + color ring + freshness (MAP-02), accuracy circle, bottom sheet member list, member detail (address via `Geocoder` off the main thread, Directions intent `google.navigation:` / `geo:`), fit-all / my-location buttons, group switcher.
8. **Group settings:** member list, roles, remove, regenerate invite, leave, delete.
9. **Settings:** profile edit, endpoint view, "Test connection", log export, about.

### Key logic

**Invite code**
```js
const ALPH = 'ABCDEFGHJKMNPQRSTUVWXYZ23456789'; // no 0 O 1 I L
function newInviteCode() {           // retry on collision with active codes
  const b = Utilities.getUuid().replace(/-/g, '');
  let c = ''; for (let i = 0; i < 6; i++) c += ALPH[parseInt(b.substr(i * 2, 2), 16) % ALPH.length];
  return c;
}
```

**Member color:** a palette of 12 colors; pick the first one not used by active members of the group, else `palette[hash(userId) % 12]`.

**Latest row index cache**
```js
function latestRow(uid) {
  const c = CacheService.getScriptCache(); let r = Number(c.get('lr_' + uid));
  const sh = sheet('Latest');
  if (r && sh.getRange(r, 1).getValue() === uid) return r;     // verify
  const ids = sh.getRange(2, 1, Math.max(sh.getLastRow() - 1, 1), 1).getValues().flat();
  const i = ids.indexOf(uid); r = i >= 0 ? i + 2 : 0;
  if (r) c.put('lr_' + uid, String(r), 21600);
  return r;                                                    // 0 → append a new row
}
```

**Freshness (client)**
```kotlin
fun freshness(fixTs: Long, now: Long) = when (now - fixTs) {
    in 0..5.minutes  -> Fresh          // solid ring
    in 5.minutes..60.minutes -> Aging  // faded ring, "12 min ago"
    else -> Stale                      // grey, "Last seen 3 h ago"
}
```

### Tests
- Unit: `PointFilter` (accuracy, distance, heartbeat), invite string codec, freshness, `ErrorMapper`.
- Instrumented: Room DAOs. `TrackingService` with a mock location provider (`setMockMode`).
- Backend: Jest for pure functions. A `runIntegration()` in the script editor creates 3 users / 1 group / 50 points in a test spreadsheet and checks Latest + history rows.

### Exit criteria (demo)
- 3 phones: A creates "Family", B joins by QR, C joins by typing the code.
- All three see each other on the map. Moving one phone ~500 m shows on the others within ~30 s.
- App swiped away + screen off for 1 h → locations still update (Pixel + Samsung).
- Airplane mode while moving, then reconnect → queued points uploaded, history rows present in the day tab.
- Admin removes C → C's app shows "Removed from Family" and C disappears from A's and B's maps.

---

## Phase 2 — Places, alerts & safety

**Covers:** PLC-01..07, ALR-01, 03, 04, SAF-01..03, 05, 06, PRV-01..05, BKD-03.

### Backend tasks
1. `Places.js`: `addPlace` / `updatePlace` / `deletePlace` (soft delete), bump `places_version`, enforce limits + `placesAdminOnly`.
2. `Events.js`: `postEvents` (idempotent by `event_id`, expand to target groups), events included in `getGroupState` by `server_ts`.
3. `Push.js`: `sendToTopic(groupId, data, priority)`, `sendToToken(token, data)`, OAuth token, error logging. A `testPush()` function for manual checks.
4. Server-generated events: JOIN, LEAVE_GROUP, REMOVED.
5. `deleteMyData`: remove the user from Members/Latest/Events, scrub the user's rows from all retained history tabs (chunked), set Users.status = deleted.
6. `Triggers.js` → `nightly()`: retention prune (history tabs/files, Events), purge left/removed members' `vis`, expire invites. Chunk the work and stop at 5 min with a continuation marker in Script Properties.

### Android tasks
1. **Notification channels** (ALR-04) + `Notifier` (event → text, deep link to map/member).
2. **FCM:** `FamMessagingService`: token refresh → `updateProfile{fcmToken}`. Subscribe/unsubscribe group topics on join/leave/startup. `onMessageReceived` → dedupe → notify/sync.
3. **Places UI:** list per group. Editor with a map pin (drag), "use my location", address search (`Geocoder.getFromLocationName`), radius slider with a live circle, icon picker.
4. **GeofenceManager + GeofenceReceiver** (§7.4) incl. debounce (PLC-06) and re-sync triggers.
5. **Alert preferences:** per group → per member × place toggles (PLC-05), stored in Room.
6. **Alerts feed:** list from `EventEntity`, unread badge, mark-as-read on view.
7. **SOS:** hold button (2 s with a progress ring) → full-screen countdown (5 s, vibrate each second) → `postEvents{SOS}` + SOS tracking overlay (5 s / 10 s upload for 30 min) → "SOS active" screen with a Cancel button (posts `SOS_CANCEL`) and a list of who acknowledged.
8. **SOS receiver:** high-importance channel, full-screen intent where permitted (`USE_FULL_SCREEN_INTENT` is restricted on Android 14+, so fall back to heads-up), "I'm on it" action → `SOS_ACK`.
9. **Check-in button** → `CHECKIN` with the address/place name.
10. **Low battery** detection → `LOW_BATTERY` (SAF-06).
11. **Pause sharing** (PRV-01/02): pause sheet with durations. Notification action "Pause 1 h". Scheduled resume via WorkManager at `paused_until`. Others see the "Paused" badge.
12. **Delete my data** with a double confirmation → `deleteMyData` → wipe local DB + secrets → back to onboarding.

### Key logic

**Event fan-out & idempotency (backend)**
```js
function postEvents(data, user) {
  const known = recentEventIds();                       // cached Set of the last ~2k ids
  const myGroups = activeMemberships(user).map(m => m.group_id);
  const stored = [];
  withLock(() => {
    for (const ev of data.events.map(validateEvent)) {
      if (known.has(ev.eventId)) { stored.push(ev.eventId); continue; }
      const targets = (ev.groupIds || myGroups).filter(g => myGroups.includes(g));
      appendEvents(targets.map(g => ({ ...ev, group_id: g, user_id: user.user_id, server_ts: Date.now() })));
      known.add(ev.eventId); stored.push(ev.eventId);
      afterCommit(() => pushForEvent(ev, targets, user));  // push outside the lock
    }
  });
  return { stored };
}
```

**Client notification decision**
```kotlin
fun shouldNotify(e: Event, me: String, prefs: AlertPrefs): Boolean = when {
    e.userId == me -> false
    e.type in setOf(SOS, SOS_ACK, SOS_CANCEL) -> true            // always
    e.type == ARRIVE -> prefs.arrive(e.groupId, e.userId, e.placeId)
    e.type == LEAVE  -> prefs.leave(e.groupId, e.userId, e.placeId)
    e.type in setOf(CHECKIN, LOW_BATTERY, JOIN, LEAVE_GROUP, INACTIVE) -> prefs.groupActivity(e.groupId)
    else -> false
}
// then: if EventDao.markNotified(e.id) returned 1 row → show (dedupe across push + poll)
```

**Retention prune (nightly, chunked)**
```js
function nightly() {
  const cutoff = Date.now() - cfg('retention_days') * DAY;
  forEachHistoryTabOlderThan(cutoff, tab => tab.getParent().deleteSheet(tab));   // whole days
  trashMonthFilesFullyOlderThan(cutoff);
  deleteRowsWhere('Events', r => r.server_ts < cutoff);   // rewrite the sheet with the kept rows in one setValues
  purgeVisForDepartedMembers();                           // rewrite vis in recent tabs, chunked by time budget
  expireInvites();
}
```

### Tests
- Unit: geofence debounce, notification decision, SOS state machine (hold → countdown → active → cancel), pause-until computation.
- Field: create Home (150 m) → walk out and back → notifications on another phone within 3 min. SOS on phone A → B and C ring within 15 s with the app killed.

### Exit criteria
- REQUIREMENTS §10 acceptance items 3, 4, 6, 7 pass.
- No duplicate notifications when both the push and the poll deliver the same event.
- The nightly prune runs in < 5 min on a sheet seeded with 60 days of synthetic data.

---

## Phase 3 — History & smart tracking

**Covers:** HIS-01..04, ALR-02, SAF-07..09, TRK-03 (activity-based), TRK-10, MAP-05 (Ping/History), MAP-09, ONB-06, BKD-04, SET-02.

### Backend tasks
1. `getHistory{groupId, userId, from, to}`: read the 1–2 day tabs, filter by `user_id`, `groupId ∈ vis`, and the time range. Sort by ts. Return compact arrays `[ts,lat,lng,acc,spd,act]`.
2. `ping`: membership + sharing check, rate limit 1 per target per 2 min, set cache `boost_<uid>` (2 min) as a fallback, send `PING` to the target's FCM token.
3. `hourly()` → inactive detection (§5.5).
4. Events DRIVE_START / DRIVE_END pass through `postEvents` (no new backend logic).

### Android tasks
1. **Activity Recognition Transition API** → `ActivityTransitionReceiver` → `TrackingPolicy` state machine (§7.1) with the speed-based fallback. Request parameters per state from the table in §7.1.
2. **Tracking modes** (TRK-10): Precise / Balanced / Battery saver modify the per-state table.
3. **BOOST overlay**: on a `PING` push or when `boostUntil` arrives in an upload response → 2 min at 10 s, immediate upload.
4. **Drive events:** DRIVING for ≥ 2 min → `DRIVE_START`. Leaving DRIVING for ≥ 3 min → `DRIVE_END` with `{distanceM, durationS, maxSpeed}`.
5. **Timeline screen:** member + date picker → `HistoryRepository` (cache days older than today in `HistoryCacheEntity`) → polyline + stop markers + list of stops/trips.
6. **Member detail:** Ping button (shows "Requested… updated 8 s ago") and History shortcut.
7. **Alerts filter** (ALR-02). **Dark map style** (MAP-09).
8. **OEM keep-alive guide** (ONB-06): detect `Build.MANUFACTURER` and show steps + intents (try/catch each, since many OEM intents don't exist on every model).

### Key logic

**Stop & trip detection (client, on the fetched day's points)**
```kotlin
// A stop = cluster of points within 100 m spanning ≥ 5 min.
fun segment(points: List<P>): List<Segment> {
    val out = mutableListOf<Segment>(); var i = 0
    while (i < points.size) {
        var j = i
        val anchor = points[i]
        while (j + 1 < points.size && dist(anchor, points[j + 1]) <= 100.0) j++
        val dur = points[j].ts - points[i].ts
        if (dur >= 5.minutes) {
            out += Stop(center = centroid(points.subList(i, j + 1)), start = points[i].ts, end = points[j].ts)
            i = j + 1
        } else {
            val tripStart = i
            while (i + 1 < points.size && !startsStop(points, i + 1)) i++
            out += Trip(points.subList(tripStart, i + 1),
                        distance = pathLength(points.subList(tripStart, i + 1)),
                        mode = if (maxSpeed(...) > 7.0) DRIVE else WALK)
            i++
        }
    }
    return mergeAdjacentStops(out, mergeWithin = 150.0)   // jitter can split one stop into two
}
// Stop label: matching Place name if inside its radius, else Geocoder address (cached per ~100 m grid cell).
```
Note: stationary heartbeats are not stored in history (TRK-05). A gap > 10 min between two points that are ≤ 100 m apart is therefore treated as a stop covering the gap.

**Inactive detection (backend hourly)**
```js
function hourly() {
  const limit = cfg('inactive_hours') * HOUR, now = Date.now();
  for (const u of activeSharingUsers()) {                    // sharing on somewhere, not paused
    const l = latestOf(u.user_id);
    if (!l || now - l.updated_at < limit) continue;
    if (recentEvent(u.user_id, 'INACTIVE', 24 * HOUR)) continue;
    for (const g of visibleGroups(u)) {
      appendEvent({ type: 'INACTIVE', group_id: g, user_id: u.user_id, payload: { lastSeen: l.updated_at } });
      pushToAdmins(g, { t: 'INACTIVE', title: `${u.name} hasn't updated in ${hours(now - l.updated_at)} h` });
    }
  }
}
```

### Tests
- Unit: TrackingPolicy transitions (including fallback), segment() on recorded fixture days (commute, walk around the mall, stationary at home), drive event thresholds.
- Battery field test: a full day per mode on 2 devices; record % drain against NFR-06.

### Exit criteria
- Timeline for a real commute day shows correct stops (home → office → home) and trips with plausible distances (±10%).
- Ping → fresh location on the requester's map in < 20 s (target app in background).
- Balanced-mode drain ≤ 5%/day on the test devices.

---

## Phase 4 — Privacy hardening & release

**Covers:** PRV-06, 07, HIS-05, NFR-18..20, compliance §7 of REQUIREMENTS.

### Tasks
1. **E2E encryption** (§11): `GroupCrypto` (AES-256-GCM, Keystore-wrapped group keys), invite string carries `k`, upload `enc` per E2E group, encrypted places, UI warning when plaintext is still stored for a non-E2E group. The backend only passes `enc` through.
2. **App lock** (BiometricPrompt with device-credential fallback).
3. **Export history** (GPX/CSV via the Storage Access Framework, own data only).
4. **Transfer to new phone**: the old phone shows a QR with `{endpoint, uid, tok}` (encrypted with a one-time PIN). The new phone scans it, enters the PIN, then the backend rotates the token (`rotateToken` action).
5. **Accessibility pass** (TalkBack labels, contrast, 200% font), **localization** (Hindi), large-touch-target review.
6. **Performance:** baseline profiles, R8 full mode, map marker bitmap caching, network payload compaction (arrays instead of objects in `getGroupState`).
7. **Play Store readiness:** prominent disclosure screen (before the background permission), privacy policy (host as a public Google Doc or a GitHub Pages page), Data safety form, background location declaration + demo video, foreground service declaration, content rating, signed AAB, closed testing track.
8. **Backend hardening:** protected ranges, `validateSchema()` in nightly, Config-driven limits, deployment runbook in `backend/DEPLOY.md`.

### Exit criteria
- In an E2E group, the sheet contains no plaintext coordinates or place names (manual inspection).
- All REQUIREMENTS §10 acceptance criteria pass on 3+ devices including one aggressive-OEM phone.
- Closed testing build accepted by Play Console pre-launch report (no crashes, no policy blockers).

---

## Cross-phase checklist (every PR)
- [ ] Requirement IDs referenced in the PR description
- [ ] Backend: validation for every new input, test for every pure function, no coordinates/tokens in logs
- [ ] Android: works offline (Room-first), no network on the main thread, strings in resources
- [ ] New permission? → rationale screen + denied-state UX
- [ ] Docs updated (ARCHITECTURE schema/API tables, context.md "Current status")
