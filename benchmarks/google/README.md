# Google's side: LiteRT-LM and AI Edge Gallery

This directory measures Google's stack on our three test platforms. It covers the model
files Gallery 1.0.25 downloads, the LiteRT-LM release that Gallery links, and, on
Android, the Gallery app's own Benchmark screen. The method shared with our side is in
[../README.md](../README.md). This file gives the exact steps and what we learned along
the way.

## What is pinned

| thing | version | where it comes from | checked by |
|---|---|---|---|
| Gemma 4 E4B | `litert-community/gemma-4-E4B-it-litert-lm` @ `28299f30ee4d`, `gemma-4-E4B-it.litertlm`, 3,659,530,240 B | Gallery 1.0.25 allowlist | sha256 `0b2a8980…52e0` |
| Gemma 4 E2B | `litert-community/gemma-4-E2B-it-litert-lm` @ `6e5c4f1e395d`, `gemma-4-E2B-it.litertlm`, 2,588,147,712 B | same | sha256 `181938105e0e…a63c` |
| Gallery app | 1.0.25 (`ai_edge_gallery_app.apk`, 101,804,156 B) | GitHub release `1.0.25` of google-ai-edge/gallery | sha256 `3973d6ab…3b6a` |
| LiteRT-LM | v0.21.0, the version Gallery 1.0.25 links (`litertlm-android 0.21.0`) | GitHub release `v0.21.0` of google-ai-edge/LiteRT-LM | |
| C API | `litert_lm_c_api-1.2.0.zip`: prebuilt `liblitert-lm` for android_arm64 and macos_arm64, plus headers | same release | sha256 `798d425d…03b7` |
| iOS | `CLiteRTLM.xcframework.zip` (ios-arm64, ios-arm64-simulator) | same release | sha256 `1bc82b9f…5ec5` |

Nothing downloaded goes into git. Models go in `$IAG_DATA/litertlm/`, and Google's
binaries and the harness builds go in `$IAG_DATA/google/`. `IAG_DATA` defaults to
`/Volumes/Data/iagallery`.

## One command

```sh
benchmarks/google/run-all.sh                    # preliminary, on a busy machine
benchmarks/google/run-all.sh --quiet-machine    # the final run
```

`run-all.sh` runs these steps in order:

1. `fetch-models.sh`: downloads both `.litertlm` files at the pinned commits, resumes
   partial downloads, and checks each file against Hugging Face's LFS sha256. About
   6.2 GB the first time; afterwards it only checks the files.
2. `fetch-google.sh`: downloads the Gallery APK and the LiteRT-LM release assets and
   checks their sha256. `WITH_MAC_GALLERY=1` also fetches the macOS Gallery dmg, which
   is only kept for inspection (see below).
3. `harness/build.sh`: builds `litert_bench` for Android (NDK, API 31), macOS and the
   iOS simulator, plus the Android `libhwcap_mask.so`.
4. `bench_google.py --platform macos`, then `--platform iossim`, then
   `--platform android --gallery-app`.

Each platform writes one file, `benchmarks/results/google/<platform>/<UTC stamp>.json`.
`python3 benchmarks/report.py` prints the tables.

Any extra argument to `run-all.sh` is passed to every `bench_google.py` run, for example:

```
--models E4B E2B        --backends cpu gpu       --lengths 128 512 1024
--runs 3  --warmup 1    --max-tokens 128         --no-synthetic  --no-quality
--no-tools              --no-media
--speculative default|off|on|adaptive            --threads N
--keep-device-files     --timeout 3600
--gallery-only          (android: only Gallery's Benchmark screen)
```

Devices and paths can be changed through environment variables: `ANDROID_SERIAL`
(default `emulator-5554`), `IAG_SIM_UDID` (default `iag-iPhone`,
`A72E8643-60BE-4FA1-B9F0-C88C9B6551A5`), `ADB`, `ANDROID_NDK_HOME`, `IAG_DATA` and
`IAG_BIN`. The scripts never boot, wipe or restart a device. On the emulator they use
`/data/local/tmp/iag-google/` and Gallery's own storage, and remove both when they
finish (`--keep-device-files` keeps them).

