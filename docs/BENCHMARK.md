# The Benchmark screen

CavChat's Benchmark screen does what Gallery 1.0.25's does: pick a model, the accelerator,
the prefill and decode token counts and the number of runs, then read prefill speed, decode
speed, time to first token and load time (median, average, min, max). It runs on Android, iOS
and desktop.

Every run is written to a JSON file, and a launch can start a run without a tap and close the
app when it is done. A script (the driver in `benchmarks/`) runs the app's own code path, the
cavs-kmp SDK and the CAVS Mesh runtime inside the app, rather than the SDK-level C harness.

Open it from the speed icon on the home screen, or launch it with `route=benchmark[:<model>]`.

## What a run does

1. **prepare**: the model is unloaded, then the runtime's `ensure` loads it with the run's
   options. It also downloads the model if it is missing, but only when that is allowed (see
   below). The result stores this in `prepare`.
2. For each prompt length, `warmup` runs and then `runs` measured runs:
   - with `reload` on (the default, as Gallery creates its engine for every run), the model is
     unloaded and loaded again before each run, and the run stores that load;
   - one streamed chat request: the prompt as the user message, the model's own chat
     template, `temperature 0`, `max_tokens = decode`, no `session`, thinking off.
3. The model is unloaded at the end, so the app's other screens load it again with their own
   settings.

The model is always loaded with:
- `engine: native`;
- the chosen device (`auto`, `cpu` or `gpu`; `gpu` is Metal on Apple and Vulkan on Android);
- `context` (default 4096);
- `engine_args.sessions = 0`.

That last option matters. With the default, the runtime keeps the last conversations and
reuses a prefix the next request shares with them, so a repeated prompt would not be read
again. `reused_tokens` in each run shows it was 0. This is the same setting as
`benchmarks/ours`.

### Prompts

128, 512 and 1024 tokens use the shared prompts of `benchmarks/prompts/perf`. They are bundled
in the app as `composeResources/files/benchmark/`, and the token counts are exact for Gemma 4's
tokenizer. `prompt_sha256` in the result is the manifest's digest: a unit test checks the
bundled copies against it.

Any other length is approximate: a prefix of the same passage, plus the same instruction, at
about 4.7 characters a token. Such results have `exact_prompt: false`. `prompt_tokens` in
each run is what the engine read, chat template included: 137 for the 128-token prompt.

Gallery feeds N synthetic tokens with no template, so its "prefill N" reads exactly N tokens.
Ours reads N plus the template, about 9 more.

### Metrics

| field | source |
|---|---|
| `prefill_tps`, `prefill_ms` | the runtime's timings (`mesh.timings`) |
| `decode_tps`, `decode_ms` | the runtime's timings |
| `ttft_ms` | the runtime's time to first token (the app's own when the runtime gives none) |
| `wall_ttft_ms` | from sending the request to the first streamed text, in the app |
| `wall_decode_tps` | `(completion_tokens - 1)` / time from the first text to the end, in the app |
| `latency_ms` | the whole request, in the app |
| `load.load_ms` | the runtime's load; `load.wall_ms` is the whole `ensure` |
| `peak_rss_bytes` | the process's peak at the end: VmHWM on Android (and Linux), `getrusage` on iOS; null on macOS desktop (the JVM does not expose it) |

Each length's `summary` covers the measured runs only (warm-ups excluded). It gives
`avg`, `median`, `min`, `max` and `n` for:
`prefill_tps`, `decode_tps`, `ttft_ms`, `wall_ttft_ms`, `wall_decode_tps`, `latency_ms`,
`load_ms` and `completion_tokens`.

## Launch keys

Keys are `--cavchat-<key>=<value>` on desktop and iOS, intent extras `cavchat-<key>` on Android, or
query parameters of `cavchat://open?...` (without the `cavchat-` prefix).

