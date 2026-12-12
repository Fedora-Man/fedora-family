# Fedora Family

Parental controls for Android phones, tablets and TVs that work inside your home: no account, no cloud, no
subscription. The family's settings live on the parents' phones (and, if you want, on a small home hub), and
everything between the devices travels over your own Wi-Fi, encrypted.

It is two apps built from one code base, and an optional home hub:

| | Who installs it | What it does |
| --- | --- | --- |
| **Family Parents** | Both parents | The first parent taps **Start a new family** and becomes its admin; the other parent taps **Join with an invite code**. Both can approve kids' devices, set the rules, give time, lock and answer requests, each without the other's phone. Only the admin invites or removes the other parent and removes kids. |
| **Family Kids** | Each kid's tablet or phone | Applies the rules on its own: opening hours, daily screen time, breaks, allowed apps and the lock. It also has a kid-friendly home screen. |
| **Home hub** (optional) | A container on an always-on computer at home | Keeps a copy of the family so the kids' devices stay in reach while the parents' phones are out or asleep. |

Requirements: Android 8.0 or newer on every device. The home hub runs anywhere Docker does.

**New here? See the [walkthrough with pictures](family/docs/walkthrough.md).** Also:
[Using the home hub](family/docs/home-hub.md) · [Connecting over Bluetooth](family/docs/bluetooth.md).

## Download

