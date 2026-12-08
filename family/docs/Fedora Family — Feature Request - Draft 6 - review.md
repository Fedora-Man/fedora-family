# Fedora Family — Feature Request - Draft 6

Checked against Fedora Family **0.17.1** (uncommitted, on top of `a26d843`)

**Review notes** are added as 💬 **Comment:** quotes under each item. Effort: **Easy** (a day or less),
**Medium** (a few days), **Large** (a release series).

**What Draft 6 changes in Draft 5**

| Draft 5 item | Draft 6 changes it to |
| --- | --- |
| 3.2 "Ask for more time" on a parent's lock | It stays hidden for the first 10 minutes after a parent's lock, and has cooldowns and an off switch |
| 3.3 Essential apps set to Always allowed in one tap | Suggestions only. Nothing changes until a parent picks and confirms |
| 3.4 Ring device at full volume | The parent picks the volume, 75% by default |
| 3.1 Hours past midnight ("do it separately") | Explicit start day and end day, with the length shown before saving |
| 2 ntfy push | Family Parents shows its own notifications; the admin picks how they arrive: Family's own connection or ntfy |
| 4 Filtering DNS on the server | The server becomes optional: home networks the parent marks as safe use the home's own filter, and everywhere else the device filters by itself |

**Suggested order**

1. **0.18:** LAN-only join, invite and pair (with the typed code kept as a fallback), Ring volume, the Essential apps
   suggestions, the "Ask for more time" controls, share-to-request, and automatic Family Kids updates.
2. **0.19:** Family Parents updating itself, the prompt to set a schedule for offline-first, and counting time with
   `elapsedRealtime()`.
3. **0.20:** Routines and hours past midnight, designed together, since both change what "a day" is.
4. **Then:** Chrome managed settings, safe networks, and on-device DNS filtering away from home.
5. **After WSS (Draft 5, section 2):** native notifications away from home, and ntfy.

---

Thanks for the thorough review and for everything already shipped in 0.14.0 through 0.17.0. Everything in Draft 5 that I haven't commented on below looks great and is accepted as-is.

Here is my feedback and a few refinements on specific points:

### App Updates & Installation Flow

- **Silent or streamlined app updates:** Both the Parents and Kids apps should update silently if possible—or at least be streamlined as much as possible—so they don't require manually downloading and installing APKs.

> 💬 **Comment (Family Kids):** **The install is already silent. Only the approval step is left. Easy.** Since 0.14.0 the hubs find a
> new release on GitHub, and once the admin approves, the device installs it with
> `USER_ACTION_NOT_REQUIRED` (`kid/Engine.kt:810`), with no prompt on a device-owner tablet. What's still manual is
> the admin's approval for each release. Add an admin switch, **Update kids' devices automatically**, to skip that
> approval. Keep approval as an option, so a bad release can be held back. Without device owner, Android 12+ also
> installs silently once Family Kids is the app that installed itself last, which is already the case after its first
> update.

> 💬 **Comment (Family Parents):** **Can be made almost silent. Medium.** A parent's phone isn't device owner, but on
> Android 12+ an app may update itself without a prompt if it was the last app to install itself. In practice:
> - Family Parents gets `REQUEST_INSTALL_PACKAGES`. The parent allows **Install unknown apps** once.
> - The hub fetches the Family Parents APK as well as the Family Kids one, using the same GitHub check as 0.14.0.
> - The **first** update shows Android's "Update this app?" prompt once, because the browser installed the APK.
>   Every update after that is silent.
> - All releases must be signed with the same key, which is already the case.
>
> Some phones (Honor, Xiaomi) may still ask each time. Test it on the parents' actual phones.

- **Share-to-request flow for apps:** In addition to existing install flows, kids should be able to share an app directly from the Play Store to the Family app. Sharing should prompt the Family app to turn it into an app request, which the kid confirms before it is sent to the parents. (Since the Parents app already supports initiating installs via Play Store links, adding this share flow will make the whole process much smoother on both ends.)

> 💬 **Comment:** **Makes sense. Easy.** Family Kids becomes a share target (`ACTION_SEND`, `text/plain`), reads the
> app id with the existing `playId()` (`model/Rules.kt:283`), and shows a confirm screen with the app's name and an
> optional note. It is then sent as the existing app request (`Msg.AskApp`, `kid/Engine.kt:631`). The parent's
> **Allow** reuses the existing Google Play install command (`INSTALL_PLAY`). Two notes:
> - The kid can only share from the Play Store while Play can be opened: when it is **Allowed**, or with Draft 5's
>   **Browse only**. If Play stays blocked, sharing a link from the browser works too.
> - If the kid installs the app anyway, the existing "installed an app" request replaces the shared one rather than
>   sending a second request.

### Server, Enrollment, Offline Mode & Notifications

- **LAN enrollment fallbacks:** Keeping enrollment strictly on the LAN is great, but it doesn't have to be limited solely to QR codes—other secure LAN-based fallback methods should remain available.

