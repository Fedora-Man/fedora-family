# Using the home hub

The home hub is optional. Without it, the parents' phones are the family's hubs, and a kid's tablet can only reach
the family while one of those phones is around and awake. With a home hub on an always-on computer at home, every
device connects to it first:

- the kids' tablets stay in reach while both parents are out, so a lock or bonus time from your phone still arrives
- requests from the kids reach both parents, wherever they are, if the hub can be reached from outside (see
  [Reaching it away from home](#reaching-it-away-from-home))
- the family has one more copy of its settings, on a computer instead of a phone

If the hub is switched off, nothing breaks: the parents' phones take over until it is back.

> The pictures come from a test setup. The hub's address in them (`10.0.2.2`) is how a test phone sees the computer;
> yours will be an address on your home network, such as `192.168.1.10`.

**Steps:** [1. Run the hub](#1-run-the-hub) · [2. Pair it with the family](#2-pair-it-with-the-family) ·
[3. Check it works](#3-check-it-works) · [Reaching it away from home](#reaching-it-away-from-home) ·
[Updating](#updating) · [Removing](#removing-it) · [Problems](#problems)

---

## 1. Run the hub

You need a computer at home that is always on and runs Docker: a NAS (ZimaOS, Unraid, Synology, TrueNAS), a Proxmox
server, a Raspberry Pi, or any Linux computer. The hub's ready-made image, `ghcr.io/fedora-man/fedora-family-hub`,
works on both x86 and ARM computers.

All you need is one file, [`compose.yml`](../server/compose.yml). Before starting it, change one line in it:

```yaml
      TZ: Etc/UTC       # your time zone, such as Europe/London
```

Set it to your time zone (for example `Asia/Dubai` or `America/New_York`). The hub's day starts at midnight there,
as on the kids' devices.

### On ZimaOS

Use [`zimaos.yml`](../server/zimaos.yml) instead of `compose.yml`: it is the same hub, with a tile on the ZimaOS
dashboard that opens its status page. Set its `TZ` line as above, then:

1. Open **App Store**, tap **Custom App** (the **+** at the top), and import `zimaos.yml` (pick the file, or paste
   its contents).
2. Install. **Fedora Family Hub** appears on the dashboard; the family is kept in
   `/DATA/AppData/fedora-family-hub/data`.

If the hub already runs from a folder with `sudo docker compose up -d`, move it over without pairing again: in that
folder run `sudo docker compose down`, then
`sudo mkdir -p /DATA/AppData/fedora-family-hub && sudo cp -a data /DATA/AppData/fedora-family-hub/`, and install
`zimaos.yml` as above.

### On Proxmox

Proxmox runs virtual machines and containers rather than Docker itself, so the hub runs inside one of them:

1. Create a Debian or Ubuntu **LXC container** with **Nesting** turned on (the container's **Options → Features**), or
   a small VM. Give its network card the **LAN bridge** (usually `vmbr0`), so it gets an address on the same network
   as your phones and tablets.
2. Install Docker in it.
3. Put `compose.yml` in a folder and run `sudo docker compose up -d` in that folder.

If the Proxmox firewall is on, allow TCP ports **47615** and **47616** and UDP **5353** (used to find the hub on the
network) for that container or VM.

### On anything else with Docker

Put `compose.yml` in a folder and run `sudo docker compose up -d` in it. In Portainer or a similar tool, paste the
contents of `compose.yml` as a new **stack**.

The hub keeps everything in the `data/` folder next to `compose.yml`. Back that folder up with the rest of the
computer.

## 2. Pair it with the family

Pairing is done once, from the **admin's** phone.

1. On the computer, or any device on your home network, open the hub's status page at
   `http://<the computer's address>:47616`. It shows an eight-character **code** and the computer's address.

<p><img src="home-hub/status-code.webp" width="560" alt="The hub's status page: not paired yet, with the code D2MC MRV2 and the server's address"></p>

2. In **Family Parents**, scroll to the bottom of the home screen and open **Parents and home hub**. Tap
   **Add a home hub**.
3. Type the computer's address and the code, and tap **Pair**.

<p>
<img src="home-hub/add-panel.webp" width="260" alt="The Family page with the Add a home hub button">
<img src="home-hub/add-dialog.webp" width="260" alt="The Add a home hub dialog with the address and the code typed in">
</p>

The hub gets the whole family from your phone: the kids, the rules and the other parent. The other parent's phone
and the kids' devices learn about the hub the next time they connect, and connect to it from then on. Nothing needs
doing on them.

## 3. Check it works

- The Family page shows the home hub as **Connected** with its address.
- The chip under the family's name on the home screen says **✓ Connected through the home hub**.
- The hub's status page shows **Family hub is on**, with how many kids' and parents' devices are connected.

<p>
<img src="home-hub/connected.webp" width="260" alt="The Family page: Home hub, Connected, with its address">
<img src="home-hub/home-connected.webp" width="260" alt="The home screen chip: Connected through the home hub">
</p>
<p><img src="home-hub/status-on.webp" width="560" alt="The hub's status page: Family hub is on, kids' and parents' devices connected"></p>

A kid's device moves to the hub within a minute or so of hearing about it. While the hub is off, the chip says
**⚠ Home hub out of reach**, and the parents' phones are the hubs again until it is back.

## Reaching it away from home

At home, the devices find the hub by themselves. From version 0.24.0 the kids' tablets and the parents' phones can
also reach it over the internet, at an address such as `wss://family.example.com`. Then rules, time requests and
**Lock now** keep working while a kid is at school or a parent is at work. It is off until the admin turns it on.

Only devices that are already in the family get in this way. Before the hub answers at all, a device has to show a
signature made with its own secret; everything else, such as a scanner on the internet, gets a plain "404 Not Found".
Joining the family, inviting the other parent and pairing a hub still work **on the home Wi-Fi only**.

You need a name for your home on the internet (a domain, or a free dynamic DNS name such as one from DuckDNS)
pointing at your home's internet address. Then pick one of the following:

### With the proxy built into the hub

Best if you don't run a reverse proxy already. The hub's image has [Caddy](https://caddyserver.com) in it, which gets
a free certificate from Let's Encrypt by itself.

1. In `compose.yml` (or `zimaos.yml`), under `environment:`, add your name and run `sudo docker compose up -d`:

   ```yaml
         PUBLIC_DOMAIN: family.example.com
   ```

2. On your router, forward port **443** (TCP) to the hub's computer. If something on that computer uses port 443
   already, set `HTTPS_PORT: 47643` as well and forward the router's port 443 to port 47643 instead.
3. Wait a minute for the certificate, then check the status page: it shows the address to use.

### With your own proxy

If you already run Caddy, Nginx Proxy Manager, Traefik or Cloudflare Tunnel, send the name to the hub's port
**47617** with WebSockets on. For example, in a Caddyfile:

```
family.example.com {
	reverse_proxy 192.168.1.10:47617
}
```

In Nginx Proxy Manager, add a proxy host for the name to the hub's address and port 47617, tick **Websockets
Support**, and get an SSL certificate for it. With Cloudflare Tunnel, add a public hostname for the service
`http://192.168.1.10:47617`.

### Then, in Family Parents

On the admin's phone open **Parents and home hub**, tap **Away from home**, type `wss://` and your name, and tap
**Save**. Every device in the family learns the address at its next connection, and uses it when nothing at home
answers; back home, it moves to the home network again within a minute. The chip on the home screen then says
**Connected over the internet**. To turn it off, empty the address and tap **Turn off**: the hub closes its port.

### Notifications away from home

When a kid asks for more time, an app or a site, Family Parents shows a notification, at home and away. Away from
home there are two ways for it to hear about it. The admin picks one under **Away from home**, below the address:

- **Family's own connection** (the default). Family Parents keeps its connection to the hub open all the time. It
  needs nothing else, but it uses some battery, and some phones' battery savers (Honor and Xiaomi in particular) cut it
  off now and then.
- **Through a push app such as ntfy.** Family Parents doesn't keep a connection open away from home. When a kid asks
  for something, the hub wakes the phone through a [UnifiedPush](https://unifiedpush.org) app on it, and Family
  Parents connects for a minute, fetches the request and shows its own notification, with the kid's name. The
  wake-up says nothing about your family: it is encrypted for the phone and holds only the word "wake", so the push service never
  sees names or requests. It uses less battery, because the push app keeps one connection for all its apps.

For the push app, install [ntfy](https://ntfy.sh) on each parent's phone (from F-Droid or Google Play) and open
Family Parents once. It registers with ntfy by itself, and the home hub panel says **This phone: woken through ntfy**.
ntfy uses the public ntfy.sh server unless you set your own in ntfy's settings, which then must be reachable from the
hub. Any other UnifiedPush app works too. A phone without a push app keeps its own connection, so it still hears about
everything. At home nothing changes: the phones are connected over the home Wi-Fi.

### Or with a VPN

Without a public name, a VPN into your home network such as **Tailscale** works for the parents' phones:

1. Install Tailscale on the hub's computer (or on your router) and on the parents' phones.
2. In Family Parents open **Parents and home hub**, tap **Addresses**, and add the hub's Tailscale address after the
   home one, separated by a comma. Devices try the addresses in that order.

<p><img src="home-hub/addresses.webp" width="300" alt="The Home hub addresses dialog"></p>

Kids' tablets away from home then use a parent's phone nearby (over Wi-Fi or [Bluetooth](bluetooth.md)).

## Updating

In the hub's folder:

```sh
sudo docker compose pull
sudo docker compose up -d
```

The `data/` folder, and with it the family and the pairing, stays as it is.

On ZimaOS, if you installed `zimaos.yml`: open the tile's menu on the dashboard, choose **Settings**, and **Save**
without changing anything. ZimaOS fetches the newest hub and restarts it. Over SSH,
`sudo docker pull ghcr.io/fedora-man/fedora-family-hub:latest` and then restarting the app does the same.

## Removing it

In Family Parents open **Parents and home hub** and tap **Remove the home hub**. The hub forgets the family and shows
a new code to pair with; each kid's device gets a new secret the next time it connects, since the hub knew them all.
Then stop the container with `sudo docker compose down`, and delete its folder if you won't use it again.

## Problems

**The devices don't find the hub.** The hub announces itself on the network (mDNS). Some networks don't pass that
along: Proxmox bridges, mesh Wi-Fi with "client isolation", or a guest network. Pairing with the typed address still
works, and the devices then use that address. If the computer has several network addresses, set the right one in
`compose.yml`:

```yaml
      HUB_ADDRESS: 192.168.1.10
```

**The status page doesn't open.** Check the container is running (`sudo docker compose ps`), and that ports 47615 and
47616 aren't blocked by a firewall on the computer.

**Pairing says the code is wrong.** The code changes when the hub is removed from a family. Reload the status page
and use the code it shows now.

**Away from home doesn't connect.** Open `https://` and your name in a browser: "404 Not Found" from the hub
means the way in works, and the problem is on the device (check its clock: it may be no more than 15 minutes off).
A browser error about the certificate or no answer at all means the router's port forwarding or the proxy isn't
right. With the built-in proxy, the hub's log shows Caddy's errors, starting with `Proxy:`.

**A phone away from home gets no notifications through ntfy.** Check the home hub panel in Family Parents says
**This phone: woken through ntfy**, and that ntfy is allowed to run in the background. The hub's log says
`Couldn't wake … phone` when the push server didn't take a wake-up: the hub must be able to reach it (ntfy.sh, or your
own ntfy server).

**Times are off by some hours.** Set `TZ` in `compose.yml` to your time zone and run `sudo docker compose up -d`
again.

See also the [walkthrough](walkthrough.md) and the [FAQ](../README.md#faq).
