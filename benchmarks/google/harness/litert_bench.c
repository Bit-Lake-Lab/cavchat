// litert_bench: measures Google's LiteRT-LM through its public C API (the same
// library the LiteRT-LM Kotlin and Swift SDKs wrap), on Android, macOS and the iOS
// simulator, with one source file.
//
// One process = one model, one backend, one prompt. It loads the engine once, then
// runs the prompt `--runs` times, each in a fresh session (greedy decoding, at most
// `--max-tokens` generated tokens), and prints one JSON document.
//
// Two modes:
//   --prompt FILE         the text of FILE is the user turn (the model's chat
//                         template is applied, as an app would do);
//   --synthetic-prefill N with --max-tokens M: LiteRT-LM's own benchmark mode, which
//                         feeds N synthetic tokens and decodes M (what the Gallery
//                         app's Benchmark screen runs).
//
// Timings are taken twice: on our wall clock around the C calls, and as LiteRT-LM's
// own BenchmarkInfo reports them.

#include <errno.h>
#include <pthread.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/resource.h>
#include <time.h>

#if defined(__APPLE__)
#include <mach/mach.h>
#endif

#include "engine.h"
#include "conversation.h"
#include "../../common/minijson.h"
#include "../../common/memsample.h"

#define MAX_RUNS 32

static double now_s(void) {
  struct timespec ts;
  clock_gettime(CLOCK_MONOTONIC, &ts);
  return (double)ts.tv_sec + (double)ts.tv_nsec / 1e9;
}

static double wall_epoch_s(void) {
  struct timespec ts;
  clock_gettime(CLOCK_REALTIME, &ts);
  return (double)ts.tv_sec + (double)ts.tv_nsec / 1e9;
}

// ---------------------------------------------------------------- memory

typedef struct {
  long long peak_rss_bytes;    // VmHWM on Linux/Android, ru_maxrss on Apple
  long long rss_bytes;         // VmRSS now (Linux) / resident_size (Apple)
  long long phys_footprint;    // Apple only: the figure iOS jetsam uses
} MemInfo;

static MemInfo mem_now(void) {
  MemInfo m = {-1, -1, -1};
#if defined(__APPLE__)
  struct rusage ru;
  if (getrusage(RUSAGE_SELF, &ru) == 0) m.peak_rss_bytes = (long long)ru.ru_maxrss;
  task_vm_info_data_t vm;
  mach_msg_type_number_t count = TASK_VM_INFO_COUNT;
  if (task_info(mach_task_self(), TASK_VM_INFO, (task_info_t)&vm, &count) == KERN_SUCCESS) {
    m.rss_bytes = (long long)vm.resident_size;
    m.phys_footprint = (long long)vm.phys_footprint;
  }
#else
  FILE* f = fopen("/proc/self/status", "r");
  if (f) {
    char line[256];
    while (fgets(line, sizeof line, f)) {
      long long kb;
      if (sscanf(line, "VmHWM: %lld kB", &kb) == 1) m.peak_rss_bytes = kb * 1024;
      if (sscanf(line, "VmRSS: %lld kB", &kb) == 1) m.rss_bytes = kb * 1024;
    }
    fclose(f);
  }
#endif
  return m;
}

// ---------------------------------------------------------------- JSON helpers

static void json_str(FILE* o, const char* s) {
  fputc('"', o);
  for (const unsigned char* p = (const unsigned char*)(s ? s : ""); *p; p++) {
    switch (*p) {
      case '"': fputs("\\\"", o); break;
      case '\\': fputs("\\\\", o); break;
      case '\n': fputs("\\n", o); break;
      case '\r': fputs("\\r", o); break;
      case '\t': fputs("\\t", o); break;
      default:
        if (*p < 0x20) fprintf(o, "\\u%04x", *p);
        else fputc(*p, o);
    }
  }
  fputc('"', o);
}

static void json_num(FILE* o, double v) {
  if (v != v) fputs("null", o);  // NaN
  else fprintf(o, "%.6f", v);
}

// ---------------------------------------------------------------- streaming

typedef struct {
  pthread_mutex_t mu;
  pthread_cond_t cv;
  int chunks;
  bool done;
  double t_first;
  double t_last;
  char error[1024];
  char* text;
  size_t len, cap;
  bool json_chunks;  // conversation chunks carry a message JSON, not plain text
  char finish_reason[64];
} Stream;

static void stream_init(Stream* s) {
  memset(s, 0, sizeof *s);
  pthread_mutex_init(&s->mu, NULL);
  pthread_cond_init(&s->cv, NULL);
  s->t_first = s->t_last = -1;
}

static void stream_free(Stream* s) {
  free(s->text);
  pthread_mutex_destroy(&s->mu);
  pthread_cond_destroy(&s->cv);
}

// Appends the unescaped string values of every `"key":` field found in `json`.
static size_t extract_json_field(const char* json, const char* key, char* dst, size_t cap) {
  size_t n = 0;
  const char* p = json;
  char pat[64];
  snprintf(pat, sizeof pat, "\"%s\"", key);
  size_t plen = strlen(pat);
  while ((p = strstr(p, pat)) != NULL) {
    p += plen;
    while (*p == ' ' || *p == ':') p++;
    if (*p != '"') continue;
    p++;
    while (*p && *p != '"') {
      char c = *p++;
      if (c == '\\' && *p) {
        char e = *p++;
        switch (e) {
          case 'n': c = '\n'; break;
          case 't': c = '\t'; break;
          case 'r': c = '\r'; break;
          case 'b': c = '\b'; break;
          case 'f': c = '\f'; break;
          case 'u': {
            unsigned v = 0;
            for (int i = 0; i < 4 && *p; i++, p++) {
              char h = *p;
              v = v * 16 + (unsigned)(h >= 'a' ? h - 'a' + 10 : h >= 'A' ? h - 'A' + 10 : h - '0');
            }
            // UTF-8 encode (surrogate pairs are kept as two 3-byte sequences: good enough
            // for a preview of the output).
            if (v < 0x80) { if (n + 1 < cap) dst[n++] = (char)v; }
            else if (v < 0x800) { if (n + 2 < cap) { dst[n++] = (char)(0xC0 | (v >> 6)); dst[n++] = (char)(0x80 | (v & 0x3F)); } }
            else if (n + 3 < cap) { dst[n++] = (char)(0xE0 | (v >> 12)); dst[n++] = (char)(0x80 | ((v >> 6) & 0x3F)); dst[n++] = (char)(0x80 | (v & 0x3F)); }
            continue;
          }
          default: c = e;
        }
      }
      if (n + 1 < cap) dst[n++] = c;
    }
  }
  dst[n] = 0;
  return n;
}