> 💬 **Comment:** **Agree. No extra work.** The security fix is "join, invite and pair only from private addresses
> and the LAN listener", not "only by QR". The typed pairing code from the status page and the existing invites stay,
> under the same LAN-only rule. The QR code just fills in the same details.

- **Offline-first schedule prompt:** Making offline-first enforcement the default works well, provided the app prompts the parent to configure a weekly schedule if one isn't already set up—otherwise, a child could end up with unlimited screen time while offline.

> 💬 **Comment:** **Makes sense. Easy.** Every kid already starts with a weekly schedule (open 07:00–20:00, 2 hours
> a day; `DayRule`, `model/Model.kt:18`), so a new kid is never unlimited. The risky case is a parent setting a day to
> **No limit** (`limitMin = -1`) and open all day. The prompt should therefore check the actual schedule, not whether
> one exists: when offline-first is on and any day has no limit and is open around the clock, warn the parent and link
> to that day.
>
> Counting time with `elapsedRealtime()` (Draft 5) still matters here, so changing the clock offline doesn't give the
> kid a fresh day.

- **Modular notifications (Native + ntfy):** Notifications should be native to the Family app, which will work reliably once the public internet server architecture is in place. To give families flexibility, notifications can be built as a central module on the server where the family admin chooses during setup whether alerts are delivered directly to the app or routed through `ntfy`.

> 💬 **Comment:** **Makes sense, with one design choice. Medium, after WSS.** At home this already works natively:
> each parent's phone runs a hub, which posts "Requests from kids" notifications (`hub/HubService.kt:67`). Away from
> home, with no Google FCM, something must keep a connection open. The two choices map onto the admin's setting:
> - **Directly to the app:** Family Parents keeps its own WSS connection to the server in a foreground service. It
>   needs no other app, but battery savers on some phones (Honor in particular) may cut it off.
> - **Through ntfy:** use **UnifiedPush**, with the ntfy app as the distributor. ntfy only wakes Family Parents, which
>   then fetches the request over its encrypted connection and shows **its own** notification, with its own buttons.
>   So the notification looks native in both modes.
>
> I'd use UnifiedPush rather than plain ntfy topics. Then ntfy carries only "something new" and never the kid's
> names or requests, which matters if a family uses the public ntfy.sh. The server module sends a wake-up either way;
> only the delivery path differs.

### Schedules, Locks & Extra Time Requests

- **Downtime hours past midnight:** Family Link handles cross-day downtime by letting parents set a start time on one day (e.g., Tuesday) and an end time on the next day (e.g., Wednesday), which works well in practice—the only flaw is that its UI doesn't make it obvious how dates are crossed. In the Parents app, please clearly display the start date/day, end date/day, and total downtime duration before the parent confirms the schedule. Also watch out for the PM-to-PM edge case (where Family Link forces a PM start and PM end to stay within the same day): both same-day and next-day options should be supported and explicitly controllable by the parent.

> 💬 **Comment:** **Makes sense. Medium to large, and it still touches what "today" means.**
>
> Fedora stores **open hours** per weekday (`open`/`close`, `model/Model.kt:18`), not downtime. Downtime is the gap
> between one day's close and the next day's open. So the change is **a close time that can fall on the next day**.
>
> **In the editor:**
> - Each day shows **Opens Tue 07:00 → Locks Wed 00:30**.
> - Under it: **17 h 30 min open · downtime until Wed 07:00 (6 h 30 min)**.
> - A **Same day / Next day** choice next to the close time, always visible:
>   - Same day is the default when the close time is later than the open time (the PM-to-PM case).
>   - When the close time is earlier than the open time, only Next day is possible.
>   - When the two times are equal, the parent picks between "closed all day" and "24 hours".
>
> **Rules to settle first:**
> - **Overlap.** If Tuesday's window runs into Wednesday's open time, either Wednesday opens at Tuesday's close, or
>   the editor refuses the overlap. I'd refuse it and say why.
> - **Daily time.** Minutes used after midnight in Tuesday's window count toward **Tuesday's** limit, and Wednesday's
>   count starts when Wednesday's window opens. This is the part that touches counting, resets and the Today tab.
>
> Design this together with Draft 5's routines (3.1), since both change how a day resolves in `kidPolicy()`.

- **Extra time request controls & anti-spam:**
    - When a parent locks a child's device ad-hoc (manual lock), hide or disable the "Ask for more time" option for at least 10 minutes.
    - Add rate-limiting with progressive cooldowns (tapering down) on extra time requests in general so kids can't spam requests.
    - Give parents a toggle to temporarily disable extra time requests altogether, regardless of what state the device is currently in.

