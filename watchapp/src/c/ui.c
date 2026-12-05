#include "ui.h"
#include "model.h"
#include "comm.h"

#define COLOR_ACCENT GColorMintGreen
#define COLOR_WARN GColorChromeYellow
#define COLOR_ERR GColorSunsetOrange

// ---------------------------------------------------------------------------
// Drawing helpers

static GSize prv_measure(const char *s, GFont f) {
  return graphics_text_layout_get_content_size(s, f, GRect(0, 0, 260, 80),
                                               GTextOverflowModeFill, GTextAlignmentLeft);
}

static void prv_text(GContext *ctx, const char *s, GFont f, GRect r, GTextAlignment a) {
  graphics_draw_text(ctx, s, f, r, GTextOverflowModeFill, a, NULL);
}

// Draw a big value with a small unit label bottom-aligned to its right; the
// pair is centered horizontally on cx. `top` is the text-box top for value.
static void prv_value_unit(GContext *ctx, int cx, int top, const char *val, GFont vf,
                           int v_baseline, const char *unit, GFont uf, int u_baseline) {
  GSize vs = prv_measure(val, vf);
  GSize us = unit ? prv_measure(unit, uf) : GSize(0, 0);
  int gap = unit ? 5 : 0;
  int x = cx - (vs.w + gap + us.w) / 2;
  prv_text(ctx, val, vf, GRect(x, top, vs.w + 4, 80), GTextAlignmentLeft);
  if (unit) {
    // Align unit baseline to value baseline (font-specific offsets).
    int uy = top + v_baseline - u_baseline;
    prv_text(ctx, unit, uf, GRect(x + vs.w + gap, uy, us.w + 4, 40), GTextAlignmentLeft);
  }
}

// ---------------------------------------------------------------------------
// Workout window

static Window *s_workout_window;
static Layer *s_canvas;
static uint8_t s_metric = M_PACE;
static GFont s_f_big, s_f_mid, s_f_third, s_f_clock, s_f_header, s_f_unit;

#define BIG_MAX_W 200  // widest value that fits in LECO 60 inside the circle

static void prv_workout_draw(Layer *layer, GContext *ctx) {
  GRect b = layer_get_bounds(layer);
  int cx = b.size.w / 2;
  char buf[16], buf2[16];

  graphics_context_set_fill_color(ctx, GColorBlack);
  graphics_fill_rect(ctx, b, 0, GCornerNone);

  // Header: status takes precedence over activity name.
  const char *hdr = model_activity_name(g_model.activity);
  GColor hc = COLOR_ACCENT;
  if (g_model.state == WS_PAUSED) { hdr = "Paused"; hc = COLOR_WARN; }
  else if (!model_phone_ok() && !model_is_indoor()) { hdr = "No phone"; hc = COLOR_ERR; }
  else if (!model_is_indoor() && (g_model.flags & FLAG_GPS_ACQUIRING)) { hdr = "GPS..."; hc = COLOR_WARN; }
  else if (!model_is_indoor() && (g_model.flags & FLAG_GPS_LOST)) { hdr = "GPS lost"; hc = COLOR_ERR; }
  graphics_context_set_text_color(ctx, hc);
  prv_text(ctx, hdr, s_f_header, GRect(0, 16, b.size.w, 24), GTextAlignmentCenter);

  graphics_context_set_text_color(ctx, GColorWhite);

  // Distance
  fmt_dist(buf, sizeof(buf), g_model.dist_centi);
  bool big = prv_measure(buf, s_f_big).w <= BIG_MAX_W - 24;
  prv_value_unit(ctx, cx, big ? 30 : 44, buf, big ? s_f_big : s_f_mid, big ? 52 : 38,
                 unit_label(), s_f_unit, 18);

  // Elapsed
  fmt_duration(buf, sizeof(buf), model_elapsed());
  big = prv_measure(buf, s_f_big).w <= BIG_MAX_W;
  GFont tf = big ? s_f_big : s_f_mid;
  GSize ts = prv_measure(buf, tf);
  prv_text(ctx, buf, tf, GRect(cx - ts.w / 2 - 4, big ? 92 : 106, ts.w + 4, 70), GTextAlignmentLeft);

  // Third metric
  const char *unit = NULL;
  switch (s_metric) {
    case M_PACE:
    case M_AVG_PACE: {
      uint32_t p = s_metric == M_PACE ? g_model.pace : g_model.avg_pace;
      if (p == 0 || p >= 6000) strcpy(buf, "0:00");
      else fmt_duration(buf, sizeof(buf), p);
      snprintf(buf2, sizeof(buf2), "%s/%s", s_metric == M_PACE ? "" : "avg ", unit_label());
      unit = buf2;
      break;
    }
    case M_STEPS:
      snprintf(buf, sizeof(buf), "%lu", (unsigned long)g_model.steps);
      unit = "steps";
      break;
    case M_LAP:
      fmt_duration(buf, sizeof(buf), model_lap_time());
      unit = "lap";
      break;
  }
  prv_value_unit(ctx, cx, 164, buf, s_f_third, 30, unit, s_f_unit, 18);

  // Clock
  clock_copy_time_string(buf, sizeof(buf));
  // Drop AM/PM suffix if present (LECO numbers have no letters).
  char *sp = strchr(buf, ' ');
  if (sp) *sp = 0;
  prv_text(ctx, buf, s_f_clock, GRect(0, 214, b.size.w, 26), GTextAlignmentCenter);

  // Status glyph next to SELECT button.
  int gx = b.size.w - 30, gy = b.size.h / 2 - 11;
  graphics_context_set_fill_color(ctx, GColorWhite);
  if (g_model.state == WS_RUNNING) {
    graphics_fill_rect(ctx, GRect(gx, gy, 6, 22), 0, GCornerNone);
    graphics_fill_rect(ctx, GRect(gx + 11, gy, 6, 22), 0, GCornerNone);
  } else {
    GPathInfo info = {3, (GPoint[]){{gx, gy}, {gx, gy + 22}, {gx + 17, gy + 11}}};
    GPath *p = gpath_create(&info);
    gpath_draw_filled(ctx, p);
    gpath_destroy(p);
  }
}

