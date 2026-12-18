// mesh_bench: measures our stack (CAVS DB -> CAVS Mesh's native engine) through
// CAVS Mesh's C ABI (cavs_mesh.h, the layer the cavs-kmp SDK wraps), on Android,
// macOS and the iOS simulator, with one source file. It mirrors
// benchmarks/google/harness/litert_bench.c: same prompts, same settings, same JSON.
//
// One process = one model, one device, one mode:
//   --pull-only           make the model ready (resolve, fetch, verify, materialize,
//                         load) and report bytes, phase times and size on disk;
//   --prompt FILE         the text of FILE is the user turn (the model's chat
//                         template, thinking off); --runs runs, each a fresh request
//                         (no session, and with --sessions 0, the default, nothing
//                         kept from the previous request), greedy, at most
//                         --max-tokens tokens, streamed;
//   --prompts-jsonl FILE  each line {"id", "prompt"}: one greedy answer each;
//   --tools-jsonl FILE    each line {"id", "system"?, "prompt", "tools"}: one greedy
//                         answer each, with OpenAI tools; the message comes back whole;
//   --media-jsonl FILE    each line {"id", "prompt", "image" | "audio"} (a PNG or WAV
//                         beside FILE): one greedy answer each, the file sent as an
//                         OpenAI content part (image_url data URI, input_audio).
//   --installed           print what the data directory holds (cavs_mesh_installed);
//   --remove              delete --model from the data directory (cavs_mesh_remove):
//                         used to take a model the benchmark downloaded into an app's
//                         own data back out, with the app stopped.
//
// Timings are taken twice: on our wall clock around the C calls, and as the engine
// reports them (mesh.timings).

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

#include "cavs_mesh.h"
#include "../../common/minijson.h"
#include "../../common/memsample.h"

#define MAX_RUNS 32
#define MAX_ANSWERS 256
#define MAX_PHASES 16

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
  long long peak_rss_bytes;  // VmHWM on Linux/Android, ru_maxrss on Apple
  long long rss_bytes;
  long long phys_footprint;  // Apple only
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

// ---------------------------------------------------------------- args

typedef struct {
  const char* source;
  const char* data_dir;
  const char* model;
  const char* requires;
  const char* device;  // cpu | gpu | auto
  const char* prompt_file;
  const char* prompts_jsonl;
  const char* tools_jsonl;
  const char* media_jsonl;
  const char* out;
  const char* label;
  bool pull_only;
  int max_tokens;
  int runs;
  int warmup;
  int threads;
  int context;
  int sessions;  // engine_args.sessions: conversations the engine keeps between requests
  bool verbose;
} Args;

static void usage(void) {
  fprintf(stderr,
          "usage: mesh_bench --source URL|PATH --data-dir DIR --model NAME [--requires 'signed-by HEX']\n"
          "                  [--device cpu|gpu|auto] [--threads N] [--context 4096] [--sessions 0]\n"
          "                  (--pull-only | --prompt FILE | --prompts-jsonl FILE | --tools-jsonl FILE\n"
          "                   | --media-jsonl FILE)\n"
          "                  [--max-tokens 128] [--runs 3] [--warmup 0]\n"
          "                  [--label TEXT] [--out FILE.json] [--verbose]\n");
  exit(2);
}

