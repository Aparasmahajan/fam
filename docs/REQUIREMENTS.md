# Fam — Requirements Specification

| | |
|---|---|
| **Product** | Fam (working name): private live-location sharing for family & friend groups |
| **Platform** | Android (min SDK 26 / Android 8.0, target SDK 35) |
| **Backend** | None owned. Google Sheets as the datastore, Google Apps Script as the API layer, Firebase Cloud Messaging (FCM) for push |
| **Status** | Draft v1.0 (2026-11-27) |
| **Related docs** | [ARCHITECTURE.md](ARCHITECTURE.md) · [PHASES.md](PHASES.md) · [../context.md](../context.md) |

---

## 1. Purpose & scope

### 1.1 Problem
Families and close friends want to know that the people they care about are safe and where they are (commuting, travelling, kids going to school) without paying for a subscription or giving their location history to a third-party company's servers.

### 1.2 Goal
An Android app where users create **groups** (Family, Friends, Trip…), invite members, and see each other's **near-live location**, **movement history**, **arrival/departure alerts** and **SOS alerts**. All data is stored in a **Google Spreadsheet the owner controls**. There is no custom server to host, pay for or maintain.

### 1.3 In scope
- Group creation, invitations, membership, roles
- Background location sharing with adaptive frequency
- Live map of group members
- Places (geofences) with arrive/leave alerts
- SOS, check-in, low-battery alerts, location ping
- Location history / timeline with stops and trips
- Privacy controls (pause, per-group sharing, delete data)
- Optional end-to-end encryption of coordinates

### 1.4 Out of scope (v1)
- iOS app and web dashboard (the data model must not prevent them later)
- Turn-by-turn navigation (hand off to Google Maps)
- Crash detection, voice/video calls
- Tracking without the tracked person's knowledge or consent (**explicitly prohibited**, see §7)
- Public scale (thousands of groups). The design targets **family/friend scale**, see §6.4

---

## 2. Users & personas

| Persona | Description | Key needs |
|---|---|---|
| **Group Admin** (e.g. parent) | Creates the group, invites members, sets up places | Easy setup, see everyone at a glance, alerts when kids arrive at school/home |
| **Member** (spouse, friend) | Joins via invite, shares location, views others | Low battery drain, privacy controls, quick check-in |
| **Teen / dependant** | Member whose safety matters most | SOS button, unobtrusive app, knows they're being shared (transparency) |
| **Elderly member** | Less tech-savvy | Large UI, simple onboarding, works without fiddling |
| **Sheet Owner** | Owns the Google account hosting the spreadsheet + Apps Script (usually the developer/admin) | One-time setup, data stays in their Drive, low maintenance |

---

## 3. User stories (summary)

| ID | As a… | I want to… | So that… |
|---|---|---|---|
| US-01 | new user | set my name and photo and grant permissions with clear explanations | I understand what the app does with my location |
| US-02 | admin | create a group and share an invite code/QR/link | my family can join easily |
| US-03 | member | join a group with a code or by scanning a QR | I don't have to type URLs |
| US-04 | member | see everyone on a map with how recent their location is | I know where they are and whether the data is fresh |
| US-05 | member | see battery level and whether someone is driving | I know if they're reachable or on the road |
| US-06 | admin | define places like Home and School | I get notified when someone arrives or leaves |
| US-07 | member | trigger SOS | my group is alerted immediately with my live location |
| US-08 | member | pause sharing temporarily | I keep my privacy when I need it |
| US-09 | member | review someone's route for a day | I can see where they went and where they stopped |
| US-10 | member | ping someone for a fresh location | I don't have to wait for the next update |
| US-11 | member | leave a group and delete my data | I stay in control of my data |
| US-12 | member | get told when someone's phone has gone silent for hours | I can check on them |

---

## 4. Functional requirements

Priority: **P0** = MVP (Phase 1–2), **P1** = Phase 3, **P2** = Phase 4 / nice-to-have.

### 4.1 Onboarding & identity (ONB)

