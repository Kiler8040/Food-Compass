# BLE zone detection – test plan and proof for the customer

How Food Compass shows the customer *why* it thinks they are in a zone, and how the team tests
that it is right. Covers GitHub issues #155 (positioning accuracy), #191 (interference),
#192 (movement tracking), #193 (battery life and reliability).

## 1. Proof for the customer ("Why here?")

The app already decides the zone with the `ZoneEstimator` (median RSSI per beacon, ≥ −90 dBm,
≥ 4 dB ahead of the next zone, 2 windows in a row). `ZoneProof` turns the same numbers into
evidence the customer can see and check:

| Level | Shown as | Rule (last 10 one-second windows) |
|---|---|---|
| STRONG | **Proven by beacons** (green) | own beacon ≥ 8 dB ahead, ≥ −80 dBm, strongest in ≥ 8 of 10 s |
| LIKELY | **Likely** (blue) | own beacon ≥ 4 dB ahead, strongest in ≥ 6 of 10 s |
| WEAK | **Not sure** (amber) | between two zones, beacon not heard, or just walked in |
| MANUAL | **Picked by you** (grey) | customer tapped the zone – nothing measured |
| NONE | **No signal** (grey) | no store beacon, Bluetooth off, no permission |

Where: the positioning card on the route screen ("Why here? Show beacon signals") and the
position chip in the 3D live view (tap it). The panel shows one bar per zone beacon (strongest
first), the lead in dB, how stable it was ("stable 9/10 s") and a rough distance
(`d = 10^((−59 − RSSI) / 20)`, a hint only).

The customer can test it themselves: walk towards another zone and its bar grows while the old
one shrinks; the badge drops to *Not sure* between zones and returns to *Proven* inside the new zone.

Code: Android `positioning/ZoneProof.kt`, `ui/components/ZoneProofPanel.kt`;
iOS `Positioning/ZoneProof.swift`, `UI/ZoneProofPanel.swift`. Unit tests: `ZoneProofTest.kt`.

## 2. Set-up

* 5 TEL0168 beacons Z1–Z5 at their positions from the store data, batteries full.
* Tape a cross on the floor in every zone where a customer would stand (next to the shelf,
  ~1 m from the zone's beacon) and tape marks every 1 m along the walking route.
* Phone: Food Compass → home → beacon icon → **Beacon check**. Check that all 5 beacons are
  listed with a value (not "Not heard").
* Hold the phone at chest height in front of you, screen up, unless the condition says otherwise.

## 3. Tests

### T1 – Static distance (#155, calibration of the distance hint)
Beacon check → *Accuracy test recording*. For one beacon, stand 1, 2, 3 and 4 m away, type the
distance as label ("2 m") and record 30 s per distance. Save the CSV.

### T2 – Zone test (#155, #191) – the main proof
Beacon check → *Zone test*. For every zone: stand on its cross, pick the condition, tap
"I'm in …", stay still 15 s. Repeat 3× per zone for each condition:

| Condition | How |
|---|---|
| clear | nobody between you and the beacon |
| person in between | a teammate stands between you and the beacon |
| behind shelf | stand on the other side of the shelf from the beacon |
| phone in pocket | phone in trouser pocket |

5 zones × 4 conditions × 3 runs = 60 runs (≈ 20 min). **PASS per run:** expected zone confirmed
in ≥ 80 % of the seconds and median lead ≥ 4 dB. **Target:** ≥ 90 % of the *clear* runs pass and
≥ 80 % of all seconds overall show the right zone. Save the zone test CSV (and the RSSI recording
if it was running – it contains a note at the start and end of every run).

### T3 – Walk test (#192)
Start an RSSI recording at the entrance, walk the route at normal speed and tap **Mark** at every
tape mark. Do it 3×. In the live navigation, check that the badge reaches *Proven* within 3 s
after entering a zone. **Target:** at ≥ 80 % of the marks the strongest beacon belongs to the zone
the mark is in; zone change confirmed within 3 s.

### T4 – Reliability and battery (#193)
Record 5 minutes standing in the middle of the store. **Target:** every beacon ≥ 0.8 readings/s
(iPhone gives 1/s), no gap > 5 s. Repeat once a week with the same phone: a falling rate or more
gaps means the battery is getting weak. Note the start date of each battery in the table below.

| Beacon | Battery placed | Week 1 rate | Week 2 rate | Week 3 rate |
|---|---|---|---|---|
| Z1 | | | | |
| Z2 | | | | |
| Z3 | | | | |
| Z4 | | | | |
| Z5 | | | | |

## 4. Report

Copy the CSV files from the phone (Save CSV → Files / Drive) and run:

```
python3 tools/analyze_ble_tests.py zone-tests-*.csv foodcompass-rssi-*.csv > ble-test-report.md
```

The report contains: pass rate, accuracy per zone and per condition, a confusion matrix
(which zone the app said vs. where the tester stood), RSSI per distance with the fitted
path-loss model, the strongest zone at every walk mark, and readings/s and gaps per beacon.
If the fitted model differs a lot from −59 dBm / n = 2.0, update `measuredPowerAt1m` and
`pathLossExponent` in `ZoneProof` (both apps).

If a zone keeps failing: check the confusion matrix – almost always the neighbouring zone wins,
which means the two beacons are too close or the cross is too far from its own beacon. Move the
beacon or the cross, not the thresholds.
