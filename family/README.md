# Fedora Family

Parental controls for Android phones, tablets and TVs that work inside your home, with no account and no server.
It is two apps built from this one module, and an optional home hub for a NAS:

| App | Who installs it | What it does |
| --- | --- | --- |
| **Family Parents** | Both parents | The first parent taps **Start a new family** and becomes its admin; the other parent (one at most) taps **Join with an invite code**. Both get the same controls, including approving kids' devices, without needing the other's phone. Only the admin invites or removes the other parent and removes kids |
| **Family Kids** | Each kid's device | Applies the rules: locks, opens, blocks apps, counts time, installs and uninstalls apps |
| **Home hub** (optional) | A container on an always-on computer at home, such as a ZimaOS NAS | Keeps a copy of the family and is where every device connects first, so kids' devices stay in reach while the parents are out |

## How the devices talk

With a home hub, it is the default hub: kids' devices and both parents' devices connect to it, and a change made on
either parent's device reaches the kids and the other parent through it. A kid's device gets the home hub's addresses
with its rules and tries them first; while it is connected to a parent's device instead, it checks every minute and
moves back as soon as the home hub answers. The parents' devices are hubs themselves only while the home hub is out
of reach, exactly as without one.

Without a home hub, both parents' devices are hubs. Each keeps a full copy of the family's settings, and kids' devices connect to
whichever of the two they can reach. So either parent can lock, unlock, give time, allow apps and answer requests
without the other parent's device. The two parents' devices share their changes whenever they reach each other.
If both changed the same thing while apart, the later change wins; nothing else is lost.