| ID | Requirement | Priority |
|---|---|---|
| ONB-01 | The app shows 3 intro slides explaining: what is shared, who sees it, and that sharing is always visible via a notification. | P0 |
| ONB-02 | The user sets a display name (required, 1–30 chars) and an optional avatar photo (camera or gallery). The avatar is resized to 128×128 JPEG, ≤ 30 KB base64, so it fits in one sheet cell. | P0 |
| ONB-03 | No Google account is required for members. Identity = server-issued `user_id` + secret `token` **per endpoint** (one identity covers all groups on that endpoint). | P0 |
| ONB-04 | Permission requests happen **in sequence**, each preceded by an in-app rationale screen: (1) precise location while in use → (2) background location ("Allow all the time") → (3) notifications (Android 13+) → (4) physical activity → (5) ignore battery optimizations. | P0 |
| ONB-05 | If a permission is denied, the app explains the consequence and offers a deep link to system settings. The app must still work in a reduced mode (e.g. no background location = only shares while the app is open). | P0 |
| ONB-06 | A brand-specific "keep the app alive" guide for aggressive OEMs (Xiaomi, Oppo, Vivo, Realme, OnePlus, Samsung, Huawei) with screenshots and deep links where possible. | P1 |

### 4.2 Groups & membership (GRP)

| ID | Requirement | Priority |
|---|---|---|
| GRP-01 | A user can create a group with a name (1–40 chars). The creator becomes **Admin**. | P0 |
| GRP-02 | Creating a group generates an **invite code** (6 chars, uppercase alphanumeric, without ambiguous chars `0 O 1 I L`) valid for **48 hours**. | P0 |
| GRP-03 | An invite can be shared as a 6-char code (default endpoint), a QR code, or an **invite string** `FAM1.<base64url>` that can be pasted from WhatsApp etc. The QR and invite string contain the API endpoint URL + invite code (+ group key when E2E is on). No https deep link, since there is no web server to host one. | P0 |
| GRP-04 | A user can join by entering a code, scanning a QR, or opening a link. | P0 |
| GRP-05 | A user can belong to **multiple groups** (max 10). A group switcher on the map screen changes the visible group. | P0 |
| GRP-06 | A group has a max of **20 members** (configurable). | P0 |
| GRP-07 | Admin can: rename group, regenerate invite, remove member, promote/demote admin, delete group. | P0 |
| GRP-08 | A group must always have ≥ 1 admin. If the last admin leaves, the longest-tenured member is auto-promoted. | P0 |
| GRP-09 | A member can leave a group. Leaving marks the membership `left`, removes the group from the user's visibility list, and their location is no longer visible to that group. Data is purged per DAT-03. | P0 |
| GRP-10 | Member list shows name, avatar, role, sharing state, last seen. | P0 |

### 4.3 Location sharing / tracking (TRK)

| ID | Requirement | Priority |
|---|---|---|
| TRK-01 | Location is collected by a **foreground service** with a persistent notification: "Sharing location with *Family, Friends*" and a "Pause" action. | P0 |
| TRK-02 | Each uploaded point contains: lat, lng, accuracy (m), speed (m/s), bearing, altitude (optional), timestamp (UTC epoch ms), battery %, charging flag, activity (STILL/WALKING/RUNNING/CYCLING/DRIVING/UNKNOWN), and network type. | P0 |
| TRK-03 | **Adaptive frequency** based on movement state (see ARCHITECTURE §7): Stationary ≈ heartbeat 15 min; Walking ≈ 60 s; Driving ≈ 30 s; Boost (after a ping) ≈ 10 s; SOS ≈ 5 s. | P0 (basic) / P1 (activity-based) |
| TRK-04 | Points with accuracy worse than **100 m** are discarded unless no better point has arrived in 5 min. | P0 |
| TRK-05 | A point is added to **history** only if the device has moved ≥ **25 m** from the last history point. A **heartbeat** every 15 min while stationary updates only the Latest location (proves the device is alive) and is not stored in history. | P0 |
| TRK-06 | Points are queued locally (Room) and uploaded in **batches**. The latest point is always sent first. Upload retries use exponential backoff (WorkManager). | P0 |
| TRK-07 | Offline: points are kept for up to 7 days / 5,000 points (oldest dropped first) and uploaded on reconnect. | P0 |
| TRK-08 | The service restarts after reboot (`BOOT_COMPLETED`) and after app update (`MY_PACKAGE_REPLACED`) if sharing was on. | P0 |
| TRK-09 | One upload serves **all groups where sharing is enabled**: the backend stores each point once per user, tagged with the list of groups allowed to see it (`vis`). | P0 |
| TRK-10 | The user can choose a tracking mode: **Precise** (more frequent, more battery), **Balanced** (default), **Battery saver** (≥ 5 min intervals, network location). | P1 |

