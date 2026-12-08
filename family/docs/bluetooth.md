# Connecting over Bluetooth

Fedora Family normally talks over your Wi-Fi. When a kid's device can't reach the family on the network (no Wi-Fi in
the car, at the grandparents', or the phone and the tablet on different networks), it falls back to Bluetooth and
connects straight to a parent's phone nearby.

Over Bluetooth everything works as on Wi-Fi: your locks and bonus time reach the tablet, its requests reach you, and
the tablet's time and status show in Family Parents. It is just as encrypted.

## What you need

- **Bluetooth on** on the kid's device and on the parent's phone.
- **Nearby devices allowed** for both apps. Family Parents and Family Kids ask for it the first time they open; if it
  was refused, turn it on under **Settings → Apps → Family Parents** (or **Family Kids**) **→ Permissions → Nearby
  devices**.
- **Family Parents running** on the parent's phone. It keeps running in the background, with a "Family hub is on"
  notification.
- The two devices **paired once** in Android's Bluetooth settings (below).

The home hub only works over the network, not over Bluetooth.

## Pair the devices once

Do this once for each kid's device, with each parent's phone you want it to reach. Pairing happens in Android's own
settings, not in the Fedora Family apps.

1. On the **parent's phone**, open **Settings → Connected devices** (on Samsung: **Connections → Bluetooth**) and turn
   Bluetooth on. Stay on that screen so the phone can be found.
2. On the **kid's device**, open **Settings → Bluetooth**, turn it on, and tap **Pair new device**. Pick the parent's
   phone from the list.
3. Both devices show the same code. Tap **Pair** on both.

That's all. You don't need to connect them by hand afterwards, and the pairing stays until you remove it.

## How the tablet chooses

The kid's device always tries the network first: an address you typed, the home hub, then the parents' phones on the
Wi-Fi. Only when none of them answers does it try Bluetooth, starting with the paired phone that worked last time.
Now and then it also tries its other paired devices, in case a different parent's phone is the one nearby.

While it is on Bluetooth it keeps checking the network, and moves back as soon as the family can be reached there
again.

## Good to know

- **Range** is about 10 metres, less through walls. Keep the parent's phone in the same room or the next one.
- **Stay connected**, if you turned it on under the kid's **Settings**, still applies: if the tablet can't reach the
  family over the network or Bluetooth for that time (10 minutes unless you changed it), it locks itself. Pairing
  first means a trip without Wi-Fi doesn't lock it. For longer stays away from both, allow it **Offline for 2 h**.
- **Sending a large app** to the tablet works over Bluetooth but is slow. Installs from Google Play are quick, since
  the tablet downloads the app itself.
- **Device owner tablets** work the same: pairing a phone isn't blocked.

## If it doesn't connect

- Check that Bluetooth is on on both devices, and that the parent's phone shows "Family hub is on" in its
  notifications.
- Check **Nearby devices** is allowed for both apps (see above).
- On the kid's device, open **Settings → Bluetooth**: the parent's phone should be under paired devices. If not, pair
  again.
- Phone makers' battery savers can stop Family Parents in the background. Open Family Parents once to start it
  again, and allow it to run in the background under **Settings → Apps → Family Parents → Battery**.

See also the [walkthrough](walkthrough.md) and the [FAQ](../README.md#faq).