| key | default | meaning |
|---|---|---|
| `route` | | `benchmark:<model id>` (catalog id, e.g. `gemma-4-e2b-it`) |
| `bench-run` | off | `1`: start the run without a tap |
| `bench-model` | the route's | the model, if not in the route |
| `bench-backend` | `gpu` | `auto`, `cpu` or `gpu` |
| `bench-prefill` | `128` | lengths, comma separated: `128,512,1024` |
| `bench-decode` | `128` | `max_tokens` |
| `bench-runs` | `3` | measured runs per length |
| `bench-warmup` | `0` | runs before them, per length, not counted |
| `bench-reload` | `1` | `0`: keep the model loaded between runs (load timed once, in `prepare`) |
| `bench-threads` | engine's | CPU threads |
| `bench-context` | `4096` | context size |
| `bench-sessions` | `0` | the runtime's kept conversations (prompt reuse) |
| `bench-id` | a timestamp | the run's id and file name (letters, digits, `-_.`) |
| `bench-out` | | also write the result to this path (desktop; iOS simulator: a host path works) |
| `bench-exit` | off | `1`: close the app once the result is written |
| `download` | off | `1`: download the model if it is missing |
| `accept-license` | off | `1`: accept the model's licence (Gemma's terms) for that download |
| `source`, `catalog`, `token` | settings | the CAVS DB server, catalog and token, as for any launch |

Without `download=1`, a model that is not on the device fails the run, with
`status: failed` and an error that says so.

## Commands

The settings in these examples match `benchmarks/ours`:
- prompts of 128, 512 and 1024 tokens;
- 128 tokens decoded;
- 1 warm-up and 3 runs;
- the model kept loaded;
- context 4096;
- no prompt reuse.

Drop `bench-warmup`/`bench-reload` to get Gallery's way instead: a load before every run, no
warm-up.

### Android (emulator-5554)

```sh
adb -s emulator-5554 shell "am start -S -n com.bitlakelab.cavchat/.MainActivity \
  --es cavchat-route benchmark:gemma-4-e2b-it --es cavchat-bench-run 1 --es cavchat-bench-exit 1 \
  --es cavchat-bench-id e2b-gpu-1 --es cavchat-bench-backend gpu --es cavchat-bench-prefill 128,512,1024 \
  --es cavchat-bench-decode 128 --es cavchat-bench-runs 3 --es cavchat-bench-warmup 1 --es cavchat-bench-reload 0"
# or the deep link (single quotes on the device side, no backslashes before &)
adb -s emulator-5554 shell "am start -a android.intent.action.VIEW -d \
  'cavchat://open?route=benchmark:gemma-4-e2b-it&bench-run=1&bench-exit=1&bench-id=e2b-gpu-1'"
```

`-S` restarts the app, so the launch is a fresh process. On the emulator the app's default
source is `http://10.0.2.2:8787`, the host's server.

The result is written to two places:
- the app's external files, readable without root or `run-as`, on any build:
  `adb -s emulator-5554 exec-out cat /sdcard/Android/data/com.bitlakelab.cavchat/files/benchmarks/<id>.json`;
- the app's own files (debug builds):
  `adb -s emulator-5554 exec-out run-as com.bitlakelab.cavchat cat files/benchmarks/<id>.json`.

### iOS simulator (iag-iPhone)

```sh
xcrun simctl launch --terminate-running-process iag-iPhone com.bitlakelab.cavchat \
  --cavchat-route=benchmark:gemma-4-e2b-it --cavchat-bench-run=1 --cavchat-bench-exit=1 --cavchat-bench-id=e2b-gpu-1 \
  --cavchat-bench-backend=gpu --cavchat-bench-prefill=128,512,1024 --cavchat-bench-warmup=1 --cavchat-bench-reload=0 \
  --cavchat-bench-out=/abs/path/on/host/e2b-gpu-1.json
```

Results are in the app's Documents folder:
`"$(xcrun simctl get_app_container iag-iPhone com.bitlakelab.cavchat data)/Documents/benchmarks/<id>.json"`.
The `bench-out` copy also works, since simulator apps can write host paths.

### Desktop

```sh
CAVCHAT_DATA_DIR=/abs/data/dir ./gradlew :composeApp:run --args="--cavchat-route=benchmark:gemma-4-e2b-it \
  --cavchat-bench-run=1 --cavchat-bench-exit=1 --cavchat-bench-id=e2b-gpu-1 --cavchat-bench-prefill=128,512,1024 \
  --cavchat-bench-warmup=1 --cavchat-bench-reload=0 --cavchat-bench-out=/abs/path/e2b-gpu-1.json"
```

