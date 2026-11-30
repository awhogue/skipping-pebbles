#!/bin/zsh
# Captures the Pebble appstore screenshots (260x260, gabbro) from the emulator.
# Usage: store/tools/watch_shots.sh   (from the repo root; emulator gets launched)
set -e
ROOT=${0:A:h:h:h}
cd $ROOT/watchapp
OUT=$ROOT/store/screenshots
mkdir -p $OUT

shot() { # name screen act state dist_centi secs steps pace avg
  local name=$1
  local defs="#define DEMO 1
#define DEMO_SCREEN $2
#define DEMO_ACT $3
#define DEMO_STATE $4
#define DEMO_DIST $5
#define DEMO_SECS $6
#define DEMO_STEPS $7
#define DEMO_PACE $8
#define DEMO_AVG $9
"
  cp src/c/main.c /tmp/skp_main.c.orig
  { print -r -- "$defs"; cat /tmp/skp_main.c.orig } > src/c/main.c
  pebble build >/dev/null 2>&1 || { cp /tmp/skp_main.c.orig src/c/main.c; echo "build failed"; exit 1; }
  cp /tmp/skp_main.c.orig src/c/main.c
  pebble emu-time-format --emulator gabbro --format 12h >/dev/null 2>&1
  pebble emu-set-time --emulator gabbro 07:42:00 >/dev/null 2>&1
  pebble install --emulator gabbro >/dev/null 2>&1
  sleep 2
  pebble screenshot --emulator gabbro --no-open $OUT/gabbro_$name.png >/dev/null 2>&1
  echo "saved $OUT/gabbro_$name.png"
}

#    name          scr act st dist  secs steps pace avg
shot 1_run          0  0   1  312   1721 4300  552  551
shot 2_menu         1  0   0  0     0    0     0    0
shot 3_treadmill    0  3   1  240   1335 3360  556  556
shot 4_paused       0  1   2  127   1448 2600  1140 1140
shot 5_summary      2  0   0  621   3510 7900  565  565

# Rebuild the normal app so the demo binary isn't left behind.
pebble build >/dev/null 2>&1
