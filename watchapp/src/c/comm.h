#pragma once
#include <pebble.h>

// has_stats: message carried a full stats snapshot (not just a bare state).
typedef void (*CommUpdateHandler)(bool state_changed, bool has_stats);

void comm_init(CommUpdateHandler handler);
void comm_deinit(void);
void comm_send_cmd(uint8_t cmd);  // includes ACTIVITY and STEPS
void comm_send_steps(void);