### 4.4 Live map (MAP)

| ID | Requirement | Priority |
|---|---|---|
| MAP-01 | Full-screen map showing all members of the selected group as circular avatars with a colored ring (member color). | P0 |
| MAP-02 | Freshness indicator: ring is **solid** if updated < 5 min ago, **faded** for 5–60 min, **grey + "last seen" label** for > 60 min. | P0 |
| MAP-03 | Accuracy circle drawn under each member's avatar when accuracy > 30 m. | P0 |
| MAP-04 | Bottom sheet lists members: avatar, name, status line ("At Home · 2 h", "Driving · 42 km/h", "Near MG Road"), battery icon with %, and paused/stale badges. | P0 |
| MAP-05 | Tapping a member centers the map and opens a detail sheet: address (reverse geocoded on device), since when, battery, accuracy, activity, and buttons for **Directions** (Google Maps intent), **Call** (if phone set), **Ping**, **History**. | P0 (Ping/History P1) |
| MAP-06 | Places (geofences) are drawn as labelled circles. | P0 |
| MAP-07 | While the map is visible, the app polls group state every **10–15 s** and animates marker movement. | P0 |
| MAP-08 | "Fit all" and "my location" buttons. | P0 |
| MAP-09 | Map style follows the system light/dark theme. | P1 |

### 4.5 Places & geofence alerts (PLC)

| ID | Requirement | Priority |
|---|---|---|
| PLC-01 | Any member (configurable: admins only) can create a place: name, icon (home/school/work/gym/other), center (map pin or current location or address search), radius 100–1000 m (default 150 m). | P0 |
| PLC-02 | Places belong to a group. Max **30 places per group** (Android allows 100 geofences per app; across 3+ groups this must be capped, see ARCHITECTURE §7). | P0 |
| PLC-03 | Each device registers geofences for all places in all its groups and detects **its own** ENTER/EXIT transitions. | P0 |
| PLC-04 | On a transition, the device posts an `ARRIVE`/`LEAVE` event. Other members get a notification: "Rahul arrived at School · 8:02 AM". | P0 |
| PLC-05 | Per-user alert preferences: for each (member × place) choose arrive / leave / both / none. Default = both for admins, none for others. Preferences are stored on the device only. | P0 |
| PLC-06 | Debounce: ignore an EXIT followed by an ENTER for the same place within 3 min (GPS jitter). | P0 |
| PLC-07 | Edit / delete place. All devices re-sync geofences on the next state poll. | P0 |

### 4.6 Safety (SAF)