static void on_chunk(void* data, const LiteRtLmStreamChunk* chunk) {
  Stream* s = (Stream*)data;
  double t = now_s();
  const char* text = NULL;
  const char* err = NULL;
  bool fin = false;
  litert_lm_stream_chunk_get_text(chunk, &text);
  litert_lm_stream_chunk_get_error(chunk, &err);
  litert_lm_stream_chunk_is_final(chunk, &fin);
  char* plain = NULL;
  if (text && *text && ((Stream*)data)->json_chunks) {
    size_t cap = strlen(text) + 1;
    plain = (char*)malloc(cap);
    extract_json_field(text, "text", plain, cap);
    text = plain;
  }
  if (fin) {
    const char* fr = NULL;
    if (litert_lm_stream_chunk_get_finish_reason(chunk, &fr) == kLiteRtLmStatusOk && fr)
      snprintf(s->finish_reason, sizeof s->finish_reason, "%s", fr);
  }
  pthread_mutex_lock(&s->mu);
  if (text && *text) {
    if (s->chunks == 0) s->t_first = t;
    s->t_last = t;
    s->chunks++;
    size_t n = strlen(text);
    if (s->len + n + 1 > s->cap) {
      s->cap = (s->len + n + 1) * 2;
      s->text = (char*)realloc(s->text, s->cap);
    }
    memcpy(s->text + s->len, text, n + 1);
    s->len += n;
  }
  if (err && *err) snprintf(s->error, sizeof s->error, "%s", err);
  if (fin || (err && *err)) {
    s->done = true;
    pthread_cond_signal(&s->cv);
  }
  pthread_mutex_unlock(&s->mu);
  free(plain);
}

// ---------------------------------------------------------------- args

typedef struct {
  const char* model;
  const char* backend;
  const char* prompt_file;
  const char* prompts_jsonl;
  const char* tools_jsonl;
  const char* media_jsonl;
  const char* vision_backend;
  const char* audio_backend;
  const char* out;
  const char* cache_dir;
  const char* label;
  const char* spec;  // default|off|on|adaptive
  int synthetic_prefill;
  int max_tokens;
  int runs;
  int warmup;
  int threads;
  int max_num_tokens;
  int ynnpack;  // -1 = library default, 0 = off, 1 = on
  bool verbose;
} Args;

static void usage(void) {
  fprintf(stderr,
          "usage: litert_bench --model FILE.litertlm [--backend cpu|gpu]\n"
          "                    (--prompt FILE | --synthetic-prefill N | --prompts-jsonl FILE\n"
          "                     | --tools-jsonl FILE | --media-jsonl FILE)\n"
          "                    [--vision-backend cpu|gpu] [--audio-backend cpu|gpu]\n"
          "                    [--max-tokens 128] [--runs 3] [--warmup 0]\n"
          "                    [--threads N] [--max-num-tokens 4096]\n"
          "                    [--cache-dir DIR] [--speculative default|off|on|adaptive]\n"
          "                    [--ynnpack 0|1]\n"
          "                    [--label TEXT] [--out FILE.json] [--verbose]\n");
  exit(2);
}

static Args parse(int argc, char** argv) {
  Args a = {0};
  a.backend = "cpu";
  a.max_tokens = 128;
  a.runs = 3;
  a.max_num_tokens = 4096;
  a.spec = "default";
  a.ynnpack = -1;
  for (int i = 1; i < argc; i++) {
    const char* k = argv[i];
#define NEXT() (i + 1 < argc ? argv[++i] : (usage(), (char*)0))
    if (!strcmp(k, "--model")) a.model = NEXT();
    else if (!strcmp(k, "--backend")) a.backend = NEXT();
    else if (!strcmp(k, "--prompt")) a.prompt_file = NEXT();
    else if (!strcmp(k, "--prompts-jsonl")) a.prompts_jsonl = NEXT();
    else if (!strcmp(k, "--tools-jsonl")) a.tools_jsonl = NEXT();
    else if (!strcmp(k, "--media-jsonl")) a.media_jsonl = NEXT();
    else if (!strcmp(k, "--vision-backend")) a.vision_backend = NEXT();
    else if (!strcmp(k, "--audio-backend")) a.audio_backend = NEXT();
    else if (!strcmp(k, "--synthetic-prefill")) a.synthetic_prefill = atoi(NEXT());
    else if (!strcmp(k, "--max-tokens")) a.max_tokens = atoi(NEXT());
    else if (!strcmp(k, "--runs")) a.runs = atoi(NEXT());
    else if (!strcmp(k, "--warmup")) a.warmup = atoi(NEXT());
    else if (!strcmp(k, "--threads")) a.threads = atoi(NEXT());
    else if (!strcmp(k, "--max-num-tokens")) a.max_num_tokens = atoi(NEXT());
    else if (!strcmp(k, "--cache-dir")) a.cache_dir = NEXT();
    else if (!strcmp(k, "--speculative")) a.spec = NEXT();
    else if (!strcmp(k, "--ynnpack")) a.ynnpack = atoi(NEXT());
    else if (!strcmp(k, "--label")) a.label = NEXT();
    else if (!strcmp(k, "--out")) a.out = NEXT();
    else if (!strcmp(k, "--verbose")) a.verbose = true;
    else usage();
#undef NEXT
  }
  if (!a.model || (!a.prompt_file && !a.prompts_jsonl && !a.tools_jsonl && !a.media_jsonl && a.synthetic_prefill <= 0)) usage();
  if (a.runs < 1 || a.runs > MAX_RUNS) usage();
  return a;
}