## What one platform run does

For each model × backend:

| entry `kind` | what | load |
|---|---|---|
| `cold_load` | p128, 1 run, no warm-up | cold: a new, empty LiteRT-LM cache directory, and the page cache dropped where possible |
| `prompt` | p128, p512, p1024: `--warmup` runs, then `--runs` measured runs; the summary is the median | warm: the same cache directory, already filled |
| `quality` | the 12 questions of `prompts/quality/questions.jsonl`, up to 256 tokens each, answers stored verbatim | warm |
| `tools` | `prompts/tools/gemma4.jsonl`: tools set with `litert_lm_conversation_config_set_tools`, the system message (when a case has one) as the conversation's first message, one blocking `send_message`; the whole JSON response is stored | warm |
| `media` | `prompts/media/cases.jsonl`: the image or WAV by path in the user message, vision encoder on the row's backend, audio encoder on the CPU (as Gallery). The first image case and the first sound case run once first, stored as `first:<id>`: these are the encoders' first use. Then every case runs | warm |
| `synthetic` | LiteRT-LM's benchmark mode: N synthetic prefill tokens, 128 decode tokens | warm |
| `cache_dir` | size of the LiteRT-LM cache directory after the runs (XNNPACK weight cache, compiled GPU programs) | |
| `gallery_app` | Android only: Gallery 1.0.25's Benchmark screen with prefill 128/512/1024, decode 128, `--runs` runs. The app's memory comes from `/proc/<pid>/status` every 100 ms on the device (`memory_peak`, the same sampler as IA Gallery's driver) | the app's own |
| `app_size` | Android, with `--gallery-app`: the APK's size, its native libraries per ABI, and the installed size on the emulator | |

If the cold load fails, the rest of that model × backend is skipped and the error is
recorded.

The file also records:

- the host: CPU, cores, memory, load average and busiest processes at the start and
  the end;
- the device: emulator fingerprint, CPU features and GPU properties, or the
  simulator's runtime;
- the method and the prompts manifest;
- `load_note`: PRELIMINARY unless `--quiet-machine` is passed.

### The harness

`harness/litert_bench.c` is a single C file that uses the LiteRT-LM C API, the layer
that Google's Kotlin and Swift SDKs wrap. It does what an app does:

1. Creates the Engine for the backend (`cpu` or `gpu`).
2. For each run, opens a new Conversation with the model's own chat template, thinking
   off and a greedy sampler.
3. Sends the prompt as one user message and streams the reply.

TTFT, prefill speed and decode speed are taken from the wall clock around the stream,
as defined in [../README.md](../README.md#method). What LiteRT-LM itself reports
(BenchmarkInfo) is stored next to them under `engine`. Peak memory is `VmHWM` on
Android and `ru_maxrss` plus `phys_footprint` on Apple platforms; on macOS,
`/usr/bin/time -l` is wrapped around the process.

Memory comes in two forms. `memory` holds the peak resident size (`VmHWM`, `ru_maxrss`)
and Apple's `phys_footprint`. `memory_split` (from `common/memsample.h`, the same code in
both harnesses) splits it in two: pages the process owns (`anon`) and pages of mapped
files (`file`). This split matters because both runtimes map the weights from files.
Linux and Android give `RssAnon + RssShmem` and `RssFile`, sampled every 20 ms. Apple
gives `internal + compressed`, `external` and `phys_footprint`, plus the kernel's own
peaks (`kernel_peak`). Each comes after the load, at the end, and at the peak.

Note on templating: the Conversation API applies Gemma 4's template correctly (prompt
p128 gives 137 prefill tokens). The lower-level Session API with
`apply_prompt_template` does not: it gave 129 tokens and degenerate output.

