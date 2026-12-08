# Fedora Family — Feature Request & Architecture Specification

**Draft 5**, checked against Fedora Family **0.17.0** (commit `2a8fe68`)


**Review notes** are added as 💬 **Comment:** quotes under each item. Effort: **Easy** (a day or less),
**Medium** (a few days), **Large** (a release series).

**Suggested order**

1. **0.18:** LAN-only join/invite/pair, ask for more time everywhere and offline, Ring device, Essential apps, Browse
   only for the Play Store, and the one-day app limit.
2. **0.19–0.20:** Routines and calendar overrides, then counting with `elapsedRealtime()` and Bluetooth on by itself.
3. **Then:** ntfy, kids' updates through the hub, Chrome managed settings, and web filtering at home.
4. **Later:** WSS public access, filtering away from home, location and place rules.

---

## Table of Contents

0. [What Changed Since Draft 4](#0-what-changed-since-draft-4)
1. [Play Store Browsing and App Approval (Device Owner Mode)](#1-play-store-browsing-and-app-approval-device-owner-mode)
2. [Internet-Reachable Server with LAN-Only QR Enrollment](#2-internet-reachable-server-with-lan-only-qr-enrollment)
3. [Child & Family Usability Features](#3-child--family-usability-features)
   - [High Priority](#high-priority)
   - [Lower Priority (Phase 2)](#lower-priority-phase-2)
4. [Web Filtering](#4-web-filtering)
5. [Location and Location-Aware Rules](#5-location-and-location-aware-rules)

---

## 0. What Changed Since Draft 4

Versions 0.14.0 to 0.17.0 already cover part of Draft 4. Thank you! This draft drops what is done and narrows what is
partly done.

| Draft 4 request | Status in 0.17.0 | In this draft |
| --- | --- | --- |
| Device-owner guard: unapproved apps blocked whatever installed them | **Done.** A kid-installed app is held as blocked, is suspended at system level as device owner, and sends an "installed an app" request (`kid/Engine.kt` `hold()`, `kid/Device.kt`) | Removed |
| One-tap parent approval of a new app | **Done** through the "installed an app" request | Removed |
| Offline parent access code (TOTP) | **Done, better** as the **Emergency code**: six digits, per device, single use, valid 30 min, parent picks 30 min / 1 h / 2 h, wrong guesses back off, Settings opens so the kid can reconnect (`net/Wire.kt` `emergencyCode()`) | Removed |
| Ask for more time on all lock screens | **Partly.** The Emergency code shows on every lock screen; "Ask for more time" is still hidden on a parent's lock, during a break, while offline and in guest mode (`kid/Screens.kt:211`) | Narrowed (3.2) |
| Bluetooth unlock with Bluetooth switched on automatically | **Partly.** The Emergency code opens Settings so the kid can turn Bluetooth back on; nothing switches it on by itself | Narrowed (3.2) |
| Sick-day style override | **Partly.** **Open outside its hours** (30 min / 1 h / 2 h) works on the spot, but nothing can be scheduled ahead | Kept (3.1) |
| Everything else in Draft 4 | Not started | Kept |
| — | — | **New:** web filtering (section 4), location and place-based rules (section 5) |

> 💬 **Comment:** Checked against the 0.17.0 code: the table is accurate (for example, `kid/Screens.kt:211` does hide "Ask for more time" on a parent's lock, during a break and offline).


Also new since Draft 4, and not asked for: **Guest mode**, the **Grown-up code** protecting Family Kids' own settings,
**Lock again**, and kids' devices updating from GitHub once the admin approves. Draft 5 builds on these where it
helps.

---

## 1. Play Store Browsing and App Approval (Device Owner Mode)

**Goal:** A kid opens the Google Play Store, browses and searches freely, and installs. The new app stays unusable
until a parent approves it. Paid apps and in-app purchases go through Google's own family purchase approvals, which
Fedora must not get in the way of.

### Already in 0.17.0

- If a parent sets the Play Store (`com.android.vending`) to **Allowed**, the kid can browse and install.
- A new app the kid installs is held as blocked (suspended as device owner) and reaches the parents as an "installed
  an app" request with a one-tap answer.

### Still needed

**Files:** `kid/Engine.kt` (around lines 342–353), `kid/Screens.kt`

- **Let Google's purchase and password dialogs through.** Google Play's billing and password screens run in
  `com.android.vending`. Today Play is let through only while a parent's install waits (`playUntil`). When the Play
  Store is blocked, a purchase started inside an *allowed* app is covered by Fedora's lock screen, so the parent can't
  approve it on the device. Allow Play's billing activities while an allowed app was the last app in front, without
  allowing the Play Store app itself.

> 💬 **Comment:** **Makes sense, needs changing. Medium, fragile.** A Blocked Play Store is *suspended* as device owner (`kid/Device.kt:335`), so its billing screen can't open at all, not just get covered by the lock screen. The fix: never suspend `com.android.vending`, cover it with the lock screen, and let only its billing activities through when an allowed app was just in front. That depends on Play's internal activity names, which is the same fragility as catching the Install tap (dropped below). Test it on a real tablet before committing to it.

- **A "Browse only" setting for the Play Store (optional).** A third choice besides Allowed and Blocked: Play opens
  and installs, but its time doesn't count towards the daily limit, so finding an app doesn't eat into screen time.

> 💬 **Comment:** **Makes sense. Easy.** A third app mode: the Play Store opens and installs, but its time doesn't count.


### Dropped from Draft 4

- **Catching the Install tap with accessibility.** Play's layout and wording change often and differ by language (for
  example in Arabic), so this would break without warning. Holding the installed app blocked until a parent decides,
  which 0.17.0 already does, gives the same protection.

> 💬 **Comment:** **Agree with dropping it.** Holding new apps blocked already gives the same protection.


---

## 2. Internet-Reachable Server with LAN-Only QR Enrollment

**Goal:** Make the self-hosted Docker server (`family/server`) the primary hub, reachable over **both the LAN and the
public internet (without a VPN)**. Enrollment works only on the **home LAN via QR code**, and all unauthenticated
internet traffic is dropped by default.

Nothing in this section has changed in 0.17.0: the hub still listens on raw TCP `47615`, and joining, invites and
pairing still take requests from anyone who can reach that port (`hub/Hub.kt` `serve()`).

> 💬 **Comment:** **Confirmed.** Join, invite and pair are handled for any caller in `hub/Hub.kt:378–392`.


### Technical Implementation

**Files:** `family/server`, `net/Transport.kt`, `net/Wire.kt`, `hub/Hub.kt`, `net/HubClient.kt`

- **Server-First Topology & Offline Cache**
  - Make `family/server` the authoritative hub, with **Family Parents** and **Family Kids** keeping a full local copy
    of the family.
  - Keep the parents' phones as fallback hubs when the server can't be reached.
  - Rules keep being enforced offline, without interruption.

> 💬 **Comment:** **Largely in place already.** The NAS hub has been the default hub since 0.9.0, the parents' phones also run a hub and the mutations replicate between hubs, and kids keep enforcing their last policy offline. What's left is the WAN side below.


- **WSS Transport (WebSockets over HTTPS)**
  - Wrap the existing ECDH + AES-GCM frames inside WebSockets (`wss://`), so the server can sit behind a standard
    reverse proxy (Caddy, Traefik, Nginx Proxy Manager) with a public URL.
  - This also gets through mobile networks that block unusual ports.

> 💬 **Comment:** **Makes sense if the hub must be reachable from outside without a VPN. Medium to large.** Keep the existing ECDH + AES-GCM frames and carry them inside WebSocket messages behind Caddy or another reverse proxy. Behind a proxy every connection comes from the proxy's address, so the hub needs a separate LAN listener for the LAN-only checks below.


- **LAN-Only QR Enrollment**
  - Turn off `MODE_JOIN`, `MODE_INVITE` and `MODE_PAIR` on the public (WAN) side.
  - Serve the status page (`47616`) on the LAN only: it shows the hub's pairing code.
  - To enroll a kid's device or the second parent's phone, the admin makes a **single-use, short-lived QR code** that
    works only on the home LAN. It contains:
    - the server's LAN address
    - the public `wss://` URL
    - the server's public key / CA fingerprint
    - a one-time enrollment token
  - When the new device scans the QR code on the LAN, it:
    1. makes a hardware-backed key pair in the **Android Keystore**;
    2. exchanges keys with the server over the LAN;
    3. receives a signed **client certificate** (`CN=<deviceId>`) as well as the shared secret it gets today.

> 💬 **Comment:** **Core idea: yes, and it's the most important security fix in this document. Easy.** Refuse `MODE_JOIN`, `MODE_INVITE` and `MODE_PAIR` from non-private addresses (and on the WAN listener), and serve the `47616` status page to the LAN only. The existing pairing code and invites can stay as they are. The Keystore key pair and client certificate aren't needed (see the next item).


- **Zero-Trust WAN Perimeter**
  - The server or reverse proxy requires **mutual TLS (mTLS)** with the server's own private CA, on top of the
    existing secret check in `Hub.kt` / `Wire.kt`.
  - A device that isn't enrolled, or an internet scanner, fails the TLS handshake and gets no protocol response.
  - Enrolled devices connect from anywhere (home Wi-Fi, 5G, other Wi-Fi) and are identified by their certificate,
    whatever their IP address.

> 💬 **Comment:** **I'd drop mTLS.** Every device already proves itself with its own secret through the handshake in `Hub.kt` and `Wire.kt`. Once the LAN-only rule above closes join, invite and pair, nothing unauthenticated is left on the WAN side. mTLS would add a private CA, a Keystore key on each device and certificate renewal for little extra protection. A reverse proxy with rate limiting is enough.


- **Offline-First Default**
  - Make **"Keep enforcing the rules offline, without locking"** the default for new kids. The current offline lock
    (`offlineGraceMin`, 10 min) stays as an optional strict setting.
  - Count screen time and breaks with `SystemClock.elapsedRealtime()`, and check against the server's clock on
    reconnect. 0.17.0 already does this for the emergency code's back-off (`codeWait`); extend it to time used and
    breaks, so changing the clock offline doesn't give a fresh day.

> 💬 **Comment:** **Counting with `elapsedRealtime()`: yes, Medium.** It closes the "change the clock offline for a fresh day" hole. **Offline-first as the default: your call.** Now that the emergency code exists it's reasonable, but it weakens the "turn off Wi-Fi to escape a parent's lock" protection. Keep the strict lock as a per-kid choice either way.


- **Remote Push Notifications**
  - Use **ntfy** (self-hosted) or **FCM**, so parents' phones get time and app requests at once when they're away
    from the home LAN.

> 💬 **Comment:** **Makes sense. Medium.** Use self-hosted **ntfy** in the hub's `compose.yml`. FCM needs a Google/Firebase project and keys, so skip it.


- **Kids' updates through the server (new)**
  - Since 0.14.0, each kid's device downloads Family Kids from GitHub. With a server in place, let the server fetch the
    release and serve it to the kids, so kids' devices don't need GitHub, which a DNS filter may block.

> 💬 **Comment:** **Makes sense. Medium.** The hub fetches the GitHub release (it already knows the version) and serves the APK to the kids through the existing connection or a hub URL.


---

## 3. Child & Family Usability Features

### High Priority

#### 3.1 Named Routines with Calendar Scheduling & Partial-Day Time Windows

**Files:** `model/Model.kt`, `model/Rules.kt`, `manage/KidPage.kt`

**Open outside its hours** (0.16.0) handles the moment. This feature is about planning ahead.

- **Several named routines**
  - Reusable named schedules for the family or for one kid, such as **School**, **Holiday**, **Vacation** and **Sick
    Day**, next to the default weekly routine.
  - A routine holds the same settings a day has today (hours, daily screen time, breaks, Learn first), plus its own
    **allowed apps and per-app limits** where they differ from the kid's usual ones. Routines are what dates
    (below) and places ([section 5](#5-location-and-location-aware-rules)) switch on.

> 💬 **Comment:** **Makes sense. Medium to large (with the items below, about a week with tests).** It fits into `kidPolicy()` in `Rules.kt`: a routine is a stored day template plus app overrides, and the policy the device gets is the resolved result. Sections 5.3 and the calendar depend on it, so build it first.


- **Scheduling ahead on a calendar**
  - Parents pick a routine for specific dates or date ranges, for all kids or one kid.


> 💬 **Comment:** **Makes sense.** Store the dates in the family model so every hub and device has them, and so it works offline.

- **Full-day or time-window overrides (start and end time)**
  - An override on a date applies either to the **whole day** or between a **start time and end time**.
  - **Example:** A kid normally follows the weekly *School* routine. She stays home sick on Tuesday, so the parent
    schedules a *Sick Day* override for Tuesday from `08:00` to `14:00`, with 1 hour of screen time in that window.
    After `14:00` the device goes back to the normal weekly routine for the rest of Tuesday.

> 💬 **Comment:** **Makes sense.** Time-window overrides need care with daily totals: decide whether the window's screen time is separate or part of the day's (the example suggests separate).


- **Which rule wins, in `Rules.kt`**
  1. **Open outside its hours** and **Lock now** (as today)
  2. An active **place rule** ([section 5](#5-location-and-location-aware-rules))
  3. An active **time-window date override**
  4. A **full-day date override**
  5. The **default weekly routine**

> 💬 **Comment:** **Agree with the order.** It matches how **Open outside its hours** and **Lock now** already override everything (`unlockUntil`, `locked`).


- **Hours past midnight.** Allow a routine's hours to run past midnight (for example a Holiday routine open until
  `00:30`). This is listed as a limit in the README.

> 💬 **Comment:** **Makes sense, but risky. Do it separately.** "Today" and the daily totals assume the day ends at midnight, so hours past midnight touch counting, resets and the parents' screens.


#### 3.2 Asking for Time on Every Lock Screen, and Bluetooth

**Files:** `kid/Screens.kt`, `kid/Engine.kt`, `net/Transport.kt`

- **"Ask for more time" on the remaining lock screens.** Show it also during a **break** and on a **parent's lock**
  (`Reason.PARENT`), as a request with an optional short note. The parent can still say no.
  - Hide it in guest mode, as today, if that is intended.

> 💬 **Comment:** **Makes sense. Easy.** Remove the `PARENT` and `BREAK` exclusions in `kid/Screens.kt` (lines 211 and 450). The hub and Family Parents already handle the request.

- **Asking while offline.** On the out-of-touch lock screen, let the kid write the request anyway. It is queued and
  sent as soon as the device is back in touch, and meanwhile the screen points to **🆘 Emergency code from a parent**.

> 💬 **Comment:** **Makes sense. Easy.** Keep the request on the device and send it when the device is back in touch.

- **Bluetooth on by itself.** When the device is out of touch and a parent's phone is paired, switch Bluetooth on so
  the existing Bluetooth link can carry **Open outside its hours** or bonus time without the kid going into Settings.
  - Note: on Android 13 and newer, only a device owner can switch Bluetooth on from an app. Without device owner, show
    Android's own "Turn on Bluetooth?" prompt instead.

> 💬 **Comment:** **Makes sense. Small.** A device owner can still call `BluetoothAdapter.enable()` on Android 13+. Test it on the real tablets.


#### 3.3 Essential Apps (Camera & Prayer Time)

**Files:** `manage/KidPage.kt`, `manage/Dialogs.kt`

**Always allowed** already exists for single apps. The request is a shortcut:

- An **"Essential apps"** card when a kid's device is set up and on the kid's **Apps** tab.
- It finds the installed **Camera**, **Phone**, **Clock** and **prayer-time** apps and sets them to **Always allowed**
  in one tap, for one kid or all kids.

> 💬 **Comment:** **Makes sense. Easy.** It's a shortcut over the existing **Always allowed**. The fiddly part is finding prayer-time apps: use a list of known package names plus the device's default Camera, Phone and Clock apps.


#### 3.4 Remote "Ring Device" (Find a Kid's Device)

**Files:** `model/Model.kt` (`CommandType`), `kid/Engine.kt`, `manage/KidPage.kt`

- A **Ring device** button in Family Parents, sent as a new `CommandType.RING`.
- On the kid's device: raise `AudioManager.STREAM_ALARM` to full and play a loud tone over silent or Do Not Disturb,
  until stopped or for up to 2 minutes.
- Show a **Stop ringing** screen on top of everything, also while locked.

> 💬 **Comment:** **Makes sense. Easy.** It only works while the device is in touch (hub or Bluetooth), which is fine for finding a device at home. Pairs well with 5.1 later.


### Lower Priority (Phase 2)

#### 3.5 One-Day App Limit Change

- Change one app's daily limit for **today only**, without changing its usual limit (like bonus time, but for one
  app).

> 💬 **Comment:** **Makes sense. Easy.** It works like bonus time, keyed by app and day.


#### 3.6 Colorful Kid Home Screen Themes

**Files:** `kid/Home.kt`, `ui/Theme.kt`

- Selectable color palettes (for example **Pastel**, **Space**, **Jungle**, **Candy**) for Fedora's own home screen,
  alongside the **Big kid** and **Little kid** styles.

> 💬 **Comment:** **Makes sense, cosmetic. Easy.** Last in the queue.


---

## 4. Web Filtering

**Goal:** Filter websites in every app on a kid's device, not just in one browser, with settings per kid in Family
Parents. It replaces Family Link's Chrome and Search filtering.

**Files:** `kid/Device.kt`, `kid/Engine.kt`, `model/Model.kt`, `model/Rules.kt`, `manage/KidPage.kt`, `family/server`

- **Filtering DNS on the server**
  - Run a filtering DNS server next to the hub (for example **AdGuard Home** in the same `compose.yml`), or build a
    small one into the hub.
  - Each kid gets their own DNS-over-TLS name, such as `sara.dns.example.com`, so the server knows which kid's rules
    apply without relying on IP addresses.
  - It must be reachable both at home and from outside, through the public server in [section 2](#2-internet-reachable-server-with-lan-only-qr-enrollment).

> 💬 **Comment:** **Makes sense.** AdGuard Home in the hub's `compose.yml` supports a per-client name over DNS-over-TLS. The catch is outside the app: per-kid DNS-over-TLS names need a **public domain and a wildcard TLS certificate**, and filtering away from home needs section 2 first. Suggested first step: **home-only filtering**.


- **Forcing it on the kid's device (device owner)**
  - Set Android's Private DNS to the kid's name with `DevicePolicyManager.setGlobalPrivateDnsModeSpecifiedHost()`
    (Android 10+), and stop the kid changing it.
  - **When the filter can't be reached**, the parent chooses per kid (or for all kids) in Family Parents:
    - **Block the internet** (strict): the device gets no internet rather than unfiltered internet. Best when the
      filter is reachable from outside through the public server.
    - **Allow the internet unfiltered**: for a filter that only works at home. The device switches Private DNS back
      to automatic while the filter can't be reached, and back to the filter as soon as it can (checked when the
      network changes and every few minutes). Chrome's managed settings (below) stay on everywhere.
    - **Allow it only on chosen networks**: unfiltered on mobile data or Wi-Fi networks the parent lists (for
      example Grandma's), blocked everywhere else.
  - The parents' log shows when a device was online without the filter, and for how long.
  - Without device owner, fall back to a local `VpnService` that only sends DNS to the filter, and lock the device
    (with `Reason.FILTER`) if the VPN is switched off.


> 💬 **Comment:** **Makes sense. Medium.** `setGlobalPrivateDnsModeSpecifiedHost()` plus `DISALLOW_CONFIG_PRIVATE_DNS` works for a device owner. **Allow the internet unfiltered** is the right default for a home-only filter. Reaching the filter can be checked on network changes and every few minutes from the existing tick. The `VpnService` fallback is only for devices without device owner, so I'd leave it out unless you have such a device.

- **Chrome managed settings (device owner)**
  - Push Chrome's managed settings with `setApplicationRestrictions()`: `URLBlocklist`, `URLAllowlist`,
    `ForceGoogleSafeSearch`, `ForceYouTubeRestrict`, `IncognitoModeAvailability = 1` (no incognito) and
    `DnsOverHttpsMode = off` (so Chrome can't go around the filter).
  - Other browsers stay blocked, as all apps are today until a parent allows them.

> 💬 **Comment:** **Makes sense. Easy to medium.** Chrome reads managed settings set by a device owner. This alone gives SafeSearch, YouTube Restricted Mode, no incognito and no DNS-over-HTTPS, even before the DNS filter exists, so it's a good first release of this section.


- **SafeSearch and YouTube**
  - The filter rewrites Google, Bing and DuckDuckGo to their SafeSearch addresses and YouTube to **Restricted Mode**
    (`restrict.youtube.com` or `restrictmoderate.youtube.com`, the parent's choice).

> 💬 **Comment:** **Makes sense.** AdGuard Home has this built in (safe search and YouTube restricted).


- **Parent settings** (per kid, or for all kids, like app rules today)
  - A level: **Little kid** (allowed sites only), **Big kid** (block categories), **Off**.
  - Categories to block (adult, gambling, violence, social media, games, and so on), from public blocklists.
  - The family's own lists of always-allowed and always-blocked sites.

> 💬 **Comment:** **Makes sense.** Map **Little kid**, **Big kid** and **Off** to AdGuard Home client settings through its API, with the family lists synced from the hub.


- **Asking for a site**
  - When Chrome shows its blocked page, the kid can tap **Ask a parent** in Fedora with the site's address. It
    arrives as a request like a blocked app does today, with **Allow**, **Allow today** and **No**.

> 💬 **Comment:** **Needs changing.** Chrome's blocked page can't link to Fedora. Instead, the kid *shares* the link to Fedora Kids (a share target), which sends it as a request with **Allow**, **Allow today** and **No**.


- **Sites visited**
  - The kid's **Today** tab shows the sites visited and the blocked attempts, from the filter's log, kept on the
    server only and for a set number of days.

> 💬 **Comment:** **Makes sense. Medium.** The hub reads AdGuard Home's query log per client. Keep the retention short.


---

## 5. Location and Location-Aware Rules

**Goal:** See where a kid's device is, get told when it arrives at or leaves a place, and let places switch on a
routine by themselves, also while the device is offline.

**Files:** `kid/Engine.kt`, `kid/Device.kt`, `model/Model.kt`, `model/Rules.kt`, `manage/KidPage.kt`, `family/server`

### 5.1 Location

- **Reporting**
  - Family Kids reports the device's location to the server every few minutes while it moves, less often while it
    stands still, and at once when a parent asks.
  - Use Android's own `LocationManager`, so it also works on a device without a Google account.
  - Points recorded while offline are kept and sent on reconnect.

> 💬 **Comment:** **Makes sense. Medium.** `LocationManager` with adaptive intervals works without Google services. It's the most privacy-sensitive item, so keep the history on the hub only.

- **Keeping it on (device owner)**
  - Grant location "all the time" without a tap with `setPermissionGrantState()`, and stop the kid switching
    location off with the `DISALLOW_CONFIG_LOCATION` restriction.
  - Ignore fake locations (`Location.isMock()`); device owner already keeps developer options closed.

> 💬 **Comment:** **Makes sense.** `setPermissionGrantState()`, `DISALLOW_CONFIG_LOCATION` and ignoring mock locations all work for a device owner.

- **In Family Parents**
  - A map of each kid's device with when it was last seen and its battery, on **OpenStreetMap** (no Google key
    needed).
  - **Locate now** and a history of the day, kept on the server only and for a set number of days.
  - Pairs with **Ring device** (3.4).

> 💬 **Comment:** **Makes sense. Medium.** OpenStreetMap through the **osmdroid** library (a new dependency) needs no key. Map tiles need internet on the parent's phone.


### 5.2 Places

- The parent adds a **place** on the map: a **circle** (a point and a radius from 50 m to 2 km) or a **shape** drawn
  around it, such as the school's grounds.
- Places belong to the family and can be used for every kid: **School**, **Home**, **Grandma's**, **Club**.
- Optional: the place's **Wi-Fi network**. Seeing that network counts as being there, which helps indoors where GPS is
  weak, and works offline.
- **Arrive and leave alerts** to the parents, per kid and per place (for example "Sara arrived at School, 07:12").

> 💬 **Comment:** **Makes sense.** Circles first; drawn shapes are more UI work and could come later. Matching a place's Wi-Fi network needs location permission, which device owner already grants.


### 5.3 Place rules

- The parent links a place to a **routine** (3.1): the apps available there and for how long, the daily screen time,
  and so on. For example, School: only Learn apps and the Calculator, 0 minutes of other screen time.
- Optional: when the rule may apply, so a School rule only engages Sunday to Thursday from `07:00` to `15:00`, and a
  weekend visit to the school isn't affected.

> 💬 **Comment:** **Makes sense, but depends on 3.1 routines.**

- **Decided on the device, also offline**
  - The place shapes and their routines are part of the kid's policy, so the device has them with its other rules.
  - The device checks its own location against the places: a circle by distance, a shape with a point-in-polygon
    check. GPS works without internet, so the rule engages and lifts with no connection.
  - Don't rely on Google's geofencing API: it needs Google Play services and only does circles.

> 💬 **Comment:** **Agree.** Checking places on the device fits how the rules already work offline. Circle distance and point-in-polygon are a few lines each.

- **No flickering at the edge**
  - Entering counts after two fixes inside the place; leaving counts after the device has been outside it, plus a
    margin of 50 m, for 3 minutes.

> 💬 **Comment:** **Agree.** The hysteresis rules are sensible and easy to unit-test.

- **When there's no location fix**
  - The place rule stays on for a time the parent sets (for example 30 minutes), then the device goes back to its
    usual rules. A device seen inside a place without a fresh fix since doesn't lift the rule early.

> 💬 **Comment:** **Agree.**

- **Which rule wins:** a place rule ranks above date overrides and below a parent's **Open outside its hours** and
  **Lock now** (see 3.1). If two places overlap, the parent orders them.

> 💬 **Comment:** **Agree.** It matches the order in 3.1.

- **What the kid sees:** the home screen says why (for example "🏫 School rules") and shows that place's apps.
- **The parents' log** shows when each place rule engaged and lifted.
- **Battery:** check often near a place's edge and seldom far from every place.

> 💬 **Comment:** **Makes sense.** Use a slower update rate far from every place and a faster one near an edge. This and the log are part of the same work.

