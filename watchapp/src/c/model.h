#pragma once
#include <pebble.h>

// Shared workout model. The phone is the source of truth; the watch keeps a
// local copy, extrapolates elapsed time between syncs, and counts steps.

typedef enum { ACT_RUN = 0, ACT_WALK, ACT_BIKE, ACT_TREAD_RUN, ACT_TREAD_WALK, ACT_COUNT } Activity;
typedef enum { WS_IDLE = 0, WS_RUNNING = 1, WS_PAUSED = 2 } WorkoutState;
typedef enum {
  CMD_START = 1, CMD_PAUSE, CMD_RESUME, CMD_STOP_SAVE, CMD_STOP_DISCARD, CMD_LAP, CMD_HELLO, CMD_UNITS
} Command;
typedef enum { M_PACE = 0, M_AVG_PACE, M_STEPS, M_LAP, M_COUNT } ThirdMetric;

#define FLAG_GPS_ACQUIRING 1
#define FLAG_GPS_LOST 2

typedef struct {
  uint8_t state;
  uint8_t activity;
  uint8_t units;          // 0 mi, 1 km
  uint8_t flags;
  uint32_t elapsed_base;  // seconds of active time at sync_time
  time_t sync_time;
  uint32_t lap_base;      // lap seconds at sync_time
  uint32_t dist_centi;    // hundredths of unit
  uint32_t pace;          // sec / unit
  uint32_t avg_pace;      // sec / unit
  uint32_t steps;         // steps during active time this workout
  int32_t last_today;     // last health_service_sum_today(steps) seen
  time_t last_phone_msg;  // 0 = never heard from phone this session
  uint8_t intervals;      // 1 = run/walk interval workout
  uint16_t iv_run;        // interval seconds: this workout's, or the phone's settings (cached)
  uint16_t iv_walk;
} Model;

typedef struct {
  bool run;
  uint16_t rep;        // 1-based round
  uint16_t remaining;  // seconds until the next switch (1..phase length)
} IntervalPhase;

extern Model g_model;

void model_init(void);
void model_save(void);
bool model_is_indoor(void);
const char *model_activity_name(uint8_t activity);
uint32_t model_elapsed(void);
uint32_t model_lap_time(void);
bool model_phone_ok(void);

// Local state transitions (optimistic; phone will confirm).
void model_start(uint8_t activity, bool intervals);

// Current run/walk phase (from active time, same rule as the phone). False if not an interval workout.
bool model_interval_phase(IntervalPhase *out);
void model_set_state(uint8_t state);
void model_reset(void);

// Switch miles <-> km, converting the displayed stats locally (phone confirms).
void model_toggle_units(void);

// Whether the post-workout summary is still up (survives leaving the app).
bool model_summary_pending(void);
void model_set_summary_pending(bool pending);

// Poll step counter; returns true if steps changed.
bool model_update_steps(void);

// Formatting helpers.
void fmt_duration(char *buf, size_t n, uint32_t secs);
void fmt_dist(char *buf, size_t n, uint32_t centi);
const char *unit_label(void);
