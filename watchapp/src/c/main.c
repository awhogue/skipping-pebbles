#include <pebble.h>
#include "model.h"
#include "comm.h"
#include "ui.h"

static uint32_t s_last_sent_steps;

static void prv_tick(struct tm *t, TimeUnits changed) {
  model_update_steps();
  // The health service updates step counts in batches (about once a minute), so
  // compare against what we last sent rather than "changed this second".
  if (g_model.state == WS_RUNNING && t->tm_sec % 5 == 0 && g_model.steps != s_last_sent_steps) {
    s_last_sent_steps = g_model.steps;
    comm_send_steps();
  }
  if (g_model.state != WS_IDLE && t->tm_sec % 30 == 0) model_save();
  interval_tick();
  workout_window_refresh();
}

static void prv_init(void) {
  model_init();
  ui_init_fonts();
  comm_init(ui_on_phone_update);
#ifdef DEMO
  // Store screenshots: build with -DDEMO and the DEMO_* values (see store/tools/watch_shots.sh).
  // DEMO_SCREEN: 0 workout, 1 menu, 2 summary.
  if (DEMO_SCREEN == 1) {
    model_reset();
  } else {
    g_model.activity = DEMO_ACT; g_model.state = DEMO_STATE; g_model.dist_centi = DEMO_DIST;
    g_model.elapsed_base = DEMO_SECS; g_model.sync_time = time(NULL); g_model.steps = DEMO_STEPS;
    g_model.pace = DEMO_PACE; g_model.avg_pace = DEMO_AVG; g_model.last_phone_msg = time(NULL);
    g_model.flags = 0;
    if (DEMO_SCREEN == 2) g_model.state = WS_IDLE;
  }
#endif
  menu_window_push();
  if (g_model.state != WS_IDLE) workout_window_push();
  else if (model_summary_pending()) summary_window_push();  // last workout's stats, until dismissed
#ifdef DEMO
  if (DEMO_SCREEN == 2) summary_window_push();
#endif
  tick_timer_service_subscribe(SECOND_UNIT, prv_tick);

  comm_send_cmd(CMD_HELLO);
}

static void prv_deinit(void) {
  tick_timer_service_unsubscribe();
  comm_deinit();
  model_save();
}

int main(void) {
  prv_init();
  app_event_loop();
  prv_deinit();
}