| ID | Requirement | Priority |
|---|---|---|
| SAF-01 | **SOS button** on the map: **press-and-hold 2 s**, then a full-screen **5 s countdown** with a large Cancel button. | P0 |
| SAF-02 | On SOS: post an `SOS` event, push a high-priority FCM notification to all members of **all** the user's groups, switch tracking to SOS mode (5 s GPS, 10 s upload) for 30 min or until cancelled. | P0 |
| SAF-03 | SOS notification on receivers: alarm-style (bypasses silent where Android allows via a high-importance channel), opens the map focused on the sender. Includes "I'm on it" acknowledge action. | P0 |
| SAF-04 | Optional SMS fallback: after SOS, open the SMS composer prefilled with a Google Maps link for user-chosen emergency contacts (user taps send; no `SEND_SMS` permission). | P1 |
| SAF-05 | **Check-in**: one tap sends "I'm safe at <place/address>" to the group. | P0 |
| SAF-06 | **Low battery**: when battery drops below 15% (once per discharge cycle), post `LOW_BATTERY` event. | P0 |
| SAF-07 | **Ping / "Where are you?"**: sends an FCM data message to the target device, which uploads a fresh high-accuracy fix immediately. Rate-limited to 1 per target per 2 min. | P1 |
| SAF-08 | **Inactive alert**: backend trigger flags members with no update for > 6 h (configurable) while sharing is on, and pushes an `INACTIVE` event to the group admins. | P1 |
| SAF-09 | **Drive start/end** events and a trip summary (distance, duration, top speed). | P1 |

### 4.7 History / timeline (HIS)

| ID | Requirement | Priority |
|---|---|---|
| HIS-01 | Select a member + date and show the route as a polyline in the member's color. | P1 |
| HIS-02 | Detected **stops** (≥ 5 min within 100 m) shown as markers and list items: place name or address, arrival–departure time. | P1 |
| HIS-03 | **Trips** between stops with distance, duration and mode (walk/drive). | P1 |
| HIS-04 | History retention defaults to **30 days** (configurable 7–90 by the sheet owner). | P0 (retention) |
| HIS-05 | Export own history for a date range as GPX/CSV. | P2 |

### 4.8 Alerts feed (ALR)

| ID | Requirement | Priority |
|---|---|---|
| ALR-01 | Chronological feed of group events: arrive, leave, SOS, check-in, low battery, joined, left, inactive, drive start/end. | P0 |
| ALR-02 | Filter by member and event type. | P1 |
| ALR-03 | Unread badge on the Alerts tab. | P0 |
| ALR-04 | Notification channels: **SOS** (max importance), **Arrivals & departures**, **Check-ins**, **Battery**, **Group activity**, **Sharing status** (low, for the foreground service). | P0 |

### 4.9 Privacy & controls (PRV)

| ID | Requirement | Priority |
|---|---|---|
| PRV-01 | **Pause sharing** globally: 1 h / 8 h / until tomorrow 8 AM / until I turn it back on. Others see "Location paused" (not the last location after pausing, configurable). | P0 |
| PRV-02 | Per-group sharing toggle. | P0 |
| PRV-03 | The foreground notification is always visible while sharing; it cannot be hidden by the app. | P0 |
| PRV-04 | Members are notified when someone joins or leaves the group. | P0 |
| PRV-05 | "Delete my data": removes the member's Latest, History, Events and Member rows from all groups, then clears local data. | P0 |
| PRV-06 | **End-to-end encryption mode** (per group): coordinates and addresses are encrypted on the device with a group key the backend never sees. | P2 |
| PRV-07 | App lock (biometric/PIN) to open the app. | P2 |

### 4.10 Settings (SET)

| ID | Requirement | Priority |
|---|---|---|
| SET-01 | Profile: name, avatar, phone (optional, for the Call button). | P0 |
| SET-02 | Tracking mode (TRK-10), units (km/mi), theme (system/light/dark), language. | P1 |
| SET-03 | Advanced: API endpoint URL (view/change), debug log export, "Test connection". | P0 |
| SET-04 | About: version, privacy policy, licenses. | P0 |

### 4.11 Backend / sheet owner (BKD)

| ID | Requirement | Priority |
|---|---|---|
| BKD-01 | A **template spreadsheet** with all tabs and headers, and an Apps Script project (managed with `clasp`) that can be deployed as a web app in < 10 minutes following the setup guide. | P0 |
| BKD-02 | The API validates every request (token, membership, payload schema, rate limits) and never trusts client-provided `group_id` alone. | P0 |
| BKD-03 | Nightly trigger: prune History and Events older than retention, expire invites, compact sheets. | P0 |
| BKD-04 | Hourly trigger: inactive-member detection (SAF-08). | P1 |
| BKD-05 | API version in every response. The app shows "Update required" if `app_min_version` > its version. | P0 |
| BKD-06 | An admin-only `Config` tab lets the owner tune retention, limits and intervals without redeploying. | P0 |

