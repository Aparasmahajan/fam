# Fam — Architecture

Related: [REQUIREMENTS.md](REQUIREMENTS.md) · [PHASES.md](PHASES.md) · [../context.md](../context.md)

---

## 1. Architecture at a glance

**Constraint:** no server that we host or pay for. Google products act as the backend:

| Concern | Provided by |
|---|---|
| Database | **Google Sheets** (main spreadsheet + one history spreadsheet per month) |
| API / business logic | **Google Apps Script web app** (`doPost`), runs as the sheet owner |
| Push notifications | **Firebase Cloud Messaging (HTTP v1)**, called from Apps Script |
| Scheduled jobs | **Apps Script time-driven triggers** |
| Maps | Google Maps SDK for Android (Maps Compose) |
| Reverse geocoding | Android `Geocoder` (on device) |

```
┌──────────────────────────── Android app (each member) ─────────────────────────────┐
│                                                                                    │
│  UI (Jetpack Compose) ──▶ ViewModels ──▶ Repositories ──▶ Room DB (source of truth)│
│                                              │                                     │
│                                              ├──▶ SyncEngine ──▶ ApiClient (Retrofit)
│                                              │                         │           │
│  TrackingService (foreground, type=location) │                         │           │
│   ├─ FusedLocationProviderClient             │                         │           │
│   ├─ ActivityTransition receiver ─▶ TrackingPolicy (state machine)     │           │
│   └─ point filter ─▶ PendingPoint queue ─────┘                         │           │
│  GeofenceManager + GeofenceReceiver ─▶ post ARRIVE/LEAVE event         │           │
│  FamMessagingService (FCM) ─▶ notifications / ping / sync              │           │
│  WorkManager: UploadWorker (retry), SyncWorker (15 min)                │           │
└────────────────────────────────────────────────────────────────────────┼───────────┘
                                                                         │ HTTPS POST JSON
                                                                         ▼
                        ┌─────────────────────────────────────────────────────────┐
                        │ Google Apps Script web app  (execute as: owner,         │
                        │                              access: anyone)            │
                        │  Router ─▶ Auth ─▶ Validate ─▶ Handlers ─▶ Store         │
                        │  CacheService (group state 5 s, rate limits, row index) │
                        │  LockService (serialize writes)                         │
                        │  Push ─────────────▶ FCM HTTP v1 (topic / token)        │
                        │  Triggers: nightly prune · hourly inactive check         │
                        └───────────────┬────────────────────────┬────────────────┘
                                        ▼                        ▼
                 ┌───────────────────────────────┐   ┌──────────────────────────────┐
                 │ Main spreadsheet "Fam DB"     │   │ History spreadsheets          │
                 │ Users · Groups · Members ·    │   │ "Fam History 2026-11"         │
                 │ Latest · Places · Events ·    │   │  one tab per UTC day: D01…D31 │
                 │ Config                        │   │  (one file per month)         │
                 └───────────────────────────────┘   └──────────────────────────────┘
```

### 1.1 Key design decisions

| # | Decision | Why |
|---|---|---|
| D1 | Apps Script as the API instead of calling the Sheets API directly from the app | The sheet stays private to the owner; members need no Google account; server-side validation, locking, push and cron are possible; no keys inside the APK. |
| D2 | **User-level** location rows (Latest/History keyed by `user_id`), with a `vis` (visible-to-groups) column | One upload serves every group the user is in; per-group pause works by filtering on `vis`. |
| D3 | Separate `Latest` tab (one row per user, updated in place) | The map poll reads ~100 rows instead of the whole history. |
| D4 | History in **monthly spreadsheets, daily tabs** | Each file has its own 10M-cell budget; history reads touch 1–2 small tabs; retention = delete tabs/files. |
| D5 | Offline-first client (Room is the source of truth for the UI) | Instant UI, tolerates Apps Script latency and network loss. |
| D6 | Geofences evaluated **on the moving person's device** | Android geofencing is battery-efficient and works offline; the backend does no geometry. |
| D7 | Push carries **no coordinates**, only "something happened, sync" + display text | Minimizes data exposed to FCM; the app fetches details over the authenticated API. |
| D8 | Polling for the live map, FCM only for urgent events | No server can hold sockets; polling every 10–15 s while the map is visible is cheap at family scale. |
| D9 | Multi-endpoint client: every group record stores its endpoint URL | Anyone can self-host their own sheet; invites carry the endpoint. |

---

## 2. Deployment model

```
Sheet owner (one-time, ~10 min):
  1. Create Firebase project (Spark/free) → add Android app → download google-services.json (for app build)
  2. Copy template spreadsheet "Fam DB"
  3. clasp push the Apps Script project; set its GCP project = the Firebase project number
  4. Run setup() once → creates tabs/headers, salt, Config defaults, triggers
  5. Deploy → Web app → Execute as: Me · Who has access: Anyone → copy /exec URL
  6. Put URL in app BuildConfig.DEFAULT_ENDPOINT (or share via invite string)
```