static void prv_select(ClickRecognizerRef r, void *ctx) {
  if (g_model.state == WS_RUNNING) {
    model_set_state(WS_PAUSED);
    comm_send_cmd(CMD_PAUSE);
    vibes_short_pulse();
  } else if (g_model.state == WS_PAUSED) {
    model_set_state(WS_RUNNING);
    comm_send_cmd(CMD_RESUME);
    vibes_short_pulse();
  }
  layer_mark_dirty(s_canvas);
}

static void prv_long_select(ClickRecognizerRef r, void *ctx) { confirm_window_push(); }

static void prv_up(ClickRecognizerRef r, void *ctx) {
  if (g_model.state == WS_IDLE) return;
  g_model.lap_base = 0;
  g_model.elapsed_base = model_elapsed();
  g_model.sync_time = time(NULL);
  comm_send_cmd(CMD_LAP);
  static const uint32_t segs[] = {80, 80, 80};
  vibes_enqueue_custom_pattern((VibePattern){.durations = segs, .num_segments = 3});
  s_metric = M_LAP;
  layer_mark_dirty(s_canvas);
}

static void prv_toggle_units(ClickRecognizerRef r, void *ctx) {
  model_toggle_units();
  comm_send_cmd(CMD_UNITS);
  vibes_short_pulse();
  workout_window_refresh();
  summary_window_refresh();
}

static void prv_down(ClickRecognizerRef r, void *ctx) {
  s_metric = (s_metric + 1) % M_COUNT;
  layer_mark_dirty(s_canvas);
}

static void prv_back(ClickRecognizerRef r, void *ctx) {
  // Leave the app; the phone keeps tracking.
  window_stack_pop_all(true);
}

static void prv_workout_clicks(void *ctx) {
  window_single_click_subscribe(BUTTON_ID_SELECT, prv_select);
  window_long_click_subscribe(BUTTON_ID_SELECT, 700, prv_long_select, NULL);
  window_single_click_subscribe(BUTTON_ID_UP, prv_up);
  window_long_click_subscribe(BUTTON_ID_UP, 700, prv_toggle_units, NULL);
  window_single_click_subscribe(BUTTON_ID_DOWN, prv_down);
  window_single_click_subscribe(BUTTON_ID_BACK, prv_back);
}

