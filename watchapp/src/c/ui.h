#pragma once
#include <pebble.h>

void menu_window_push(void);
void workout_window_push(void);
bool workout_window_is_shown(void);
void workout_window_refresh(void);
void confirm_window_push(void);
void summary_window_push(void);
void summary_window_refresh(void);
bool summary_window_is_shown(void);
void summary_window_close_for_new_workout(void);

// Called by comm when phone state arrives.
void ui_on_phone_update(bool state_changed, bool has_stats);
void ui_init_fonts(void);

// Interval workout vibration cues; call once per second.
void interval_tick(void);