- **Default deployment**: the developer's own sheet (URL baked into the build). Good for one family/friend circle.
- **Self-hosted deployment**: someone else deploys their own copy. Their invite string contains their endpoint, so the same APK works.
- **Versioning**: always deploy a **new version** of the same deployment ID (`clasp deploy -i <deploymentId>`) so the `/exec` URL never changes.

---

## 3. Identity & security model

### 3.1 Identity
- A **user** is a device-level identity **per endpoint**: `user_id` (`u_` + 12 random chars) + secret `token` (32 random bytes, base64url).
- The token is returned **once** (at registration). The sheet stores `token_hash = SHA-256(salt + token)` (`Utilities.computeDigest`).
- The device stores the token in Keystore-backed encrypted storage (AES-GCM key in Android Keystore, ciphertext in DataStore), excluded from backups.
- Reinstall / new phone = new user (re-join via invite). Phase 4: "transfer to new phone" by QR.

### 3.2 Who may do what
| Action | Rule |
|---|---|
| `register` | Only as part of `joinGroup` (valid invite) or `createGroup` with the owner's **create code** (Config `create_code`). Prevents strangers who find the URL from creating accounts. |
| `createGroup` (existing user) | User is a member of ≥ 1 group on this endpoint, **or** supplies the create code. |
| Read group state / history / places | Caller is an active member of that group. |
| Admin actions (rename, remove, roles, regenerate invite, delete group) | Caller role = `admin` in that group. |
| Places create/edit | Member (or admin-only if group setting `places_admin_only`). |
| See a user's location in group G | Membership(user, G).sharing = `on` **and** user not globally paused **and** `G ∈ point.vis`. |