static Args parse(int argc, char** argv) {
  Args a = {0};
  a.device = "cpu";
  a.max_tokens = 128;
  a.runs = 3;
  a.context = 4096;
  a.sessions = 0;
  for (int i = 1; i < argc; i++) {
    const char* k = argv[i];
#define NEXT() (i + 1 < argc ? argv[++i] : (usage(), (char*)0))
    if (!strcmp(k, "--source")) a.source = NEXT();
    else if (!strcmp(k, "--data-dir")) a.data_dir = NEXT();
    else if (!strcmp(k, "--model")) a.model = NEXT();
    else if (!strcmp(k, "--requires")) a.requires = NEXT();
    else if (!strcmp(k, "--device")) a.device = NEXT();
    else if (!strcmp(k, "--threads")) a.threads = atoi(NEXT());
    else if (!strcmp(k, "--context")) a.context = atoi(NEXT());
    else if (!strcmp(k, "--sessions")) a.sessions = atoi(NEXT());
    else if (!strcmp(k, "--pull-only")) a.pull_only = true;
    else if (!strcmp(k, "--prompt")) a.prompt_file = NEXT();
    else if (!strcmp(k, "--prompts-jsonl")) a.prompts_jsonl = NEXT();
    else if (!strcmp(k, "--tools-jsonl")) a.tools_jsonl = NEXT();
    else if (!strcmp(k, "--media-jsonl")) a.media_jsonl = NEXT();
    else if (!strcmp(k, "--max-tokens")) a.max_tokens = atoi(NEXT());
    else if (!strcmp(k, "--runs")) a.runs = atoi(NEXT());
    else if (!strcmp(k, "--warmup")) a.warmup = atoi(NEXT());
    else if (!strcmp(k, "--label")) a.label = NEXT();
    else if (!strcmp(k, "--out")) a.out = NEXT();
    else if (!strcmp(k, "--verbose")) a.verbose = true;
    else usage();
#undef NEXT
  }
  if (!a.source || !a.data_dir || !a.model) usage();
  if (!a.pull_only && !a.prompt_file && !a.prompts_jsonl && !a.tools_jsonl && !a.media_jsonl) usage();
  if (a.runs < 1 || a.runs > MAX_RUNS) usage();
  return a;
}

// ---------------------------------------------------------------- ensure (pull + load)

typedef struct {
  char name[32];
  double t_start, t_end;  // seconds since the ensure call
  double done, total;
  int events;
} Phase;

typedef struct {
  double t0;
  Phase phases[MAX_PHASES];
  int nphases;
  bool verbose;
} Progress;

static int on_event(const char* json, void* user) {
  Progress* pr = (Progress*)user;
  double t = now_s() - pr->t0;
  char* phase = mj_string(json, "phase");
  Phase* ph = NULL;
  for (int i = 0; i < pr->nphases; i++)
    if (!strcmp(pr->phases[i].name, phase)) ph = &pr->phases[i];
  if (!ph && pr->nphases < MAX_PHASES) {
    ph = &pr->phases[pr->nphases++];
    snprintf(ph->name, sizeof ph->name, "%s", phase);
    ph->t_start = t;
  }
  if (ph) {
    ph->t_end = t;
    ph->done = mj_number(json, "done");
    ph->total = mj_number(json, "total");
    ph->events++;
  }
  if (pr->verbose && ph && ph->events % 50 == 1) fprintf(stderr, "%.2fs %s\n", t, json);
  free(phase);
  return 1;
}

// ---------------------------------------------------------------- one request

typedef struct {
  double t0, t_first, t_last;
  int pieces;
} Stream;

static int on_text(const char* text, void* user) {
  Stream* s = (Stream*)user;
  double t = now_s();
  if (text && *text) {
    if (s->t_first < 0) s->t_first = t;
    s->t_last = t;
    s->pieces++;
  }
  return 1;
}

typedef struct {
  bool ok;
  char error[2048];
  double ttft_wall_s, decode_wall_s, total_wall_s;
  int pieces;
  double prompt_tokens, completion_tokens;
  // mesh.timings
  double e_load_ms, e_prefill_ms, e_ttft_ms, e_decode_ms, e_prefill_tps, e_decode_tps, e_reused, e_image_ms, e_audio_ms;
  char* finish_reason;
  char* text;
  char* message;   // tools mode: the whole assistant message (raw JSON)
  char* mesh;      // the response's "mesh" (raw JSON)
} Run;