> 💬 **Comment:** **Makes sense. Easy to medium.** Today a kid has one waiting request at a time, and a new one
> replaces it (`KidAskTime`, `model/Rules.kt:499`). There's no limit on how often the kid asks, and "Ask" is hidden
> on a parent's lock (`kid/Screens.kt:211`).
>
> **10 minutes after a manual lock.** Show "Ask for more time" on a parent's lock (Draft 5, 3.2), but only from 10
> minutes after the lock. Before that, the kid sees "You can ask at 16:40" rather than nothing, so it's clear the
> lock was meant. Put the 10 minutes in the policy, so the parents can change it later.
>
> **Cooldowns.** "Progressive cooldowns (tapering down)" could mean two things; I read it as: each request answered
> **No** (or left unanswered) makes the next wait longer, and the wait shrinks again while the kid doesn't ask. For
> example:
> - Waits of 5, 10, 20 and 40 minutes, then 60 at most.
> - One step back for every quiet hour.
> - A reset with each **Yes** and each new day.
>
> Enforce the wait on the hub (refuse the mutation) as well as on the device, so another device can't get around it.
>
> **Toggle.** Add **Requests for more time: Off**, per kid or for all kids, until the parent turns it back on or
> until tomorrow, the parent's pick. App requests and the **Emergency code** aren't affected, since they're different
> channels.

- **Always-allowed & essential apps:** Parents should be able to specify all essential apps themselves (such as Clock, Phone, Camera, prayer time apps, etc.) to remain usable even while the device is locked, rather than having the app enable any of them automatically. Since a device might have multiple similar apps installed and detection can be unreliable, the Family app should only provide suggestions, leaving everything configurable so nothing takes effect until a parent explicitly selects and confirms them.

> 💬 **Comment:** **Agree. Easy.** The card shows the suggested apps, found by the device's default Camera, Clock
> and Phone apps plus a list of known prayer-time apps. Each has a checkbox, and nothing changes until the parent taps
> **Set as Always allowed**. It uses the existing **Always allowed** mode (`AppMode.ALWAYS`, `model/Model.kt:7`),
> which already stays usable while the device is locked.
>
> **One thing to decide.** Some parts are usable automatically today, and turning them off would break the device:
> - **Phone calls:** the dialer and the call screen (`kid/Device.kt:153`, `kid/Engine.kt:320`).
> - **Core system parts:** the keyboard, the system UI, the installer and the permission screens
>   (`kid/Device.kt:276`).
>
> I'd keep **calls** automatic, so a kid can always phone a parent or the emergency number, and list it in the card
> as "always on". If you want calls to be a parent's choice too, say so.
>
> The same list (`essential()`) also treats **every home app** as essential, which is how Sara got out. 0.17.1 brings
> her back to Family home. Once Family home is the default, other home apps could be dropped from that list
> altogether.

- **Remote Ring Device volume:** Add an option for the parent to choose the ring volume before triggering it (defaulting to 75%) for situations where full volume should be avoided.

> 💬 **Comment:** **Makes sense. Easy.** Add a volume slider in the **Ring device** dialog, from 25% to 100% with 75%
> as the default, sent with `CommandType.RING`. The device sets the alarm volume to that share of its maximum and
> puts the kid's own volume back when the ringing stops.

### Web Filtering

- **Optional DNS server & "Safe Networks" mode:** Running a dedicated AdGuard/DNS server should be optional. Parents who already handle DNS filtering on their home network should be able to designate "safe networks" (such as trusted home Wi-Fi SSIDs) where the Family app disables its own DNS filtering. As soon as the device leaves those safe networks, the Family app should automatically switch to on-device filtering (e.g., blocking TikTok or configured domains) so rules remain enforced anywhere.

> 💬 **Comment:** **Makes sense, but recognize a safe network by more than its name. Medium to large.**
>
> **Recognizing a safe network.** A Wi-Fi name is easy to fake: a kid can name a phone hotspot after the home Wi-Fi,
> and common names repeat between houses. Reading the name also needs location permission with location switched
> on. A stronger test: **a network is safe when the family's home hub answers on it and proves its key**. Family Kids
> already does that handshake on the LAN, so it needs no location permission and can't be faked. The Wi-Fi name can
> still label the network in the parent's list.
>
> **At home.** On a safe network, Family Kids switches Private DNS to automatic, so the router's DNS, which is the
> home filter, is used. Chrome must still have its own DNS-over-HTTPS turned off through Chrome's managed settings
> (Draft 5, section 4), or Chrome would go around the home filter. So Chrome's managed settings come first.
>
> **Away from home: two ways to filter on the device.**
> - **Private DNS** set to a filtering resolver: the hub's AdGuard through the public server, or a public family
>   resolver. Simple, but the family's own domain list only works with its own server.
> - **A DNS-only `VpnService` inside Family Kids**, made always-on and locked down by device owner
>   (`setAlwaysOnVpnPackage`). It checks each lookup against the blocklist in the kid's policy. It needs no server,
>   works with the family's own domains, and keeps working offline. It takes Android's single VPN slot, which is fine
>   on a kid's device.
>
> I'd build the `VpnService`, since it's the only one that keeps "the server is optional" true away from home.
>
> **On the TikTok example.** The TikTok **app** is already handled by the app rules. Domain filtering is for the
> website and for links that open in a browser.