static char* read_file(const char* path) {
  FILE* f = fopen(path, "rb");
  if (!f) return NULL;
  fseek(f, 0, SEEK_END);
  long n = ftell(f);
  fseek(f, 0, SEEK_SET);
  char* buf = (char*)malloc((size_t)n + 1);
  size_t got = fread(buf, 1, (size_t)n, f);
  buf[got] = 0;
  fclose(f);
  // Strip one trailing newline so the text is exactly what was written.
  if (got > 0 && buf[got - 1] == '\n') buf[got - 1] = 0;
  return buf;
}

// ---------------------------------------------------------------- run record

typedef struct {
  bool ok;
  char error[1024];
  double prefill_wall_s;      // litert_lm_session_run_prefill
  double first_token_wall_s;  // decode start -> first streamed text
  double ttft_wall_s;         // prefill + first token
  double decode_wall_s;       // first text -> last text
  double total_wall_s;
  int chunks;
  // LiteRT-LM BenchmarkInfo
  double eng_ttft_s;
  size_t eng_prefill_tokens, eng_decode_tokens;
  double eng_prefill_tps, eng_decode_tps;
  char finish_reason[64];
  char* text;
} Run;

#define MAX_ANSWERS 256
typedef struct {
  char* id;
  Run run;
  char* response;  // tools mode: the whole JSON response (message, finish_reason)
} Answer;

static const char* status_name(LiteRtLmStatusCode c) {
  static const char* names[] = {"OK", "CANCELLED", "UNKNOWN", "INVALID_ARGUMENT", "DEADLINE_EXCEEDED",
                                "NOT_FOUND", "ALREADY_EXISTS", "PERMISSION_DENIED", "RESOURCE_EXHAUSTED",
                                "FAILED_PRECONDITION", "ABORTED", "OUT_OF_RANGE", "UNIMPLEMENTED",
                                "INTERNAL", "UNAVAILABLE", "DATA_LOSS", "UNAUTHENTICATED"};
  return (c >= 0 && c <= 16) ? names[c] : "?";
}

static void set_err(char* dst, size_t n, const char* what, LiteRtLmStatusCode c) {
  const char* msg = litert_lm_get_last_error_message();
  snprintf(dst, n, "%s: %s %s", what, status_name(c), msg ? msg : "");
}

static int spec_mode(const char* s) {
  if (!strcmp(s, "off")) return kLiteRtLmSpeculativeDecodingModeOff;
  if (!strcmp(s, "on")) return kLiteRtLmSpeculativeDecodingModeOn;
  if (!strcmp(s, "adaptive")) return kLiteRtLmSpeculativeDecodingModeAdaptive;
  return -1;
}

static void read_benchmark_info(LiteRtLmBenchmarkInfo* bi, Run* r) {
  size_t np = 0, nd = 0;
  litert_lm_benchmark_info_get_time_to_first_token(bi, &r->eng_ttft_s);
  litert_lm_benchmark_info_get_num_prefill_turns(bi, &np);
  litert_lm_benchmark_info_get_num_decode_turns(bi, &nd);
  // Sum over turns (one prefill and one decode turn per run).
  double pt = 0, dt = 0;
  for (size_t i = 0; i < np; i++) {
    size_t c = 0; double tps = 0;
    litert_lm_benchmark_info_get_prefill_token_count_at(bi, i, &c);
    litert_lm_benchmark_info_get_prefill_tokens_per_sec_at(bi, i, &tps);
    r->eng_prefill_tokens += c;
    if (tps > 0) pt += (double)c / tps;
  }
  for (size_t i = 0; i < nd; i++) {
    size_t c = 0; double tps = 0;
    litert_lm_benchmark_info_get_decode_token_count_at(bi, i, &c);
    litert_lm_benchmark_info_get_decode_tokens_per_sec_at(bi, i, &tps);
    r->eng_decode_tokens += c;
    if (tps > 0) dt += (double)c / tps;
  }
  if (pt > 0) r->eng_prefill_tps = (double)r->eng_prefill_tokens / pt;
  if (dt > 0) r->eng_decode_tps = (double)r->eng_decode_tokens / dt;
}

static void wait_stream(Stream* s) {
  pthread_mutex_lock(&s->mu);
  while (!s->done) pthread_cond_wait(&s->cv, &s->mu);
  pthread_mutex_unlock(&s->mu);
}

// Builds {"role":"user","content":[{"type":"text","text":<prompt>}]}.
static char* user_message_json(const char* prompt) {
  char* buf = NULL;
  size_t len = 0;
  FILE* m = open_memstream(&buf, &len);
  fputs("{\"role\":\"user\",\"content\":[{\"type\":\"text\",\"text\":", m);
  json_str(m, prompt);
  fputs("}]}", m);
  fclose(m);
  return buf;
}

// Builds a user message with one image or audio file (by path, as the Conversation
// API reads it) and a question.
static char* media_message_json(const char* path, bool image, const char* prompt) {
  char* buf = NULL;
  size_t len = 0;
  FILE* m = open_memstream(&buf, &len);
  fprintf(m, "{\"role\":\"user\",\"content\":[{\"type\":\"%s\",\"path\":", image ? "image" : "audio");
  json_str(m, path);
  fputs("},{\"type\":\"text\",\"text\":", m);
  json_str(m, prompt);
  fputs("}]}", m);
  fclose(m);
  return buf;
}