---

## 5. Data requirements (DAT)

| ID | Requirement |
|---|---|
| DAT-01 | All timestamps are **UTC epoch milliseconds** (number). Displayed in device local time. |
| DAT-02 | All IDs are random, URL-safe strings (`g_` + 10 chars for groups, `u_` + 12 chars for users, `p_`/`e_` for places/events). Never sequential. |
| DAT-03 | When a member leaves a group, that group is removed from the `vis` list of all their stored points within 24 h (nightly job), so the group can no longer see their past history. If they leave every group, all their data is deleted. |
| DAT-04 | Tokens are stored **hashed** (SHA-256 + per-deployment salt) in the sheet. The raw token is only stored on the device, in encrypted storage. |
| DAT-05 | Coordinates are stored with 6 decimal places (≈ 0.1 m). |
| DAT-06 | Every spreadsheet must stay below **10 million cells** (the Google Sheets limit). History goes into one spreadsheet per month (one tab per day) so no single file approaches the limit at the design scale. |

Full schema: [ARCHITECTURE.md §4](ARCHITECTURE.md#4-data-model--google-sheet-schema).

---

## 6. Non-functional requirements (NFR)

### 6.1 Performance & freshness
| ID | Requirement |
|---|---|
| NFR-01 | Map shows a member's position no more than **~30 s** behind reality while that member is moving and the viewer has the map open (best effort; depends on the sender's network). |
| NFR-02 | Cold start to map with cached data in **< 2 s**. Map renders from the Room cache before the network responds. |
| NFR-03 | API p95 latency **< 3 s** (Apps Script adds ~0.5–2 s). |
| NFR-04 | SOS push delivered to online recipients in **< 15 s**. |
| NFR-05 | Geofence alerts within **~2–3 min** of the real transition (Android geofencing latency). |

### 6.2 Battery & data
| ID | Requirement |
|---|---|
| NFR-06 | Balanced mode: **≤ 5% battery per day** for a typical commuter (stationary most of the day). |
| NFR-07 | Mobile data: **≤ 10 MB/day** in Balanced mode. |
| NFR-08 | No wake locks held longer than needed. No GPS when stationary (use activity + significant-motion detection). |

### 6.3 Reliability
| ID | Requirement |
|---|---|
| NFR-09 | No location points lost on network failure (local queue, TRK-06/07). |
| NFR-10 | Concurrent uploads must not corrupt sheet rows (Apps Script `LockService`). |
| NFR-11 | The app keeps working read-only (cached state) when the backend is unreachable, and shows an "Offline · last synced 5 min ago" banner. |

### 6.4 Scalability (design envelope)
| Dimension | Target |
|---|---|
| Groups per deployment | ≤ 50 |
| Members per group | ≤ 20 |
| Total active members per deployment | ≤ 100 |
| Concurrent API requests | ≤ 30 (Apps Script limit per owner account) |

Beyond this envelope, the owner should deploy a **separate sheet + script** (the app supports multiple endpoints) or migrate to Firebase/Firestore (out of scope).

### 6.5 Security
| ID | Requirement |
|---|---|
| NFR-12 | HTTPS only (Apps Script enforces this). |
| NFR-13 | Per-member secret token on every request. Constant-time comparison of hashes. |
| NFR-14 | Rate limit per member: ≤ 30 requests/min (CacheService counter). |
| NFR-15 | Invite codes: single group, 48 h expiry, max 10 failed join attempts per code per hour. |
| NFR-16 | Device secrets encrypted with an AES-GCM key held in the Android Keystore, stored in DataStore. Backups exclude secrets (`dataExtractionRules`). |
| NFR-17 | No API keys or service-account keys inside the APK, except the restricted Maps API key (restricted by package name + SHA-1). |