static void prv_workout_load(Window *w) {
  Layer *root = window_get_root_layer(w);
  s_canvas = layer_create(layer_get_bounds(root));
  layer_set_update_proc(s_canvas, prv_workout_draw);
  layer_add_child(root, s_canvas);
  s_metric = model_is_indoor() ? M_STEPS : M_PACE;
}

static void prv_workout_unload(Window *w) {
  layer_destroy(s_canvas);
  s_canvas = NULL;
  window_destroy(s_workout_window);
  s_workout_window = NULL;
}

void workout_window_push(void) {
  if (s_workout_window) return;
  s_workout_window = window_create();
  window_set_background_color(s_workout_window, GColorBlack);
  window_set_click_config_provider(s_workout_window, prv_workout_clicks);
  window_set_window_handlers(s_workout_window,
                             (WindowHandlers){.load = prv_workout_load, .unload = prv_workout_unload});
  window_stack_push(s_workout_window, true);
}

bool workout_window_is_shown(void) { return s_workout_window != NULL; }

void workout_window_refresh(void) {
  if (s_canvas) layer_mark_dirty(s_canvas);
}

// ---------------------------------------------------------------------------
// Activity menu

static Window *s_menu_window;
static MenuLayer *s_menu;

static uint16_t prv_menu_rows(MenuLayer *m, uint16_t section, void *ctx) { return ACT_COUNT; }

static void prv_menu_draw_row(GContext *ctx, const Layer *cell, MenuIndex *idx, void *data) {
  GRect b = layer_get_bounds(cell);
  bool hl = menu_cell_layer_is_highlighted(cell);
  graphics_context_set_text_color(ctx, hl ? GColorBlack : GColorWhite);
  GFont f = fonts_get_system_font(hl ? FONT_KEY_GOTHIC_28_BOLD : FONT_KEY_GOTHIC_24_BOLD);
  int h = hl ? 32 : 28;
  prv_text(ctx, model_activity_name(idx->row), f, GRect(0, (b.size.h - h) / 2 - 4, b.size.w, h + 6),
           GTextAlignmentCenter);
}

static int16_t prv_menu_cell_h(MenuLayer *m, MenuIndex *idx, void *ctx) {
  return menu_layer_is_index_selected(m, idx) ? 56 : 40;
}

static void prv_menu_select(MenuLayer *m, MenuIndex *idx, void *ctx) {
  model_start(idx->row);
  comm_send_cmd(CMD_START);
  vibes_short_pulse();
  workout_window_push();
}

static void prv_menu_load(Window *w) {
  Layer *root = window_get_root_layer(w);
  s_menu = menu_layer_create(layer_get_bounds(root));
  menu_layer_set_center_focused(s_menu, true);
  menu_layer_set_normal_colors(s_menu, GColorBlack, GColorWhite);
  menu_layer_set_highlight_colors(s_menu, COLOR_ACCENT, GColorBlack);
  menu_layer_set_callbacks(s_menu, NULL, (MenuLayerCallbacks){
    .get_num_rows = prv_menu_rows,
    .draw_row = prv_menu_draw_row,
    .get_cell_height = prv_menu_cell_h,
    .select_click = prv_menu_select,
  });
  menu_layer_set_click_config_onto_window(s_menu, w);
  menu_layer_set_selected_index(s_menu, (MenuIndex){0, g_model.activity}, MenuRowAlignCenter, false);
  layer_add_child(root, menu_layer_get_layer(s_menu));
}

static void prv_menu_unload(Window *w) {
  menu_layer_destroy(s_menu);
  window_destroy(s_menu_window);
  s_menu_window = NULL;
}

void menu_window_push(void) {
  s_menu_window = window_create();
  window_set_background_color(s_menu_window, GColorBlack);
  window_set_window_handlers(s_menu_window,
                             (WindowHandlers){.load = prv_menu_load, .unload = prv_menu_unload});
  window_stack_push(s_menu_window, true);
}

// ---------------------------------------------------------------------------
// Stop confirmation

static Window *s_confirm_window;

