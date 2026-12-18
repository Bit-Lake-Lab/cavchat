# Our side: CAVS DB + CAVS Mesh

Gemma 4 E4B and E2B from a CAVS DB repository, run by CAVS Mesh's native engine through
its C ABI (`cavs_mesh.h`, the ABI cavs-kmp wraps), on the same platforms, prompts and
settings as [Google's side](../google/). Results go to
`benchmarks/results/ours/<platform>/<timestamp>.json`, in the layout of Google's files,
and `../report.py` prints the two sides next to each other.

```
ours/
  run-all.sh          one command: library, harness, then macOS, iOS simulator, Android emulator
  fetch-natives.sh    builds CAVS Mesh's library (as cavs-mesh's scripts/build-sdk.sh does)
  check-server.sh     fails unless the CAVS DB server is up and lists the models
  bench_ours.py       the runner (one platform per call)
  harness/
    mesh_bench.c      the C harness over cavs_mesh.h
    build.sh          builds it for android, macos, iossim
```

## What it needs

- A cavs-mesh checkout (`CAVS_MESH_DIR`, default
  `/Volumes/Data/repository/bitlakelab/cavs/cavs-mesh-bench`, a detached worktree at
  `origin/main`), Rust with the `aarch64-linux-android` and `aarch64-apple-ios-sim`
  targets, the Android NDK (cavs-mesh's `scripts/env-android.sh` finds it), Xcode.
- The CAVS DB server that `models/serve.sh` runs, at `http://127.0.0.1:8787`
  (`IAG_SOURCE` to change), serving `gemma-4-e4b-it`, `gemma-4-e2b-it` and
  `functiongemma-270m-mobile-actions`, signed with the key whose public half is
  `$IAG_DATA/keys/iagallery.key.pub` (models are pulled with
  `"requires": ["signed-by <key>"]`, so an unsigned or differently signed model fails).
- emulator-5554 and the `iag-iPhone` simulator booted, as for Google's side.

Built files stay outside git: the library in `$IAG_DATA/ours/mesh-sdk/` (with a
`COMMIT` file naming the cavs-mesh commit and whether its tree was clean), the harness
in `$IAG_DATA/ours/bin/<target>/`, the data directories of the runs in
`$IAG_DATA/ours/work/` (removed at the end). `IAG_DATA` defaults to `/Volumes/Data/iagallery`.

## Run

```sh
benchmarks/ours/run-all.sh --quiet-machine            # all three platforms
python3 benchmarks/ours/bench_ours.py --platform macos --models E2B --backends gpu \
    --lengths 128 --runs 1 --warmup 0                 # a quick check
```

Options shared with Google's runner: `--models`, `--backends`, `--lengths`, `--runs`,
`--warmup`, `--max-tokens`, `--threads`, `--no-prompts`, `--no-quality`, `--no-tools`,
`--no-media`, `--quiet-machine`, `--keep-device-files`, `--out-dir`. Its own:
`--only-pull` (download and storage only, for example after a new CAVS Mesh),
`--hwcap-mask auto|on|off` (Android, below), and `--app` / `--app-only` (CavChat's own
Benchmark screen, below).

## What a run does

For each model, on a fresh data directory:

1. **pull** (`kind: pull`): `cavs_mesh_ensure_progress` from nothing to a loaded model.
   The harness times every phase CAVS Mesh reports (`resolve`, `fetch`, `verify`,
   `materialize`, `load`) and stores `bytes_fetched`, the data directory's size (`du`)
   and `cavs_mesh_installed`'s `bytes_on_disk`. `pull_s` is the time until the `load`
   phase starts. The catalog's size of the model is stored next to it.
2. For each device (`cpu`, `gpu`; `gpu` is Metal on macOS and the simulator, wgpu over
   Vulkan on the emulator), from that data directory:
   - **cold_load**: the OS page cache dropped where allowed (Android: `su 0` +
     `drop_caches`; macOS needs `sudo purge`, so on macOS and the simulator the page cache
     stays warm and the entry says so), one run of the 128-token prompt;
   - **prompt** per length (128, 512, 1024): a new process (warm load), 1 warm-up run,
     then 3 runs, median;
   - **quality**: the 12 questions, greedy, up to 256 tokens;
   - **tools**: `prompts/tools/gemma4.jsonl`;
   - **media**: `prompts/media/cases.jsonl` (three images, two sounds). First comes the
     first image case and the first sound case once each, stored as `first:<id>`. The
     runtime prepares the vision and audio towers on the first image or sound, so these
     turns include that preparation (`image_ms`, `audio_ms`). Then every case runs with
     the towers ready.
3. **data_dir**: the directory's size after the runs, then it is removed.

FunctionGemma 270M Mobile Actions is pulled the same way and runs
`prompts/tools/mobile_actions.jsonl` on each device.

Every request goes through `cavs_mesh_chat_stream` (tools: `cavs_mesh_chat`) as an
OpenAI chat request with `temperature: 0`, `max_tokens`, no `session`, and the model's
own chat template.

Prompt reuse is turned off. Without a `session`, the native engine still keeps the last
4 conversations (`engine_args.sessions`) and reuses any prefix a new request shares with
one of them. A first run of this harness, with the default, read 1 of 137 prompt tokens
on every warm run (TTFT 0.2 s instead of 7 s for E4B on the CPU). LiteRT-LM's
Conversation API starts every conversation from nothing, so `mesh_bench` loads the model
with `"engine_args": {"sessions": "0"}` (`--sessions N` to change it). Each run stores
`reused_tokens` to show that nothing was reused. In an app, the reuse is real and helps
(a shared system prompt, the next turn of a chat), but it is a different measurement.
TTFT and decode speed are measured on the wall clock from the streamed text; prefill
speed is the engine's (`mesh.timings.prefill_tps`), as on Google's side, where it is
LiteRT-LM's BenchmarkInfo. The engine's own TTFT and decode figures are stored as well
(`engine.*` in each run). Memory: `/usr/bin/time -l` on macOS (peak RSS and peak
footprint); elsewhere the harness reads its own peak (`ru_maxrss` on the simulator,
`VmHWM` on Android).

### Platforms

| platform | how | library |
|---|---|---|
| macos | `/usr/bin/time -l` + the harness | `libmesh_ffi.dylib` (aarch64-apple-darwin) |
| iossim | `xcrun simctl spawn iag-iPhone` + the harness | `libmesh_ffi.a` (aarch64-apple-ios-sim), linked statically |
| android | `adb -s emulator-5554 shell`, from `/data/local/tmp/iag-ours/` | `libmesh_ffi.so` (aarch64-linux-android) |

On Android the emulator reaches the host's server through `adb reverse tcp:8787
tcp:8787`; the runner adds the mapping if it is missing and removes it at the end only
if it added it. The library is built with the `jni,native-gpu` features, as cavs-mesh's
`scripts/build-sdk.sh` builds it for the SDK.

### The emulator's SVE2 flaw

The emulator advertises SVE2 without SVE, which crashes LiteRT-LM's XNNPACK with
SIGILL (see [../google/README.md](../google/README.md)). CAVS Mesh's native engine has
no SVE code: it reports `neon, dotprod` on the emulator and ran every entry without the
workaround. The runner still checks: with `--hwcap-mask auto` (the default) a SIGILL is
recorded as a `sigill` entry and the run is repeated with Google's hwcap shim
(`hwcap_shim: true` in the file); `on` always uses it, `off` never does.

## Memory

Memory comes in two forms. `memory` holds the peak resident size (`VmHWM`, `ru_maxrss`)
and Apple's `phys_footprint`. `memory_split` (from `common/memsample.h`, the same code in
both harnesses) splits it in two: pages the process owns (`anon`) and pages of mapped
files (`file`). This split matters because both runtimes map the weights from files.
Linux and Android give `RssAnon + RssShmem` and `RssFile`, sampled every 20 ms. Apple
gives `internal + compressed`, `external` and `phys_footprint`, plus the kernel's own
peaks (`kernel_peak`). Each comes after the load, at the end, and at the peak.

## The app's Benchmark screen

CavChat has a scriptable Benchmark screen (`docs/BENCHMARK.md`). `ours/app/` drives it
the way `google/android/gallery_bench.py` drives Gallery's, so the two apps can be
compared, and the app's numbers can be checked against the SDK-level ones above.

- `ours/app/build-app.sh [android] [iossim] [macos]` builds the app from this repository.
  It installs the debug APK on emulator-5554 (`adb install -r`, the app's data stays) and
  the debug simulator app on iag-iPhone. It also builds the unsigned release APK, only to
  measure its size, and the desktop classes.
- `ours/app/iag_bench.py --platform android|iossim|macos --model E4B|E2B --backend cpu|gpu`
  runs one launch of the screen with launch keys, no UI automation. It waits for the
  `cavchat-benchmark/1` file and stores it:
  - Android: `am start -S` with `--es cavchat-…` extras, the file read from the app's
    external files. The app's memory comes from `/proc/<pid>/status` every 100 ms on the
    device (`common/procmem.py`, shared with Gallery's driver).
  - iOS simulator: `simctl launch` with `--cavchat-bench-out` to a host path. RSS (`ps`) and
    `footprint` every second.
  - macOS: `./gradlew :composeApp:run` with its own `CAVCHAT_DATA_DIR`. `createDistributable`
    does not package on macOS while the app's version starts at 0: jpackage refuses
    `0.1.0`. RSS and footprint of the app's JVM every second.
- `bench_ours.py --app` (or `--app-only`) runs it for every model and device after the SDK
  runs. The settings are Gallery's: the model loaded again before every run, no warm-up,
  3 runs, the same prefill lengths, 128 decoded tokens. The entries are `kind: iag_app`.
  It also writes an `app_size` entry: APK size, the native libraries per ABI, and the
  installed size on the device.
- Models: a model the app did not hold is downloaded by the app from the CAVS DB server
  (`download` and `accept-license`), and it is taken out again afterwards. With the app
  stopped, the runtime's own remove runs (`mesh_bench --remove` on the app's data
  directory, through `run-as` on Android and `simctl spawn` on the simulator). Models the
  app already had are left alone. The desktop app's data folder is a scratch folder,
  deleted afterwards.

One difference from Gallery's screen: Gallery feeds N synthetic tokens with no chat
template. CavChat sends the real prompt of N tokens through the template, which comes
to N + 9 tokens.

The preliminary (busy-machine) results of the first version of this runner are in
[../results/preliminary/](../results/preliminary/).