Note on system messages: `litert_lm_conversation_config_set_system_message` had no
visible effect in v0.21.0 (a system message asking for answers in French was ignored,
whether its content was a string or a list of parts). Passed with
`litert_lm_conversation_config_set_messages` as the conversation's first message, it
works (the answer came back in French), so the tool cases send it that way.

## Platform notes

### macOS (host, Apple M5 Pro): CPU and GPU work

- The GPU backend runs through LiteRT-LM's WebGPU/Metal path.
- The dylib's install name is `@rpath/liblitert-lm.so`, so `build.sh` copies it next
  to the binary under that name.
- A cold load cannot drop the page cache without root (`purge` needs sudo). This is
  recorded as `page_cache: "not dropped"`; only LiteRT-LM's own cache is cold.

### iOS simulator (`iag-iPhone`): CPU and GPU work

- The harness is a simulator executable linked against `CLiteRTLM.framework` and run
  with `xcrun simctl spawn`. No app bundle or signing is needed, and the model is read
  from the Mac path.
- GPU runs on the simulator's Metal. It logs `Failed to create Metal Residency Set`
  and continues.
- These numbers are the Mac's CPU and GPU seen through the simulator, and they do not
  predict an iPhone. GPU decoding through the simulator's Metal is much slower than
  natively on macOS: in the preliminary run, decode was about 15 tok/s on the simulator
  against 56 to 93 tok/s on macOS. Prefill speeds are closer.

### macOS Gallery app (0.1.0): not scriptable, not used

`GoogleAIEdgeGallery-0.1.0.dmg` (sha256 `26a7a4bd…0516`, bundle
`com.google.AIEdgeGallery` 0.1.0.25.20260603, team EQHXZ8M8AV) does run on this Mac.

- It is a single 132 MB binary with LiteRT-LM linked statically.
- It downloads `ios/allowlists/0_1_0_macos.json`, which lists Gemma-4-E2B-it and E4B-it
  at the same commits as Android 1.0.25 (`gpu,cpu`), plus Gemma-4-12B-it.
- Its window is `MacAiChatShellView`, a chat shell. The binary contains the iOS
  Benchmark view model, but nothing in it shows the benchmark reachable from the Mac
  shell.
- It has no command line and no exported results file.
- Driving it would mean UI automation of a SwiftUI window on the user's desktop, so we
  measure the same LiteRT-LM on macOS through the harness instead.
- Launching it once left state in `~/Library` (Application Support, Caches,
  HTTPStorages, preferences, Google/Measurement). We removed it afterwards.

### Android emulator (`iag_api35`, emulator-5554): CPU works with a workaround, GPU does not

**CPU: SIGILL without a workaround.**

- On an Apple M5 host, the arm64 emulator advertises `HWCAP2_SVE2` and the SVE2/SME
  hwcaps but not `HWCAP_SVE`. The host has no non-streaming SVE.
- Linux fixed this in 6.14 ("arm64: Filter out SVE hwcaps when FEAT_SVE isn't
  implemented"). The emulator's 6.6 kernel predates the fix.
- XNNPACK trusts the SVE2 bit and picks `xnn_f32_qc8w_gemm_minmax_ukernel_6x8__sve2_lane_ld128`,
  which dies on its first SVE instruction (`ptrue p0.s, vl4`). This crashes both
  LiteRT-LM's CLI and the Gallery app, in `liblitertlm_jni.so`.
- `harness/hwcap_mask.c` is an `LD_PRELOAD` shim for `getauxval` that hides the SVE
  hwcaps; `IAG_HWCAP_MASK=sve+sme` hides SME as well.
- The harness always runs with the shim on the emulator.
- For the Gallery app, `gallery_bench.py --emulator-workaround` uses the platform's
  wrap property: `setprop wrap.com.google.ai.edge.gallery LD_PRELOAD=…`, with the .so
  in `/data/app/iagf/` labelled `apk_data_file`. This needs the emulator's root (a
  userdebug image) and is undone afterwards.
