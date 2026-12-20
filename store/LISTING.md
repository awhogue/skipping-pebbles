# Store listings

Assets in this folder are generated: `python3 store/tools/make_art.py` (icons, banner)
and `store/tools/watch_shots.sh` (watch screenshots from the gabbro emulator).

## Pebble appstore (developer.repebble.com/dashboard)

| Field | Value |
| --- | --- |
| App name | Skipping Pebbles |
| Category | Health & Fitness |
| .pbw | `watchapp/build/watchapp.pbw` (version from `watchapp/package.json`) |
| Small icon (80×80) | `store/icon-80.png` |
| Large icon (144×144) | `store/icon-144.png` |
| Banner (720×320, gabbro) | `store/banner-720x320.png` |
| Screenshots (gabbro, 260×260) | `store/screenshots/gabbro_1_run.png` … `gabbro_5_summary.png` |
| Website | https://github.com/awhogue/skipping-pebbles/releases/latest |
| Source code | https://github.com/awhogue/skipping-pebbles |
| Companion app | Leave empty until it's on Play (the field wants a Play Store URL); the description links GitHub Releases |

### Description

Paste-ready plain text: `store/pebble-description.txt`. Summary:

> Skipping Pebbles turns your Pebble Round 2 into a workout display for runs, walks,
> bike rides and treadmill sessions. **Requires the free Skipping Pebbles Android app**
> (see the companion app link) — your phone does the GPS tracking while your watch
> shows big, glanceable numbers.
>
> On the watch:
> • Start, pause, resume and finish workouts with the buttons — no need to touch your phone
> • Large distance and time, plus current pace, average pace, steps or lap time (press Down to switch)
> • Press Up to mark a lap; hold Up to switch between miles and kilometers
> • Treadmill mode estimates distance from your watch's step count
> • Run/walk intervals (90/30 by default, set on the phone): a big countdown, with buzzes before each switch
>
> On the phone:
> • GPS tracking for outdoor runs, walks and rides, even with the app closed
> • Live notification with time, average pace and distance
> • Spoken updates at the distance or time interval you choose (distance, total time, lap time, pace, lap pace)
> • Map of your route and a summary after every workout
> • Auto-laps every mile or kilometre
> • Treadmill workouts recalibrate to your stride when you enter the machine's distance
> • Log workouts manually
> • Saves to Health Connect so workouts show up in Google Fit, Fitbit and other apps
>
> Miles or kilometres. No account, no ads, no tracking: your workouts stay on your phone. Android only; Pebble Round 2 only.

### Release notes (1.0)

> First release.

## Google Play (if published there)

- **Title (30):** Skipping Pebbles
- **Short description (80):** GPS run, walk, bike & treadmill tracking with a Pebble watch display.
- **Full description:** reuse the Pebble description above, replacing the first paragraph with:
  > Skipping Pebbles tracks runs, walks, bike rides and treadmill workouts, and shows
  > your stats on a Pebble Round 2 watch. Start and control workouts from the watch
  > while your phone stays in your pocket. Requires a Pebble Round 2 with the Skipping
  > Pebbles watchapp (free in the Pebble appstore) and the Pebble app by Core Devices.
- **App icon (512×512):** `store/icon-512.png`
- **Category:** Health & Fitness
- **Privacy policy:** https://github.com/awhogue/skipping-pebbles/blob/main/PRIVACY.md
- Still needed: feature graphic (1024×500) and 2–8 phone screenshots.

### Play Console declarations this app will need

- **Background location** (`ACCESS_BACKGROUND_LOCATION`): justification + short video showing a
  workout started from the watch while the app is closed, tracking GPS.
- **Foreground service types** `location`, `health`, `specialUse`: describe each (GPS workout
  tracking; treadmill step tracking; fallback when neither permission is granted).
- **Health Connect** write permissions (exercise, route, distance, steps): Health apps declaration form.
- **Data safety:** location and fitness data are collected and stored on device only (plus standard Android Auto Backup); written to
  Health Connect at the user's request; not shared with the developer or third parties. Map tile
  requests go to OpenFreeMap (approximate area of the route is visible to the tile server).
