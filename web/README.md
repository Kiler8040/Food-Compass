# Food Compass for iPhone – demo site (Docker)

A QR code for iPhone visitors at the demo. It opens the web version of Food Compass in Safari,
which can be added to the Home Screen and then starts like an app (no App Store, no Apple
Developer account). It has the shopping list, deals, recipe matching and the shortest route with
a demo walk. Android visitors get the Android app from the team.

## What the web version cannot do

The web version is a **visualisation only: it does not detect where the visitor is.** The dot on
the map moves with the demo walk, Picked / Skip, or a tapped zone, never with the beacons.
A web page cannot see our beacons on an iPhone, and there is no workaround:

- Safari has no Web Bluetooth (WebKit lists it as "Not Considering"), and every browser on the
  iPhone uses Safari's engine.
- Our five TEL0168 beacons send iBeacon signals (burned in, cannot be changed). iOS shows iBeacon
  signals only to installed apps through Core Location; it hides them even from apps that use
  Bluetooth directly, so Bluetooth browsers such as Bluefy cannot see them either.
- The Web Bluetooth scanning standard (`requestLEScan`, experimental even in Chrome) blocks iBeacon
  advertisements as well.

Real zone detection is only in the native apps. The iPhone app (`Food-Compass/ios/FoodCompassiOS.swiftpm`)
can only be installed from **Xcode on a Mac** with a free Apple ID, on an iPhone connected to that
Mac, and it **stops opening after 7 days** until it is installed again. Visitors can only get it
on their own iPhone through TestFlight, which needs a paid Apple Developer account.

## Start

Docker Desktop must be running.

```bash
./start.sh
```

This starts two containers:

| Container | What it does |
|---|---|
| `foodcompass-web` | nginx on <http://localhost:8080>: install page, web app, proxy to the AppServer |
| `foodcompass-tunnel` | Cloudflare quick tunnel: a public `https://….trycloudflare.com` address, no account needed |

The script prints the public address and a QR code, saves it as `qr-code.png` and opens
`/qr.html` (a full-screen QR code for the projector). The address changes every time the tunnel
starts, so start it once before the demo and leave it running.

Without the tunnel (visitors must be on the same Wi-Fi, plain HTTP):

```bash
./start.sh --local
```

Stop everything:

```bash
./stop.sh
```

## Pages

| Path | Content |
|---|---|
| `/` | Install page: "Add to Home Screen" steps on iPhone, a QR code on a computer |
| `/qr.html` | Big QR code for the screen |
| `/app/` | Web version (PWA) |
| `/api/…` | Proxy to `https://appserver.taild62fca.ts.net/api/…` (the app uses `/api/stores/1/data-v2`), cached for 30 s |
| `/ai/process-recipe` | Proxy to the AI recipe service (`https://appserver.taild62fca.ts.net/process-recipe`) |

The proxy keeps the web app on one address (the AppServer sends no CORS headers) and the cache
stops many phones at once from hitting Funnel's HTTP 429 limit. Everything the web app shows comes
from the server: zones, products, stock and the discounted (near-expiry) offers; only the product
pictures (emoji) are in the app. If the server is down, the web app uses the last copy it saved on
that phone; there is no built-in copy and no sample offers.

## Troubleshooting

- **Containers stay in "Created", `docker` commands hang:** Docker Desktop itself is stuck.
  Quit it (menu bar whale → Quit, or Force Quit), start it again and wait until it says
  "Engine running", then run `./start.sh` again.
- **The QR code points to an old address:** the quick tunnel gets a new address on every start.
  Open `/qr.html` on the new address, or use the freshly saved `qr-code.png`.
- **Another server instead of this Mac:** copy this folder there and run `docker compose up -d --build web`;
  put it behind that server's own HTTPS (for example Tailscale Funnel on a path).

## Web version

Plain HTML/CSS/JavaScript in `site/app/`, no build step. `store.js` holds the same rules as the
native apps: server format, the fifth shelf row in the Drinks & Frozen zone, side walkways, categories, sample
deals, Dijkstra + Held–Karp route, directions. `app.js` holds the screens.