static void prv_confirm_draw(Layer *layer, GContext *ctx) {
  GRect b = layer_get_bounds(layer);
  graphics_context_set_fill_color(ctx, GColorBlack);
  graphics_fill_rect(ctx, b, 0, GCornerNone);
  graphics_context_set_text_color(ctx, GColorWhite);
  prv_text(ctx, "End workout?", s_f_header, GRect(0, 40, b.size.w, 30), GTextAlignmentCenter);

  GFont f = fonts_get_system_font(FONT_KEY_GOTHIC_28_BOLD);
  graphics_context_set_text_color(ctx, COLOR_ACCENT);
  prv_text(ctx, "Save  >", f, GRect(0, b.size.h / 2 - 20, b.size.w - 20, 34), GTextAlignmentRight);
  graphics_context_set_text_color(ctx, COLOR_ERR);
  prv_text(ctx, "Hold: discard", fonts_get_system_font(FONT_KEY_GOTHIC_18_BOLD),
           GRect(0, 176, b.size.w - 40, 24), GTextAlignmentRight);
  graphics_context_set_text_color(ctx, GColorLightGray);
  prv_text(ctx, "< Back: resume", fonts_get_system_font(FONT_KEY_GOTHIC_18),
           GRect(30, b.size.h / 2 - 12, 140, 24), GTextAlignmentLeft);
}

static void prv_confirm_save(ClickRecognizerRef r, void *ctx) {
  model_set_state(WS_IDLE);
  comm_send_cmd(CMD_STOP_SAVE);
  vibes_double_pulse();
  window_stack_remove(s_confirm_window, false);
  if (s_workout_window) window_stack_remove(s_workout_window, false);
  summary_window_push();
}

static void prv_confirm_discard(ClickRecognizerRef r, void *ctx) {
  comm_send_cmd(CMD_STOP_DISCARD);
  model_reset();
  vibes_long_pulse();
  window_stack_remove(s_confirm_window, false);
  if (s_workout_window) window_stack_remove(s_workout_window, true);
  if (!s_menu_window) menu_window_push();
}

static void prv_confirm_clicks(void *ctx) {
  window_single_click_subscribe(BUTTON_ID_SELECT, prv_confirm_save);
  window_long_click_subscribe(BUTTON_ID_DOWN, 1000, prv_confirm_discard, NULL);
}

static void prv_confirm_load(Window *w) {
  Layer *root = window_get_root_layer(w);
  Layer *l = layer_create(layer_get_bounds(root));
  layer_set_update_proc(l, prv_confirm_draw);
  layer_add_child(root, l);
  window_set_user_data(w, l);
}

static void prv_confirm_unload(Window *w) {
  layer_destroy(window_get_user_data(w));
  window_destroy(w);
  s_confirm_window = NULL;
}

void confirm_window_push(void) {
  if (s_confirm_window) return;
  s_confirm_window = window_create();
  window_set_click_config_provider(s_confirm_window, prv_confirm_clicks);
  window_set_window_handlers(s_confirm_window,
                             (WindowHandlers){.load = prv_confirm_load, .unload = prv_confirm_unload});
  window_stack_push(s_confirm_window, true);
}

// ---------------------------------------------------------------------------
// Summary

static Window *s_summary_window;
static Layer *s_summary_layer;
static bool s_summary_dismissed;  // closed by the user (vs. app exit or a new workout)

static void prv_summary_draw(Layer *layer, GContext *ctx) {
  GRect b = layer_get_bounds(layer);
  int cx = b.size.w / 2;
  char buf[16], ubuf[16];
  graphics_context_set_fill_color(ctx, GColorBlack);
  graphics_fill_rect(ctx, b, 0, GCornerNone);
  graphics_context_set_text_color(ctx, COLOR_ACCENT);
  prv_text(ctx, "Saved", s_f_header, GRect(0, 22, b.size.w, 30), GTextAlignmentCenter);
  graphics_context_set_text_color(ctx, GColorWhite);

  fmt_dist(buf, sizeof(buf), g_model.dist_centi);
  prv_value_unit(ctx, cx, 54, buf, s_f_third, 30, unit_label(), s_f_unit, 18);
  fmt_duration(buf, sizeof(buf), g_model.elapsed_base);
  prv_value_unit(ctx, cx, 98, buf, s_f_third, 30, NULL, NULL, 0);
  if (g_model.avg_pace && g_model.avg_pace < 6000) {
    fmt_duration(buf, sizeof(buf), g_model.avg_pace);
    snprintf(ubuf, sizeof(ubuf), "/%s", unit_label());
    prv_value_unit(ctx, cx, 142, buf, s_f_third, 30, ubuf, s_f_unit, 18);
  }
  if (g_model.steps) {
    snprintf(buf, sizeof(buf), "%lu", (unsigned long)g_model.steps);
    prv_value_unit(ctx, cx, 186, buf, s_f_third, 30, "steps", s_f_unit, 18);
  }
}