Devices find each other by themselves on the same Wi-Fi, and fall back to Bluetooth when they aren't on the
network. For Bluetooth, pair the devices in the system Bluetooth settings once. If a device can't find a hub on
Wi-Fi, type the hub address shown at the top of Family Parents ("Can't find it? Type the hub's
address").

A kid's device keeps a copy of its rules and applies them by itself, so the schedule, limits and blocked apps keep
working when neither parent's device is around. Changes made while a kid's device is out of reach arrive when it
next connects to either parent's device.

Everything sent between devices is encrypted. When a device joins, it and the hub end up sharing a secret, and from
then on each side proves it has that secret on every connection. A copy of the app on some other device can't take
control of a joined device or release it. When the admin removes the other parent, each kid's device gets a new
secret the next time it connects to the admin's device, and the removed parent's device can't reach it after that.

## Setting up

1. **Admin.** Install Family Parents, open it, tap **Start a new family**, and give the family and yourself a name.
   - **Home hub (recommended).** Start it on the NAS (below). Open `http://<nas address>:47616`, which shows a code.
     In Family Parents tap **Add a home hub** and type the NAS's address and the code. It gets the family from your
     device, and from then on your devices meet there.
2. **Kids.** Install Family Kids on the kid's device, allow what it asks for (see below), type the kid's name and
   tap **Ask to join**. Family Parents shows the request with a six-digit code. Approve it from
   either if the kid's device shows the same code.
3. **The other parent.** On the admin's phone tap **Invite the other parent**. The other parent installs Family Parents,
   taps **Join with an invite code** and types the code within 15 minutes. It joins at the home hub, so the admin's device doesn't need to be
   around (without a home hub it joins at the admin's device). Their device gets the whole family and runs its own
   hub from then on.

### The home hub on ZimaOS

The home hub is the same hub as in the parents' apps, built as a plain Java program in a container
(`family/server`). On the computer:

```sh
family/server/dist.sh        # builds it into family/server/build/dist
```

Copy `family/server/build/dist` to the NAS, for example into `/DATA/AppData/fedora-family-hub` over the ZimaOS Files
share, and in that folder run `sudo docker compose up -d --build`. It uses the host's network, so the kids' devices
find it over mDNS like a parent's phone, on port 47615; port 47616 is its status page. Its `data/` folder keeps the
family; copying a newer build over the folder leaves it alone. Set `TZ` in `compose.yml` to your time zone, and
`HUB_ADDRESS` if the NAS has several addresses.

To reach it from a parent's phone away from home, put its Tailscale address under **Home hub → Addresses** after the
LAN one. **Remove the home hub** in Family Parents makes it forget the family and show a new code; each kid's device
gets a new secret, since it knew them all. The home hub and the admin's device share a secret that is never in the
family, so a removed parent's device can't pass itself off as the admin's there.

Every app is blocked until you allow it, the phone app too. A blocked phone app still shows an incoming call so it
can be answered, but the kid can't make calls with it. To let a kid call any time, set it to "Always allowed".
Allow apps for one kid
under their **Apps** tab, or for every kid under **Apps for all kids**. Apps installed later start out blocked too.

### Setting up a kid's device

Install the Family Kids APK on the device and open it. It lists four things to allow, each with a button that
opens the right Android screen:

1. **Usage access**, to count screen time and know which app is open
2. **Display over other apps**, to put the lock screen in front of apps that aren't allowed
3. **Protect from removal**, so the app can't be uninstalled, and the screen switches off when the device locks
4. **Install apps**, so a parent can send apps to the device
   - **Watch apps (accessibility)** and **Keep running**: the accessibility service tells Family Kids at once which app
     opened, and keeps phone makers' battery savers from freezing it. Honor tablets freeze apps with their own
     "PowerGenie" even when Android's battery setting allows them; while frozen, the rules stop and the device shows
     as out of reach. Turn it on under Accessibility → Installed (or Downloaded) apps → Family Kids, or over adb:
     `adb shell settings put secure enabled_accessibility_services dev.darkv.fedorafamily.kids/dev.darkv.fedorafamily.kid.WatchService`
5. **Family home screen** (recommended), a kid-friendly home screen. The kid picks a buddy and a color, and is
   greeted by name, with a sun ring showing the time left today. Only apps open to the kid are shown, on big
   tiles sorted into **Play**, **Learn**, **Watch** and **Create**; apps whose own time is used up sleep under
   **Done for today**. When the device is locked it says why and when it opens again. It can also be switched
   on later from the kid's app.

If Android says a setting is restricted, which it does for apps installed from a file, tap **Open the app's info
page**, then the three dots at the top, then **Allow restricted settings**, and try again.

Then type the kid's name and tap **Ask to join**. Nothing is enforced until the admin or a parent approves.

What the kid sees: their buddy (whose face shows the mood: sleepy at bedtime, excited about a yes), time left and
when the day's hours end, a heads-up 10 and 2 minutes before the time runs out (5 and 1 for an app with its own
limit), minutes left on each app tile that has its own limit, a streak of days in a row that ended before the time
ran out, and a lock screen that says why and counts down to when it opens again. An app that can't be opened says
why: not allowed yet (with **Ask a parent**), done for today, waiting for learning, or waiting for a parent's
decision. The setup checklist and connection details are folded away under **For grown-ups**.

When a parent installs or uninstalls an app from their device, Android shows a confirm prompt on the kid's device
that someone has to tap. A kid can't open that install or uninstall screen on their own.

Settings is an app like any other: block it under the kid's **Apps** tab to keep the kid out of it. A parent who
needs it on the kid's device can allow it from their own device for a moment.

Without device owner, Android always asks on the device before an app is uninstalled, and no ordinary app can
skip that. As device owner (below) uninstalls happen without asking.

### Optional: device owner

Android reserves a few things for a *device owner* app: installing and uninstalling without the confirm prompt,
blocking apps at system level so their icons grey out on any home screen, setting the family home screen, a lock screen that is pinned by the system, and closing
safe mode, factory reset, extra users, clock changes, airplane mode and switching Wi-Fi off. Android only lets a device owner be set from a computer,
on a device with no accounts on it. If you want that, run `family/tools/setup-kid.sh [adb serial]` on a freshly
reset device before signing in to Google. Everything else works the same without it.

## What you can do

- **Apps**: allow or block each app for one kid or for all kids. The lists show each app's icon, as the kid's
  device sends it, and blocked apps are greyed out. A kid's own rule wins over the rule for all
  kids. "Always allowed" apps also work while the device is locked and don't use up time.
- **Time**: for each weekday, the hours the device is open and how much screen time there is, for all kids
  (**Time for all kids**) or for one kid (their **Time** tab; a kid's own hours win, and **Use the time for all
  kids** goes back). The week is shown
  Sunday first, and a day's settings can be copied to the working days (Sunday to Thursday) or the weekend
  (Friday and Saturday). The device opens at
  the start time and locks at the end time or when the time is used up, whichever comes first. Apps can have
  their own daily limit as well.
- **Bonus time**: +15, +30 or +60 minutes for today, for the device or for one app. A kid can ask for more time
  from the lock screen, and you answer from the home screen. Bonus given after closing time opens the device for
  that long from now.
- **Lock now**: locks the device until you unlock it.
- **Tasks to earn time**: on the home screen, under **Tasks to earn time**, set tasks for all kids, such as "Tidy my
  room" for 20 minutes. A kid taps **I did it!** (each task once a day), you get a notification and say **Yes** or
  **Not yet**, and a yes gives the minutes for today.
- **Asking**: a kid asks for more time with a reason (homework, finishing a game, watching with the family), or asks
  for a blocked app from its lock screen. You answer from the home screen (**Asking for more time**, **Asking for an
  app**), and the kid's device shows the answer at once.
- **The kid's screen** (kid › Today › *name*'s screen): **Big kid** (words and times) or **Little kid** (big pictures,
  hardly any words); English or Arabic, laid out right to left; and **Learn first**: Play and Watch apps open only
  after 15, 30 or 60 minutes in Learn apps that day.
