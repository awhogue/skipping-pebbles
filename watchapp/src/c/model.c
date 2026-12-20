#include "model.h"

#define PERSIST_KEY_MODEL 1
#define PERSIST_VERSION_KEY 2
#define PERSIST_VERSION 2
#define PERSIST_KEY_SUMMARY 3

Model g_model;

static const char *s_names[ACT_COUNT] = {"Run", "Walk", "Bike", "Treadmill", "Treadmill Walk"};

static int32_t prv_today_steps(void) {
  HealthServiceAccessibilityMask m =
      health_service_metric_accessible(HealthMetricStepCount, time_start_of_today(), time(NULL));
  if (!(m & HealthServiceAccessibilityMaskAvailable)) return -1;
  return (int32_t)health_service_sum_today(HealthMetricStepCount);
}

void model_init(void) {
  memset(&g_model, 0, sizeof(g_model));
  if (persist_exists(PERSIST_KEY_MODEL) && persist_read_int(PERSIST_VERSION_KEY) == PERSIST_VERSION) {
    persist_read_data(PERSIST_KEY_MODEL, &g_model, sizeof(g_model));
  }
  g_model.last_phone_msg = 0;
  if (g_model.activity >= ACT_COUNT) g_model.activity = ACT_RUN;
  if (!g_model.iv_run || !g_model.iv_walk) { g_model.iv_run = 90; g_model.iv_walk = 30; }
}

void model_save(void) {
  persist_write_int(PERSIST_VERSION_KEY, PERSIST_VERSION);
  persist_write_data(PERSIST_KEY_MODEL, &g_model, sizeof(g_model));
}

bool model_is_indoor(void) {
  return g_model.activity == ACT_TREAD_RUN || g_model.activity == ACT_TREAD_WALK;
}

const char *model_activity_name(uint8_t activity) {
  return activity < ACT_COUNT ? s_names[activity] : "Workout";
}

uint32_t model_elapsed(void) {
  if (g_model.state != WS_RUNNING) return g_model.elapsed_base;
  time_t now = time(NULL);
  int32_t d = (int32_t)(now - g_model.sync_time);
  return g_model.elapsed_base + (d > 0 ? d : 0);
}

uint32_t model_lap_time(void) {
  if (g_model.state != WS_RUNNING) return g_model.lap_base;
  int32_t d = (int32_t)(time(NULL) - g_model.sync_time);
  return g_model.lap_base + (d > 0 ? d : 0);
}

bool model_interval_phase(IntervalPhase *out) {
  if (!g_model.intervals || g_model.state == WS_IDLE || !g_model.iv_run || !g_model.iv_walk) return false;
  uint32_t e = model_elapsed(), cycle = g_model.iv_run + g_model.iv_walk;
  uint32_t t = e % cycle;
  out->rep = e / cycle + 1;
  out->run = t < g_model.iv_run;
  out->remaining = out->run ? g_model.iv_run - t : cycle - t;
  return true;
}

bool model_phone_ok(void) {
  return g_model.last_phone_msg != 0 && time(NULL) - g_model.last_phone_msg < 20 &&
         connection_service_peek_pebble_app_connection();
}

void model_reset(void) {
  uint8_t units = g_model.units, activity = g_model.activity, intervals = g_model.intervals;
  uint16_t iv_run = g_model.iv_run, iv_walk = g_model.iv_walk;
  time_t heard = g_model.last_phone_msg;
  memset(&g_model, 0, sizeof(g_model));
  g_model.units = units;
  g_model.activity = activity;
  g_model.intervals = intervals;  // kept so the menu reopens on the same row
  g_model.iv_run = iv_run;
  g_model.iv_walk = iv_walk;
  g_model.last_phone_msg = heard;
  model_save();
}

void model_start(uint8_t activity, bool intervals) {
  model_reset();
  g_model.activity = activity;
  g_model.intervals = intervals ? 1 : 0;
  g_model.state = WS_RUNNING;
  g_model.sync_time = time(NULL);
  g_model.last_today = prv_today_steps();
  model_save();
}

void model_set_state(uint8_t state) {
  // Freeze elapsed at the transition so local extrapolation stays continuous.
  g_model.elapsed_base = model_elapsed();
  g_model.lap_base = model_lap_time();
  g_model.sync_time = time(NULL);
  if (state == WS_RUNNING && g_model.state != WS_RUNNING) {
    // Steps taken while paused don't count.
    g_model.last_today = prv_today_steps();
  }
  g_model.state = state;
  model_save();
}

bool model_update_steps(void) {
  int32_t today = prv_today_steps();
  if (today < 0) return false;
  int32_t d = today - g_model.last_today;
  if (g_model.last_today < 0 || d < 0) d = g_model.last_today < 0 ? 0 : today;  // first read / midnight
  g_model.last_today = today;
  if (g_model.state == WS_RUNNING && d > 0) {
    g_model.steps += d;
    return true;
  }
  return false;
}

void fmt_duration(char *buf, size_t n, uint32_t s) {
  uint32_t h = s / 3600, m = (s / 60) % 60, sec = s % 60;
  if (h) snprintf(buf, n, "%lu:%02lu:%02lu", (unsigned long)h, (unsigned long)m, (unsigned long)sec);
  else snprintf(buf, n, "%lu:%02lu", (unsigned long)m, (unsigned long)sec);
}

void fmt_dist(char *buf, size_t n, uint32_t c) {
  if (c >= 10000) snprintf(buf, n, "%lu.%lu", (unsigned long)(c / 100), (unsigned long)((c % 100) / 10));
  else snprintf(buf, n, "%lu.%02lu", (unsigned long)(c / 100), (unsigned long)(c % 100));
}

const char *unit_label(void) { return g_model.units ? "km" : "mi"; }

void model_toggle_units(void) {
  // 1 mi = 1.609344 km. Integer math: x * 1609344 / 1000000 and back.
  bool to_km = g_model.units == 0;
  uint64_t num = to_km ? 1609344 : 1000000, den = to_km ? 1000000 : 1609344;
  // Rounded, so toggling back and forth doesn't drift.
  g_model.dist_centi = (uint32_t)(((uint64_t)g_model.dist_centi * num + den / 2) / den);
  // Pace is time per unit: inverse conversion.
  g_model.pace = (uint32_t)(((uint64_t)g_model.pace * den + num / 2) / num);
  g_model.avg_pace = (uint32_t)(((uint64_t)g_model.avg_pace * den + num / 2) / num);
  g_model.units = to_km ? 1 : 0;
  model_save();
}

bool model_summary_pending(void) {
  return persist_exists(PERSIST_KEY_SUMMARY) && persist_read_bool(PERSIST_KEY_SUMMARY);
}

void model_set_summary_pending(bool pending) { persist_write_bool(PERSIST_KEY_SUMMARY, pending); }