// The summary stays up until dismissed (BACK/SELECT) or a new workout starts,
// and comes back if the app is closed and reopened before then.
static void prv_summary_click(ClickRecognizerRef r, void *ctx) {
  model_set_summary_pending(false);
  model_reset();
  s_summary_dismissed = true;
  if (s_summary_window) window_stack_remove(s_summary_window, true);
}

static void prv_summary_clicks(void *ctx) {
  window_single_click_subscribe(BUTTON_ID_SELECT, prv_summary_click);
  window_single_click_subscribe(BUTTON_ID_BACK, prv_summary_click);
  window_long_click_subscribe(BUTTON_ID_UP, 700, prv_toggle_units, NULL);
}

void summary_window_refresh(void) {
  if (s_summary_layer) layer_mark_dirty(s_summary_layer);
}

bool summary_window_is_shown(void) { return s_summary_window != NULL; }

void summary_window_close_for_new_workout(void) {
  model_set_summary_pending(false);
  if (s_summary_window) window_stack_remove(s_summary_window, false);
}

static void prv_summary_load(Window *w) {
  Layer *root = window_get_root_layer(w);
  s_summary_layer = layer_create(layer_get_bounds(root));
  layer_set_update_proc(s_summary_layer, prv_summary_draw);
  layer_add_child(root, s_summary_layer);
  model_set_summary_pending(true);
}

static void prv_summary_unload(Window *w) {
  layer_destroy(s_summary_layer);
  s_summary_layer = NULL;
  window_destroy(w);
  s_summary_window = NULL;
  if (s_summary_dismissed && !s_menu_window) menu_window_push();
  s_summary_dismissed = false;
}

void summary_window_push(void) {
  if (s_summary_window) return;
  s_summary_window = window_create();
  window_set_click_config_provider(s_summary_window, prv_summary_clicks);
  window_set_window_handlers(s_summary_window,
                             (WindowHandlers){.load = prv_summary_load, .unload = prv_summary_unload});
  window_stack_push(s_summary_window, true);
}

// ---------------------------------------------------------------------------

void ui_on_phone_update(bool state_changed, bool has_stats) {
  if (state_changed) {
    if (g_model.state != WS_IDLE && !s_workout_window && !s_confirm_window) {
      summary_window_close_for_new_workout();
      workout_window_push();
    } else if (g_model.state == WS_IDLE && s_workout_window) {
      if (s_confirm_window) window_stack_remove(s_confirm_window, false);
      if (has_stats) {
        // Stopped from the phone: final stats came with the IDLE state.
        window_stack_remove(s_workout_window, false);
        summary_window_push();
      } else {
        // Reopened after the workout ended elsewhere: our saved stats are stale.
        model_reset();
        window_stack_remove(s_workout_window, true);
        if (!s_menu_window) menu_window_push();
      }
    }
  }
  workout_window_refresh();
  summary_window_refresh();
}

void ui_init_fonts(void) {
  s_f_big = fonts_get_system_font(FONT_KEY_LECO_60_NUMBERS_AM_PM);
  s_f_mid = fonts_get_system_font(FONT_KEY_LECO_42_NUMBERS);
  s_f_third = fonts_get_system_font(FONT_KEY_LECO_36_BOLD_NUMBERS);
  s_f_clock = fonts_get_system_font(FONT_KEY_LECO_20_BOLD_NUMBERS);
  s_f_header = fonts_get_system_font(FONT_KEY_GOTHIC_18_BOLD);
  s_f_unit = fonts_get_system_font(FONT_KEY_GOTHIC_18_BOLD);
}