// Prompt mode: what an app does with the SDK. A fresh Conversation per run (the
// model's chat template, thinking off), greedy, streamed.
static void one_run_conversation(LiteRtLmEngine* engine, const Args* a, const char* message, Run* r) {
  LiteRtLmSessionConfig* scfg = NULL;
  LiteRtLmSamplerParams* sp = NULL;
  LiteRtLmSpeculativeDecodingConfig* sdc = NULL;
  LiteRtLmThinkingConfig* tc = NULL;
  LiteRtLmConversationConfig* ccfg = NULL;
  LiteRtLmConversation* conv = NULL;
  LiteRtLmStatusCode st;
  Stream s;
  stream_init(&s);
  s.json_chunks = true;

  if ((st = litert_lm_session_config_create(&scfg))) { set_err(r->error, sizeof r->error, "session_config_create", st); goto done; }
  litert_lm_session_config_set_max_output_tokens(scfg, a->max_tokens);
  if ((st = litert_lm_sampler_params_create(kLiteRtLmSamplerTypeGreedy, &sp))) { set_err(r->error, sizeof r->error, "sampler_params_create", st); goto done; }
  litert_lm_session_config_set_sampler_params(scfg, sp);
  if (spec_mode(a->spec) >= 0) {
    litert_lm_speculative_decoding_config_create(&sdc);
    litert_lm_speculative_decoding_config_set_mode(sdc, (LiteRtLmSpeculativeDecodingMode)spec_mode(a->spec));
    litert_lm_session_config_set_speculative_decoding_config(scfg, sdc);
  }
  if ((st = litert_lm_conversation_config_create(&ccfg))) { set_err(r->error, sizeof r->error, "conversation_config_create", st); goto done; }
  litert_lm_conversation_config_set_session_config(ccfg, scfg);
  if (litert_lm_thinking_config_create(&tc) == kLiteRtLmStatusOk) {
    litert_lm_thinking_config_set_enable_thinking(tc, false);
    litert_lm_conversation_config_set_thinking_config(ccfg, tc);
  }
  if ((st = litert_lm_conversation_create(engine, ccfg, &conv))) { set_err(r->error, sizeof r->error, "conversation_create", st); goto done; }

  double t0 = now_s();
  if ((st = litert_lm_conversation_send_message_stream(conv, message, NULL, NULL, on_chunk, &s))) {
    set_err(r->error, sizeof r->error, "send_message_stream", st);
    goto done;
  }
  wait_stream(&s);
  double t2 = now_s();
  if (s.error[0]) { snprintf(r->error, sizeof r->error, "decode: %s", s.error); goto done; }

  r->ttft_wall_s = s.t_first > 0 ? s.t_first - t0 : 0.0 / 0.0;
  r->prefill_wall_s = 0.0 / 0.0;  // not separable from the first token in a stream
  r->first_token_wall_s = 0.0 / 0.0;
  r->decode_wall_s = (s.t_first > 0 && s.t_last > s.t_first) ? s.t_last - s.t_first : 0.0 / 0.0;
  r->total_wall_s = t2 - t0;
  r->chunks = s.chunks;
  snprintf(r->finish_reason, sizeof r->finish_reason, "%s", s.finish_reason);
  r->text = s.text;
  s.text = NULL;

  LiteRtLmBenchmarkInfo* bi = NULL;
  if (litert_lm_conversation_get_benchmark_info(conv, &bi) == kLiteRtLmStatusOk && bi) {
    read_benchmark_info(bi, r);
    litert_lm_benchmark_info_delete(bi);
  }
  r->ok = true;

done:
  if (conv) litert_lm_conversation_delete(conv);
  if (ccfg) litert_lm_conversation_config_delete(ccfg);
  if (tc) litert_lm_thinking_config_delete(tc);
  if (sdc) litert_lm_speculative_decoding_config_delete(sdc);
  if (sp) litert_lm_sampler_params_delete(sp);
  if (scfg) litert_lm_session_config_delete(scfg);
  stream_free(&s);
}

// Tools mode: one blocking turn in a fresh Conversation with the line's tools (and
// system message), greedy; the whole JSON response is kept (tool calls included).
static void one_tools_turn(LiteRtLmEngine* engine, const Args* a, const char* system, const char* prompt,
                           const char* tools, Run* r, char** response) {
  LiteRtLmSessionConfig* scfg = NULL;
  LiteRtLmSamplerParams* sp = NULL;
  LiteRtLmThinkingConfig* tc = NULL;
  LiteRtLmConversationConfig* ccfg = NULL;
  LiteRtLmConversation* conv = NULL;
  LiteRtLmJsonResponse* resp = NULL;
  char* msg = NULL;
  char* sys = NULL;
  LiteRtLmStatusCode st;
  *response = NULL;

  if ((st = litert_lm_session_config_create(&scfg))) { set_err(r->error, sizeof r->error, "session_config_create", st); goto done; }
  litert_lm_session_config_set_max_output_tokens(scfg, a->max_tokens);
  if ((st = litert_lm_sampler_params_create(kLiteRtLmSamplerTypeGreedy, &sp))) { set_err(r->error, sizeof r->error, "sampler_params_create", st); goto done; }
  litert_lm_session_config_set_sampler_params(scfg, sp);
  if ((st = litert_lm_conversation_config_create(&ccfg))) { set_err(r->error, sizeof r->error, "conversation_config_create", st); goto done; }
  litert_lm_conversation_config_set_session_config(ccfg, scfg);
  if (litert_lm_thinking_config_create(&tc) == kLiteRtLmStatusOk) {
    litert_lm_thinking_config_set_enable_thinking(tc, false);
    litert_lm_conversation_config_set_thinking_config(ccfg, tc);
  }
  if (tools && *tools && (st = litert_lm_conversation_config_set_tools(ccfg, tools))) {
    set_err(r->error, sizeof r->error, "set_tools", st);
    goto done;
  }
  if (system && *system) {
    size_t len = 0;
    FILE* m = open_memstream(&sys, &len);
    // As the conversation's first message (set_system_message did not reach the
    // prompt in v0.21.0: the model ignored it).
    fputs("[{\"role\":\"system\",\"content\":", m);
    json_str(m, system);
    fputs("}]", m);
    fclose(m);
    if ((st = litert_lm_conversation_config_set_messages(ccfg, sys))) { set_err(r->error, sizeof r->error, "set_messages", st); goto done; }
  }
  if ((st = litert_lm_conversation_create(engine, ccfg, &conv))) { set_err(r->error, sizeof r->error, "conversation_create", st); goto done; }
  msg = user_message_json(prompt);
  double t0 = now_s();
  if ((st = litert_lm_conversation_send_message(conv, msg, NULL, NULL, &resp))) { set_err(r->error, sizeof r->error, "send_message", st); goto done; }
  r->total_wall_s = now_s() - t0;
  r->ttft_wall_s = 0.0 / 0.0;
  const char* js = NULL;
  if (litert_lm_json_response_get_string(resp, &js) == kLiteRtLmStatusOk && js) *response = strdup(js);
  char* fr = mj_string(js, "finish_reason");
  snprintf(r->finish_reason, sizeof r->finish_reason, "%s", fr);
  free(fr);
  size_t cap = js ? strlen(js) + 1 : 1;
  r->text = (char*)calloc(cap, 1);
  if (js) mj_strings(js, "text", r->text, cap);
  LiteRtLmBenchmarkInfo* bi = NULL;
  if (litert_lm_conversation_get_benchmark_info(conv, &bi) == kLiteRtLmStatusOk && bi) {
    read_benchmark_info(bi, r);
    litert_lm_benchmark_info_delete(bi);
  }
  r->ok = true;

done:
  free(msg);
  free(sys);
  if (resp) litert_lm_json_response_delete(resp);
  if (conv) litert_lm_conversation_delete(conv);
  if (ccfg) litert_lm_conversation_config_delete(ccfg);
  if (tc) litert_lm_thinking_config_delete(tc);
  if (sp) litert_lm_sampler_params_delete(sp);
  if (scfg) litert_lm_session_config_delete(scfg);
}

