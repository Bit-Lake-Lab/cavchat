# CavChat and Google AI Edge Gallery: what the benchmarks show

This page reads the final benchmark run of 2026-12-18 and says where our stack wins, where
it loses and where the two are even. The tables behind every number are in
[benchmarks/results/REPORT.md](../benchmarks/results/REPORT.md). The raw JSON is next to it,
and the method is in [benchmarks/README.md](../benchmarks/README.md). Gemma 4 E4B comes
first; E2B is given where it differs.

## What was compared

| | Google | ours |
|---|---|---|
| runtime | LiteRT-LM v0.21.0, Google's prebuilt C API 1.2.0 | CAVS Mesh native engine, cavs-mesh 2ffd0bd (the natives of cavs-kmp 0.1.6) |
| model files | the `.litertlm` files Gallery 1.0.25 downloads | Q4_K_M conversions of the same Gemma 4 release, served by CAVS DB from a local server |
| app | AI Edge Gallery 1.0.25 (Android) | CavChat, main at 70b400e (on cavs-kmp 0.1.6), when it was still called IA Gallery |

Both runtimes were driven the same way: a small C harness on their C API, the same prompts,
greedy decoding, 128 generated tokens, 1 warm-up run and the median of 3 runs. Each app was
also driven through its own Benchmark screen.

Everything ran on one Apple M5 Pro host (18 cores, 48 GiB, macOS 27.2.1) in three places:

- macOS, directly on the host;
- the iOS simulator (iOS 27.0);
- the Android emulator (API 35, arm64, 8 vCPUs, 16 GiB). It has an emulated Vulkan GPU
  and no OpenCL.

No real phone was measured. Read the emulator and simulator numbers as comparisons on the
same footing, not as a forecast of what a phone would do.

## Summary