### 6.6 Usability & accessibility
| ID | Requirement |
|---|---|
| NFR-18 | Material 3, touch targets ≥ 48 dp, supports font scaling up to 200%, TalkBack labels on all controls. |
| NFR-19 | Color is never the only signal (freshness also shown as text). |
| NFR-20 | Localization-ready (all strings in resources). Initial: English, Hindi. |

### 6.7 Maintainability
| ID | Requirement |
|---|---|
| NFR-21 | Kotlin, Jetpack Compose, MVVM, Hilt. Unit tests for the tracking policy, sync engine and stop detection. Apps Script logic unit-testable (pure functions separated from `SpreadsheetApp` calls). |
| NFR-22 | Backend code in git via `clasp`, with versioned deployments. |

---

## 7. Compliance & policy constraints

1. **Google Play — background location:** requires a Permissions Declaration form, a video showing the feature, and an in-app **prominent disclosure** shown *before* the runtime permission prompt.
2. **Google Play — stalkerware policy:** the app must (a) show a persistent notification while sharing, (b) not hide its icon, (c) only be marketed for family/friend safety with consent, and (d) let every tracked person see and stop the sharing. Joining a group = explicit consent; the join screen must say "Members of *Family* will see your location".
3. **Android 14+ foreground services:** declare `foregroundServiceType="location"` and the `FOREGROUND_SERVICE_LOCATION` permission.
4. **Privacy policy** (required by Play): describe what's collected, that it is stored in the sheet owner's Google Sheet, retention, and deletion.
5. **Data protection (e.g. India DPDP Act, GDPR):** consent at join, right to erasure (PRV-05), data minimisation (TRK-05, retention).
6. **Google Maps Platform terms:** attribution visible, API key restricted.

---

## 8. Assumptions & dependencies

- The sheet owner has a Google account (free Gmail is fine) and a Firebase project (free Spark plan).
- Members have Android 8.0+ with Google Play Services (needed for Fused Location, Geofencing, FCM).
- Apps Script consumer quotas apply (see ARCHITECTURE §10). Google Workspace accounts get higher quotas.
- Internet is available intermittently. The app must tolerate long offline periods.

## 9. Risks

| Risk | Impact | Mitigation |
|---|---|---|
| OEM battery killers stop the service | Members go "stale" | OEM guide (ONB-06), inactive alerts (SAF-08), FCM ping to wake |
| Apps Script quota / concurrency limits | Failed uploads | Batching, CacheService for reads, client backoff, design envelope §6.4 |
| Sheet grows past the cell limit | Writes fail | Movement filter, retention pruning, monthly archive |
| Play Store rejection (background location) | Can't publish | Follow §7 precisely; fallback = distribute APK privately to family |
| Apps Script latency spikes | Laggy map | Optimistic UI from cache, animate between points |
| Sheet owner accidentally edits data | Corruption | Protected ranges on all tabs except Config; nightly validation |

## 10. Acceptance criteria (MVP release)

1. Three phones on different networks can create/join one group and each see the others on the map within 30 s of moving.
2. With the app swiped away and the screen off for 2 h, locations keep updating on a Pixel and a Samsung device (Balanced mode).
3. Arriving at a 150 m "Home" geofence triggers a notification on another member's phone within 3 min.
4. SOS reaches all group members' phones in < 15 s with the sender's location.
5. Airplane mode for 1 h while moving → all points appear in history after reconnecting.
6. Pausing sharing hides the location on other phones within one poll cycle.
7. "Delete my data" removes every row for that member from the sheet (verified manually).
8. Battery drain ≤ 5%/day in Balanced mode during a typical office day.

## 11. Glossary

| Term | Meaning |
|---|---|
| **Deployment / endpoint** | One Google Sheet + its Apps Script web app URL |
| **Latest** | The single most recent location row per member |
| **Point** | One location fix |
| **Place** | A named circular geofence belonging to a group |
| **Event** | Something that happened (arrive, SOS, …) and is shown in the feed / pushed |
| **Stale** | No update for > 60 min while sharing is on |
| **Heartbeat** | Periodic upload while stationary, to prove the device is alive |