Get the apps from the [latest release](https://github.com/Fedora-Man/fedora-family/releases/latest):

- `FedoraFamily-<version>-parents-release.apk` for both parents' phones
- `FedoraFamily-<version>-kids-release.apk` for each kid's device
- `FamilyHub-<version>-docker.zip` for the optional [home hub](#the-home-hub), or use its ready-made container image

Android asks to allow installing apps from your browser or file manager the first time. To build them yourself, see
[Building](#building).

## Contents

- [Download](#download)
- [Setting up](#setting-up)
- [What you can do](#what-you-can-do)
- [What the kid sees](#what-the-kid-sees)
- [How the devices talk](#how-the-devices-talk)
- [The home hub](#the-home-hub)
- [Device owner: the strongest protection](#device-owner-the-strongest-protection)
- [Removing a device](#removing-a-device)
- [FAQ](#faq)
- [Building](#building)
- [Code](#code)
- [Limits and what isn't tested](#limits-and-what-isnt-tested)

## Setting up

1. **Start the family.** Install Family Parents on your phone, open it, tap **Start a new family**, and give the
   family and yourself a name. Your phone is now the family's admin.
2. **Add each kid's device.** Install Family Kids on it and open it. Allow what it lists (see
   [Setting up a kid's device](#setting-up-a-kids-device)), type the kid's name and tap **Ask to join**. Family
   Parents shows the request with a six-digit code: tap **Approve** if the kid's device shows the same code.
3. **Invite the other parent.** In Family Parents open **Parents and home hub** and tap **Invite the other parent**.
   The other parent installs Family Parents, taps **Join with an invite code** and types the code within 15 minutes.
   Their phone gets a full copy of the family from then on.
4. **Allow some apps.** Every app on a kid's device starts out blocked. Open the kid, then **Apps**, and allow what
   they may use, or use **Apps for all kids** for every kid at once.
5. **Optional: add a home hub** (see [The home hub](#the-home-hub)), and make the kids' devices
   [device owner](#device-owner-the-strongest-protection) for the strongest protection.

### Setting up a kid's device

Family Kids lists what it needs, each with a button that opens the right Android screen:

| Permission | Why |
| --- | --- |
| **Usage access** | Counts screen time and sees which app is open |
| **Display over other apps** | Puts the lock screen in front of apps that aren't allowed |
| **Protect from removal** | Device admin: the app can't be uninstalled, and the screen switches off when the device locks |
| **Install apps** | Lets a parent send apps to the device |
| **Watch apps (accessibility)** | Learns at once which app opened, closes split screen, and keeps battery savers from freezing the app. Reads nothing on the screen. |
| **Keep running** | Stays in touch with the family while the screen is off |
| **Family home screen** (recommended) | A home screen that shows only the apps the kid may use |

If Android says **"App was denied access"** or **"Restricted setting"** when you turn on accessibility, see
[the FAQ](#android-says-app-was-denied-access-when-i-turn-on-accessibility).

## What you can do

**On the home screen of Family Parents**

- **Requests** come first: a kid asking for more time (with a reason: homework, finishing a game, watching with the
  family), asking for a blocked app, saying they did a task, or having installed an app. Each has a one-tap answer.
- **Kids**: each kid with their picture, today's time, **+15 min**, **+30 min** and **Lock now**. A message with
  **Undo** confirms each tap; bonus time goes out only after the 5 seconds to undo it have passed.
- **Update** next to a kid's name, on the admin's phone, when a newer Family Kids is out. Tap it to update that kid's
  device or every kid's at once (see [How do the kids' devices get updates?](#how-do-the-kids-devices-get-updates)).
- **Rules for all kids**: apps, time and tasks that apply to every kid unless a kid has their own.
- **Family**: the parents, the home hub, updates, and the family's name.
- A chip under the family's name shows the connection at a glance; tap it for the details, such as the address to
  type into a device that can't find the family.

**For one kid** (tap their name)

| Tab | What's there |
| --- | --- |
| **Today** | Time used, bonus time (+15 min, +30 min, +1 h), **Lock the device now**, **Open outside its hours**, the **Emergency code**, **Ring device**, **Asking for more time** on or off, most-used apps and the activity log |
| **Time** | Opening hours and daily screen time for each day of the week, **Learn first**, and **Breaks**; a kid's own settings win over the ones for all kids |
| **Apps** | Allow or block each app, with filters (All, Allowed, Blocked, Asked for), a daily limit per app, its shelf on the kid's home screen, **Allow all Learn apps**, and **Essential apps** |
| **Install** | Send an app from Google Play (or an APK) to the kid's device, and see what is waiting there |
| **Settings** | Out of touch (keep the rules, or lock), the kid's home screen style and language, rename, and remove from the family |

**The rules in detail**

- **Opening hours and screen time.** The device opens at the start time and locks at the end time or when the day's
  time is used up, whichever comes first. A day can have no limit, or no screen time at all.
- **Hours past midnight.** A day can lock on the next day, up to noon: pick **Next day** by the lock time, for
  example Thursday from 08:00 to 00:30 on Friday. Before you save, the day reads **Opens Thu 08:00 → Locks Fri 00:30**
  with how long it is open and how long it then stays locked. Until it locks, the time after midnight is still
  Thursday's: Thursday's daily time, app limits and bonus. Friday starts counting at 00:30. Hours that would run into
  the next day's hours can't be saved.
- **Routines and the calendar.** A routine is a kind of day, such as 🏫 School, 🏖️ Holiday or 🤒 Sick day, with its own
  hours, daily time and app rules, and optionally **Only these apps**. Make them under **Routines and calendar**, then
  put one on dates: for all kids or some, from one date to another, for the whole day or part of it (a Sick day from
  08:00 to 14:00 with 1 hour). Part of a day has its own screen time; before and after it, the usual day applies with
  its own. A part of a day goes before a whole day, which goes before the usual week; when two plans of the same kind
  overlap, the one for a kid alone goes first, otherwise the newer one. The kid's device knows its plans for the next
  60 days, so it switches routines on and off by itself, also out of touch, and says which one is on.
- **Websites (Chrome).** On a device set up as device owner, Family sets up Chrome: no incognito, Chrome's own
  DNS-over-HTTPS off (so it can't go around a DNS filter at home), SafeSearch, and YouTube's Restricted Mode
  (off, moderate or strict) for YouTube in Chrome. Every site opens except the ones you block, or, for little kids,
  only the ones you allow. Set it for all kids under **Websites for all kids**, or for one kid under their **Web**
  tab. A kid asks for a site by sharing its link to **Ask a parent**; you answer **Allow**, **Today** or **Not
  now**. Other browsers stay blocked, as all apps are, unless you allow them.
- **Filter every app (DNS).** Turn it on in the same place, for a device set up as device owner. A DNS filter on the
  device then blocks the sites you block in every app, and makes Google, Bing and DuckDuckGo use SafeSearch and
  YouTube (the app too) use Restricted Mode. Other lookups go to the **DNS servers** you type, one or more IP
  addresses separated by commas (up to four; IPv4 or IPv6, not names). Leave it empty to use the network's own DNS:
  then only the sites you block are blocked. It starts with Cloudflare for Families. Some you can use:

  | Service | Blocks | DNS servers |
  |---|---|---|
  | Cloudflare for Families | Adult sites and malware | `1.1.1.3, 1.0.0.3` |
  | Cloudflare (malware only) | Malware | `1.1.1.2, 1.0.0.2` |
  | CleanBrowsing Family | Adult sites, proxies and VPNs, mixed content; SafeSearch | `185.228.168.168, 185.228.169.168` |
  | CleanBrowsing Adult | Adult sites; SafeSearch | `185.228.168.10, 185.228.169.11` |
  | AdGuard Family | Adult sites, ads and trackers; SafeSearch | `94.140.14.15, 94.140.15.16` |
  | Quad9 | Malware | `9.9.9.9, 149.112.112.112` |
  | OpenDNS FamilyShield | Adult sites | `208.67.222.123, 208.67.220.123` |
  | Your own (AdGuard Home, Pi-hole, NextDNS) | What you set there | its address, such as `192.168.1.2` |

  The service sees the sites the device looks up; sites you allow go to the network's own DNS instead. A server on
  your home network only answers at home, so away from home the device falls back to the network's own DNS. The
  filter works at home, away and offline from the home hub, and the kid can't turn it off. If you already filter DNS
  at home, turn on **At home, use the home network's own filter**: on the network where your home hub answers,
  Family steps aside. The kid's **Web** tab says whether the filter is on. Kids' devices on Family Kids before 0.25
  keep using one of the services they knew: the one matching what you typed, or the one picked before.
- **Weekend.** Pick the family's weekend under **Time for all kids**: Friday and Saturday, Saturday and Sunday,
  Friday only, or Thursday and Friday. The week starts the day after it, and a day's settings can be copied to the
  other school days or the other weekend days.
- **Breaks.** After 30, 45, 60 or 90 minutes of screen time, the device locks for a 5 to 20 minute break. Breaks
  don't use up screen time, a heads-up comes 2 minutes before, and putting the device down for as long as a break
  counts as one.
- **Learn first.** Play and Watch apps open only after 15, 30 or 60 minutes in Learn apps that day.
- **App limits.** An allowed app can have its own daily limit on top of the device's.
- **Always allowed.** Such an app works even while the device is locked and doesn't use up time, for example the
  phone app or a reading app.
- **Essential apps.** Under the kid's **Apps**, **Essential apps** lists the apps that look like the phone, clock,
  camera or prayer times. They are only suggestions: nothing changes until you tick some and tap **Set as Always
  allowed**.
- **Asking for more time.** A kid asks from the lock screen, including during a break and on your lock (from 10
  minutes after you locked it). After each ask without a yes, the next one waits longer: 5, 10, 20, 40, then at most
  60 minutes. A yes starts over, and each hour without asking takes a step off. On the kid's **Today** tab (or for all
  kids under **Time for all kids**), turn asking **Off until tomorrow** or **Off** until you turn it back on. Asking
  for apps and the emergency code aren't affected.
- **Ring device.** On the kid's **Today** tab, **Ring device** plays an alarm on the kid's device for up to 2 minutes,
  also on silent, at the volume you pick (75% unless you change it), with a big **Stop ringing** button on its screen.
  It reaches the device only while it's in touch.
- **Bonus time** is for today only. Given after closing time, it opens the device for that long from now.
- **Tasks to earn time.** Set tasks for all kids, such as "Tidy my room" for 20 minutes. A kid taps **I did it!**,
  you say yes or not yet, and a yes gives the minutes.
- **Out of touch.** A kid's device keeps its rules by itself when it can't reach the family: its hours, daily time,
  breaks and blocked apps go on as before, and a lock you set before stays on. A kid who joins from 0.19.0 on starts
  this way. What can't get through meanwhile is a new lock or change, so for that, tap **Stay connected** under the
  kid's **Settings**: then a device that can't reach the family for 10 minutes (or 1, 5, 15 or 30) locks itself, and
  opens again once it's back in touch. If a day has no daily limit and is open all day, the kid's page warns you,
  since that day would be unlimited while out of touch.
- **Changing the clock doesn't help.** A kid's device goes by the family hub's clock from its last connection, moved
  on by the time since, so setting the date or time forward while out of touch doesn't bring a fresh day or open
  hours early.
- **Split screen and pop-up windows** are switched off on kids' devices, since they would let one app hide beside
  another. Picture-in-picture video still works.
- **Guest mode.** When a friend or a sibling uses a kid's device, turn on **Guest mode** in the kid's **Guest** tab.
  The guest gets the kid's apps and hours, except the apps you change for the guest there. The guest's time is
  counted apart from the kid's, and bonus time given meanwhile is the guest's. The kid's tasks, requests, streak and
  picture are hidden. Turn it off (there, or **Turn off** on the kid's **Today** tab) and the kid's own day comes
  back exactly as it was. Only parents can turn it on or off.
- **Open outside its hours.** On the kid's **Today** tab, **Open outside its hours** opens the device for 30 min, 1 h
  or 2 h, whatever its hours, time and breaks say. Apps you blocked stay blocked. **Lock again** ends it early.
- **Emergency code.** If the device is locked and can't reach the family (no Wi-Fi, out of the house), tap **🆘
  Emergency code** there and read the six-digit code to the kid, over the phone if need be. They tap **🆘 Emergency
  code from a parent** on the lock screen and type it: the device opens for the time you picked, with no connection
  needed. Settings opens too, even if you blocked it, so the kid can turn Wi-Fi, Bluetooth or mobile data back on; it
  closes again when the code runs out. Each code works once, only within 30 minutes of being made, and only on that
  kid's device. After three wrong codes the device makes the kid wait before trying again, longer each time. The
  activity log shows the code once the device is back in touch, and locking the device ends it.

## What the kid sees

- **Their picture**: a buddy (an animal and a color) or a photo from the device, picked by the kid on the Family home
  screen. The parents see it too.
- **Their world**: the look of the Family home screen, also picked by the kid: Plain, Pastel, Space, Jungle or Candy,
  or a picture of their own from the device behind the apps. The picture stays on the device.
- **A greeting and the time left today**, with a heads-up 10 and 2 minutes before the time runs out (5 and 1 for an
  app with its own limit) and 2 minutes before a break.
- **Big tiles** for the apps they may use, on shelves (Play, Learn, Watch, Create); apps whose time is used up
  sleep under **Done for today**.
- **A friendly lock screen** that says why (bedtime, time used up, a break, a parent's lock, out of touch) and when
  it opens again, with buttons to ask for more time and tasks to earn it.
- **"isn't allowed yet"** with **Ask a parent** when they open a blocked app; the request reaches your phone at once.
- **Ask for an app from Google Play**: on the app's page in Google Play, **Share**, then **Family Kids**. The kid
  confirms, with a note if they like, and you get the request with **Allow**, which installs it.
- **Big kid** (words and times) or **Little kid** (big pictures, hardly any words), in English or Arabic.
- **For grown-ups**, Family Kids' own settings on the device (the hub's address, what keeps it running, leaving the
  family), opens only with a one-time code: in Family Parents open the kid, then **Settings**, and tap
  **Grown-up code**. It works without a connection and keeps the settings open for 10 minutes.

## How the devices talk

Devices find each other on the same Wi-Fi by themselves (mDNS), and fall back to Bluetooth when they aren't on a
network: pair a kid's device with a parent's phone once in Android's Bluetooth settings, as in
[Connecting over Bluetooth](family/docs/bluetooth.md). If a device can't find the family, type the address
shown when you tap the connection chip in Family Parents.

Without a home hub, both parents' phones are hubs. Each keeps a full copy of the family, kids' devices connect to
whichever they can reach, and the two phones share their changes whenever they reach each other. If both parents
changed the same thing while apart, the later change wins; nothing else is lost.

With a home hub, every device connects to it first, so the kids' devices stay in reach while the parents are out.
The parents' phones take over while it is off.

A kid's device keeps its own copy of its rules and applies them by itself, so the schedule, limits and blocked apps
keep working when no parent's phone is around. Changes arrive when it next connects.

Everything between devices is encrypted. When a device joins, it and the family end up sharing a secret, and every
connection after that proves both sides have it, so a copy of the app on another device can't take control of a
joined device or release it. Joining the family, taking an invite and pairing a home hub work only from the home
network (or Bluetooth): from anywhere else the hub refuses them, and the home hub's status page with its pairing code
opens on the home network only. Removing the other parent gives every kid's device a new secret, so the removed phone
can't reach them any more.

## The home hub

**Step by step, with pictures: [Using the home hub](family/docs/home-hub.md).**

The home hub is the same hub as in the parents' app, as a plain Java program in a container. A ready-made image,
`ghcr.io/fedora-man/fedora-family-hub`, runs on x86 and ARM computers alike: ZimaOS, Proxmox, Unraid, Synology,
TrueNAS, a Raspberry Pi, or any Linux computer with Docker.

1. Make a folder for it, for example `/DATA/AppData/fedora-family-hub` on ZimaOS, and put
   [`compose.yml`](family/server/compose.yml) in it (it is also in `FamilyHub-<version>-docker.zip` from the
   releases).
2. Set `TZ` in `compose.yml` to your time zone, and `HUB_ADDRESS` if the computer has several addresses.
3. In that folder run `sudo docker compose up -d`. On ZimaOS or in Portainer you can also paste the compose file
   into their "add a custom app" or "stack" screen.
4. Open `http://<its address>:47616`: the status page shows a code. In Family Parents open **Parents and home hub**,
   tap **Add a home hub**, and type the computer's address and the code.

It uses the host's network (`network_mode: host`) so the family's devices find it by themselves, like a parent's
phone, on port 47615. Its `data/` folder keeps the family. To update: `sudo docker compose pull` and
`sudo docker compose up -d`.

**On Proxmox**, run it in a Debian or Ubuntu LXC container with **Nesting** turned on (Options → Features), or in a
VM, with Docker installed. Give the container or VM a network card on your LAN bridge (usually `vmbr0`), so it has
an address on the same network as the phones and tablets. If the Proxmox firewall is on, allow TCP 47615 and 47616
and mDNS (UDP 5353). If devices still don't find it, multicast isn't crossing the bridge: set `HUB_ADDRESS`, or type
the hub's address on the devices.

To build the image yourself instead: `family/server/dist.sh` puts the program, the `Dockerfile` and `compose.yml`
in `family/server/build/dist`; add `build: .` to the compose file and run `sudo docker compose up -d --build`.

To reach the hub away from home, give it an internet address such as `wss://family.example.com` under **Away from
home**: kids' tablets and parents' phones then reach it from anywhere, through your own reverse proxy or the one built
into the hub (`PUBLIC_DOMAIN`). Only devices already in the family get in; joining stays on the home Wi-Fi. See
[Reaching it away from home](family/docs/home-hub.md#reaching-it-away-from-home). Away from home, Family Parents hears
about kids' requests over its own connection to the hub, or, to save battery, the hub wakes it through a push app
such as ntfy: see [Notifications away from home](family/docs/home-hub.md#notifications-away-from-home). A VPN address such as Tailscale's under
**Addresses** works too, for the parents' phones. **Remove the home hub** makes it forget the family.

## Device owner: the strongest protection

Android reserves some powers for a *device owner* app. As device owner, Family Kids:

- switches blocked apps off at system level, so they can't open anywhere, also not in split screen
- pins the lock screen, so nothing can be opened over or beside it
- can't be force-stopped or uninstalled, and closes safe mode, factory reset, extra users and changing the clock
- greys out airplane mode and the Wi-Fi switch while the device must stay connected
- installs and uninstalls apps you send without a tap on the device
- sets the Family home screen for good

Android only lets an app become device owner from a computer, on a device with **no accounts** on it. That doesn't
need a factory reset:

1. On the device, remove every account under **Settings → Accounts**: Google, the maker's (Samsung, Honor…), and
   any game's. Signing out of a Samsung account may ask for its password; game accounts usually only go away by
   uninstalling the game.
2. Turn on **Developer options → Wireless debugging** (or USB debugging) and connect from a computer with `adb`.
3. Run `family/tools/setup-kid.sh [adb serial]`, or by hand:
   `adb shell dpm set-device-owner dev.darkv.fedorafamily.kids/dev.darkv.fedorafamily.kid.AdminReceiver`
4. Sign back in to the accounts, and reinstall anything you removed.

Without device owner everything else works the same, but blocked apps are covered by the lock screen rather than
switched off, and Android asks on the device before each install and uninstall.

## Removing a device

On the admin's phone, open the kid, then **Settings → Remove from the family**. The device is released the next time
it connects. The remove dialog also shows a **release code**: typed into Family Kids under **Leave family**, it frees
the device without any hub, for example when the parents' phones are gone. Note it somewhere when you set a device
up. After release, Family Kids offers to stop being device owner, which it must do before it can be uninstalled.

## FAQ

### Does it need an account, the internet or a subscription?

No. There is no account and no server: the family lives on your own devices, and they talk over your own Wi-Fi or
Bluetooth. Nothing is sent anywhere else.

### Do the rules still work when the tablet leaves the house?

Yes. A kid's device keeps its rules and applies them by itself: hours, screen time, breaks and blocked apps all keep
working. What needs a connection is your changes reaching it. Because a lock you send would otherwise never arrive, a
device that can't reach the family locks itself after 10 minutes (you can change that, or allow it offline for a
trip, under the kid's **Settings**). With a home hub that has an internet address (**Away from home**), it stays in reach anywhere it has internet.

### Does it work without Wi-Fi?

Yes, over Bluetooth, when a parent's phone is nearby: pair the kid's device with the parent's phone once in Android's
Bluetooth settings, and it connects that way whenever it can't reach the family on a network. See
[Connecting over Bluetooth](family/docs/bluetooth.md).

### Android says "App was denied access" when I turn on accessibility

Android blocks some settings for apps installed from a file instead of a store. On the kid's device open
**Settings → Apps → Family Kids**, tap **⋮** at the top and **Allow restricted settings**, then turn on
**Settings → Accessibility → Installed apps → Family Kids** again.

Some Samsung tablets don't show that **⋮** menu. Then unlock it from a computer with `adb`:

```sh
adb shell appops set dev.darkv.fedorafamily.kids ACCESS_RESTRICTED_SETTINGS allow
```

### The kid's device keeps showing "out of reach", or the rules stop for a while

The phone maker's battery saver is freezing Family Kids. Turn on **Watch apps (accessibility)** and **Keep running**
in Family Kids; the accessibility service keeps it awake. Honor and Huawei devices are the strictest about this.

### Can my kids get around it?

Family Kids closes the common ways round it: it can't be uninstalled while it is device admin, split screen and
pop-up windows are closed, a device out of touch locks itself, and apps a kid installs stay blocked until you allow
them. Once Family home is the home screen, another one (the tablet maker's own launcher, made the default again) brings
the kid straight back to Family home, and the kid's page in Family Parents says so. Block **Settings** under the kid's **Apps** so they can't switch permissions off; you can allow it for a moment
when you need it. Device owner closes the rest: force-stopping the app, safe mode, factory reset, changing the clock
and airplane mode. If your kids are determined, set it up as
[device owner](#device-owner-the-strongest-protection).

### Why is every app blocked at first?

So that nothing new slips through: an app the kid installs later is blocked too, until you decide. Allow apps under
the kid's **Apps** tab, or for every kid under **Apps for all kids**. **Allow all Learn apps** allows the educational
ones in one go.

### Can my kid make and answer calls while the device is locked?

A blocked phone app still shows incoming calls so they can be answered, but the kid can't make calls with it. To let
a kid call any time, set the phone app to **Always allowed**.

### How do I install an app on my kid's device from my phone?

Open the kid, then **Install**. Tap **Open Google Play**, find the app, tap **Share** and **Copy link**, come back and
tap **Paste**, then **Install on …'s device**. Google Play opens on the kid's device at that app, and someone taps
Install there; as device owner, an APK installs without that tap. You can also send an APK file or link under
**Other ways**.

### How do breaks work?

Under **Time** (for one kid, or for all kids), pick how often (every 30, 45, 60 or 90 minutes of screen time) and how
long (5 to 20 minutes). Two minutes before, the kid gets a heads-up; then the device locks for the break and opens by
itself after it. Breaks don't use up screen time, and a pause away from the device as long as a break counts as one.

### Our weekend isn't Friday and Saturday

Pick yours under **Time for all kids → Weekend**: Friday and Saturday, Saturday and Sunday, Friday only, or Thursday
and Friday.

### What if a parent's phone is lost or replaced?

The other parent's phone has a full copy of the family and keeps controlling the kids. A home hub also keeps a copy.
If the admin's phone is lost for good, the other parent can still do everything except invite a new parent or remove
kids. The release codes free the kids' devices without any phone.

### Does the other parent need a different app?

No. Both install Family Parents: the first to start the family is the admin, the other joins with an invite code.
(Before version 0.10 there were two apps; see [Upgrading from 0.9](#upgrading-from-09).)

### Can a friend use my kid's tablet?

Yes: turn on **Guest mode** in that kid's **Guest** tab in Family Parents. The tablet greets the guest, shows the
kid's apps minus any you blocked for the guest, and keeps the guest's time apart, so it doesn't use up the kid's.
Turn it off when the friend leaves, and everything is the kid's again. The kid can't turn it on or off.

### How do the kids' devices get updates?

The hubs (the home hub and the parents' phones) look for a new release on GitHub every few hours. When a kid's device
has an older Family Kids, the admin's phone gets a notification and shows **Update** next to that kid's name. Tap it,
then **Update** for that kid or **Update all kids**. To skip that from now on, the admin turns on **Update kids'
devices by themselves** under **Family**, **Updates** (or taps **Update all, and from now on by themselves**): then
every kid's device gets each new Family Kids once it is out, one try per version.

The kid's device then downloads the new version from GitHub and installs it over the old one, keeping the family and
its rules. On a [device owner](#device-owner-the-strongest-protection) tablet that happens by itself; on other
tablets Android may ask someone at the tablet to tap **Update**. While it runs the tag says **Updating…**, and the
kid's activity shows how it went.

### How does Family Parents get updates?

When a new release is out, Family Parents shows **Family Parents … is out** at the top of its home screen. Tap
**Allow** once to let it install apps (Android asks this of any app that installs updates), then **Update**. Android
asks to confirm that first update; after it, Family Parents installs itself, so later updates go through by themselves
with no tap. Some phone makers still ask each time.

Family Parents starts that first update by itself too, once it is allowed to install apps: Android's confirmation then
comes as a notification, once. To skip even that, install Family Parents from a computer the first time, as its own
installer, and allow it to install apps:

```sh
adb install -i dev.darkv.fedorafamily.admin FedoraFamily-<version>-parents-release.apk
adb shell appops set dev.darkv.fedorafamily.admin REQUEST_INSTALL_PACKAGES allow
```

Every update after that goes through with no tap. **Family**, **Updates** shows which version the phone has and
whether updates go through by themselves.

### Can the updates come from the home hub instead of GitHub?

Yes. A home hub image can carry the apps: put the release's `FedoraFamily-<version>-kids-release.apk` and
`FedoraFamily-<version>-parents-release.apk` in the image's `apps/` folder (the image workflow takes them from the
release; `family/server/dist.sh` takes them from your last `assembleRelease`). The hub then offers that release
itself and never asks GitHub. The APKs travel from the home hub to the parents' phones and the kids' devices over the
family's own encrypted connections, so the devices need nothing but their hub, and the hub is always at least as new
as the apps. Updating the hub's image is then the only update by hand.

A build whose apps should never reach GitHub at all sets `-PfamilyReleasesApi=` (empty): the hubs in Family Parents
then hear of releases only from the home hub. `RELEASES_API` does the same for a home hub without apps inside.

The home hub is updated by hand: see [Updating](family/docs/home-hub.md#updating). Update the home hub and both parents'
phones together, since a hub only understands changes from versions up to its own.

### Does it work on Android TV?

The apps include TV support (Family Kids shows on a TV's home screen), but it hasn't been tested on a TV yet.

### Where do the kids' photos go?

Only to the family's own devices: the photo is made small on the kid's device and sent, encrypted, to the parents'
phones and the home hub.

## Building

You need a JDK (21 or newer) and the Android SDK, with `JAVA_HOME` and `ANDROID_HOME` set.

```sh
. tools/env.sh
./gradlew :family:testParentsDebugUnitTest   # rules, breaks, bonus time, the encrypted handshake, copies agreeing
./gradlew :familyhub:test                    # the home hub with a parent and a kid's device over real sockets
./gradlew :family:assembleRelease            # family/build/outputs/apk/{parents,kids}/release/
```

Release builds are signed with your local debug key, which is fine for your own devices. To share APKs, sign them
with your own key: set `SIGNING_KEYSTORE` (the keystore file), `SIGNING_PASSWORD` and `SIGNING_KEY_ALIAS`. A build of
your own on top of a release can take `-PfamilyBuild=1` (2, 3, …): 0.28.0 then becomes 0.28.0.1, newer than the release
it is built on and older than the next.

`family/tools/emulators.sh` starts three emulators (admin, kid, other parent) and installs the apps.
`family/tools/ui.sh` taps and types by the text on screen, for driving them from a terminal.

## Code

- `src/main`: shared by both apps. `model/` is the family, the rules and the pure functions that decide whether a
  device or an app is locked; `model/Sync.kt` is the change log both parents' phones keep and how two copies are
  brought together. `net/` is the protocol, encryption, discovery and the client's connection.
- `src/hub`: the hub itself, plain Kotlin, shared by the parents' app and the home hub.
- `src/manager`: the parents' screens and the phone's hub.
- `src/parents`: Family Parents' first screen: start a family or join one.
- `src/kids`: Family Kids: the engine that applies the rules every second, the device-owner controls, the lock
  screen and the home screen.
- `server`: the home hub: the hub as a JVM program, mDNS with jmDNS, its status page and the container files.

## Limits and what isn't tested

- Tested with Android 16 emulators, and with a Samsung Galaxy Tab A9+ (Android 15, now set up as device owner) and
  an Honor tablet (Android 16) as kids' devices, over Wi-Fi and over Bluetooth. **Android TV is written but hasn't
  been run.**
- The home hub was run in Docker on a Linux computer with emulators: pairing, a kid joining through it, Lock now, the
  hub going away and coming back. It hasn't been run on Proxmox or on an ARM computer yet.
- Google Play can't install silently, so a Play install needs a tap on the kid's device. Google Play is usable there
  for up to 10 minutes while such a request waits.
- Opening hours can't run past midnight.
- Only the admin can invite. If the admin's phone is lost for good, the other parent can't invite a new parent or
  remove kids.
- Family Parents is in English; Family Kids is in English and Arabic.

## Upgrading from 0.9

Until 0.10 there were separate Family Admin and Family Parent apps. Family Parents replaces both and keeps Family
Admin's app id, so on the admin's phone it installs over Family Admin and keeps the family. On the other parent's
phone, install Family Parents, join again with a new invite code from the admin, and uninstall Family Parent.

The kids' pictures and breaks need the home hub updated to 0.10.1 or newer, if you have one.

## License

GPL-3.0. See [LICENSE](LICENSE).