static char* user_request(const char* system, const char* prompt, const char* tools, int max_tokens) {
  char* buf = NULL;
  size_t len = 0;
  FILE* m = open_memstream(&buf, &len);
  fputs("{\"messages\": [", m);
  if (system && *system) {
    fputs("{\"role\": \"system\", \"content\": ", m);
    mj_str(m, system);
    fputs("}, ", m);
  }
  fputs("{\"role\": \"user\", \"content\": ", m);
  mj_str(m, prompt);
  fputs("}]", m);
  if (tools && *tools) fprintf(m, ", \"tools\": %s", tools);
  fprintf(m, ", \"temperature\": 0, \"max_tokens\": %d}", max_tokens);
  fclose(m);
  return buf;
}

// A user turn with one image or sound file and a question, as OpenAI content parts.
static char* media_request(const char* path, bool image, const char* prompt, int max_tokens, char* err, size_t errn) {
  size_t n = 0;
  unsigned char* bytes = mj_read_bytes(path, &n);
  if (!bytes) { snprintf(err, errn, "cannot read %s", path); return NULL; }
  char* buf = NULL;
  size_t len = 0;
  FILE* m = open_memstream(&buf, &len);
  fputs("{\"messages\": [{\"role\": \"user\", \"content\": [", m);
  if (image) {
    const char* ext = strrchr(path, '.');
    const char* mime = ext && (!strcmp(ext, ".jpg") || !strcmp(ext, ".jpeg")) ? "image/jpeg" : ext && !strcmp(ext, ".webp") ? "image/webp" : "image/png";
    fprintf(m, "{\"type\": \"image_url\", \"image_url\": {\"url\": \"data:%s;base64,", mime);
    mj_base64(m, bytes, n);
    fputs("\"}}", m);
  } else {
    fputs("{\"type\": \"input_audio\", \"input_audio\": {\"format\": \"wav\", \"data\": \"", m);
    mj_base64(m, bytes, n);
    fputs("\"}}", m);
  }
  fputs(", {\"type\": \"text\", \"text\": ", m);
  mj_str(m, prompt);
  fprintf(m, "}]}], \"temperature\": 0, \"max_tokens\": %d}", max_tokens);
  fclose(m);
  free(bytes);
  return buf;
}

static void one_request(CavsMesh* mesh, const Args* a, const char* request, bool stream, Run* r) {
  memset(r, 0, sizeof *r);
  Stream s = {now_s(), -1, -1, 0};
  char* err = NULL;
  char* resp = stream ? cavs_mesh_chat_stream(mesh, a->model, request, on_text, &s, &err)
                      : cavs_mesh_chat(mesh, a->model, request, &err);
  double t2 = now_s();
  if (!resp) {
    snprintf(r->error, sizeof r->error, "chat: %s", err ? err : "(no error text)");
    if (err) cavs_mesh_free_string(err);
    return;
  }
  r->total_wall_s = t2 - s.t0;
  r->ttft_wall_s = s.t_first > 0 ? s.t_first - s.t0 : 0.0 / 0.0;
  r->decode_wall_s = (s.t_first > 0 && s.t_last > s.t_first) ? s.t_last - s.t_first : 0.0 / 0.0;
  r->pieces = s.pieces;
  char* usage = mj_raw(resp, "usage");
  r->prompt_tokens = mj_number(usage, "prompt_tokens");
  r->completion_tokens = mj_number(usage, "completion_tokens");
  free(usage);
  r->mesh = mj_raw(resp, "mesh");
  char* timings = mj_raw(r->mesh, "timings");
  r->e_load_ms = mj_number(timings, "load_ms");
  r->e_prefill_ms = mj_number(timings, "prefill_ms");
  r->e_ttft_ms = mj_number(timings, "ttft_ms");
  r->e_decode_ms = mj_number(timings, "decode_ms");
  r->e_prefill_tps = mj_number(timings, "prefill_tps");
  r->e_decode_tps = mj_number(timings, "decode_tps");
  r->e_reused = mj_number(timings, "reused_tokens");
  r->e_image_ms = mj_number(timings, "image_ms");
  r->e_audio_ms = mj_number(timings, "audio_ms");
  free(timings);
  r->finish_reason = mj_string(resp, "finish_reason");
  r->message = mj_raw(resp, "message");
  r->text = mj_string(r->message, "content");
  if (!stream) r->ttft_wall_s = 0.0 / 0.0;
  cavs_mesh_free_string(resp);
  r->ok = true;
}

