# Skipping Pebbles — Design (v1)

Fitness tracker for **Pebble Round 2 (gabbro, 260×260 round, color)** with an Android companion.

## Roles

| | Watch (`watchapp/`, C) | Phone (`android/`, Kotlin) |
|---|---|---|
| Source of truth | – | **Yes**: workout state, distance, pace, route |
| GPS | – | Fused location in a foreground service |
| Steps | HealthService step count, sent to the phone every 5 s | Stores steps; treadmill distance = steps × stride |
| Timer | Runs its own 1 Hz clock from the last synced `ELAPSED` so the display never stalls | Authoritative elapsed time (excludes pauses) |
| UI | Glanceable stats, start/pause/stop | Notification, settings, history, map + summary, manual entry |
| Other | – | TTS readouts, Health Connect write, Room DB |

The phone talks to the watch through **PebbleKit Android 2** (`io.rebble.pebblekit2:client`) via the Core Devices Pebble app.
Only the app open on the watch can exchange AppMessages. If the user leaves the watchapp, the phone keeps tracking.
When the watchapp reopens it sends `HELLO`, the phone replies with the current state, and the watch jumps straight to the workout screen.

## Activities

`0 Run · 1 Walk · 2 Bike · 3 Treadmill Run · 4 Treadmill Walk` (indexes 3 and 4 are indoor, with no GPS).

## Watch UI

**Activity menu**: a round-friendly MenuLayer listing the five activities plus **Run Intervals** and
**Treadmill Intervals** (saved as Run / Treadmill Run). Select starts the workout.
If the phone reports a workout already in progress, the menu is skipped.

**Workout screen** (layout taken from `watchface.png`, top to bottom):

1. Activity name: small, bold, green (yellow while paused, "Paused").
2. Distance: large LECO digits, with the unit (`mi`/`km`).
3. Elapsed time: largest LECO digits.
4. Third metric: **current pace** for GPS workouts, **steps** for treadmill. DOWN cycles through pace, avg pace, steps, lap time.
5. Clock (local time): small.
6. Status glyph at the right edge next to SELECT: ❚❚ while running (press to pause), ▶ while paused.
   A small "no phone" / "GPS…" indicator appears when relevant.