- **Staying connected**: a device out of touch with the family would never get your lock, so a kid's device that
  hasn't reached any family hub for a while locks itself, and opens again once it is back in touch. Any cause counts:
  airplane mode, Wi-Fi off or forgotten, or being away from home. The time is 10 minutes unless you pick 1, 5, 15 or
  30 on the kid's **Today** tab, and it runs whether the screen is on or off; a device that wakes up gets half a
  minute to reconnect first. The kid's log shows
  each time it happened. For a trip, allow it **Offline for 2 h**, or **Always allow**. As device owner, the airplane
  mode switch (Android 9+) and the Wi-Fi switch (Android 13+) are also greyed out while it must stay connected, and
  Wi-Fi is switched back on if it was off. If the home hub and both parents' devices are all off, the kids' devices
  lock too.
- **Getting new apps**: there is no asking from the kid's device. Allow Google Play when an app is needed; anything
  the kid installs stays blocked until you allow it.
- **Home screen shelves**: in an app's settings in Family Parents, **On the kids' home screen** picks
  Play, Learn, Watch or Create. Until you pick, the kid's device guesses from the app's own category.
- **Apps a kid installs**: if a kid installs an app by themselves, for example from Google Play when you allow
  it, the app stays blocked and you get a request to allow it, keep it blocked or uninstall it.
- **Install**: paste an app's Google Play link (in Google Play: Share, then copy the link), and the kid's device
  opens that app's Play page for someone to tap Install. Or pick an APK on your device, or give a link the kid's
  device downloads from. **Uninstall** is under
  the app in the kid's Apps tab. Without device owner, someone confirms each one on the kid's device.

## Leaving

Remove a kid's device in Family Parents on the admin's phone (kid > Today > Remove from family). It is released the next time it
connects. If the admin's device is lost, the other parent's device keeps controlling the kids. The remove dialog
also shows a release code for that kid. Note it somewhere
when you set the device up. Typed into Family Kids under **Leave family**, it releases the device without the hub.
After release, Family Kids offers to stop being device owner, which it must do before it can be uninstalled.

## Build and test

```sh
. tools/env.sh
./gradlew :family:testParentsDebugUnitTest # rules, bonus time, permissions, the encrypted handshake, three copies agreeing
./gradlew :familyhub:test                  # the home hub with an admin, a parent and a kid's device over real sockets
./gradlew :family:assembleRelease          # family/build/outputs/apk/{parents,kids}/release/
```

`family/tools/emulators.sh` starts three emulators (admin, kid, other parent) and installs the apps. All three
apps can also be installed on one emulator, where they find each other like separate devices would.
`family/tools/ui.sh` taps and types by the text on screen, for driving them from a terminal.

## Code

- `src/main`: shared by all three. `model/` is the family, the rules and the pure functions that decide whether
  a device or an app is locked. `net/` is the protocol, encryption, discovery and the client's connection
- `src/main/.../model/Sync.kt`: the change log both parents' devices keep, and how two copies are brought together
- `src/manager`: the management screens and the hub, shared by Admin and Parent
- `src/admin`: starting the family
- `src/parent`: joining with an invite
- `src/hub`: the hub itself, plain Kotlin, shared by the parents' apps and the home hub
- `src/kids`: the engine that enforces the rules every second, device-owner controls, the lock screen
- `server`: the home hub: the hub as a JVM program, mDNS with jmDNS, its status page, the container files

## Not tested, and limits

- The home hub was run in Docker on a Linux computer with the admin's and a kid's emulator: pairing, a kid joining
  through it, Lock now, the hub going away and coming back. **It has not been run on the ZimaOS NAS itself yet.**
  Parents' devices falling back to each other was tested with the hub code on the JVM, not on two phones.
- Tested on one Android 16 phone emulator, over the local network, both set up on the device and as device owner. **Bluetooth and Android TV are written but have
  not been run**, because the emulator has no Bluetooth.
- The family's settings live on the two parents' devices. With only the admin, there is no backup of them yet.
- Only the admin can invite. If the admin's device is lost for good, the other parent keeps full control of the
  kids but can't invite a new parent or remove kids.
- No app can make Google Play install silently, so a Play install needs a tap on the kid's device. Google Play is
  usable on that device for up to 10 minutes while such a request waits. **The Play path has not been run**: the
  test emulators have no Google Play.
- Opening hours can't run past midnight.

## Upgrading from 0.9

Until 0.10 there were separate Family Admin and Family Parent apps. Family Parents replaces both and keeps Family
Admin's app id, so on the admin's phone it installs over Family Admin and keeps the family. On the other parent's
phone, install Family Parents, join again with a new invite code from the admin, and uninstall Family Parent.
