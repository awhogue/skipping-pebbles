#include "comm.h"
#include "model.h"

// Small FIFO of pending outgoing messages. cmd 0 = steps-only update.
#define QUEUE_LEN 6
#define MAX_RETRIES 5

static uint8_t s_queue[QUEUE_LEN];
static int s_qlen;
static bool s_in_flight;
static int s_retries;
static AppTimer *s_retry_timer;
static CommUpdateHandler s_handler;

static void prv_pump(void);

static void prv_retry_cb(void *ctx) {
  s_retry_timer = NULL;
  prv_pump();
}

static void prv_pop(void) {
  if (s_qlen == 0) return;
  memmove(s_queue, s_queue + 1, s_qlen - 1);
  s_qlen--;
  s_retries = 0;
}

static void prv_pump(void) {
  if (s_in_flight || s_qlen == 0 || s_retry_timer) return;
  DictionaryIterator *it;
  if (app_message_outbox_begin(&it) != APP_MSG_OK) {
    s_retry_timer = app_timer_register(500, prv_retry_cb, NULL);
    return;
  }
  uint8_t cmd = s_queue[0];
  if (cmd) dict_write_uint8(it, MESSAGE_KEY_CMD, cmd);
  dict_write_uint8(it, MESSAGE_KEY_ACTIVITY, g_model.activity);
  dict_write_uint32(it, MESSAGE_KEY_STEPS, g_model.steps);
  if (cmd == CMD_UNITS) dict_write_uint8(it, MESSAGE_KEY_UNITS, g_model.units);
  if (cmd == CMD_START) dict_write_uint8(it, MESSAGE_KEY_INTERVALS, g_model.intervals);
  if (app_message_outbox_send() == APP_MSG_OK) {
    s_in_flight = true;
  } else {
    s_retry_timer = app_timer_register(500, prv_retry_cb, NULL);
  }
}

static void prv_enqueue(uint8_t cmd) {
  if (cmd == 0) {
    // Every message carries steps, so skip if anything is already waiting to go.
    if (s_qlen > (s_in_flight ? 1 : 0)) return;
  }
  if (s_qlen == QUEUE_LEN) {
    memmove(s_queue, s_queue + 1, QUEUE_LEN - 1);
    s_qlen--;
  }
  s_queue[s_qlen++] = cmd;
  prv_pump();
}

static void prv_sent(DictionaryIterator *it, void *ctx) {
  s_in_flight = false;
  prv_pop();
  prv_pump();
}

static void prv_failed(DictionaryIterator *it, AppMessageResult reason, void *ctx) {
  s_in_flight = false;
  APP_LOG(APP_LOG_LEVEL_WARNING, "outbox failed: %d (cmd %d)", (int)reason, s_qlen ? s_queue[0] : -1);
  // Steps updates are disposable; commands get a few retries.
  if (s_qlen && (s_queue[0] == 0 || ++s_retries > MAX_RETRIES)) prv_pop();
  if (!s_retry_timer) s_retry_timer = app_timer_register(1000, prv_retry_cb, NULL);
}

static bool prv_read_u32(DictionaryIterator *it, uint32_t key, uint32_t *out) {
  Tuple *t = dict_find(it, key);
  if (!t) return false;
  switch (t->type) {
    case TUPLE_UINT: case TUPLE_INT:
      if (t->length == 1) *out = t->value->uint8;
      else if (t->length == 2) *out = t->value->uint16;
      else *out = t->value->uint32;
      return true;
    default: return false;
  }
}

static void prv_received(DictionaryIterator *it, void *ctx) {
  uint32_t v;
  bool state_changed = false;
  g_model.last_phone_msg = time(NULL);

  if (prv_read_u32(it, MESSAGE_KEY_ACTIVITY, &v) && v < ACT_COUNT) g_model.activity = v;
  if (prv_read_u32(it, MESSAGE_KEY_UNITS, &v)) g_model.units = v;
  if (prv_read_u32(it, MESSAGE_KEY_FLAGS, &v)) g_model.flags = v;
  if (prv_read_u32(it, MESSAGE_KEY_DIST, &v)) g_model.dist_centi = v;
  if (prv_read_u32(it, MESSAGE_KEY_PACE, &v)) g_model.pace = v;
  if (prv_read_u32(it, MESSAGE_KEY_AVG_PACE, &v)) g_model.avg_pace = v;
  if (prv_read_u32(it, MESSAGE_KEY_PHONE_STEPS, &v) && v > g_model.steps) g_model.steps = v;
  if (prv_read_u32(it, MESSAGE_KEY_INTERVALS, &v)) g_model.intervals = v ? 1 : 0;
  if (prv_read_u32(it, MESSAGE_KEY_INTERVAL_RUN, &v) && v > 0) g_model.iv_run = v;
  if (prv_read_u32(it, MESSAGE_KEY_INTERVAL_WALK, &v) && v > 0) g_model.iv_walk = v;

  bool has_elapsed = prv_read_u32(it, MESSAGE_KEY_ELAPSED, &v);
  if (has_elapsed) {
    g_model.elapsed_base = v;
    g_model.sync_time = time(NULL);
    uint32_t lap;
    g_model.lap_base = prv_read_u32(it, MESSAGE_KEY_LAP_TIME, &lap) ? lap : model_lap_time();
  }
  if (prv_read_u32(it, MESSAGE_KEY_STATE, &v) && v != g_model.state) {
    if (g_model.state != WS_RUNNING && v == WS_RUNNING) {
      // Re-baseline step counter on resume confirmed by phone.
      g_model.last_today = -1;
      model_update_steps();
    }
    g_model.state = v;
    state_changed = true;
  }
  model_save();
  if (s_handler) s_handler(state_changed, has_elapsed);
}

static void prv_dropped(AppMessageResult reason, void *ctx) {
  APP_LOG(APP_LOG_LEVEL_WARNING, "inbox dropped: %d", (int)reason);
}

void comm_init(CommUpdateHandler handler) {
  s_handler = handler;
  app_message_register_inbox_received(prv_received);
  app_message_register_inbox_dropped(prv_dropped);
  app_message_register_outbox_sent(prv_sent);
  app_message_register_outbox_failed(prv_failed);
  app_message_open(256, 128);
}

void comm_deinit(void) {
  if (s_retry_timer) app_timer_cancel(s_retry_timer);
  app_message_deregister_callbacks();
}

void comm_send_cmd(uint8_t cmd) { prv_enqueue(cmd); }
void comm_send_steps(void) {
  APP_LOG(APP_LOG_LEVEL_DEBUG, "send steps %lu", (unsigned long)g_model.steps);
  prv_enqueue(0);
}