**Interval workouts** (run/walk, durations from phone Settings, default 90/30): the header shows
`RUN 3` / `WALK 3` (green / blue), the countdown to the next switch is the big number in the same color,
and distance, total time and the third metric sit below it. The phase is a pure function of active time
(`t mod (run+walk) < run`), computed separately by the watch and phone, so pausing holds it and no
interval state crosses the link. The watch buzzes briefly at 5…1 s before a switch and long at the
switch (only on normal one-second steps, so reopening the app or a resync doesn't buzz). The phone says
"Run" / "Walk" at the switch.

**Buttons**

| Button | Running | Paused |
|---|---|---|
| SELECT | Pause | Resume |
| Long SELECT | Stop… | Stop… |
| UP | Lap | Lap |
| Long UP | Switch mi/km | Switch mi/km |
| DOWN | Cycle third metric | Cycle third metric |
| BACK | Leave the app (workout continues on the phone) | same |

"Stop…" opens a confirm screen: **Save** (select), **Discard** (long-down), **Back** to cancel.
After Save, the watch shows the summary until BACK/SELECT (long UP switches units there too). It survives
leaving and reopening the app, and closes by itself when the next workout starts.

## AppMessage protocol

All integers. Distances are sent pre-formatted as **hundredths of the user's unit**, so the watch never does unit math.

| Key | Dir | Type | Meaning |
|---|---|---|---|
| `CMD` | W→P | uint8 | 1 START, 2 PAUSE, 3 RESUME, 4 STOP_SAVE, 5 STOP_DISCARD, 6 LAP, 7 HELLO, 8 UNITS (with `UNITS` = new value) |
| `ACTIVITY` | both | uint8 | Activity index (sent with START; echoed in state) |
| `STEPS` | W→P | uint32 | Steps since the workout started (sent every 5 s while running) |
| `STATE` | P→W | uint8 | 0 IDLE, 1 RUNNING, 2 PAUSED |
| `ELAPSED` | P→W | uint32 | Seconds of active time |
| `DIST` | P→W | uint32 | Distance × 100, in the user's unit |
| `PACE` | P→W | uint32 | Current pace, sec per unit (0 = unknown) |
| `AVG_PACE` | P→W | uint32 | Average pace, sec per unit |
| `LAP_TIME` | P→W | uint32 | Seconds into the current lap |
| `UNITS` | both | uint8 | 0 mi, 1 km (W→P only with CMD 8) |
| `FLAGS` | P→W | uint8 | bit0 GPS acquiring, bit1 GPS lost |
| `PHONE_STEPS` | P→W | uint32 | Phone's step total (lets the watch resume its count after an app restart) |
| `INTERVALS` | both | uint8 | W→P with START: 1 = run/walk intervals. P→W: whether the current workout has them |
| `INTERVAL_RUN` | P→W | uint16 | Run seconds: the workout's, or Settings' when idle (the watch caches them for its next start) |
| `INTERVAL_WALK` | P→W | uint16 | Walk seconds, likewise |

The phone pushes state on every change and every 5 s while running. The watch retries a command if its outbox fails.

## Phone

- **WorkoutService** (foreground, type `location|health`).
  - Owns the state machine and the location stream (1 s interval, filtered by accuracy ≤ 25 m).
  - Computes distance (Haversine over filtered points, with a jitter filter applied while paused).
  - Computes pace (rolling 30 s window), laps (auto every lap distance, plus manual) and splits.
- **Notification**: elapsed time · avg pace · distance, refreshed every second, with Pause/Resume and Stop actions.
- **TTS readouts** (settings):
  - Interval: distance (e.g. 0.5 mi) or time.
  - Stats to announce, any of: distance, total time, lap time, pace, lap pace.
  - Audio focus ducks music while speaking.
- **Storage**: one JSON file per workout in `filesDir/workouts` (workout, track points, splits, laps). Simpler than Room, and easy to inspect.
- **Screens**:
  - Home: start a workout from the phone, history list, "+ manual entry".
  - Workout detail: MapLibre dark OSM map with the route, green start / red end markers, and a summary grid (distance, duration, avg pace, steps).
  - Manual entry: activity, date/time, duration, distance, optional steps.
  - Settings.
- **Treadmill**: live distance = steps × stride (default 0.75 m run / 0.65 m walk). On save, the user can type the treadmill's real distance; the stride is then recalibrated as `distance / steps`. The laps and splits are rebuilt as well (`DistanceCorrection`): the distance timeline is scaled by new/old (the stride was off by the same factor the whole way), auto laps are placed at the new whole-lap distances, manual laps stay at the moment they were pressed, and a leftover lap under 10 m is folded into the last one.
- **Intervals**: treadmill intervals use the Treadmill Walk stride during walk phases. Step batches (up to a
  minute apart) are spread evenly over the time since the last batch, each second at its phase's stride, and
  the distance timeline is rewritten to match, so walk phases aren't credited with running distance. Correcting
  the distance scales both strides by the same factor. The detail screen shows rounds and run vs. walk
  distance, time and pace (`IntervalSummary`, from the distance timeline).
- **Health Connect**: writes `ExerciseSessionRecord`, `DistanceRecord`, `StepsRecord` and the `ExerciseRoute` (GPS).

## v2 (data already recorded for these)

- Snap-to-paths (OSM routing / map matching).
- Split and elevation graphs (from `TrackPoint` and `Split`).
- Weather snapshot at start.

## Distance (outdoor)

1. **Smoothing** (`GpsFilter`): constant-velocity Kalman filter per axis, weighted by each fix's reported
   accuracy. Rejects fixes that imply an impossible speed, report an impossible Doppler speed, or fall far
   outside the predicted position. It restarts at the latest fix only if the last 8 rejected fixes form a
   plausible path of their own, or nothing was accepted for 60 s. City multipath excursions glide 100+ m
   away and back at 5–20 m/s (and report it), so they stay rejected. Walks/runs also ignore fixes worse than
   25 m (steps cover the gap). Distance accrues only when the smoothed position moves ≥ 5 m.
2. **Step cross-check** (`StepFusion`, walk/run only): GPS distance is compared with watch steps × stride in
   windows of ≥ 50 steps: `fused = q·clamp(gps, stepDist·(1−25%), stepDist·(1+tol)) + (1−q)·stepDist`,
   where `q` is GPS quality from mean accuracy (1 at ≤ 5 m, 0 at ≥ 15 m) and tol is 10% walking / 15%
   running. The band is asymmetric: GPS error almost always adds distance, while steps without moving
   (waiting at lights, a dog stopping to sniff) are common. Reported accuracy can't be trusted downtown
   (4–7 m while 100+ m off), so the clamp does most of the work there.
   **Stride is learned per workout**: windows with q ≥ 0.5 whose GPS/steps is within ±25% of the current
   estimate are pooled, `stride = (100·configured + ΣGPS) / (100 + Σsteps)`. Stride varies with pace and
   activity, so it isn't carried over; the configured steps/mi is only the starting point.
3. **Drawn route** (`GpsSmoother`): after the workout, the raw fixes are re-run through the same gates and a
   Rauch–Tung–Striebel smoother (forward Kalman + backward pass), so positions use later fixes too.
4. Every raw fix (with Doppler speed) and every step batch is saved with the workout and can be exported
   (GPX / JSON). `DistanceAccuracyTest` replays exported workouts in `src/test/resources/traces` (gitignored:
   they contain personal locations) against known distances.

   | Recorded walk | True | GPS only | Steps × configured stride | App |
   | --- | --- | --- | --- | --- |
   | Lower Manhattan, 30 min | 1.86 mi | +17% | +3% | −0.9% (stride learned 0.953 vs true 0.957 m) |
   | Suburban dog walk, 22 min | 1.21 mi | +0.5% | +11% | −0.5% (stride learned 0.905 vs true 0.888 m) |

## Post-workout charts

`WorkoutProfile` builds pace and elevation over distance for the detail screen (`ProfileChart`).
Pace comes from the engine's distance timeline (`Workout.distanceSamples`, every 5 s), i.e. the same
step-checked distance as the summary; downtown, the GPS route alone shows 5:00/mi bursts on a walk.
Workouts recorded before the timeline existed (1.1–1.3) rebuild it by replaying raw fixes and steps
(`WorkoutReplay`); 1.0 workouts fall back to the GPS route. Elevation is the route's GPS altitude
(WGS84, not sea level), smoothed over ±60 m and shown relative to the start; gain/loss use 3 m hysteresis.