- `bench_google.py --gallery-app` first runs the app unmodified, records the crash, and
  only then retries CPU with the workaround. Both outcomes go in the results.
- Real phones (no SVE2 bit without SVE) do not need any of this.

**GPU: fails, no workaround.**

- The emulator has no OpenCL, so LiteRT-LM falls back to OpenGL, logging "OpenCL not
  supported on this platform. Using OpenGL instead."
- The OpenGL delegate then fails with
  `delegate_opengl.cc:215 UNIMPLEMENTED: CreateSharedMemoryManager is not implemented`,
  and the engine reports `Failed to modify graph with delegate`.
- The Gallery app throws the same error as an uncaught `LiteRtLmJniException`.
- Measuring GPU needs a real device.

**How `android/gallery_bench.py` drives the app.** It uses only adb and uiautomator:

1. Installs the APK if 1.0.25 is not already installed.
2. Pushes the model into Gallery's own storage at
   `/sdcard/Android/data/com.google.ai.edge.gallery/files/Gemma_4_E4B_it/<commit>/<file>`,
   which the app treats as downloaded, and gives it the app's uid.
3. Grants the notification permission and accepts the first-run screen.
4. Opens Models → the model → Benchmark, chooses CPU or GPU, fills in prefill, decode
   and runs, and starts the benchmark. With a hardware keyboard the emulator's IME
   reports itself shown but draws nothing, so the driver presses BACK to close it only
   when the Benchmark button is hidden (a BACK too many leaves the screen).
5. Reads the results from the app's DataStore (`files/datastore/benchmark_results.pb`)
   with `android/gallery_results.py`, a small protobuf reader that follows Gallery's
   `benchmark.proto`.

It also records the APK size, the installed size and the app's data and external
storage. The Benchmark screen uses LiteRT-LM's synthetic mode, so its numbers line up
with the `synthetic` entries, not with the prompt runs.

The emulator is shared with the other tracks, and another app may come to the front.
Before every screen read, and while it waits for a result, the driver checks the focused
window. If another app is in front, it brings Gallery's task back with the launcher
intent, which does not recreate the activity.

When a step fails, the result file keeps what was measured, the error, and the texts on
screen. When the app crashes, the file keeps the crash-buffer lines logged since that run
started.

## Sizes measured so far

| item | bytes |
|---|---|
| Gallery 1.0.25 APK | 101,804,156 |
| Gallery installed code (`/data/app/…`) | 217,567,232 (212,468 KiB) |
| `liblitert-lm.so`, Android arm64 (C API 1.2.0) | 20,175,712 |
| `liblitert-lm` dylib, macOS arm64 | 38,123,072 |
| `CLiteRTLM.framework`, iOS simulator / device | 47,508,672 / 51,164,928 |
| macOS Gallery 0.1.0 app | 132,582,432 (binary) |
| E4B / E2B model files | 3,659,530,240 / 2,588,147,712 |
| LiteRT-LM cache directory after the runs, E4B / E2B (Android CPU) | 2,210,353,152 / 788,430,848 |
| same on macOS, CPU / GPU, E4B | 2,226,049,024 / 2,222,850,048 |

The cache directory is mostly XNNPACK's packed copy of the weights, so on disk a model
costs its file plus about 60 % (E4B) or 30 % (E2B) more once it has been loaded.
Gallery gives every benchmark session its own cache directory
(`cache/benchmark_<ms>`) and deletes it when the session ends. A session that crashes
leaves the directory behind: after the SIGILL crashes we found 6.6 GB of them in the
app's data. The scripts clear them before every Gallery run and when they finish.

The runtime cache directory and the app's storage after the runs are recorded in every
result file (`cache_dir` entries, and `raw.storage` in `gallery_app` entries).