static void run_free(Run* r) {
  free(r->finish_reason);
  free(r->text);
  free(r->message);
  free(r->mesh);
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
  if (!m) return 0.0 / 0.0;
  qsort(t, (size_t)m, sizeof(double), cmp_d);
  return m % 2 ? t[m / 2] : (t[m / 2 - 1] + t[m / 2]) / 2;
}

typedef struct {
  char* id;
  Run run;
} Answer;

// Raw JSON or null.
static void raw_or_null(FILE* o, const char* s) { fputs(s && *s ? s : "null", o); }

// ---------------------------------------------------------------- main

// --installed / --remove: one call on a data directory, its JSON on stdout.
static int maintenance(int argc, char** argv) {
  // The source is required by the config; neither call contacts it.
  const char *dir = NULL, *model = NULL, *source = "http://127.0.0.1:8787";
  bool remove = false;
  for (int i = 1; i < argc; i++) {
    if (!strcmp(argv[i], "--data-dir") && i + 1 < argc) dir = argv[++i];
    else if (!strcmp(argv[i], "--model") && i + 1 < argc) model = argv[++i];
    else if (!strcmp(argv[i], "--source") && i + 1 < argc) source = argv[++i];
    else if (!strcmp(argv[i], "--remove")) remove = true;
  }
  if (!dir || (remove && !model)) usage();
  char cfg[4096];
  snprintf(cfg, sizeof cfg, "{\"data_dir\": \"%s\", \"source\": \"%s\"}", dir, source);
  char* err = NULL;
  CavsMesh* mesh = cavs_mesh_open(cfg, &err);
  if (!mesh) { fprintf(stderr, "open: %s\n", err ? err : "?"); return 1; }
  char* out = remove ? cavs_mesh_remove(mesh, model, &err) : cavs_mesh_installed(mesh, &err);
  int rc = 0;
  if (out) { puts(out); cavs_mesh_free_string(out); }
  else { fprintf(stderr, "%s: %s\n", remove ? "remove" : "installed", err ? err : "?"); rc = 1; }
  if (err) cavs_mesh_free_string(err);
  cavs_mesh_close(mesh);
  return rc;
}