| area | E4B | E2B, where it differs |
|---|---|---|
| decode speed, CPU | **ours**: 3.3–3.8× on macOS, 3.0–3.2× on the iOS simulator, +23–29 % on the Android emulator | **ours**: 2.7–2.9×, 2.5–3.4×, +6–23 % |
| decode speed, GPU | **even** on macOS (−1 to +4 %); **ours** 2.3–2.4× on the iOS simulator | **Google** on macOS: ours is 11–14 % slower; **ours** 1.8–1.9× on the iOS simulator |
| prefill speed | **ours** on every GPU (1.3–4.3×) and on the emulator CPU (1.6–2.6×); on the Apple CPU **ours** at 128 tokens (+28–29 %) but **Google** at 512–1024 tokens (ours 10–20 % slower) | **ours** everywhere, 1.2–3.5× |
| time to first token | **ours** on the GPU and the emulator CPU; on the Apple CPU **Google** at 512–1024 tokens (0.2–0.7 s sooner) | **ours** everywhere |
| first load (fresh cache) | **ours**: 0.4–0.7 s on Apple against 3.4–9.8 s; 3.8 s against 6.7 s on the emulator | **ours**: 0.3–0.5 s against 1.4–6.9 s on Apple; 1.6 s against 2.3 s on the emulator |
| warm load | **Google** on CPU (0.23–0.31 s against 0.57–0.91 s); **even** on the macOS GPU (~0.5 s); **ours** on the iOS-simulator GPU (0.3–0.5 s against 6.1–6.3 s) | same pattern |
| memory, GPU | **ours**: lower resident size and footprint everywhere (macOS footprint after load 0.17 against 0.49–0.50 GiB) | same |
| memory, CPU | **Google**: our process owns 2.6–3.1 GiB of anonymous memory against 0.3–1.0 GiB; on Apple our footprint is 3× Google's | same, about half the size |
| download | **Google**: 3.66 GB against our 4.06 GB | **ours**: 2.46 GB against 2.59 GB |
| disk after use | **ours**: 4.31 GB against 5.87–5.91 GB (Google's file plus its cache) | **ours**: 2.70 GB against 3.38–3.41 GB |
| app Benchmark screen (Android emulator) | **ours**: decode 40–43 tok/s against 17, prefill about 2×, first load 1.0 s against 9–11 s; Gallery's GPU fails | same: decode 60–64 tok/s against 28–38 |
| app size (Android) | **ours**: APK 65.2 MB (debug) / 53.2 MB (release, unsigned) against 101.8 MB; installed 120.5 against 217.6 MB | – |
| answers to the fixed questions | **even**: 7/8 both, the same miss | **ours**: 8/8 against 6/8 on Apple (7/8 on the emulator CPU) |
| tool calls | **even**: 5 of 6 right on both | **even** on right answers (5 of 6); ours picks the right function 6 of 6, Google 5 of 6 |
| image and sound | **even** on answers (5/5 both). Warm turns: **ours** on the GPU (about half the time) and the emulator CPU; **Google** for images on the Apple CPU (1.9–2.0 s against 2.6–2.7 s). Sound: **ours** everywhere | same |
| first image turn | **ours** on the GPU (0.33 s against 0.69 s on macOS) and the emulator CPU; **Google** on the Apple CPU (2.3–2.6 s against 2.9–3.0 s), where our vision tower takes 1.7–1.8 s to prepare | same |

The rest of this page gives the numbers behind each row.

## Speed

All figures are Google | ours, for prompts of 128 to 1024 tokens:

- decode and prefill in tokens per second;
- time to first token (TTFT) in seconds;
- warm load in seconds.

**E4B**

| where | decode | prefill | TTFT | warm load |
|---|---|---|---|---|
| macOS, GPU | 65.4–68.8 \| 67.5–70.1 | 582–1233 \| 1997–3427 | 0.27–0.87 \| 0.07–0.30 | 0.48–0.51 \| 0.41–0.51 |
| macOS, CPU | 13.4–16.2 \| 51.4–53.6 | 209–314 \| 259–271 | 0.78–3.74 \| 0.51–3.99 | 0.23–0.26 \| 0.62–0.63 |
| iOS simulator, GPU | 14.4–15.0 \| 34.0–36.4 | 398–916 \| 1035–1209 | 0.48–1.26 \| 0.13–0.86 | 6.11–6.29 \| 0.31–0.48 |
| iOS simulator, CPU | 16.0–16.1 \| 48.0–51.6 | 205–312 \| 248–261 | 0.80–3.44 \| 0.53–4.14 | 0.24–0.28 \| 0.57–0.64 |
| Android emulator, CPU | 27.2–31.8 \| 33.9–39.2 | 101–172 \| 265–271 | 1.43–6.13 \| 0.52–3.83 | 0.25–0.31 \| 0.71–0.91 |
| Android emulator, GPU | ✗ \| 19.9–32.0 | ✗ \| 156–220 | ✗ \| 0.88–4.71 | ✗ \| 1.56–1.96 |

**E2B**

| where | decode | prefill | TTFT | warm load |
|---|---|---|---|---|
| macOS, GPU | 128.5–129.7 \| 110.7–116.1 | 2090–4091 \| 5840–9525 | 0.08–0.27 \| 0.03–0.11 | 0.31–0.33 \| 0.36–0.38 |
| macOS, CPU | 33.1–33.6 \| 89.4–95.9 | 407–619 \| 895–960 | 0.40–1.79 \| 0.14–1.16 | 0.14 \| 0.44–0.47 |
| iOS simulator, GPU | 26.5–27.0 \| 48.1–51.1 | 1093–3077 \| 3127–3825 | 0.20–0.41 \| 0.05–0.27 | 4.88–5.21 \| 0.32–0.40 |
| iOS simulator, CPU | 26.3–32.9 \| 81.4–88.4 | 398–581 \| 888–914 | 0.41–1.84 \| 0.15–1.17 | 0.14–0.16 \| 0.43–0.52 |
| Android emulator, CPU | 50.3–55.8 \| 58.3–66.7 | 254–483 \| 848–900 | 0.59–2.25 \| 0.16–1.15 | 0.15–0.17 \| 0.50–0.62 |
| Android emulator, GPU | ✗ \| 23.6–43.9 | ✗ \| 496–783 | ✗ \| 0.28–1.32 | ✗ \| 1.04–1.16 |

What these tables show:

- **Decode.**
  - Ours is clearly faster on every CPU.
  - On the iOS simulator's GPU, ours is about twice as fast.
  - On the macOS GPU, E4B is a tie, and Google's E2B is 11–14 % faster than ours. E2B on
    the macOS GPU is the one place where Google decodes faster.
- **Prefill on the Apple CPU.**
  - With long prompts, Google prefills E4B faster: our CPU prefill stays at about
    260 tok/s whatever the length, while Google's rises to about 300.
  - So for 512 and 1024 tokens, Google's first token comes sooner (1.8 s against
    2.0–2.1 s, and 3.4–3.7 s against 4.0–4.1 s).
  - On every GPU, and on E2B everywhere, our prefill is ahead.
