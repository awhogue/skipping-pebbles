# Recorded workouts for distance tuning

`DistanceAccuracyTest.replayRecordedTraces` replays real workouts through the
current engine and prints how each method compares with the true distance.

1. On the phone, open a workout → ⋮ → **Export data (JSON)**, and save the file here.
2. Add its true distance (e.g. measured on onthegomap.com) to `expected.json`:

```json
{
  "skipping-pebbles-walk-20261130-1235.json": { "meters": 1867, "note": "FiDi loop, tall buildings" }
}
```

3. `./gradlew testDebugUnitTest --tests '*DistanceAccuracyTest*' -i | grep truth`

Each line shows: recorded distance, the old raw-GPS method, the current engine
replayed, and plain steps × stride, all as % error vs. the truth.

Everything in this folder except this README is gitignored: exported workouts contain
personal locations (home, work).