int main(int argc, char** argv) {
  for (int i = 1; i < argc; i++)
    if (!strcmp(argv[i], "--installed") || !strcmp(argv[i], "--remove")) return maintenance(argc, argv);
  Args a = parse(argc, argv);
  FILE* o = a.out ? fopen(a.out, "w") : stdout;
  if (!o) { perror(a.out); return 2; }
  double started_at = wall_epoch_s();
  char error[4096] = {0};
  MemInfo mem_start = mem_now(), mem_loaded = {-1, -1, -1};
  MemSampler sampler;
  mem_sampler_start(&sampler);
  MemSample split_loaded = {-1, -1, -1, -1};
  CavsMesh* mesh = NULL;
  char *ensure = NULL, *device_info = NULL, *installed = NULL, *prompt = NULL, *unload = NULL;
  double t_open = 0.0 / 0.0, t_ensure = 0.0 / 0.0, t_unload = 0.0 / 0.0;
  Progress pr = {0};
  pr.verbose = a.verbose;
  static Run runs[MAX_RUNS];
  int nruns = 0;
  static Answer answers[MAX_ANSWERS];
  int nanswers = 0;

  // ---- open
  {
    char* cfg = NULL;
    size_t len = 0;
    FILE* m = open_memstream(&cfg, &len);
    fputs("{\"data_dir\": ", m); mj_str(m, a.data_dir);
    fputs(", \"source\": ", m); mj_str(m, a.source);
    if (a.requires) { fputs(", \"requires\": [", m); mj_str(m, a.requires); fputs("]", m); }
    fputs("}", m);
    fclose(m);
    char* err = NULL;
    double t0 = now_s();
    mesh = cavs_mesh_open(cfg, &err);
    t_open = now_s() - t0;
    free(cfg);
    if (!mesh) {
      snprintf(error, sizeof error, "open: %s", err ? err : "");
      if (err) cavs_mesh_free_string(err);
      goto out;
    }
  }
  {
    char* err = NULL;
    device_info = cavs_mesh_device_info(mesh, &err);
    if (err) cavs_mesh_free_string(err);
  }

  // ---- ensure: pull what is missing, verify, materialize, load on the device asked
  {
    // The native engine keeps the last `sessions` conversations (4 by default) and
    // reuses whatever prefix a new request shares with one of them. 0 by default here,
    // so every run reads its whole prompt, as a fresh LiteRT-LM Conversation does.
    char opts[320];
    int n = snprintf(opts, sizeof opts,
                     "{\"engine\": \"native\", \"engine_args\": {\"sessions\": \"%d\"}, \"device\": \"%s\", \"context\": %d",
                     a.sessions, a.device, a.context);
    if (a.threads > 0) n += snprintf(opts + n, sizeof opts - (size_t)n, ", \"threads\": %d", a.threads);
    snprintf(opts + n, sizeof opts - (size_t)n, "}");
    char* err = NULL;
    pr.t0 = now_s();
    ensure = cavs_mesh_ensure_progress(mesh, a.model, opts, on_event, &pr, &err);
    t_ensure = now_s() - pr.t0;
    mem_loaded = mem_now();
    split_loaded = mem_sample(NULL);
    if (!ensure) {
      snprintf(error, sizeof error, "ensure: %s", err ? err : "");
      if (err) cavs_mesh_free_string(err);
      goto out;
    }
    err = NULL;
    installed = cavs_mesh_installed(mesh, &err);
    if (err) cavs_mesh_free_string(err);
  }
  if (a.pull_only) goto out;

  // ---- quality / tools: one answer per line
  if (a.media_jsonl) {
    FILE* f = fopen(a.media_jsonl, "r");
    if (!f) { snprintf(error, sizeof error, "cannot read %s", a.media_jsonl); goto out; }
    char* line = NULL;
    size_t cap = 0;
    // Pass 0: the first image case and the first sound case once each, as "first:<id>":
    // the turn that prepares a tower (loaded lazily on the first image or sound). Pass 1:
    // every case, with the towers ready.
    for (int pass = 0; pass < 2; pass++) {
      bool seen_image = false, seen_audio = false;
      rewind(f);
      while (getline(&line, &cap, f) > 0 && nanswers < MAX_ANSWERS) {
        char* text = mj_string(line, "prompt");
        if (!text[0]) { free(text); continue; }
        char* image = mj_string(line, "image");
        char* audio = mj_string(line, "audio");
        bool is_image = image[0] != 0;
        if (pass == 0 && (is_image ? seen_image : seen_audio)) { free(text); free(image); free(audio); continue; }
        if (is_image) seen_image = true; else seen_audio = true;
        char* path = mj_beside(a.media_jsonl, is_image ? image : audio);
        Answer* an = &answers[nanswers++];
        char* id = mj_string(line, "id");
        if (pass == 0) {
          an->id = (char*)malloc(strlen(id) + 7);
          sprintf(an->id, "first:%s", id);
          free(id);
        } else {
          an->id = id;
        }
        char* req = media_request(path, is_image, text, a.max_tokens, an->run.error, sizeof an->run.error);
        if (req) one_request(mesh, &a, req, true, &an->run);
        if (a.verbose) fprintf(stderr, "%s: %s\n", an->id, an->run.ok ? an->run.finish_reason : an->run.error);
        free(req); free(path); free(image); free(audio); free(text);
      }
    }
    free(line);
    fclose(f);
    goto out;
  }
  if (a.prompts_jsonl || a.tools_jsonl) {
    const char* path = a.prompts_jsonl ? a.prompts_jsonl : a.tools_jsonl;
    FILE* f = fopen(path, "r");
    if (!f) { snprintf(error, sizeof error, "cannot read %s", path); goto out; }
    char* line = NULL;
    size_t cap = 0;
    while (getline(&line, &cap, f) > 0 && nanswers < MAX_ANSWERS) {
      char* id = mj_string(line, "id");
      char* text = mj_string(line, "prompt");
      if (!text[0]) { free(id); free(text); continue; }
      char* system = a.tools_jsonl ? mj_string(line, "system") : NULL;
      char* tools = a.tools_jsonl ? mj_raw(line, "tools") : NULL;
      char* req = user_request(system, text, tools, a.max_tokens);
      answers[nanswers].id = id;
      one_request(mesh, &a, req, a.prompts_jsonl != NULL, &answers[nanswers].run);
      if (a.verbose) fprintf(stderr, "%s: %s\n", id, answers[nanswers].run.ok ? answers[nanswers].run.finish_reason : answers[nanswers].run.error);
      nanswers++;
      free(req); free(text); free(system); free(tools);
    }
    free(line);
    fclose(f);
    goto out;
  }

  // ---- prompt runs
  prompt = mj_read_file(a.prompt_file);
  if (!prompt) { snprintf(error, sizeof error, "cannot read %s", a.prompt_file); goto out; }
  {
    char* req = user_request(NULL, prompt, NULL, a.max_tokens);
    for (int i = 0; i < a.warmup; i++) {
      Run w;
      one_request(mesh, &a, req, true, &w);
      bool ok = w.ok;
      if (!ok) snprintf(error, sizeof error, "warmup: %s", w.error);
      run_free(&w);
      if (!ok) { free(req); goto out; }
    }
    for (int i = 0; i < a.runs; i++) {
      one_request(mesh, &a, req, true, &runs[i]);
      nruns++;
      if (!runs[i].ok) { snprintf(error, sizeof error, "run %d: %s", i, runs[i].error); break; }
      if (a.verbose)
        fprintf(stderr, "run %d: ttft %.3fs prefill %.0f tok %.1f tok/s decode %.0f tok %.1f tok/s\n", i,
                runs[i].ttft_wall_s, runs[i].prompt_tokens, runs[i].e_prefill_tps, runs[i].completion_tokens,
                runs[i].e_decode_tps);
    }
    free(req);
  }

out:;
  MemInfo mem_end = mem_now();
  MemSample split_end = mem_sample(NULL);
  MemPeaks peaks = mem_sampler_stop(&sampler);
  if (mesh && ensure) {
    char* err = NULL;
    double t0 = now_s();
    unload = cavs_mesh_unload(mesh, a.model, &err);
    t_unload = now_s() - t0;
    if (err) cavs_mesh_free_string(err);
  }

  // ---- JSON
  fputs("{\n  \"harness\": \"mesh_bench\",\n  \"cavs_mesh\": ", o); mj_str(o, cavs_mesh_version()); fputs(",\n", o);
  fprintf(o, "  \"started_at_unix\": %.3f,\n", started_at);
  fputs("  \"label\": ", o); mj_str(o, a.label); fputs(",\n", o);
  fputs("  \"model\": ", o); mj_str(o, a.model); fputs(",\n", o);
  fputs("  \"source\": ", o); mj_str(o, a.source); fputs(",\n", o);
  fputs("  \"backend\": ", o); mj_str(o, a.device); fputs(",\n", o);
  fprintf(o, "  \"mode\": \"%s\",\n", a.pull_only ? "pull" : a.prompts_jsonl ? "quality" : a.tools_jsonl ? "tools" : a.media_jsonl ? "media" : "prompt");
  fputs("  \"prompt_file\": ", o); mj_str(o, a.prompt_file); fputs(",\n", o);
  fprintf(o, "  \"max_tokens\": %d,\n  \"runs_requested\": %d,\n  \"warmup_runs\": %d,\n", a.max_tokens, a.runs, a.warmup);
  fprintf(o, "  \"threads\": %d,\n  \"context\": %d,\n  \"sessions_kept\": %d,\n", a.threads, a.context, a.sessions);
  fputs("  \"api\": \"cavs_mesh_chat_stream (OpenAI request, model's chat template, thinking off)\",\n", o);
  fputs("  \"sampler\": \"greedy (temperature 0)\",\n", o);
  fputs("  \"device_info\": ", o); raw_or_null(o, device_info); fputs(",\n", o);
  fputs("  \"ensure\": ", o); raw_or_null(o, ensure); fputs(",\n", o);
  fputs("  \"phases\": [", o);
  for (int i = 0; i < pr.nphases; i++) {
    Phase* ph = &pr.phases[i];
    fprintf(o, "%s\n    {\"phase\": ", i ? "," : "");
    mj_str(o, ph->name);
    fputs(", \"start_s\": ", o); mj_num(o, ph->t_start);
    fputs(", \"end_s\": ", o); mj_num(o, ph->t_end);
    fputs(", \"done\": ", o); mj_num(o, ph->done);
    fputs(", \"total\": ", o); mj_num(o, ph->total);
    fprintf(o, ", \"events\": %d}", ph->events);
  }
  fputs("\n  ],\n", o);
  fputs("  \"installed\": ", o); raw_or_null(o, installed); fputs(",\n", o);
  fputs("  \"load\": {\"open_s\": ", o); mj_num(o, t_open);
  fputs(", \"ensure_s\": ", o); mj_num(o, t_ensure);
  fputs(", \"engine_load_ms\": ", o); mj_num(o, mj_number(ensure, "load_ms"));
  fputs(", \"bytes_fetched\": ", o); mj_num(o, mj_number(ensure, "bytes_fetched"));
  fputs(", \"total_s\": ", o); mj_num(o, t_open + t_ensure);
  fputs(", \"unload_s\": ", o); mj_num(o, t_unload);
  fputs("},\n", o);
  fputs("  \"unload\": ", o); raw_or_null(o, unload); fputs(",\n", o);

  fputs("  \"runs\": [", o);
  double v_ttft[MAX_RUNS], v_wdc[MAX_RUNS], v_ettft[MAX_RUNS], v_pf[MAX_RUNS], v_dc[MAX_RUNS];
  int ok_runs = 0;
  for (int i = 0; i < nruns; i++) {
    Run* r = &runs[i];
    fprintf(o, "%s\n    {\"ok\": %s", i ? "," : "", r->ok ? "true" : "false");
    if (!r->ok) { fputs(", \"error\": ", o); mj_str(o, r->error); fputs("}", o); continue; }
    double wall_decode_tps = (r->completion_tokens > 1 && r->decode_wall_s > 0) ? (r->completion_tokens - 1) / r->decode_wall_s : 0.0 / 0.0;
    fputs(", \"ttft_s\": ", o); mj_num(o, r->ttft_wall_s);
    fputs(", \"decode_s\": ", o); mj_num(o, r->decode_wall_s);
    fputs(", \"total_s\": ", o); mj_num(o, r->total_wall_s);
    fprintf(o, ", \"chunks\": %d", r->pieces);
    fputs(", \"finish_reason\": ", o); mj_str(o, r->finish_reason);
    fputs(", \"decode_tps_wall\": ", o); mj_num(o, wall_decode_tps);
    fputs(",\n     \"engine\": {\"ttft_s\": ", o); mj_num(o, r->e_ttft_ms / 1000);
    fputs(", \"prefill_tokens\": ", o); mj_num(o, r->prompt_tokens);
    fputs(", \"decode_tokens\": ", o); mj_num(o, r->completion_tokens);
    fputs(", \"prefill_tps\": ", o); mj_num(o, r->e_prefill_tps);
    fputs(", \"decode_tps\": ", o); mj_num(o, r->e_decode_tps);
    fputs(", \"reused_tokens\": ", o); mj_num(o, r->e_reused);
    fputs(", \"load_ms\": ", o); mj_num(o, r->e_load_ms);
    fputs("},\n     \"mesh\": ", o); raw_or_null(o, r->mesh);
    fputs(",\n     \"output\": ", o); mj_str(o, r->text);
    fputs("}", o);
    v_ttft[ok_runs] = r->ttft_wall_s;
    v_wdc[ok_runs] = wall_decode_tps;
    v_ettft[ok_runs] = r->e_ttft_ms / 1000;
    v_pf[ok_runs] = r->e_prefill_tps;
    v_dc[ok_runs] = r->e_decode_tps;
    ok_runs++;
  }
  fputs("\n  ],\n", o);
  fputs("  \"median\": {\"ttft_s\": ", o); mj_num(o, median(v_ttft, ok_runs));
  fputs(", \"decode_tps_wall\": ", o); mj_num(o, median(v_wdc, ok_runs));
  fputs(", \"engine_ttft_s\": ", o); mj_num(o, median(v_ettft, ok_runs));
  fputs(", \"engine_prefill_tps\": ", o); mj_num(o, median(v_pf, ok_runs));
  fputs(", \"engine_decode_tps\": ", o); mj_num(o, median(v_dc, ok_runs));
  fputs("},\n", o);
  fprintf(o, "  \"memory\": {\"peak_rss_bytes\": %lld, \"rss_after_load_bytes\": %lld, \"rss_at_end_bytes\": %lld, "
             "\"phys_footprint_after_load_bytes\": %lld, \"phys_footprint_at_end_bytes\": %lld, \"rss_at_start_bytes\": %lld},\n",
          mem_end.peak_rss_bytes, mem_loaded.rss_bytes, mem_end.rss_bytes, mem_loaded.phys_footprint,
          mem_end.phys_footprint, mem_start.rss_bytes);
  mem_json(o, split_loaded, split_end, peaks);
  if (a.prompts_jsonl || a.tools_jsonl || a.media_jsonl) {
    fputs("  \"answers\": [", o);
    for (int i = 0; i < nanswers; i++) {
      Run* r = &answers[i].run;
      fprintf(o, "%s\n    {\"id\": ", i ? "," : "");
      mj_str(o, answers[i].id);
      fprintf(o, ", \"ok\": %s, \"ttft_s\": ", r->ok ? "true" : "false");
      mj_num(o, r->ttft_wall_s);
      fputs(", \"total_s\": ", o); mj_num(o, r->total_wall_s);
      fputs(", \"decode_tokens\": ", o); mj_num(o, r->completion_tokens);
      fputs(", \"finish_reason\": ", o); mj_str(o, r->finish_reason);
      fputs(", \"output\": ", o); mj_str(o, r->ok ? r->text : r->error);
      if (a.tools_jsonl) { fputs(", \"message\": ", o); raw_or_null(o, r->message); }
      if (a.media_jsonl) {
        fputs(", \"prompt_tokens\": ", o); mj_num(o, r->prompt_tokens);
        fputs(", \"image_ms\": ", o); mj_num(o, r->e_image_ms);
        fputs(", \"audio_ms\": ", o); mj_num(o, r->e_audio_ms);
        fputs(", \"prefill_tps\": ", o); mj_num(o, r->e_prefill_tps);
        fputs(", \"decode_tps\": ", o); mj_num(o, r->e_decode_tps);
      }
      fputs("}", o);
    }
    fputs("\n  ],\n", o);
  }
  fputs("  \"status\": ", o); mj_str(o, error[0] ? "error" : "ok"); fputs(",\n", o);
  fputs("  \"error\": ", o); mj_str(o, error); fputs("\n}\n", o);
  if (o != stdout) fclose(o);

  for (int i = 0; i < nruns; i++) run_free(&runs[i]);
  for (int i = 0; i < nanswers; i++) { free(answers[i].id); run_free(&answers[i].run); }
  if (ensure) cavs_mesh_free_string(ensure);
  if (device_info) cavs_mesh_free_string(device_info);
  if (installed) cavs_mesh_free_string(installed);
  if (unload) cavs_mesh_free_string(unload);
  if (mesh) cavs_mesh_close(mesh);
  free(prompt);
  if (error[0]) fprintf(stderr, "mesh_bench: %s\n", error);
  return error[0] ? 1 : 0;
}
