# Fedora Family — Feature Request - Draft 6

Thanks for the thorough review and for everything already shipped in 0.14.0 through 0.17.0. Everything in Draft 5 that I haven't commented on below looks great and is accepted as-is.

Here is my feedback and a few refinements on specific points:

### App Updates & Installation Flow

- **Silent or streamlined app updates:** Both the Parents and Kids apps should update silently if possible—or at least be streamlined as much as possible—so they don't require manually downloading and installing APKs.
- **Share-to-request flow for apps:** In addition to existing install flows, kids should be able to share an app directly from the Play Store to the Family app. Sharing should prompt the Family app to turn it into an app request, which the kid confirms before it is sent to the parents. (Since the Parents app already supports initiating installs via Play Store links, adding this share flow will make the whole process much smoother on both ends.)

### Server, Enrollment, Offline Mode & Notifications

- **LAN enrollment fallbacks:** Keeping enrollment strictly on the LAN is great, but it doesn't have to be limited solely to QR codes—other secure LAN-based fallback methods should remain available.
- **Offline-first schedule prompt:** Making offline-first enforcement the default works well, provided the app prompts the parent to configure a weekly schedule if one isn't already set up—otherwise, a child could end up with unlimited screen time while offline.
- **Modular notifications (Native + ntfy):** Notifications should be native to the Family app, which will work reliably once the public internet server architecture is in place. To give families flexibility, notifications can be built as a central module on the server where the family admin chooses during setup whether alerts are delivered directly to the app or routed through `ntfy`.

### Schedules, Locks & Extra Time Requests

- **Downtime hours past midnight:** Family Link handles cross-day downtime by letting parents set a start time on one day (e.g., Tuesday) and an end time on the next day (e.g., Wednesday), which works well in practice—the only flaw is that its UI doesn't make it obvious how dates are crossed. In the Parents app, please clearly display the start date/day, end date/day, and total downtime duration before the parent confirms the schedule. Also watch out for the PM-to-PM edge case (where Family Link forces a PM start and PM end to stay within the same day): both same-day and next-day options should be supported and explicitly controllable by the parent.
- **Extra time request controls & anti-spam:**
    - When a parent locks a child's device ad-hoc (manual lock), hide or disable the "Ask for more time" option for at least 10 minutes.
    - Add rate-limiting with progressive cooldowns (tapering down) on extra time requests in general so kids can't spam requests.
    - Give parents a toggle to temporarily disable extra time requests altogether, regardless of what state the device is currently in.
- **Always-allowed & essential apps:** Parents should be able to specify all essential apps themselves (such as Clock, Phone, Camera, prayer time apps, etc.) to remain usable even while the device is locked, rather than having the app enable any of them automatically. Since a device might have multiple similar apps installed and detection can be unreliable, the Family app should only provide suggestions, leaving everything configurable so nothing takes effect until a parent explicitly selects and confirms them.
- **Remote Ring Device volume:** Add an option for the parent to choose the ring volume before triggering it (defaulting to 75%) for situations where full volume should be avoided.

### Web Filtering

- **Optional DNS server & "Safe Networks" mode:** Running a dedicated AdGuard/DNS server should be optional. Parents who already handle DNS filtering on their home network should be able to designate "safe networks" (such as trusted home Wi-Fi SSIDs) where the Family app disables its own DNS filtering. As soon as the device leaves those safe networks, the Family app should automatically switch to on-device filtering (e.g., blocking TikTok or configured domains) so rules remain enforced anywhere.