Results are in `$CAVCHAT_DATA_DIR/benchmarks/<id>.json`. The default data folder is
`~/Library/Application Support/CavChat` on macOS.

On a machine with `llama-server` on the `PATH`, the benchmark is unaffected, because it always
asks for the native engine.

## Reading the result

- Files: `benchmarks/<id>.json` and `benchmarks/latest.json` (the same content).
- The file is rewritten after every run with `status: running`, and finally with `done`,
  `failed` (with `error`) or `cancelled`. Each write goes to a temporary file that is then moved
  over the old one, so a reader never sees half a file.
- A driver polls until `status` is no longer `running`. With `bench-exit=1` it can also wait
  for the process to end.
- The format is `cavchat-benchmark/1`, with snake_case keys. Example from the Android
  emulator, trimmed to one run and two summaries:

```json
{
  "format": "cavchat-benchmark/1",
  "id": "and1",
  "status": "done",
  "error": null,
  "started_at": "2026-12-18T11:33:43.722033Z",
  "ended_at": "2026-12-18T11:34:40.535570Z",
  "app": { "package_name": "com.bitlakelab.cavchat", "client": "cavs-mesh", "runtime": "0.6.0" },
  "platform": {
    "os": "android", "description": "Android 15 (API 35) · Google sdk_gphone64_arm64 · emulator",
    "emulator": true, "ram_bytes": 16750374912, "peak_rss_bytes": 2649223168,
    "runtime_device": { "...": "the runtime's device_info" }
  },
  "model": { "id": "gemma-4-e2b-it", "name": "Gemma 4 E2B", "ref": "gemma-4-e2b-it",
             "catalog_bytes": 2687580471, "bytes_on_disk": 2702502388 },
  "settings": { "model": "gemma-4-e2b-it", "backend": "gpu", "prefill": [128, 512], "decode": 128,
                "runs": 3, "warmup": 0, "reload": true, "threads": null, "context": 4096,
                "sessions": 0, "out": null, "exit": false, "id": "and1" },
  "prepare": { "wall_ms": 14248, "load_ms": 12937, "engine": "native", "device": "vulkan",
               "bytes_fetched": 0, "offline": false, "manifest_id": "2cfa2611…" },
  "results": [
    {
      "prefill_tokens": 128, "prompt": "perf/p128.txt", "exact_prompt": true,
      "prompt_sha256": "97df735fab2cb078814643bd0c872cc3a63059c92218e697e0b9fbd7e244aab6",
      "prompt_characters": 608,
      "runs": [
        { "warmup": false,
          "load": { "wall_ms": 4304, "load_ms": 3154, "engine": "native", "device": "vulkan", "...": "..." },
          "ttft_ms": 361, "prefill_ms": 358, "prefill_tps": 382.6, "decode_ms": 3348, "decode_tps": 38.2,
          "prompt_tokens": 137, "completion_tokens": 128, "reused_tokens": 0, "latency_ms": 3711,
          "wall_ttft_ms": 362, "wall_decode_tps": 37.9, "finish_reason": "length",
          "engine": "native", "device": "vulkan" }
      ],
      "summary": {
        "prefill_tps": { "avg": 425.8, "median": 382.6, "min": 381.5, "max": 513.2, "n": 3 },
        "decode_tps": { "avg": 41.7, "median": 43.1, "min": 38.2, "max": 43.8, "n": 3 }
      }
    }
  ]
}
```

## Checked runs

All with Gemma 4 E2B from the local CAVS DB server, cavs-kmp 0.1.3 (CAVS Mesh 0.6.0), and
`reload` on. The machine was not quiet: these figures show the screen works, they are not
benchmark results.

| platform | device | prefill 128 (tok/s) | decode (tok/s) | TTFT 128 | load |
|---|---|---|---|---|---|
| macOS desktop (Apple silicon) | metal | 3588 | 94 | 0.04 s | 0.98 s |
| iOS simulator | metal | 2104 | 44 | 0.07 s | 1.03 s |
| Android emulator | vulkan | 383 | 43 | 0.36 s | 1.49 s |
| Android emulator | cpu (`reload=0`, decode 32) | | 44 | | |