- **Load.**
  - On the CPU, Google's warm load is 2–4× quicker than ours.
  - Google's first load builds its weight cache in a fresh cache directory: 3.4–9.8 s on
    Apple and 6.7 s on the emulator for E4B. Ours needs no such step: 0.4–0.7 s on Apple,
    3.8 s on the emulator with the page cache dropped.
  - On the iOS simulator's GPU, Google's load is about 5–6 s every time, against
    0.3–0.5 s for ours.
- **Emulator GPU.**
  - Google's GPU path does not start on the emulator (see the failures below).
  - Ours runs on the emulated Vulkan GPU, but on the emulator our GPU is slower than our
    CPU for E4B, and it slows as the prompt grows (from 32 to 20 tok/s).

On the macOS GPU, our E4B decodes at 67–70 tok/s and E2B at 111–116 tok/s, with a warm
load of 0.4–0.5 s. That is within the figures reported for cavs-mesh 2ffd0bd.

## Memory

Peaks during the 1024-token prompt, in GiB, Google | ours:

- *anon* is memory the process owns: heap and copies of weights.
- *file* is pages of mapped model files, which the OS can drop and read again.
- *footprint* is what iOS counts against an app's memory limit.

| where, E4B | resident | anon | file | footprint |
|---|---|---|---|---|
| macOS, GPU | 0.85 \| 0.31 | 0.53 \| 0.28 | 0.33 \| 0.04 | 1.03 \| 0.59 |
| macOS, CPU | 3.31 \| 5.67 | 1.01 \| 3.05 | 2.37 \| 2.63 | 1.01 \| 3.05 |
| iOS simulator, GPU | 0.74 \| 0.25 | 0.33 \| 0.15 | 0.39 \| 0.07 | 0.33 \| 0.15 |
| iOS simulator, CPU | 3.36 \| 5.60 | 0.90 \| 2.81 | 2.42 \| 2.66 | 0.91 \| 2.81 |
| Android emulator, CPU | 3.46 \| 3.08 | 0.96 \| 2.88 | 2.51 \| 0.32 | – |
| Android emulator, GPU | ✗ \| 0.53 | ✗ \| 0.17 | ✗ \| 0.40 | – |

- **GPU: ours wins.**
  - Our weights are mapped from the model files and used by the GPU without a copy.
  - Right after loading E4B on the macOS GPU, our footprint is 0.17 GiB; Google's is
    0.49–0.50 GiB.
  - Our peaks are between a third and 60 % of Google's.
- **CPU: ours loses.**
  - Our CPU path keeps a private copy of most weights: 2.7 GiB of anonymous memory right
    after loading E4B, on every platform.
  - Google keeps 0.33–0.38 GiB after loading. It reaches about 1 GiB only during the
    1024-token prompt, and otherwise reads its weights from the mapped cache file.
  - On Apple, the files also stay mapped on our side, so our resident size is 5.6–5.7 GiB.
    The footprint, about 3 GiB against Google's 1 GiB, is what matters for an iPhone's
    memory limit.
  - On Android, the total resident size is similar (3.1 against 3.5 GiB). However, our
    part is almost all anonymous memory, which the system cannot drop under pressure.
- **E2B** follows the same pattern at a little over half the size. For example, the macOS
  CPU footprint is 1.56 against 0.91 GiB.

The two apps on the Android emulator show the same split. For E4B on the CPU:

- Gallery: 3.44 GiB resident, of which 1.01 GiB anonymous;
- CavChat: 3.23 GiB resident, of which 3.04 GiB anonymous.

The GPU rows show what each process is charged. They do not show all the memory a model
uses on the GPU.

## Download and storage

**E4B.**