// Synthetic mode: LiteRT-LM's benchmark mode on a raw Session (the engine replaces the
// input by `--synthetic-prefill` tokens and decodes `--max-tokens`), as Gallery's
// Benchmark screen does.
static void one_run_session(LiteRtLmEngine* engine, const Args* a, Run* r) {
  LiteRtLmSessionConfig* cfg = NULL;
  LiteRtLmSamplerParams* sp = NULL;
  LiteRtLmSession* session = NULL;
  LiteRtLmInputData* input = NULL;
  LiteRtLmStatusCode st;
  Stream s;
  stream_init(&s);

  if ((st = litert_lm_session_config_create(&cfg))) { set_err(r->error, sizeof r->error, "session_config_create", st); goto done; }
  litert_lm_session_config_set_max_output_tokens(cfg, a->max_tokens);
  if ((st = litert_lm_sampler_params_create(kLiteRtLmSamplerTypeGreedy, &sp))) { set_err(r->error, sizeof r->error, "sampler_params_create", st); goto done; }
  litert_lm_session_config_set_sampler_params(cfg, sp);
  if ((st = litert_lm_engine_create_session(engine, cfg, &session))) { set_err(r->error, sizeof r->error, "create_session", st); goto done; }
  const char* text = "Hello";
  if ((st = litert_lm_input_data_create(kLiteRtLmInputDataTypeText, text, strlen(text), &input))) { set_err(r->error, sizeof r->error, "input_data_create", st); goto done; }

  double t0 = now_s();
  const LiteRtLmInputData* inputs[1] = {input};
  if ((st = litert_lm_session_run_prefill(session, inputs, 1))) { set_err(r->error, sizeof r->error, "run_prefill", st); goto done; }
  double t1 = now_s();
  if ((st = litert_lm_session_run_decode_async(session, on_chunk, &s))) { set_err(r->error, sizeof r->error, "run_decode_async", st); goto done; }
  wait_stream(&s);
  double t2 = now_s();
  if (s.error[0]) { snprintf(r->error, sizeof r->error, "decode: %s", s.error); goto done; }

  r->prefill_wall_s = t1 - t0;
  r->first_token_wall_s = s.t_first > 0 ? s.t_first - t1 : 0.0 / 0.0;
  r->ttft_wall_s = s.t_first > 0 ? s.t_first - t0 : 0.0 / 0.0;
  r->decode_wall_s = (s.t_first > 0 && s.t_last > s.t_first) ? s.t_last - s.t_first : 0.0 / 0.0;
  r->total_wall_s = t2 - t0;
  r->chunks = s.chunks;
  r->text = s.text;
  s.text = NULL;

  LiteRtLmBenchmarkInfo* bi = NULL;
  if (litert_lm_session_get_benchmark_info(session, &bi) == kLiteRtLmStatusOk && bi) {
    read_benchmark_info(bi, r);
    litert_lm_benchmark_info_delete(bi);
  }
  r->ok = true;

done:
  if (input) litert_lm_input_data_delete(input);
  if (session) litert_lm_session_delete(session);
  if (sp) litert_lm_sampler_params_delete(sp);
  if (cfg) litert_lm_session_config_delete(cfg);
  stream_free(&s);
}

static void one_run(LiteRtLmEngine* engine, const Args* a, const char* prompt, Run* r) {
  memset(r, 0, sizeof *r);
  r->eng_ttft_s = r->eng_prefill_tps = r->eng_decode_tps = 0.0 / 0.0;
  if (a->synthetic_prefill > 0) one_run_session(engine, a, r);
  else {
    char* msg = user_message_json(prompt);
    one_run_conversation(engine, a, msg, r);
    free(msg);
  }
}

static int cmp_d(const void* x, const void* y) {
  double a = *(const double*)x, b = *(const double*)y;
  return (a > b) - (a < b);
}

static double median(const double* v, int n) {
  double t[MAX_RUNS];
  int m = 0;
  for (int i = 0; i < n; i++)
    if (v[i] == v[i]) t[m++] = v[i];
  if (m == 0) return 0.0 / 0.0;
  qsort(t, (size_t)m, sizeof(double), cmp_d);
  return m % 2 ? t[m / 2] : (t[m / 2 - 1] + t[m / 2]) / 2;
}

