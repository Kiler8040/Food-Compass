# Food Compass for iPhone (Swift / SwiftUI)

iPhone version of Food Compass, built from the Mac app (`../FoodCompassMac`) with the same route
planning, recipe matching, deals and 3D live navigation. iPhone-specific:

* **Beacons** are detected with Core Location iBeacon ranging (iOS hides iBeacon data from plain
  Bluetooth scanning). The app asks for **location** permission for this; nothing leaves the phone.
* **Compass**: in the live view the 3D view and arrow turn with the phone. Tap the compass button
  (right side) and align it once per store: face the way the blue route goes and tap *Aligned*.
  A yellow banner says "Turn left / right / around to face your route" when you face the wrong way.
* Faster zone detection (median of 3, 4 dB margin, 1-second windows), the same as the Android app.
* **Step tracking** (walking-person button in the live view, on by default): your own steps move the
  blue dot along the route, and walking right past a beacon puts the dot on that beacon. Needs the
  accelerometer, so it only appears on a real iPhone, not in the Simulator. **Preview** in the live
  view flies the dot along the route to the next stop and then back to where you really are; your
  own steps keep being counted meanwhile.
* **Home with a bottom menu** (Home · Deals · Recipe · My list), near-expiry deals and a store map.
  All store data (zones, map, products, stock, offers) comes from the store server; the app adds
  nothing of its own. Offers appear only when the server sends deliveries with a discount.

## Run it on your iPhone

Needs **Xcode** (free, Mac App Store) and an Apple ID. A free Apple ID works; the app then stays
on the phone for 7 days before it has to be installed again from Xcode.

1. Install Xcode, open it once and let it install the iOS components it asks for.
2. Xcode → Settings → Accounts → **+** → Apple ID → sign in.
3. Double-click `FoodCompassiOS.swiftpm` (this folder) – it opens in Xcode as an app project.
4. In the left sidebar click **Food Compass** → *Signing & Capabilities* → **Team**: choose your
   Personal Team. If Xcode says the bundle identifier is taken, change it, e.g.
   `nl.fontys.foodcompass.ios.<yourname>`.
5. Connect the iPhone with a cable, unlock it and tap **Trust**.
   On the iPhone: Settings → Privacy & Security → **Developer Mode** → on (the phone restarts).
6. At the top of Xcode choose your iPhone as run destination and press **▶ Run**.
7. First time only: on the iPhone go to Settings → General → VPN & Device Management → your Apple ID
   → **Trust**, then open Food Compass.

No beacons nearby? Use the antenna button (Simulate beacons) on the route screen, tap your zone on
the map, or press Preview in the live view to see the way to the next stop.

## Code

```
Sources/Data/         models, server loader, shopping list & pace, navigation state
Sources/Domain/       route optimizer (Dijkstra + Held–Karp / 2-opt), turn-by-turn, deals, recipes
Sources/Positioning/  ZoneEstimator, iBeacon ranging (BeaconScanner.swift), Compass.swift
Sources/UI/           SwiftUI screens; UI/Live = 3D live navigation
```

## Server sign-in and recipes (same as the Android app, 1 Dec 2026)

- **Firebase anonymous sign-in** (`Data/FirebaseAuth.swift`): the app signs in anonymously in the
  Android app's Firebase project through the Firebase Auth REST API (no Firebase SDK) and sends the
  ID token as `Authorization: Bearer …` to the store server and the AI server. The refresh token is
  kept in the Keychain. If sign-in fails, the store comes from the last saved copy.
- **AI v2 recipes** (`UI/RecipeView.swift`): requests use `input_type` and `response_version: 2`.
  Matches above 0.7 are selected; otherwise the shopper picks one of up to three candidates
  (similarity shown) or taps *Skip ingredient*. Products are only added when every orange row is
  chosen or skipped. An older server answer (one product per row) is still accepted.
- **Instagram**: paste a public reel/post link into the recipe field, or copy it in Instagram and tap
  **Paste** on the recipe screen to import it right away. Android can receive the link from the
  share sheet; on iOS that needs a Share Extension, which a Swift Playgrounds app package cannot
  contain.