- Download: ours fetches 4.06 GB, against Google's 3.66 GB `.litertlm` file (+11 %).
- On disk after use: ours is 4.31 GB. Google's is 5.87–5.91 GB: the 3.66 GB file plus a
  2.21–2.25 GB cache that LiteRT-LM writes on first load (XNNPACK's packed weights).

**E2B.**

- Download: ours is 2.46 GB, against 2.59 GB for Google's file.
- On disk: ours is 2.70 GB, against 3.38–3.41 GB for Google.

From the local CAVS DB server, E4B pulled in 14 s on macOS, 15 s on the simulator and
24 s on the emulator (through adb). Google's download time from Hugging Face was not
measured: its files were copied to the devices.

Gallery gives each Benchmark session its own cache directory and deletes it afterwards,
so every Gallery benchmark rebuilds the cache. Its first load is 9–11 s for E4B. Sessions
that crash leave their cache behind.

## The apps' own Benchmark screens

These runs were on the Android emulator only. Gallery has no Benchmark screen on the iOS
simulator, and its macOS app has no way to script it. The settings matched Gallery's:

- the model reloaded before every run, no warm-up, 3 runs;
- prefill of 128, 512 and 1024 tokens, decode of 128 tokens.

Gallery feeds synthetic tokens with no chat template. CavChat sends the real prompt
through the template, which adds 9 tokens.

Figures are Gallery | CavChat:

| E4B, CPU | first load s | load s | TTFT s | prefill tok/s | decode tok/s |
|---|---|---|---|---|---|
| 128 | 10.68 \| 1.04 | 0.32 \| 0.67 | 0.98 \| 0.49 | 139 \| 284 | 17.2 \| 40.0 |
| 512 | 10.24 \| 1.04 | 0.34 \| 0.56 | 3.50 \| 1.85 | 149 \| 283 | 17.4 \| 42.7 |
| 1024 | 9.10 \| 1.04 | 0.36 \| 0.58 | 7.54 \| 3.72 | 137 \| 278 | 17.2 \| 42.1 |

- **E2B, CPU.** Decode: Gallery 27.7–38.4 tok/s, ours 60.2–63.9. Prefill: 322–408
  against 805–919 tok/s.
- **GPU.** Gallery's GPU run fails. CavChat runs E4B at 19.8–32.0 tok/s and E2B at
  23.7–44.9 tok/s.
- **iOS simulator and macOS.** CavChat's screen gives the same numbers as the
  harness. For example, on the macOS GPU, E4B decodes at 66.5–68.4 tok/s and E2B at
  106.6–114.0 tok/s.

Gallery's own screen decodes E4B at 17 tok/s. LiteRT-LM, driven directly on the same
emulator, decodes at 25–28 tok/s in the same synthetic mode. We did not look into the
difference. Gallery can run on the emulator's CPU only through our workaround for a
crash (see the failures below). Real phones do not need that workaround.

## App size

| | Gallery 1.0.25 | CavChat |
|---|---|---|
| Android APK | 101.8 MB | 65.2 MB (debug); 53.2 MB (release, unsigned, not minified) |
| Android, installed | 217.6 MB | 120.5 MB (debug) |
| native libraries in the APK, arm64 | 95.7 MB | 55.2 MB |
| iOS | – | 170.2 MB (Debug build for the simulator; no device Release build) |
| macOS | 132.6 MB (Gallery 0.1.0 binary) | not measured |

- Both APKs carry arm64 and x86_64 libraries. Neither app includes a model.
- Our macOS size is missing because `createDistributable` cannot package the app:
  `jpackage` refuses an app version that starts with 0 (0.1.0).

## Quality, tool calls, image and sound

**Fixed questions.** 8 of the 12 questions have a single right answer.

- E4B gets 7/8 on both sides, on every platform. Both miss the same arithmetic question,
  with the same wrong answer.
- With E2B:
  - Google gets 6/8 everywhere. It also misses a date question.
  - Ours gets 8/8 on macOS and the iOS simulator, and on the emulator's GPU.
  - On the emulator's CPU ours gets 7/8: greedy decoding takes a different path there.

**Tool calls.** There are 6 Gemma 4 cases.

- E4B gets 5 right on both sides. Both ask for the date of "next Tuesday" instead of
  calling the function.
- E2B also gets 5 right on both sides. On the case they both miss, ours calls the right
  function with the wrong date, and Google asks a question.
- Mobile Actions (FunctionGemma 270M) was measured on our side only, because Google's file
  is gated. It gets 6 of 8 fully right, with the right function 8 of 8, on all three
  platforms.

**Image and sound.**

- There are 3 image and 2 audio questions. Both sides answer 5/5 everywhere they ran.
- Median time per turn once the towers are ready, E4B, Google | ours:

  | where | image | sound |
  |---|---|---|
  | macOS GPU | 0.61 \| 0.28 s | 0.38 \| 0.23 s |
  | iOS simulator GPU | 1.13 \| 0.55 s | 0.98 \| 0.46 s |
  | macOS CPU | 1.92 \| 2.58 s | 1.13 \| 0.76 s |
  | iOS simulator CPU | 1.98 \| 2.69 s | 1.11 \| 0.57 s |
  | emulator CPU | 4.67 \| 2.65 s | 1.22 \| 0.67 s |

  Ours is faster everywhere except for images on the Apple CPU, where our vision encoder
  is slower.
- **First image and first sound turns.**
  - Ours prepares the vision and audio towers on first use, so they do not add to the
    load time.
  - On the Apple GPUs, the first image costs 140–265 ms for the tower and the first
    sound about 100 ms. On the emulator's GPU they cost 1.2–1.4 s and 0.6–1.0 s.
  - On the CPU, the vision tower takes 1.5–1.8 s to prepare. That makes our first CPU
    image turn slower than Google's on Apple (E4B: 2.9–3.0 s against 2.3–2.6 s).
  - On the emulator CPU, ours is still faster (2.9 s against 4.6 s).

## Failures (✗)

All failures are on Google's side and on the Android emulator. Our side had none.

1. **LiteRT-LM GPU, E4B and E2B.**
   - `engine_create` fails at `llm_litert_compiled_model_executor_factory.cc:286`.
   - The emulator has no OpenCL. LiteRT-LM falls back to OpenGL, whose delegate reports
     `CreateSharedMemoryManager is not implemented`.
   - A real phone is needed to measure Google's GPU.
2. **Gallery app GPU, E4B and E2B.** The same error, thrown as an uncaught
   `LiteRtLmJniException` ("Failed to create engine").
3. **Gallery app CPU as shipped, E4B and E2B.**
   - The app crashes with SIGILL (`ILL_ILLOPC`).
   - On the M5 host, the emulator's 6.6 kernel advertises SVE2 without SVE. XNNPACK
     picks an SVE2 kernel that the CPU cannot run.
   - Gallery's CPU numbers above come from a rerun with an `LD_PRELOAD` shim that hides
     those hwcaps. Google's harness always runs with that shim on the emulator.
   - Real phones are not affected. Our engine needs no shim.

## Caveats

- **Emulator and simulator, not phones.**
  - The emulator's GPU is emulated Vulkan.
  - The simulator's GPU is the Mac's GPU, reached through the simulator.
  - The relative standings may not hold on an iPhone or an Android phone, especially for
    the GPU.
- **Different files of the same model.** Google's `.litertlm` uses Google's
  quantization; ours is Q4_K_M with Q2_K/Q4_K embeddings. Speed, size and quality all
  depend on that choice, not only on the runtime.
- **Different inputs in the app benchmarks.** Gallery's Benchmark screen uses synthetic
  tokens without a template. Ours uses the real prompt plus 9 template tokens. The harness
  runs use the real prompt on both sides.
- **No dropped page cache on Apple.** On macOS and the simulator, "first load" means a
  fresh runtime cache, not a cold OS page cache (purging needs root). On Android the page
  cache was dropped.
- **Memory counters.** Process counters do not show all GPU memory on either side. With
  mapped weights, resident size includes file pages the OS can drop. Use anon and
  footprint for what a phone would hold against the app.
- **Build types.** The CavChat APK measured is a debug build. The release APK was
  only measured unsigned and not minified, and was not installed. The iOS app is a
  simulator Debug build.
- **A shared machine.**
  - The host was not idle: an antivirus scanner, browsers, a desktop CavChat the user
    had open, and, at times, another track's Rust and ESP-IDF builds.
  - The first pass of the run (11:45–13:04) was disturbed. Google's E4B on the macOS GPU
    decoded at 36 tok/s there, against 65–69 in the rerun, with no CPU load to explain it.
    That points to something else using the GPU, which the CPU-load probe cannot see.
  - So every block was run again between 13:08 and 15:20, and only those reruns are in
    the report.
  - Blocks where another build still ran at some point are listed in REPORT.md's "Host
    load per block" table. They include Google on the emulator CPU (an ESP-IDF install),
    Google on the macOS CPU and GPU (`rustc`), and ours on the macOS GPU and on the
    emulator (`rustc`).
  - Some blocks were run twice in the reruns; the report keeps the newer run. The two runs
    differ by up to 14 % on Apple (for example, ours on the macOS E4B CPU: 44–55 then
    51–54 tok/s). On the emulator they differ by up to 27 % (Google's E2B CPU: 44–50 then
    50–56 tok/s).
- **Not measured.**
  - The size of a model update between two versions. That needs two published versions
    of a model.
  - Google's download time.
  - Anything on a real device.