int main(int argc, char** argv) {
  Args a = parse(argc, argv);
  FILE* o = a.out ? fopen(a.out, "w") : stdout;
  if (!o) { fprintf(stderr, "cannot open %s: %s\n", a.out, strerror(errno)); return 1; }
  if (!a.verbose) litert_lm_set_min_log_level(kLiteRtLmLogSeverityWarning);

  int vmaj = 0, vmin = 0, vpat = 0;
  litert_lm_get_api_version(&vmaj, &vmin, &vpat);

  char* prompt = NULL;
  if (a.prompt_file) {
    prompt = read_file(a.prompt_file);
    if (!prompt) { fprintf(stderr, "cannot read %s\n", a.prompt_file); return 1; }
  }

  char error[2048] = {0};
  LiteRtLmEngineSettings* settings = NULL;
  LiteRtLmEngine* engine = NULL;
  LiteRtLmSpeculativeDecodingConfig* esdc = NULL;
  LiteRtLmStatusCode st;
  double started_at = wall_epoch_s();
  MemInfo mem_start = mem_now(), mem_loaded = {-1, -1, -1};
  MemSampler sampler;
  mem_sampler_start(&sampler);
  MemSample split_loaded = {-1, -1, -1, -1};
  double t_settings = 0, t_engine = 0, eng_init_s = 0.0 / 0.0;
  long long prompt_tokens = -1;
  Run runs[MAX_RUNS];
  int nruns = 0;
  static Answer answers[MAX_ANSWERS];
  int nanswers = 0;

  double t0 = now_s();
  // Media mode adds the model's vision and audio encoders: vision on the main backend
  // unless --vision-backend says otherwise (Gallery's default is GPU), audio on the CPU
  // as in Gallery.
  const char* vision = a.media_jsonl ? (a.vision_backend ? a.vision_backend : a.backend) : NULL;
  const char* audio = a.media_jsonl ? (a.audio_backend ? a.audio_backend : "cpu") : NULL;
  if ((st = litert_lm_engine_settings_create(a.model, a.backend, vision, audio, &settings))) {
    set_err(error, sizeof error, "engine_settings_create", st);
    goto out;
  }
  t_settings = now_s() - t0;
  litert_lm_engine_settings_set_max_num_tokens(settings, a.max_num_tokens);
  if (a.threads > 0) litert_lm_engine_settings_set_num_threads(settings, a.threads);
  if (a.cache_dir) litert_lm_engine_settings_set_cache_dir(settings, a.cache_dir);
  if (a.ynnpack >= 0) litert_lm_engine_settings_set_enable_ynnpack(settings, a.ynnpack == 1);
  litert_lm_engine_settings_enable_benchmark(settings);
  if (a.synthetic_prefill > 0) {
    litert_lm_engine_settings_set_num_prefill_tokens(settings, a.synthetic_prefill);
    litert_lm_engine_settings_set_num_decode_tokens(settings, a.max_tokens);
  }
  if (spec_mode(a.spec) >= 0) {
    litert_lm_speculative_decoding_config_create(&esdc);
    litert_lm_speculative_decoding_config_set_mode(esdc, (LiteRtLmSpeculativeDecodingMode)spec_mode(a.spec));
    litert_lm_engine_settings_set_speculative_decoding_config(settings, esdc);
  }

  double t1 = now_s();
  if ((st = litert_lm_engine_create(settings, &engine))) {
    set_err(error, sizeof error, "engine_create", st);
    goto out;
  }
  t_engine = now_s() - t1;
  mem_loaded = mem_now();
  split_loaded = mem_sample(NULL);

  if (prompt) {
    LiteRtLmTokenizeResult* tr = NULL;
    if (litert_lm_engine_tokenize(engine, prompt, &tr) == kLiteRtLmStatusOk && tr) {
      size_t n = 0;
      litert_lm_tokenize_result_get_num_tokens(tr, &n);
      prompt_tokens = (long long)n;
      litert_lm_tokenize_result_delete(tr);
    }
  }

  if (a.media_jsonl) {
    // Media mode: every line {"id", "prompt", "image" | "audio"}, the file beside the
    // JSONL, each in a fresh conversation.
    FILE* f = fopen(a.media_jsonl, "r");
    if (!f) { snprintf(error, sizeof error, "cannot read %s", a.media_jsonl); goto out; }
    char* line = NULL;
    size_t cap = 0;
    // Pass 0: the first image case and the first sound case once each, as "first:<id>"
    // (the first use of an encoder). Pass 1: every case.
    for (int pass = 0; pass < 2; pass++) {
      bool seen_image = false, seen_audio = false;
      rewind(f);
      while (getline(&line, &cap, f) > 0 && nanswers < MAX_ANSWERS) {
        char* text = mj_string(line, "prompt");
        if (!text[0]) { free(text); continue; }
        char* image = mj_string(line, "image");
        char* audio_file = mj_string(line, "audio");
        bool is_image = image[0] != 0;
        if (pass == 0 && (is_image ? seen_image : seen_audio)) { free(text); free(image); free(audio_file); continue; }
        if (is_image) seen_image = true; else seen_audio = true;
        char* path = mj_beside(a.media_jsonl, is_image ? image : audio_file);
        Answer* an = &answers[nanswers++];
        char* id = mj_string(line, "id");
        if (pass == 0) {
          an->id = (char*)malloc(strlen(id) + 7);
          sprintf(an->id, "first:%s", id);
          free(id);
        } else {
          an->id = id;
        }
        char* msg = media_message_json(path, is_image, text);
        memset(&an->run, 0, sizeof an->run);
        an->run.eng_ttft_s = an->run.eng_prefill_tps = an->run.eng_decode_tps = 0.0 / 0.0;
        one_run_conversation(engine, &a, msg, &an->run);
        if (a.verbose) fprintf(stderr, "%s: %s\n", an->id, an->run.ok ? an->run.finish_reason : an->run.error);
        free(msg); free(path); free(image); free(audio_file); free(text);
      }
    }
    free(line);
    fclose(f);
    goto out;
  }
  if (a.tools_jsonl) {
    // Tools mode: every line {"id", "system"?, "prompt", "tools"} once.
    FILE* f = fopen(a.tools_jsonl, "r");
    if (!f) { snprintf(error, sizeof error, "cannot read %s", a.tools_jsonl); goto out; }
    char* line = NULL;
    size_t cap = 0;
    while (getline(&line, &cap, f) > 0 && nanswers < MAX_ANSWERS) {
      char* text = mj_string(line, "prompt");
      if (!text[0]) { free(text); continue; }
      Answer* an = &answers[nanswers];
      an->id = mj_string(line, "id");
      char* system = mj_string(line, "system");
      char* tools = mj_raw(line, "tools");
      one_tools_turn(engine, &a, system, text, tools, &an->run, &an->response);
      free(text); free(system); free(tools);
      nanswers++;
    }
    free(line);
    fclose(f);
    goto out;
  }
  if (a.prompts_jsonl) {
    // Quality mode: every line {"id": ..., "prompt": ...} once, in a fresh conversation.
    FILE* f = fopen(a.prompts_jsonl, "r");
    if (!f) { snprintf(error, sizeof error, "cannot read %s", a.prompts_jsonl); goto out; }
    char* line = NULL;
    size_t cap = 0;
    while (getline(&line, &cap, f) > 0 && nanswers < MAX_ANSWERS) {
      size_t n = strlen(line) + 1;
      Answer* an = &answers[nanswers];
      an->id = (char*)malloc(n);
      char* text = (char*)malloc(n);
      extract_json_field(line, "id", an->id, n);
      extract_json_field(line, "prompt", text, n);
      if (!text[0]) { free(an->id); free(text); continue; }
      one_run(engine, &a, text, &an->run);
      free(text);
      nanswers++;
    }
    free(line);
    fclose(f);
    goto out;
  }

  for (int i = 0; i < a.warmup; i++) {
    Run w;
    one_run(engine, &a, prompt, &w);
    free(w.text);
    if (!w.ok) { snprintf(error, sizeof error, "warmup: %s", w.error); goto out; }
  }
  for (int i = 0; i < a.runs; i++) {
    one_run(engine, &a, prompt, &runs[i]);
    nruns++;
    if (!runs[i].ok) { snprintf(error, sizeof error, "run %d: %s", i, runs[i].error); break; }
    if (a.verbose)
      fprintf(stderr, "run %d: ttft %.3fs prefill %zu tok %.1f tok/s decode %zu tok %.1f tok/s\n", i,
              runs[i].ttft_wall_s, runs[i].eng_prefill_tokens, runs[i].eng_prefill_tps,
              runs[i].eng_decode_tokens, runs[i].eng_decode_tps);
  }

out:;
  MemInfo mem_end = mem_now();
  MemSample split_end = mem_sample(NULL);
  MemPeaks peaks = mem_sampler_stop(&sampler);
  // ---- JSON
  fprintf(o, "{\n  \"harness\": \"litert_bench\",\n  \"litert_lm_c_api\": \"%d.%d.%d\",\n", vmaj, vmin, vpat);
  fprintf(o, "  \"started_at_unix\": %.3f,\n", started_at);
  fputs("  \"label\": ", o); json_str(o, a.label); fputs(",\n", o);
  fputs("  \"model\": ", o); json_str(o, a.model); fputs(",\n", o);
  fputs("  \"backend\": ", o); json_str(o, a.backend); fputs(",\n", o);
  fprintf(o, "  \"mode\": \"%s\",\n", a.tools_jsonl ? "tools" : a.media_jsonl ? "media" : a.prompts_jsonl ? "quality" : a.synthetic_prefill > 0 ? "synthetic" : "prompt");
  fputs("  \"prompt_file\": ", o); json_str(o, a.prompt_file); fputs(",\n", o);
  fprintf(o, "  \"prompt_tokens_raw\": %lld,\n", prompt_tokens);
  fprintf(o, "  \"synthetic_prefill_tokens\": %d,\n", a.synthetic_prefill);
  fprintf(o, "  \"max_tokens\": %d,\n  \"runs_requested\": %d,\n  \"warmup_runs\": %d,\n", a.max_tokens, a.runs, a.warmup);
  fprintf(o, "  \"threads\": %d,\n  \"max_num_tokens\": %d,\n", a.threads, a.max_num_tokens);
  fprintf(o, "  \"api\": \"%s\",\n", a.synthetic_prefill > 0 ? "session (benchmark mode)" : "conversation (chat template, thinking off)");
  fputs("  \"speculative_decoding\": ", o); json_str(o, a.spec); fputs(",\n", o);
  fprintf(o, "  \"ynnpack\": \"%s\",\n", a.ynnpack < 0 ? "default" : a.ynnpack ? "on" : "off");
  fputs("  \"sampler\": \"greedy\",\n", o);
  fputs("  \"load\": {\"settings_create_s\": ", o); json_num(o, t_settings);
  fputs(", \"engine_create_s\": ", o); json_num(o, t_engine);
  fputs(", \"total_s\": ", o); json_num(o, t_settings + t_engine);
  fputs("},\n", o);
  (void)eng_init_s;
  fputs("  \"runs\": [", o);
  double v_ttft[MAX_RUNS], v_pf[MAX_RUNS], v_dc[MAX_RUNS], v_ettft[MAX_RUNS], v_wpf[MAX_RUNS], v_wdc[MAX_RUNS];
  int ok_runs = 0;
  for (int i = 0; i < nruns; i++) {
    Run* r = &runs[i];
    fprintf(o, "%s\n    {\"ok\": %s", i ? "," : "", r->ok ? "true" : "false");
    if (!r->ok) { fputs(", \"error\": ", o); json_str(o, r->error); fputs("}", o); continue; }
    double wall_prefill_tps = r->eng_prefill_tokens > 0 && r->prefill_wall_s > 0 ? (double)r->eng_prefill_tokens / r->prefill_wall_s : 0.0 / 0.0;
    double wall_decode_tps = (r->eng_decode_tokens > 1 && r->decode_wall_s > 0) ? (double)(r->eng_decode_tokens - 1) / r->decode_wall_s : 0.0 / 0.0;
    fputs(", \"ttft_s\": ", o); json_num(o, r->ttft_wall_s);
    fputs(", \"prefill_s\": ", o); json_num(o, r->prefill_wall_s);
    fputs(", \"first_token_after_prefill_s\": ", o); json_num(o, r->first_token_wall_s);
    fputs(", \"decode_s\": ", o); json_num(o, r->decode_wall_s);
    fputs(", \"total_s\": ", o); json_num(o, r->total_wall_s);
    fprintf(o, ", \"chunks\": %d", r->chunks);
    fputs(", \"finish_reason\": ", o); json_str(o, r->finish_reason);
    fputs(", \"prefill_tps_wall\": ", o); json_num(o, wall_prefill_tps);
    fputs(", \"decode_tps_wall\": ", o); json_num(o, wall_decode_tps);
    fputs(",\n     \"engine\": {\"ttft_s\": ", o); json_num(o, r->eng_ttft_s);
    fprintf(o, ", \"prefill_tokens\": %zu, \"decode_tokens\": %zu", r->eng_prefill_tokens, r->eng_decode_tokens);
    fputs(", \"prefill_tps\": ", o); json_num(o, r->eng_prefill_tps);
    fputs(", \"decode_tps\": ", o); json_num(o, r->eng_decode_tps);
    fputs("},\n     \"output\": ", o); json_str(o, r->text);
    fputs("}", o);
    v_ttft[ok_runs] = r->ttft_wall_s;
    v_wpf[ok_runs] = wall_prefill_tps;
    v_wdc[ok_runs] = wall_decode_tps;
    v_pf[ok_runs] = r->eng_prefill_tps;
    v_dc[ok_runs] = r->eng_decode_tps;
    v_ettft[ok_runs] = r->eng_ttft_s;
    ok_runs++;
  }
  fputs("\n  ],\n", o);
  fputs("  \"median\": {\"ttft_s\": ", o); json_num(o, median(v_ttft, ok_runs));
  fputs(", \"prefill_tps_wall\": ", o); json_num(o, median(v_wpf, ok_runs));
  fputs(", \"decode_tps_wall\": ", o); json_num(o, median(v_wdc, ok_runs));
  fputs(", \"engine_ttft_s\": ", o); json_num(o, median(v_ettft, ok_runs));
  fputs(", \"engine_prefill_tps\": ", o); json_num(o, median(v_pf, ok_runs));
  fputs(", \"engine_decode_tps\": ", o); json_num(o, median(v_dc, ok_runs));
  fputs("},\n", o);
  fprintf(o, "  \"memory\": {\"peak_rss_bytes\": %lld, \"rss_after_load_bytes\": %lld, \"rss_at_end_bytes\": %lld, "
             "\"phys_footprint_after_load_bytes\": %lld, \"phys_footprint_at_end_bytes\": %lld, \"rss_at_start_bytes\": %lld},\n",
          mem_end.peak_rss_bytes, mem_loaded.rss_bytes, mem_end.rss_bytes, mem_loaded.phys_footprint,
          mem_end.phys_footprint, mem_start.rss_bytes);
  mem_json(o, split_loaded, split_end, peaks);
  if (a.media_jsonl) {
    fputs("  \"vision_backend\": ", o); json_str(o, vision);
    fputs(",\n  \"audio_backend\": ", o); json_str(o, audio); fputs(",\n", o);
  }
  if (a.prompts_jsonl || a.tools_jsonl || a.media_jsonl) {
    fputs("  \"answers\": [", o);
    for (int i = 0; i < nanswers; i++) {
      Run* r = &answers[i].run;
      fprintf(o, "%s\n    {\"id\": ", i ? "," : "");
      json_str(o, answers[i].id);
      fprintf(o, ", \"ok\": %s, \"ttft_s\": ", r->ok ? "true" : "false");
      json_num(o, r->ttft_wall_s);
      fprintf(o, ", \"decode_tokens\": %zu, \"finish_reason\": ", r->eng_decode_tokens);
      json_str(o, r->finish_reason);
      fputs(", \"output\": ", o);
      json_str(o, r->ok ? r->text : r->error);
      if (a.tools_jsonl) { fputs(", \"response\": ", o); fputs(answers[i].response ? answers[i].response : "null", o); }
      if (a.media_jsonl) {
        fprintf(o, ", \"prefill_tokens\": %zu, \"prefill_tps\": ", r->eng_prefill_tokens);
        json_num(o, r->eng_prefill_tps);
        fputs(", \"decode_tps\": ", o); json_num(o, r->eng_decode_tps);
        fputs(", \"total_s\": ", o); json_num(o, r->total_wall_s);
      }
      fputs("}", o);
    }
    fputs("\n  ],\n", o);
  }
  fputs("  \"status\": ", o); json_str(o, error[0] ? "error" : "ok"); fputs(",\n", o);
  fputs("  \"error\": ", o); json_str(o, error); fputs("\n}\n", o);
  if (o != stdout) fclose(o);

  for (int i = 0; i < nruns; i++) free(runs[i].text);
  for (int i = 0; i < nanswers; i++) { free(answers[i].id); free(answers[i].run.text); free(answers[i].response); }
  if (engine) litert_lm_engine_delete(engine);
  if (esdc) litert_lm_speculative_decoding_config_delete(esdc);
  if (settings) litert_lm_engine_settings_delete(settings);
  free(prompt);
  if (error[0]) fprintf(stderr, "litert_bench: %s\n", error);
  return error[0] ? 1 : 0;
}