### 3.3 Request hardening
- Every request: `auth.uid` + `auth.tok` → hash → compare (constant time) with `Users.token_hash`.
- Rate limit: `CacheService` counter `rl_<uid>_<minute>` ≤ 30/min → `RATE_LIMITED`.
- Join brute-force: one counter for all callers, `jf_<hour>` ≤ 50 wrong invite codes per hour (a per-code counter wouldn't stop someone trying many codes). Wrong create codes: `cf_<hour>` ≤ 20 per hour.
- Auth records are cached 5 min (`au_<uid>`, invalidated on any change to the user). `Users.last_seen` is written at most every 5 min per user.
- Payload validation: types, ranges (lat −90..90, lng −180..180, acc 0..5000), string lengths, max batch 200 points, `ts` within [now − 7 d, now + 5 min].
- Sheet tabs protected (owner-only edit) to prevent accidental manual changes.

---

## 4. Data model — Google Sheet schema

Conventions: row 1 = headers; code accesses columns **by header name** (a header→index map), so columns can be added without breaking anything. Timestamps are UTC epoch ms numbers. Booleans are `TRUE`/`FALSE`. Strings are written with a leading apostrophe (`Store.toCell`) so Sheets keeps them as text: otherwise names, phone numbers or invite codes such as `0123`, `+91…`, `TRUE` or `1/2` would turn into numbers, booleans or dates. Reads of `Users` skip the `avatar` column unless avatars are needed.

### 4.1 Main spreadsheet "Fam DB"

**Users**
| Column | Type | Notes |
|---|---|---|
| user_id | string | `u_xxxxxxxxxxxx` (PK) |
| name | string | 1–30 chars |
| avatar | string | base64 JPEG 128×128, ≤ 30 KB (a cell holds ≤ 50k chars) |
| avatar_hash | string | short hash; clients re-download the avatar only when it changes |
| phone | string | optional |
| token_hash | string | SHA-256 hex |
| fcm_token | string | latest device FCM token |
| paused_until | number | 0 = not paused; `9e15` = indefinitely |
| app_version | number | versionCode |
| created_at | number | |
| last_seen | number | last authenticated request |
| status | string | `active` / `deleted` |

**Groups**
| Column | Type | Notes |
|---|---|---|
| group_id | string | `g_xxxxxxxxxx` (PK). Also the FCM topic name. |
| name | string | |
| invite_code | string | 6 chars |
| invite_expires | number | |
| created_by | string | user_id |
| created_at | number | |
| places_version | number | incremented on any place change |
| settings | JSON string | `{"placesAdminOnly":false,"e2e":false,"maxMembers":20}` |
| status | string | `active` / `deleted` |

**Members** (user ↔ group)
| Column | Type | Notes |
|---|---|---|
| group_id | string | |
| user_id | string | |
| role | string | `admin` / `member` |
| sharing | boolean | per-group sharing toggle |
| color | string | hex color from a 12-color palette, unique within the group where possible |
| joined_at | number | |
| status | string | `active` / `left` / `removed` |

**Latest** (one row per user)
| Column | Type | Notes |
|---|---|---|
| user_id | string | PK |
| ts | number | fix time |
| lat, lng | number | 6 decimals; empty in E2E-only mode |
| acc | number | m |
| spd | number | m/s |
| brg | number | degrees |
| alt | number | optional |
| bat | number | 0–100 |
| chg | boolean | charging |
| act | string | STILL / WALKING / RUNNING / CYCLING / DRIVING / UNKNOWN |
| net | string | WIFI / CELL / NONE |
| vis | string | comma-separated group_ids allowed to see this point |
| enc | string | JSON `{group_id: base64(nonce‖ciphertext)}` (E2E, Phase 4) |
| updated_at | number | server receive time (used for "stale"/inactive detection) |

**Places**
| Column | Type | Notes |
|---|---|---|
| place_id | string | `p_xxxxxxxxxx` |
| group_id | string | |
| name | string | |
| icon | string | home / school / work / gym / other |
| lat, lng | number | |
| radius_m | number | 100–1000 |
| created_by | string | |
| updated_at | number | |
| status | string | `active` / `deleted` |

**Events** (append-only, pruned)
| Column | Type | Notes |
|---|---|---|
| event_id | string | `e_xxxxxxxxxx` (client-generated, used for dedupe/idempotency) |
| group_id | string | one row per target group |
| user_id | string | actor |
| type | string | ARRIVE, LEAVE, SOS, SOS_CANCEL, SOS_ACK, CHECKIN, LOW_BATTERY, JOIN, LEAVE_GROUP, REMOVED, INACTIVE, DRIVE_START, DRIVE_END, PING |
| place_id | string | for ARRIVE/LEAVE |
| ts | number | when it happened (device time) |
| server_ts | number | when stored; clients poll with `since = server_ts` |
| payload | JSON string | e.g. `{"address":"...","bat":12,"distanceM":5400}` |

**Config** (key/value; owner-editable)
| key | default | meaning |
|---|---|---|
| api_version | 1 | |
| app_min_version | 1 | clients below this show "Update required" |
| retention_days | 30 | History + Events |
| max_groups_per_user | 10 | |
| max_members_per_group | 20 | |
| max_places_per_group | 30 | |
| inactive_hours | 6 | SAF-08 |
| create_code | (random) | needed to create a group without an existing membership |
| history_folder_id | (blank) | Drive folder for history files (blank = root). Not used yet: moving files needs the full Drive scope. |
| fcm_project_id | | Firebase project id |

Script Properties (not visible in the sheet): `salt`, `hist_<YYYYMM>` → spreadsheet id.

### 4.2 History spreadsheets "Fam History YYYY-MM"

- One file per UTC month, created lazily on the first write for that month.
- One tab per UTC day: `D01` … `D31`, created lazily.
- Columns: `user_id, ts, lat, lng, acc, spd, brg, bat, act, vis, enc` (11 columns).
- **Only movement points** (≥ 25 m from the previous history point) go to History. Heartbeats update Latest only.

**Capacity check (design envelope: 100 active users):** ~200 movement points/user/day → 20,000 rows × 11 cols = 220k cells/day → ~6.8M cells/month **per monthly file**. That is under the 10M limit, and each file only ever holds one month. At family scale (10 users) it's ~0.7M per file.

**Reading:** a viewer's local day spans at most 2 UTC days, so `getHistory` reads at most 2 tabs and filters by `user_id` and `vis`.

### 4.3 Local database (Room)

| Entity | Purpose |
|---|---|
| `EndpointEntity` | url, user_id, encrypted token ref, create_code (if any) |
| `GroupEntity` | group_id, endpoint_url, name, my_role, my_sharing, places_version, e2e, last_event_server_ts |
| `MemberEntity` | group_id, user_id, name, color, role, sharing, avatar_hash, phone |
| `LatestLocationEntity` | **(group_id, user_id)**, ts, lat, lng, acc, spd, brg, bat, chg, act, updated_at. Keyed per group: a user can be visible in one group and hidden in another, so one group's data must never show on another group's map. |
| `AvatarEntity` | user_id, hash, bytes |
| `PendingPointEntity` | id (auto), ts, lat, lng, acc, spd, brg, alt, bat, chg, act, net, for_history (bool), endpoint_url |
| `PlaceEntity` | place_id, group_id, name, icon, lat, lng, radius_m |
| `EventEntity` | event_id, group_id, user_id, type, place_id, ts, server_ts, payload, read, notified |
| `PendingEventEntity` | outgoing events not yet acknowledged by the server |
| `GeofenceStateEntity` | place_id, last_transition, last_transition_ts (debounce) |

Phase 1 ships endpoints, groups, members, latest, places, avatars and pending points (DB v2; v1 from Phase 0 never held data, so v1 → v2 is a destructive rebuild). The other entities arrive with real migrations in later phases. Member paused/sharing flags live on `MemberEntity`.
| `HistoryCacheEntity` | user_id, day, points JSON, fetched_at (cache for the timeline) |
| `AlertPrefEntity` | group_id, user_id, place_id, arrive, leave |

---

## 5. API contract (Apps Script web app)

### 5.1 Transport
- `POST <endpoint>/exec` with body = JSON (`Content-Type: application/json`).
- Apps Script replies with **HTTP 302** to `script.googleusercontent.com`. OkHttp follows it automatically (as a GET, which is what Apps Script expects). Don't disable redirects.
- Apps Script cannot set HTTP status codes, so **errors are always in the body** with HTTP 200.

```jsonc
// Request envelope
{
  "v": 1,                       // API version
  "action": "pushLocations",
  "reqId": "6f1c…",             // UUID, for logs + idempotency
  "app": 12,                    // app versionCode
  "auth": { "uid": "u_…", "tok": "…" },   // omitted for register-via-join/create
  "data": { … }
}

// Success
{ "ok": true, "v": 1, "serverTime": 1764230400000, "data": { … } }

// Error
{ "ok": false, "v": 1, "serverTime": …, "error": { "code": "NOT_MEMBER", "message": "…" } }
```

**Error codes:** `BAD_REQUEST`, `AUTH_INVALID`, `NOT_MEMBER`, `FORBIDDEN`, `NOT_FOUND`, `INVITE_INVALID`, `INVITE_EXPIRED`, `GROUP_FULL`, `LIMIT_REACHED`, `RATE_LIMITED`, `LOCK_TIMEOUT` (retryable), `UPGRADE_REQUIRED`, `INTERNAL` (retryable).

### 5.2 Actions

| Action | Auth | data (in) | data (out) |
|---|---|---|---|
| `createGroup` | optional | `{name, createCode?, profile?:{name,avatar,phone}}` | `{user?:{uid,tok}, group, inviteCode, inviteExpires}` |
| `joinGroup` | optional | `{code, profile?}` | `{user?:{uid,tok}, group, members, latest, places, placesVersion}` (joining again is a no-op with the same shape) |
| `leaveGroup` | ✓ | `{groupId}` | `{}` |
| `updateGroup` | admin | `{groupId, name?, settings?}` | `{group}` |
| `regenerateInvite` | admin | `{groupId}` | `{inviteCode, inviteExpires}` |
| `setRole` / `removeMember` | admin | `{groupId, userId, role?}` | `{}` |
| `deleteGroup` | admin | `{groupId}` | `{}` |
| `updateProfile` | ✓ | `{name?, avatar?, phone?, fcmToken?}` | `{avatarHash}` |
| `setSharing` | ✓ | `{groupId?, sharing?, pausedUntil?}` | `{}`. Sharing off removes the group from the stored Latest `vis` at once. Sharing on takes effect with the next upload (the client sends a fresh point), so a point taken while sharing was off is never shown. `pausedUntil`: 0 = resume, `9e15` = until resumed. |
| `pushLocations` | ✓ | `{points:[{ts,lat,lng,acc,spd,brg,alt,bat,chg,act,net,h}], enc?}` (`h` = goes to history; ≤ 200 points) | `{accepted, dropped, latestTs, paused?, boostUntil?}`. On `ok` the client deletes every point it sent: invalid points are dropped for good, and a paused user's points are never stored. |
| `getGroupState` | ✓ | `{groupId, sinceEvent, placesVersion, avatarHashes?}` | `{group (+myRole), members[], latest[], events[], places?, placesVersion, avatars?}`. `members[]` = `{userId, name, role, color, sharing, paused, avatarHash, phone, joinedAt, lastSeen}`. `avatars` = at most 5 per response, for members whose hash differs from `avatarHashes`. |
| `getHistory` | ✓ | `{groupId, userId, from, to}` | `{points[]}` |
| `addPlace` / `updatePlace` / `deletePlace` | ✓ | place fields | `{place, placesVersion}` |
| `postEvents` | ✓ | `{events:[{eventId,type,ts,placeId?,groupIds?,payload}]}` | `{stored:[eventId]}` (idempotent) |
| `ping` | ✓ | `{groupId, userId}` | `{sent:true}` |
| `deleteMyData` | ✓ | `{}` | `{}` |
| `health` | none | `{}` | `{apiVersion, appMinVersion}` |

### 5.3 Core handler logic

Every action that writes runs entirely inside `LockService.getScriptLock()` (route flag `lock` in `Main.routes()`), so read-then-write is safe and two requests never create the same row, file or tab. Only `getGroupState` and `health` run without the lock. Any member (not only admins) sees the group's invite code and can share it; only admins can regenerate it.

**`pushLocations`**
```
user = auth(req)
points = validate(req.data.points)              // drop invalid points, cap at 200
if user.paused_until > now: return {accepted:0} // a paused user's points are never stored
vis = activeMemberships(user).filter(m => m.sharing).map(m => m.group_id)
newest = max_by_ts(points)
lock = LockService.getScriptLock(); lock.waitLock(10000)  // else LOCK_TIMEOUT
try:
  for (day, rows) in groupByUtcDay(points.filter(p => p.h)):
     historyTab(day).appendRows(rows + vis)    // one setValues per day
  row = latestRowIndex(user.user_id)            // cached index, verified
  if !row or newest.ts > Latest[row].ts:
     upsert Latest row with newest, vis, updated_at = now
  Users.last_seen = now
finally: lock.releaseLock()
for g in vis: cache.remove("gs_" + g)          // invalidate group state cache
boost = cache.get("boost_" + user.user_id)     // set by a ping (fallback when FCM fails)
return {accepted: points.length, latestTs: newest.ts, boostUntil: boost}
```

**`getGroupState`**
```
user = auth(req); requireMember(user, groupId)
state = cache.get("gs_" + groupId)             // 5 s TTL: absorbs many viewers polling
if !state:
   members = Members(groupId, active) ⋈ Users
   latest  = Latest rows for those users where groupId ∈ vis
             and membership.sharing and user.paused_until < now
   state = {group, members (without avatars), latest, pausedUserIds}
   cache.put("gs_" + groupId, state, 5)
events = Events where group_id == groupId and server_ts > sinceEvent (limit 200)
places = (placesVersion != group.places_version) ? Places(groupId) : null
avatars = for members whose avatar_hash differs from req.avatarHashes
return {...state, events, places, placesVersion, avatars}
```

**`joinGroup`**
```
g = Groups.find(invite_code == code, status active)
if !g: failCounter(code)++; INVITE_INVALID
if g.invite_expires < now: INVITE_EXPIRED
if activeMembers(g) >= max: GROUP_FULL
user = auth(req) if present else createUser(profile)   // returns raw token once
upsert Members(g, user, role=member, sharing=true, color=nextFreeColor(g))
store Event JOIN; push topic g "Asha joined Family"
return {user?, group, members, places}
```

**`postEvents`** — idempotent by `event_id`: skip ids already present (checked against a cached recent-id set). The server expands `groupIds` (default = all of the user's groups with sharing on) into one row per group, then pushes:
- `SOS` → high-priority notification to topics of all target groups + direct tokens.
- `ARRIVE`/`LEAVE`/`CHECKIN`/`LOW_BATTERY`/`DRIVE_*` → normal-priority data message to the group topic. Receivers filter with their local alert prefs.

### 5.4 Push (FCM HTTP v1 from Apps Script)

- Link the Apps Script project to the **same GCP project as Firebase** (Project Settings → GCP project number).
- `appsscript.json` scopes: `spreadsheets`, `script.external_request`, `script.scriptapp`, `firebase.messaging`, `drive.file` (to create history files).
- Token: `ScriptApp.getOAuthToken()`. Fallback if that doesn't carry the FCM scope in your setup: sign a service-account JWT with `Utilities.computeRsaSha256Signature`, with the key stored in Script Properties (never in the APK).
- `POST https://fcm.googleapis.com/v1/projects/<id>/messages:send`

```jsonc
{ "message": {
    "topic": "g_ab12cd34ef",
    "android": { "priority": "HIGH", "ttl": "300s" },
    "data": { "t": "SOS", "g": "g_ab12cd34ef", "u": "u_…", "e": "e_…", "title": "SOS from Rahul", "body": "Tap to see location" }
}}
```

- Always **data messages** (not notification messages), so the app controls channels, filtering and dedupe.
- Clients subscribe to topic `group_id` on join and unsubscribe on leave.
- A `PING` goes to a single `fcm_token`. The receiver starts a 2-min boost and uploads immediately.

### 5.5 Scheduled triggers

| Trigger | Schedule | Work |
|---|---|---|
| `nightly()` | daily 03:00 UTC | delete history tabs/files older than `retention_days`; delete Events older than retention; hard-delete `left`/`removed` members after 24 h and purge their `vis` entries; expire invites; validate sheet structure |
| `hourly()` | every hour | inactive check: sharing on, not paused, `updated_at` older than `inactive_hours`, no INACTIVE event in the last 24 h → Event INACTIVE + push to admins |

---

## 6. Android client architecture

### 6.1 Stack
Kotlin 2.x · Jetpack Compose (Material 3) · Navigation Compose · Hilt · Room · DataStore · Retrofit + OkHttp + kotlinx.serialization · Play Services Location · Maps Compose · Firebase Messaging · WorkManager · ML Kit **Google code scanner** (QR scanning runs inside Play services, so the app needs no camera permission) · ZXing core (QR generation) · Timber. Avatars are small JPEG bytes in Room, decoded directly (no Coil).

### 6.2 Project layout (single `app` module for v1)

```
android/app/src/main/java/com/fam/app/
├── FamApp.kt                     # @HiltAndroidApp, notification channels, WorkManager init
├── di/                           # NetworkModule, DbModule, LocationModule
├── core/
│   ├── network/                  # FamApi (Retrofit), Envelope DTOs, ApiResult, ErrorMapper
│   ├── db/                       # FamDatabase, DAOs, entities (see §4.3)
│   ├── secure/                   # SecretStore (Keystore AES-GCM + DataStore)
│   ├── prefs/                    # SettingsStore (DataStore): tracking mode, units, theme…
│   ├── location/                 # LocationSource, ActivityTracker, TrackingPolicy, PointFilter
│   ├── geofence/                 # GeofenceManager, GeofenceReceiver
│   ├── crypto/                   # GroupCrypto (Phase 4)
│   └── util/                     # Clock, Ids, Geo (haversine), Battery, Network
├── data/
│   ├── GroupRepository.kt        # create/join/leave/admin ops
│   ├── LocationRepository.kt     # enqueue points, upload, latest
│   ├── StateRepository.kt        # getGroupState → Room
│   ├── PlaceRepository.kt
│   ├── EventRepository.kt        # incoming events + outgoing PendingEvents
│   ├── HistoryRepository.kt      # getHistory + stop/trip detection
│   └── ProfileRepository.kt
├── service/
│   ├── TrackingService.kt        # foreground service (type=location)
│   ├── BootReceiver.kt           # BOOT_COMPLETED, MY_PACKAGE_REPLACED
│   ├── ActivityTransitionReceiver.kt
│   └── FamMessagingService.kt    # FCM: SOS / events / ping / token refresh
├── work/
│   ├── UploadWorker.kt           # drains PendingPoint + PendingEvent (network constraint, backoff)
│   └── SyncWorker.kt             # periodic 15 min: state + events + geofence resync
├── notify/                       # Notifier, channels, event → notification text
└── ui/
    ├── theme/  navigation/  components/
    ├── onboarding/   # intro, profile, permission flow, OEM guide
    ├── groups/       # create, join (code/QR/paste), invite share, group settings
    ├── map/          # MapScreen, MemberSheet, MemberDetail
    ├── timeline/     # TimelineScreen (Phase 3)
    ├── places/       # list, editor (map pin + radius)
    ├── alerts/       # feed
    ├── sos/          # hold button, countdown, active SOS
    └── settings/
```

### 6.3 Layering rules
- UI observes `Flow`s from Room via ViewModels. **The UI never waits on the network to render.**
- Repositories are the only code that touches the API. They write results into Room.
- `TrackingService` and receivers never call Retrofit directly. They enqueue into Room and trigger `LocationRepository.flush()` (in a coroutine), which falls back to `UploadWorker` on failure.
- All time comes from an injectable `Clock`. All IDs come from `Ids` (testable).

### 6.4 Main screens & navigation

```
Onboarding (first run) ─▶ Create/Join ─▶ Main
Main (bottom nav): Map · Timeline · Places · Alerts       (top bar: group switcher, settings)
Map ─▶ MemberDetail (sheet) ─▶ Timeline(member) | Directions intent | Call intent | Ping
Map ─▶ SOS countdown ─▶ SOS active
Settings ─▶ Profile · Sharing/Pause · Tracking mode · Groups ─▶ GroupSettings ─▶ Invite (QR/code/share)
```

---

## 7. Location tracking engine

### 7.1 Tracking state machine (`TrackingPolicy`)

```
             pause / sharing off everywhere
   ┌────────────────────────────────────────────────▶ PAUSED (no GPS; service stops,
   │                                                    resumes when the pause ends)
STATIONARY ◀──── still ≥ 2 min ──── WALKING ◀──── vehicle exit ──── DRIVING
   │  ▲                               │  ▲                              ▲
   │  └──────── still ≥ 3 min ────────┘  └──────── vehicle enter ───────┘
   └──── movement detected (activity ≠ STILL, or > 50 m) ───▶ WALKING / DRIVING

Overlays (temporary, return to the base state when they end):
  BOOST (ping received / own map open & moving): 2 min
  SOS: 30 min or until cancelled
```

| State | Priority | Interval / min interval | Min distance | Upload cadence | History |
|---|---|---|---|---|---|
| STATIONARY | BALANCED_POWER | 15 min / 5 min | 50 m | each heartbeat (15 min) | no (Latest only) |
| WALKING | HIGH_ACCURACY | 60 s / 30 s | 25 m | batch every 3 min | yes |
| DRIVING | HIGH_ACCURACY | 30 s / 15 s | 50 m | batch every 2 min | yes |
| BOOST | HIGH_ACCURACY | 10 s / 5 s | 10 m | every 15 s | yes |
| SOS | HIGH_ACCURACY | 5 s / 5 s | 0 m | every 10 s | yes |
| *Battery saver mode* | LOW_POWER | ≥ 5 min | 100 m | every 10 min | yes |

**Phase 1 (shipped):** a fixed two-state policy using the fallback rules below: STATIONARY (balanced power, 5 min / 2 min) ↔ MOVING (high accuracy, 60 s / 30 s). STATIONARY → MOVING when speed > 1.5 m/s or > 50 m from where the user stopped (fixes ≤ 50 m accuracy); MOVING → STATIONARY after 5 min without moving 25 m. `act` is guessed from speed. Activity recognition, DRIVING/BOOST/SOS states and battery saver arrive in Phase 3.

**Inputs:** Activity Recognition **Transition API** (STILL, WALKING, RUNNING, ON_BICYCLE, IN_VEHICLE, enter/exit).
**Fallback without the activity permission:** speed > 7 m/s for 2 fixes → DRIVING; displacement > 50 m in 2 min → WALKING; < 25 m displacement for 5 min → STATIONARY.

### 7.2 Point pipeline (`PointFilter`)
```
onFix(loc):
  if loc.accuracy > 100 and lastAccepted within 5 min: drop
  if loc.isMock and !debugBuild: drop (flag)
  forHistory = distance(loc, lastHistoryPoint) >= 25 m
  isHeartbeat = now - lastUploadedLatest >= 15 min
  if !forHistory and !isHeartbeat and state != SOS/BOOST: update in-memory latest only
  else enqueue PendingPoint(loc + battery + activity + net, h = forHistory)
  if shouldFlush(state, queue): LocationRepository.flush()
```

`flush()`: take up to 200 oldest pending points + make sure the newest point is included → `pushLocations` → delete the sent points (the server's answer covers all of them). On failure → `UploadWorker` (`NetworkType.CONNECTED`, exponential backoff starting at 30 s). Queue cap: 5,000 points / 7 days. Phase 1 flushes after every queued point (≈ 1 request/min while moving, one per 15 min while still), which meets "others see movement within ~30 s"; batching then only happens when offline. A forced point (first fix after start, after joining, sharing back on, resume) is always sent. Mock locations are dropped in release builds.

Pause keeps the service running in the foreground (notification "Paused until 15:30" + Resume) with no location requests; the pause is applied on the device first and told to each endpoint best-effort.

### 7.3 Service lifecycle
- Start: after onboarding when ≥ 1 group has sharing on. `startForeground(id, notification, FOREGROUND_SERVICE_TYPE_LOCATION)`.
- Keep the service running while sharing (rather than start/stop), because Android 12+ restricts starting foreground services from the background.
- Restart from `BootReceiver` (requires background location to have been granted).
- Notification: "Sharing location with Family, Friends" + actions **Pause 1 h** and **Open**.
- Battery level from `ACTION_BATTERY_CHANGED` (sticky). Fire `LOW_BATTERY` once when crossing below 15%, and re-arm after charging above 30%.

### 7.4 Geofencing (`GeofenceManager`)
```
sync(placesFromAllGroups):
  desired = places sorted by distance from me, take 100 (Android per-app limit)
  remove registered − desired; add desired − registered
  each: circle(lat,lng,radius), transitions ENTER|EXIT, responsiveness 60 s,
        loiteringDelay n/a, expiration NEVER_EXPIRE
re-sync triggers: places_version change, boot, app update, GEOFENCE_NOT_AVAILABLE recovery,
                  every 6 h if > 100 places (the nearest set changes as you move)

GeofenceReceiver.onTransition(place, type):
  st = GeofenceState[place]
  if type == ENTER and st.last == EXIT and now - st.ts < 3 min: ignore (jitter); else
  if type == st.last: ignore (duplicate)
  save state; enqueue PendingEvent(ARRIVE/LEAVE, place, groupIds=[place.group_id]); flush
```

---

## 8. Sync engine (reading others' data)

| Trigger | What runs |
|---|---|
| Map screen visible (`repeatOnLifecycle(STARTED)`) | `getGroupState(selected group)` every 12 s (10–15 s with jitter) |
| App foregrounded | immediate state sync for all groups |
| FCM data message received | sync that group; show notification (SOS immediately from the push payload, before the sync) |
| `SyncWorker` (periodic 15 min, network constraint) | state + events for every group → notifications for unseen events (fallback if a push was lost) → geofence re-sync if `places_version` changed |

**Event dedupe:** `EventEntity.notified` + `event_id` PK. A notification is shown once per event, whether it arrived by push or by poll. Your own events are never notified to you.

**Marker animation:** interpolate from the previous to the new position over 1 s, and rotate by bearing when DRIVING.

**Freshness:** derived from `latest.ts` (fix time) vs. `now`, with the server clock offset corrected using `serverTime`.

---

## 9. Key flows (sequence)

### 9.1 Create & join
```mermaid
sequenceDiagram
  participant A as Admin app
  participant S as Apps Script
  participant B as New member app
  A->>S: createGroup{name, createCode, profile}
  S-->>A: {user{uid,tok}, group, inviteCode}
  A->>A: show QR / share "FAM1.<base64url({e:endpoint,c:code})>"
  B->>B: scan QR / paste invite / type code (default endpoint)
  B->>S: joinGroup{code, profile}
  S->>S: validate invite, create user, add member, Event JOIN
  S-->>B: {user{uid,tok}, group, members, places}
  S-)A: FCM topic g: JOIN "Asha joined Family"
  B->>B: subscribe topic g, register geofences, start TrackingService
```

**Invite string:** `FAM1.` + base64url(JSON `{"e":"<endpoint>","c":"ABC123","k":"<groupKey, E2E only>"}`). The QR encodes the same string. The Join screen detects it on the clipboard. A plain 6-char code assumes the default endpoint.

### 9.2 Location upload & live map
```mermaid
sequenceDiagram
  participant M as Mover device
  participant S as Apps Script
  participant V as Viewer device
  M->>M: fix → PointFilter → PendingPoint (Room)
  M->>S: pushLocations{points[]}
  S->>S: lock · append history · upsert Latest · invalidate cache
  S-->>M: {accepted}
  loop every ~12 s while map visible
    V->>S: getGroupState{groupId, sinceEvent, placesVersion}
    S-->>V: {members, latest, events, places?}
    V->>V: write Room → map recomposes, markers animate
  end
```

### 9.3 SOS
```mermaid
sequenceDiagram
  participant U as User in danger
  participant S as Apps Script
  participant F as FCM
  participant R as Group members
  U->>U: hold 2 s → 5 s countdown (cancelable) → state SOS
  U->>S: postEvents{SOS, payload{address,bat}} + pushLocations (high-frequency)
  S->>S: store Event rows (all groups)
  S->>F: HIGH priority data msg → topics of all groups
  F-->>R: SOS push
  R->>R: alarm-style notification → open map on the sender
  R->>S: postEvents{SOS_ACK} ("I'm on it")
  S->>F: push SOS_ACK to the group (the sender sees who is responding)
```

---

## 10. Quotas & capacity (Apps Script, consumer account)

> Verify against the current Apps Script quotas page. Google Workspace accounts get higher limits.

| Limit | Value (approx.) | Our usage at design scale |
|---|---|---|
| Simultaneous executions | ~30 per owner account | uploads are spread out; clients add jitter + backoff on `LOCK_TIMEOUT` |
| Max execution time | 6 min | each request < 3 s; nightly prune is chunked |
| Trigger total runtime | 90 min/day | nightly ~1 min + hourly ~10 s × 24 |
| UrlFetch calls (FCM) | 20,000/day | events + pings, ≪ 1,000/day |
| CacheService | 100 KB/value, max 6 h TTL | group state ≪ 100 KB |
| Sheets cell limit | 10M cells/spreadsheet | main file ≪ 1M; history ≤ ~7M/month at 100 users (§4.2) |

**Request volume estimate (10-person family):** uploads ≈ 10 users × ~10/h ≈ 2,400/day. Map polls ≈ 5/min per active viewer. Fine.

---

## 11. End-to-end encryption (Phase 4)

- Each E2E group has a 256-bit **group key**, generated by the creator's device and stored in each member's Keystore-wrapped store. It is **never sent to the backend**. It travels only inside the invite string/QR (`k`), so E2E groups can only be joined by QR/invite string, not by typing the code.
- Upload: for each E2E group in `vis`, `enc[g] = base64(nonce ‖ AES-256-GCM(key_g, json{lat,lng,acc,spd,brg,alt}))`. Plaintext `lat/lng` are left **empty if all the user's visible groups are E2E**. Otherwise plaintext is still stored for the non-E2E groups (the UI warns the user about this).
- Places of E2E groups: name + coordinates encrypted the same way. Geofencing still works because the device decrypts locally.
- Server-side features that still work: inactive detection (uses `updated_at`), event push (contains no coordinates). Notification text is built on the device.

---

## 12. Error handling & observability

| Situation | Client behavior |
|---|---|
| `AUTH_INVALID` | Mark that endpoint's identity broken → "Rejoin required" screen for affected groups |
| `NOT_MEMBER` / `REMOVED` | Remove the group locally, unsubscribe topic, remove its geofences, notify the user |
| `RATE_LIMITED`, `LOCK_TIMEOUT`, `INTERNAL`, network error | Retry with exponential backoff + jitter; keep the queue |
| `UPGRADE_REQUIRED` | Blocking "Update app" screen; tracking continues |
| Backend unreachable > 2 min | Banner "Offline · last synced X ago"; map shows cached state |

- **Backend logs:** `console.log` → Apps Script executions (Cloud Logging if a GCP project is linked). Log `reqId`, action, uid, and duration. **Never log coordinates or tokens.**
- **Client logs:** Timber to a rolling file (7 days), exportable from Settings → Advanced for debugging. No third-party analytics in v1.

---

## 13. Testing strategy

| Layer | Tests |
|---|---|
| Apps Script | Pure logic (validation, `vis` computation, idempotency, retention date math) in plain JS modules → run with Node + Jest. Integration: a `test_` spreadsheet + `runTests()` in the script editor. |
| Android unit | `TrackingPolicy` transitions, `PointFilter`, `SyncEngine` dedupe, stop/trip detection, invite string codec, `GroupCrypto`. |
| Android instrumented | Room DAOs, `TrackingService` with a mocked `FusedLocationProviderClient` (fake provider), WorkManager test helpers. |
| Manual / field | Acceptance criteria in REQUIREMENTS §10: 3 devices, Pixel + Samsung + one aggressive OEM (Xiaomi/Oppo), 2-h screen-off test, drive test, airplane-mode test. |
