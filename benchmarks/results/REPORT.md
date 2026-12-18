# Benchmarks: Google's stack and ours

Each pair of cells is Google | ours.

## Speed: Google | ours

Same platform, model, device and prompt. `load` is engine creation from files already on the
device (cold: page cache dropped where allowed); TTFT and decode on the wall clock; prefill as
each engine reports it. Memory is in its own table below. – : not measured; ✗ failed (see below).

| platform | model | device | kind | prompt | load s | TTFT s | prefill tok/s | decode tok/s |
|---|---|---|---|---|---|---|---|---|
| android-emulator | E2B | cpu | cold load | 128 | 2.30 \| 1.59 | 0.73 \| 0.19 | 204.2 \| 734.2 | 53.5 \| 68.9 |
| android-emulator | E2B | cpu | prompt | 128 | 0.16 \| 0.62 | 0.59 \| 0.16 | 254.1 \| 852.4 | 50.3 \| 61.7 |
| android-emulator | E2B | cpu | prompt | 512 | 0.17 \| 0.52 | 1.12 \| 0.62 | 483.0 \| 847.6 | 55.2 \| 58.3 |
| android-emulator | E2B | cpu | prompt | 1024 | 0.15 \| 0.50 | 2.25 \| 1.15 | 466.7 \| 899.8 | 55.8 \| 66.7 |
| android-emulator | E2B | gpu | cold load | 128 | ✗ \| 2.89 | ✗ \| 0.36 | ✗ \| 384.5 | ✗ \| 45.0 |
| android-emulator | E2B | gpu | prompt | 128 | – \| 1.04 | – \| 0.28 | – \| 496.2 | – \| 43.9 |
| android-emulator | E2B | gpu | prompt | 512 | – \| 1.16 | – \| 0.73 | – \| 716.4 | – \| 31.5 |
| android-emulator | E2B | gpu | prompt | 1024 | – \| 1.13 | – \| 1.32 | – \| 783.1 | – \| 23.6 |
| android-emulator | E4B | cpu | cold load | 128 | 6.67 \| 3.82 | 1.75 \| 0.66 | 85.5 \| 210.2 | 28.3 \| 34.4 |
| android-emulator | E4B | cpu | prompt | 128 | 0.31 \| 0.90 | 1.43 \| 0.52 | 101.1 \| 265.0 | 27.2 \| 33.9 |
| android-emulator | E4B | cpu | prompt | 512 | 0.25 \| 0.91 | 3.12 \| 1.93 | 171.6 \| 270.5 | 29.3 \| 37.8 |
| android-emulator | E4B | cpu | prompt | 1024 | 0.25 \| 0.71 | 6.13 \| 3.83 | 170.4 \| 269.9 | 31.8 \| 39.2 |
| android-emulator | E4B | gpu | cold load | 128 | ✗ \| 5.56 | ✗ \| 0.92 | ✗ \| 150.0 | ✗ \| 31.7 |
| android-emulator | E4B | gpu | prompt | 128 | – \| 1.75 | – \| 0.88 | – \| 155.5 | – \| 32.0 |
| android-emulator | E4B | gpu | prompt | 512 | – \| 1.56 | – \| 2.43 | – \| 214.9 | – \| 25.0 |
| android-emulator | E4B | gpu | prompt | 1024 | – \| 1.96 | – \| 4.71 | – \| 219.5 | – \| 19.9 |
| ios-simulator | E2B | cpu | cold load | 128 | 3.04 \| 0.49 | 0.83 \| 0.18 | 189.3 \| 771.7 | 28.8 \| 74.7 |
| ios-simulator | E2B | cpu | prompt | 128 | 0.15 \| 0.52 | 0.41 \| 0.15 | 398.0 \| 913.7 | 31.0 \| 83.6 |
| ios-simulator | E2B | cpu | prompt | 512 | 0.14 \| 0.47 | 0.99 \| 0.58 | 562.1 \| 898.3 | 26.3 \| 88.4 |
| ios-simulator | E2B | cpu | prompt | 1024 | 0.16 \| 0.43 | 1.84 \| 1.17 | 580.7 \| 888.3 | 32.9 \| 81.4 |
| ios-simulator | E2B | gpu | cold load | 128 | 6.86 \| 0.33 | 0.23 \| 0.08 | 970.5 \| 1757.6 | 26.4 \| 51.3 |
| ios-simulator | E2B | gpu | prompt | 128 | 4.88 \| 0.32 | 0.20 \| 0.05 | 1092.6 \| 3127.4 | 27.0 \| 51.1 |
| ios-simulator | E2B | gpu | prompt | 512 | 5.21 \| 0.33 | 0.33 \| 0.14 | 2041.0 \| 3778.8 | 26.5 \| 48.1 |
| ios-simulator | E2B | gpu | prompt | 1024 | 5.04 \| 0.40 | 0.41 \| 0.27 | 3076.5 \| 3824.6 | 26.8 \| 48.6 |
| ios-simulator | E4B | cpu | cold load | 128 | 5.24 \| 0.63 | 1.19 \| 0.62 | 137.1 \| 222.8 | 15.7 \| 49.4 |
| ios-simulator | E4B | cpu | prompt | 128 | 0.28 \| 0.58 | 0.80 \| 0.53 | 204.5 \| 261.1 | 16.0 \| 51.6 |
| ios-simulator | E4B | cpu | prompt | 512 | 0.24 \| 0.64 | 1.80 \| 2.11 | 311.3 \| 247.6 | 16.0 \| 49.3 |
| ios-simulator | E4B | cpu | prompt | 1024 | 0.24 \| 0.57 | 3.44 \| 4.14 | 311.9 \| 249.5 | 16.1 \| 48.0 |
| ios-simulator | E4B | gpu | cold load | 128 | 9.75 \| 0.38 | 0.50 \| 0.19 | 382.3 \| 741.5 | 15.1 \| 35.8 |
| ios-simulator | E4B | gpu | prompt | 128 | 6.13 \| 0.31 | 0.48 \| 0.13 | 397.5 \| 1035.3 | 15.0 \| 36.4 |
| ios-simulator | E4B | gpu | prompt | 512 | 6.11 \| 0.34 | 1.07 \| 0.44 | 564.1 \| 1202.5 | 14.4 \| 34.0 |
| ios-simulator | E4B | gpu | prompt | 1024 | 6.29 \| 0.48 | 1.26 \| 0.86 | 916.1 \| 1208.7 | 14.9 \| 34.7 |
| macos | E2B | cpu | cold load | 128 | 3.59 \| 0.46 | 0.73 \| 0.15 | 212.1 \| 918.0 | 32.5 \| 95.3 |
| macos | E2B | cpu | prompt | 128 | 0.14 \| 0.47 | 0.40 \| 0.14 | 407.0 \| 959.5 | 33.1 \| 95.9 |
| macos | E2B | cpu | prompt | 512 | 0.14 \| 0.44 | 0.90 \| 0.55 | 618.5 \| 958.0 | 33.4 \| 93.3 |
| macos | E2B | cpu | prompt | 1024 | 0.14 \| 0.47 | 1.79 \| 1.16 | 598.4 \| 894.9 | 33.6 \| 89.4 |
| macos | E2B | gpu | cold load | 128 | 1.37 \| 0.38 | 0.11 \| 0.07 | 1629.5 \| 2183.9 | 125.4 \| 116.2 |
| macos | E2B | gpu | prompt | 128 | 0.33 \| 0.38 | 0.08 \| 0.03 | 2089.7 \| 5839.8 | 129.7 \| 116.1 |
| macos | E2B | gpu | prompt | 512 | 0.31 \| 0.36 | 0.23 \| 0.06 | 2491.1 \| 8781.1 | 128.8 \| 110.7 |
| macos | E2B | gpu | prompt | 1024 | 0.31 \| 0.37 | 0.27 \| 0.11 | 4090.6 \| 9525.1 | 128.5 \| 113.5 |
| macos | E4B | cpu | cold load | 128 | 7.99 \| 0.66 | 1.18 \| 0.59 | 138.5 \| 233.9 | 14.7 \| 54.8 |
| macos | E4B | cpu | prompt | 128 | 0.23 \| 0.62 | 0.78 \| 0.51 | 209.3 \| 271.0 | 16.2 \| 53.6 |
| macos | E4B | cpu | prompt | 512 | 0.25 \| 0.62 | 1.79 \| 1.98 | 313.8 \| 264.0 | 15.0 \| 51.5 |
| macos | E4B | cpu | prompt | 1024 | 0.26 \| 0.63 | 3.74 \| 3.99 | 287.0 \| 259.3 | 13.4 \| 51.4 |
| macos | E4B | gpu | cold load | 128 | 3.35 \| 0.66 | 0.33 \| 0.12 | 492.5 \| 1195.4 | 66.2 \| 61.9 |
| macos | E4B | gpu | prompt | 128 | 0.48 \| 0.51 | 0.27 \| 0.07 | 581.8 \| 1997.1 | 65.4 \| 68.1 |
| macos | E4B | gpu | prompt | 512 | 0.51 \| 0.41 | 0.74 \| 0.17 | 736.1 \| 3162.4 | 67.9 \| 67.5 |
| macos | E4B | gpu | prompt | 1024 | 0.48 \| 0.49 | 0.87 \| 0.30 | 1232.9 \| 3427.4 | 68.8 \| 70.1 |

Failures (✗):

- google, android-emulator, E4B gpu: engine_create: UNKNOWN UNKNOWN: ERROR: [third_party/odml/litert_lm/runtime/executor/llm_litert_compiled_model_executor_factory.cc:286]
- google, android-emulator, E2B gpu: engine_create: UNKNOWN UNKNOWN: ERROR: [third_party/odml/litert_lm/runtime/executor/llm_litert_compiled_model_executor_factory.cc:286]

## Memory: Google | ours

Peaks of the process that ran the 1024-token prompt (warm load, 4 runs). Both runtimes map
the model's weights from files, so the resident size mixes pages the process owns (anon:
heap, copies, caches) and pages of the mapped files (file: clean, the OS can drop and re-read
them). Footprint (Apple only) is what iOS counts against an app's memory limit: anon,
compressed and GPU memory, not clean file pages. Sources: `/proc/self/status` sampled every
20 ms (Android), `task_vm_info` peaks (Apple). GiB = 2^30 bytes.

| platform | model | device | peak resident GiB | peak anon GiB | peak file GiB | peak footprint GiB |
|---|---|---|---|---|---|---|
| android-emulator | E2B | cpu | 2.01 \| 1.64 | 0.82 \| 1.47 | 1.19 \| 0.11 | – \| – |
| android-emulator | E2B | gpu | – \| 0.39 | – \| 0.16 | – \| 0.09 | – \| – |
| android-emulator | E4B | cpu | 3.46 \| 3.08 | 0.96 \| 2.88 | 2.51 \| 0.32 | – \| – |
| android-emulator | E4B | gpu | – \| 0.53 | – \| 0.17 | – \| 0.40 | – \| – |
| ios-simulator | E2B | cpu | 1.88 \| 2.80 | 0.79 \| 1.38 | 1.07 \| 1.33 | 0.80 \| 1.39 |
| ios-simulator | E2B | gpu | 0.64 \| 0.24 | 0.25 \| 0.14 | 0.36 \| 0.08 | 0.25 \| 0.14 |
| ios-simulator | E4B | cpu | 3.36 \| 5.60 | 0.90 \| 2.81 | 2.42 \| 2.66 | 0.91 \| 2.81 |
| ios-simulator | E4B | gpu | 0.74 \| 0.25 | 0.33 \| 0.15 | 0.39 \| 0.07 | 0.33 \| 0.15 |
| macos | E2B | cpu | 1.93 \| 2.85 | 0.91 \| 1.55 | 1.02 \| 1.30 | 0.91 \| 1.56 |
| macos | E2B | gpu | 0.72 \| 0.31 | 0.42 \| 0.26 | 0.30 \| 0.05 | 0.85 \| 0.47 |
| macos | E4B | cpu | 3.31 \| 5.67 | 1.01 \| 3.05 | 2.37 \| 2.63 | 1.01 \| 3.05 |
| macos | E4B | gpu | 0.85 \| 0.31 | 0.53 \| 0.28 | 0.33 \| 0.04 | 1.03 \| 0.59 |

## The apps' own Benchmark screens: AI Edge Gallery 1.0.25 | IA Gallery

Each app's Benchmark screen, driven by a script: Gallery's through its UI
(`google/android/gallery_bench.py`), ours through launch keys (`ours/app/iag_bench.py`). Both
load the model again before every run, with no warm-up, and take the median of the runs. Gallery
feeds N synthetic tokens with no chat template. IA Gallery sends the real prompt of N tokens
through the template, which comes to N + 9 tokens. Gallery has no Benchmark screen on the iOS
simulator or macOS, so those rows have ours only. `first load` is the first engine creation;
`load` is the median of the reloads before each run.

| platform | model | device | prefill | first load s | load s | TTFT s | prefill tok/s | decode tok/s |
|---|---|---|---|---|---|---|---|---|
| android-emulator | E2B | cpu | 128 | 3.87 \| 0.54 | 0.20 \| 0.45 | 0.43 \| 0.17 | 322.2 \| 804.7 | 27.7 \| 63.7 |
| android-emulator | E2B | cpu | 512 | 3.51 \| 0.54 | 0.17 \| 0.47 | 1.41 \| 0.57 | 371.9 \| 918.5 | 31.0 \| 63.9 |
| android-emulator | E2B | cpu | 1024 | 2.66 \| 0.54 | 0.15 \| 0.47 | 2.53 \| 1.17 | 408.1 \| 889.5 | 38.4 \| 60.2 |
| android-emulator | E2B | gpu | 128 | ✗ \| 2.98 | ✗ \| 0.73 | ✗ \| 0.30 | ✗ \| 468.0 | ✗ \| 44.9 |
| android-emulator | E2B | gpu | 512 | – \| 2.98 | – \| 0.69 | – \| 0.73 | – \| 714.6 | – \| 32.2 |
| android-emulator | E2B | gpu | 1024 | – \| 2.98 | – \| 0.67 | – \| 1.38 | – \| 749.7 | – \| 23.7 |
| android-emulator | E4B | cpu | 128 | 10.68 \| 1.04 | 0.32 \| 0.67 | 0.98 \| 0.49 | 139.3 \| 283.9 | 17.2 \| 40.0 |
| android-emulator | E4B | cpu | 512 | 10.24 \| 1.04 | 0.34 \| 0.56 | 3.50 \| 1.85 | 148.5 \| 282.9 | 17.4 \| 42.7 |
| android-emulator | E4B | cpu | 1024 | 9.10 \| 1.04 | 0.36 \| 0.58 | 7.54 \| 3.72 | 136.8 \| 278.2 | 17.2 \| 42.1 |
| android-emulator | E4B | gpu | 128 | ✗ \| 2.28 | ✗ \| 1.11 | ✗ \| 0.88 | ✗ \| 157.0 | ✗ \| 32.0 |
| android-emulator | E4B | gpu | 512 | – \| 2.28 | – \| 0.94 | – \| 2.42 | – \| 215.5 | – \| 25.1 |
| android-emulator | E4B | gpu | 1024 | – \| 2.28 | – \| 0.95 | – \| 4.74 | – \| 218.3 | – \| 19.8 |
| ios-simulator | E2B | cpu | 128 | – \| 0.94 | – \| 0.38 | – \| 0.17 | – \| 804.4 | – \| 89.8 |
| ios-simulator | E2B | cpu | 512 | – \| 0.94 | – \| 0.40 | – \| 0.57 | – \| 925.3 | – \| 79.9 |
| ios-simulator | E2B | cpu | 1024 | – \| 0.94 | – \| 0.42 | – \| 1.15 | – \| 899.7 | – \| 82.8 |
| ios-simulator | E2B | gpu | 128 | – \| 0.29 | – \| 0.28 | – \| 0.07 | – \| 1894.3 | – \| 49.4 |
| ios-simulator | E2B | gpu | 512 | – \| 0.29 | – \| 0.29 | – \| 0.18 | – \| 2986.4 | – \| 48.7 |
| ios-simulator | E2B | gpu | 1024 | – \| 0.29 | – \| 0.27 | – \| 0.31 | – \| 3360.5 | – \| 49.8 |
| ios-simulator | E4B | cpu | 128 | – \| 1.03 | – \| 0.63 | – \| 0.56 | – \| 244.5 | – \| 45.8 |
| ios-simulator | E4B | cpu | 512 | – \| 1.03 | – \| 0.63 | – \| 2.10 | – \| 248.0 | – \| 41.1 |
| ios-simulator | E4B | cpu | 1024 | – \| 1.03 | – \| 0.56 | – \| 4.10 | – \| 252.0 | – \| 42.6 |
| ios-simulator | E4B | gpu | 128 | – \| 0.30 | – \| 0.27 | – \| 0.17 | – \| 826.4 | – \| 36.3 |
| ios-simulator | E4B | gpu | 512 | – \| 0.30 | – \| 0.27 | – \| 0.48 | – \| 1091.7 | – \| 35.0 |
| ios-simulator | E4B | gpu | 1024 | – \| 0.30 | – \| 0.28 | – \| 0.92 | – \| 1124.8 | – \| 33.8 |
| macos | E2B | cpu | 128 | – \| 0.52 | – \| 0.36 | – \| 0.16 | – \| 886.2 | – \| 83.6 |
| macos | E2B | cpu | 512 | – \| 0.52 | – \| 0.41 | – \| 0.59 | – \| 888.6 | – \| 80.1 |
| macos | E2B | cpu | 1024 | – \| 0.52 | – \| 0.37 | – \| 1.15 | – \| 902.3 | – \| 89.4 |
| macos | E2B | gpu | 128 | – \| 0.29 | – \| 0.25 | – \| 0.05 | – \| 3026.0 | – \| 114.0 |
| macos | E2B | gpu | 512 | – \| 0.29 | – \| 0.23 | – \| 0.09 | – \| 5983.8 | – \| 106.6 |
| macos | E2B | gpu | 1024 | – \| 0.29 | – \| 0.26 | – \| 0.16 | – \| 6796.2 | – \| 112.1 |
| macos | E4B | cpu | 128 | – \| 0.91 | – \| 0.49 | – \| 0.55 | – \| 248.1 | – \| 50.8 |
| macos | E4B | cpu | 512 | – \| 0.91 | – \| 0.49 | – \| 2.05 | – \| 254.9 | – \| 50.0 |
| macos | E4B | cpu | 1024 | – \| 0.91 | – \| 0.51 | – \| 4.14 | – \| 249.5 | – \| 48.5 |
| macos | E4B | gpu | 128 | – \| 0.33 | – \| 0.24 | – \| 0.09 | – \| 1635.0 | – \| 68.4 |
| macos | E4B | gpu | 512 | – \| 0.33 | – \| 0.24 | – \| 0.19 | – \| 2817.4 | – \| 66.5 |
| macos | E4B | gpu | 1024 | – \| 0.33 | – \| 0.24 | – \| 0.34 | – \| 3111.6 | – \| 67.2 |

The apps' memory during their Benchmark runs. Android: the app's `/proc/<pid>/status` every
100 ms on the device, for both apps (VmHWM is the kernel's peak, which includes loading).
iOS simulator and macOS (ours only): `ps` RSS and `footprint` every second; the desktop app
is a JVM.

| platform | model | device | peak resident GiB | VmHWM GiB | peak anon GiB | peak file GiB | peak footprint GiB |
|---|---|---|---|---|---|---|---|
| android-emulator | E2B | cpu | 1.93 \| 1.81 | 1.93 \| 1.85 | 0.86 \| 1.66 | 1.07 \| 0.21 | – \| – |
| android-emulator | E2B | gpu | – \| 0.58 | – \| 0.62 | – \| 0.34 | – \| 0.26 | – \| – |
| android-emulator | E4B | cpu | 3.44 \| 3.23 | 3.44 \| 3.30 | 1.01 \| 3.04 | 2.44 \| 0.22 | – \| – |
| android-emulator | E4B | gpu | – \| 0.76 | – \| 0.76 | – \| 0.35 | – \| 0.44 | – \| – |
| ios-simulator | E2B | cpu | – \| 3.09 | – \| – | – \| – | – \| – | – \| 1.27 |
| ios-simulator | E2B | gpu | – \| 0.48 | – \| – | – \| – | – \| – | – \| 0.13 |
| ios-simulator | E4B | cpu | – \| 5.87 | – \| – | – \| – | – \| – | – \| 2.76 |
| ios-simulator | E4B | gpu | – \| 0.54 | – \| – | – \| – | – \| – | – \| 0.14 |
| macos | E2B | cpu | – \| 3.27 | – \| – | – \| – | – \| – | – \| 2.01 |
| macos | E2B | gpu | – \| 0.61 | – \| – | – \| – | – \| – | – \| 0.78 |
| macos | E4B | cpu | – \| 5.90 | – \| – | – \| – | – \| – | – \| 3.29 |
| macos | E4B | gpu | – \| 0.61 | – \| – | – \| – | – \| – | – \| 0.88 |

Failures (✗):

- Gallery, android-emulator, E2B gpu: Exception: Failed to create engine: UNKNOWN: ERROR: [third_party/odml/litert_lm/runtime/ex
- Gallery, android-emulator, E4B gpu: Exception: Failed to create engine: UNKNOWN: ERROR: [third_party/odml/litert_lm/runtime/ex

## Download and storage

Ours: an empty data directory, the model pulled from CAVS DB, verified, materialized and
loaded. Google: the `.litertlm` download (Gallery downloads it whole) and LiteRT-LM's cache
directory after the runs. GB = 10^9 bytes.

| platform | model | ours: fetched GB | pull s (fetch, verify, materialize) | load s | data dir GB | Google: file GB | Google: cache dir GB |
|---|---|---|---|---|---|---|---|
| android-emulator | E4B | 4.06 | 23.5 (23.4, 0.0, 0.0) | 0.97 | 4.32 | 3.66 | 2.21 |
| android-emulator | E2B | 2.46 | 14.0 (13.9, 0.0, 0.0) | 0.43 | 2.71 | 2.59 | 0.79 |
| android-emulator | MA | 0.29 | 2.8 (2.8, 0.0, 0.0) | 0.16 | 0.30 | – | – |
| ios-simulator | E4B | 4.06 | 15.0 (14.9, 0.0, 0.0) | 0.87 | 4.31 | 3.66 | 2.25 |
| ios-simulator | E2B | 2.46 | 12.7 (12.6, 0.0, 0.0) | 0.56 | 2.70 | 2.59 | 0.82 |
| ios-simulator | MA | 0.29 | 2.5 (2.5, 0.0, 0.0) | 0.14 | 0.29 | – | – |
| macos | E2B | 2.46 | 11.6 (11.4, 0.0, 0.0) | 0.39 | 2.70 | 2.59 | 0.80 |
| macos | MA | 0.29 | 2.1 (2.0, 0.0, 0.0) | 0.12 | 0.29 | – | – |
| macos | E4B | 4.06 | 14.1 (14.0, 0.0, 0.0) | 1.04 | 4.31 | 3.66 | 2.23 |

## App size

MB = 10^6 bytes. Installed: the app on the device without its data (on Android the APK plus
its extracted native libraries). Models are not in either app: both download them.

| app | platform | package | file MB | installed MB | native libraries in the package (MB by ABI) | note |
|---|---|---|---|---|---|---|
| AI Edge Gallery 1.0.25 | android-emulator | com.google.ai.edge.gallery | APK 101.8 | 217.6 | arm64-v8a 95.7, x86_64 107.4 |  |
| IA Gallery | android-emulator | com.bitlakelab.iagallery | APK 65.2 | 120.5 | arm64-v8a 55.2, x86_64 58.7 | debug APK installed; the release APK (unsigned, not minified) only measured |
| IA Gallery (release, unsigned) | android-emulator | com.bitlakelab.iagallery | APK 53.2 | – | | not minified, not signed |
| IA Gallery | ios-simulator | com.bitlakelab.iagallery | bundle 170.2 | 170.2 | – | Debug build for the simulator (arm64 simulator slice); a device Release build was not made |
| IA Gallery | macos | com.bitlakelab.iagallery | bundle – | – | – | not measured: createDistributable does not package on macOS (jpackage refuses app-version 0.1.0) |

## Quality answers (greedy, up to 256 tokens)

✓/✗: the expected answer appears in the output (questions with a single right answer); the
other answers are for reading. Outputs cut at 120 characters; the files keep them whole.

| platform | model | device | question | expected | Google | ours |
|---|---|---|---|---|---|---|
| android-emulator | E2B | cpu | q01-capital | Canberra | ✓ Canberra | ✓ Canberra |
| android-emulator | E2B | cpu | q02-arithmetic | 1.80 | ✗ 10.00 | ✗ 180 |
| android-emulator | E2B | cpu | q03-reasoning | Carla | ✓ Carla | ✓ Carla |
| android-emulator | E2B | cpu | q04-units | 10800 | ✓ 10800 | ✓ 10800 |
| android-emulator | E2B | cpu | q05-code |  | ```python def is_palindrome(s):     """     Checks if a string reads the same backwards, ignoring case.      Args:       | ```python def is_palindrome(s):     return s.lower() == s[::-1].lower() ``` |
| android-emulator | E2B | cpu | q06-spanish | The library opens at nine in the morning. | ✓ Here are a few ways to translate "La biblioteca abre a las nueve de la mañana," depending on the nuance you want:  **Mos | ✓ "The library opens at nine in the morning." |
| android-emulator | E2B | cpu | q07-json | {"city": "Lyon", "country": "France"} | ✓ ```json {   "city": "Lyon",   "country": "France" } ``` | ✓ ```json {   "city": "Lyon",   "country": "France" } ``` |
| android-emulator | E2B | cpu | q08-summary |  | Volunteers used lime mortar to repair the lighthouse wall instead of cement because cement is too hard and would cause t | The volunteers used lime mortar to repair the lighthouse wall instead of cement to prevent cracking caused by the cement |
| android-emulator | E2B | cpu | q09-list | 2, 3, 5, 7, 11 | ✓ 2, 3, 5, 7, 11 | ✓ 2, 3, 5, 7, 11 |
| android-emulator | E2B | cpu | q10-science |  | Ice floats on water because it is less dense than liquid water. This difference in density causes the ice to occupy a la | Ice floats on water because, during the process of freezing, water expands and becomes less dense. This less dense ice l |
| android-emulator | E2B | cpu | q11-date | Thursday | ✗ Wednesday | ✓ Thursday |
| android-emulator | E2B | cpu | q12-instruction |  | Vast, deep, endless. | Vast, blue, deep. |
| android-emulator | E2B | gpu | q01-capital | Canberra | – | ✓ Canberra |
| android-emulator | E2B | gpu | q02-arithmetic | 1.80 | – | ✓ 1. **Find the cost of one pencil:**    3 pencils cost 45 cents.    Cost of 1 pencil = $\frac{45 \text{ cents}}{3} = 15 \ |
| android-emulator | E2B | gpu | q03-reasoning | Carla | – | ✓ Carla |
| android-emulator | E2B | gpu | q04-units | 10800 | – | ✓ 10800 |
| android-emulator | E2B | gpu | q05-code |  | – | ```python def is_palindrome(s):     return s.lower() == s[::-1].lower() ``` |
| android-emulator | E2B | gpu | q06-spanish | The library opens at nine in the morning. | – | ✓ "The library opens at nine in the morning." |
| android-emulator | E2B | gpu | q07-json | {"city": "Lyon", "country": "France"} | – | ✓ ```json {   "city": "Lyon",   "country": "France" } ``` |
| android-emulator | E2B | gpu | q08-summary |  | – | The volunteers used lime mortar to repair the lighthouse wall instead of cement to prevent cracking, as cement was harde |
| android-emulator | E2B | gpu | q09-list | 2, 3, 5, 7, 11 | – | ✓ 2, 3, 5, 7, 11 |
| android-emulator | E2B | gpu | q10-science |  | – | Ice floats on water because, during the freezing process, water expands and becomes less dense. This less dense ice laye |
| android-emulator | E2B | gpu | q11-date | Thursday | – | ✓ Thursday |
| android-emulator | E2B | gpu | q12-instruction |  | – | Vast, blue, deep. |
| android-emulator | E4B | cpu | q01-capital | Canberra | ✓ Canberra | ✓ Canberra |
| android-emulator | E4B | cpu | q02-arithmetic | 1.80 | ✗ 3.00 | ✗ 3.00 |
| android-emulator | E4B | cpu | q03-reasoning | Carla | ✓ Carla | ✓ Carla |
| android-emulator | E4B | cpu | q04-units | 10800 | ✓ 10800 | ✓ 10800 |
| android-emulator | E4B | cpu | q05-code |  | ```python def is_palindrome(s):     return s.lower() == s.lower()[::-1] ``` | ```python def is_palindrome(s):     """     Checks if a string reads the same backwards, ignoring case.      Args:       |
| android-emulator | E4B | cpu | q06-spanish | The library opens at nine in the morning. | ✓ Here are a few ways to translate "La biblioteca abre a las nueve de la mañana" into English, depending on the nuance you | ✓ Here are a few ways to translate "La biblioteca abre a las nueve de la mañana," depending on the desired tone:  **Most C |
| android-emulator | E4B | cpu | q07-json | {"city": "Lyon", "country": "France"} | ✓ ```json {   "city": "Lyon",   "country": "France" } ``` | ✓ ```json {   "city": "Lyon",   "country": "France" } ``` |
| android-emulator | E4B | cpu | q08-summary |  | Volunteers used lime mortar to repair the lighthouse wall instead of cement to prevent the harder cement from cracking t | The volunteers used lime mortar to repair the lighthouse wall instead of cement because the harder cement would risk cra |
| android-emulator | E4B | cpu | q09-list | 2, 3, 5, 7, 11 | ✓ 2, 3, 5, 7, 11 | ✓ 2, 3, 5, 7, 11 |
| android-emulator | E4B | cpu | q10-science |  | Ice floats on water because it is less dense than liquid water. This is due to the unique crystalline structure of ice,  | Ice floats because when water freezes, its molecules arrange themselves into a crystalline structure that is less dense  |
| android-emulator | E4B | cpu | q11-date | Thursday | ✓ Thursday | ✓ Thursday |
| android-emulator | E4B | cpu | q12-instruction |  | Vast, blue, restless. | Vast, blue, restless |
| android-emulator | E4B | gpu | q01-capital | Canberra | – | ✓ Canberra |
| android-emulator | E4B | gpu | q02-arithmetic | 1.80 | – | ✗ 3.00 |
| android-emulator | E4B | gpu | q03-reasoning | Carla | – | ✓ Carla |
| android-emulator | E4B | gpu | q04-units | 10800 | – | ✓ 10800 |
| android-emulator | E4B | gpu | q05-code |  | – | ```python def is_palindrome(s):     """     Checks if a string reads the same backwards, ignoring case.      Args:       |
| android-emulator | E4B | gpu | q06-spanish | The library opens at nine in the morning. | – | ✓ Here are a few ways to translate "La biblioteca abre a las nueve de la mañana," depending on the desired tone:  **Most C |
| android-emulator | E4B | gpu | q07-json | {"city": "Lyon", "country": "France"} | – | ✓ ```json {   "city": "Lyon",   "country": "France" } ``` |
| android-emulator | E4B | gpu | q08-summary |  | – | The volunteers used lime mortar to repair the lighthouse wall instead of cement to prevent the harder cement from cracki |
| android-emulator | E4B | gpu | q09-list | 2, 3, 5, 7, 11 | – | ✓ 2, 3, 5, 7, 11 |
| android-emulator | E4B | gpu | q10-science |  | – | Ice floats because when water freezes, its molecules arrange themselves into a crystalline structure that is less dense  |
| android-emulator | E4B | gpu | q11-date | Thursday | – | ✓ Thursday |
| android-emulator | E4B | gpu | q12-instruction |  | – | Vast, blue, restless |
| ios-simulator | E2B | cpu | q01-capital | Canberra | ✓ Canberra | ✓ Canberra |
| ios-simulator | E2B | cpu | q02-arithmetic | 1.80 | ✗ 10.00 | ✓ 1. **Find the cost of one pencil:**    3 pencils cost 45 cents.    Cost of 1 pencil = $45 / 3 = 15$ cents.  2. **Find th |
| ios-simulator | E2B | cpu | q03-reasoning | Carla | ✓ Carla | ✓ Carla |
| ios-simulator | E2B | cpu | q04-units | 10800 | ✓ 10800 | ✓ 10800 |
| ios-simulator | E2B | cpu | q05-code |  | ```python def is_palindrome(s):     """     Checks if a string reads the same backwards, ignoring case.      Args:       | ```python def is_palindrome(s):     return s.lower() == s[::-1].lower() ``` |
| ios-simulator | E2B | cpu | q06-spanish | The library opens at nine in the morning. | ✓ Here are a few ways to translate "La biblioteca abre a las nueve de la mañana," depending on the nuance you want:  **Mos | ✓ "The library opens at nine in the morning." |
| ios-simulator | E2B | cpu | q07-json | {"city": "Lyon", "country": "France"} | ✓ ```json {   "city": "Lyon",   "country": "France" } ``` | ✓ ```json {   "city": "Lyon",   "country": "France" } ``` |
| ios-simulator | E2B | cpu | q08-summary |  | Volunteers used lime mortar to repair the lighthouse wall instead of cement because cement is too hard and would cause t | The volunteers used lime mortar to repair the lighthouse wall instead of cement to prevent cracking, as cement is harder |
| ios-simulator | E2B | cpu | q09-list | 2, 3, 5, 7, 11 | ✓ 2, 3, 5, 7, 11 | ✓ 2, 3, 5, 7, 11 |
| ios-simulator | E2B | cpu | q10-science |  | Ice floats on water because it is less dense than liquid water. This difference in density causes the ice to occupy a la | Ice floats on water because, during the freezing process, water expands and becomes less dense. This less dense ice laye |
| ios-simulator | E2B | cpu | q11-date | Thursday | ✗ Wednesday | ✓ Thursday |
| ios-simulator | E2B | cpu | q12-instruction |  | Vast, deep, endless. | Vast, blue, deep. |
| ios-simulator | E2B | gpu | q01-capital | Canberra | ✓ Canberra | ✓ Canberra |
| ios-simulator | E2B | gpu | q02-arithmetic | 1.80 | ✗ 1. **Find the cost of one pencil:**    The shop sells 3 pencils for 45 cents.    Cost of 3 pencils = 45 cents    Cost of | ✓ 1. **Find the cost of one pencil:**    3 pencils cost 45 cents.    Cost of 1 pencil = $\frac{45 \text{ cents}}{3} = 15 \ |
| ios-simulator | E2B | gpu | q03-reasoning | Carla | ✓ Carla | ✓ Carla |
| ios-simulator | E2B | gpu | q04-units | 10800 | ✓ 10800 | ✓ 10800 |
| ios-simulator | E2B | gpu | q05-code |  | ```python def is_palindrome(s):     """     Checks if a string reads the same backwards, ignoring case.      Args:       | ```python def is_palindrome(s):     return s.lower() == s[::-1].lower() ``` |
| ios-simulator | E2B | gpu | q06-spanish | The library opens at nine in the morning. | ✓ Here are a few ways to translate "La biblioteca abre a las nueve de la mañana," depending on the desired nuance:  **Most | ✓ "The library opens at nine in the morning." |
| ios-simulator | E2B | gpu | q07-json | {"city": "Lyon", "country": "France"} | ✓ ```json {   "city": "Lyon",   "country": "France" } ``` | ✓ ```json {   "city": "Lyon",   "country": "France" } ``` |
| ios-simulator | E2B | gpu | q08-summary |  | Volunteers repaired the lighthouse wall using lime mortar instead of cement to prevent cracking caused by the cement bei | The volunteers used lime mortar to repair the lighthouse wall instead of cement to prevent cracking, as cement was harde |
| ios-simulator | E2B | gpu | q09-list | 2, 3, 5, 7, 11 | ✓ 2, 3, 5, 7, 11 | ✓ 2, 3, 5, 7, 11 |
| ios-simulator | E2B | gpu | q10-science |  | Ice floats on water because it is less dense than liquid water. This lower density means that the ice cubes occupy a lar | Ice floats on water because, during the freezing process, water expands and becomes less dense. This less dense ice laye |
| ios-simulator | E2B | gpu | q11-date | Thursday | ✗ Wednesday | ✓ Thursday |
| ios-simulator | E2B | gpu | q12-instruction |  | Vast, deep, endless. | Vast, blue, deep. |
| ios-simulator | E4B | cpu | q01-capital | Canberra | ✓ Canberra | ✓ Canberra |
| ios-simulator | E4B | cpu | q02-arithmetic | 1.80 | ✗ 3.00 | ✗ 3.00 |
| ios-simulator | E4B | cpu | q03-reasoning | Carla | ✓ Carla | ✓ Carla |
| ios-simulator | E4B | cpu | q04-units | 10800 | ✓ 10800 | ✓ 10800 |
| ios-simulator | E4B | cpu | q05-code |  | ```python def is_palindrome(s):     return s.lower() == s.lower()[::-1] ``` | ```python def is_palindrome(s):     """     Checks if a string reads the same backwards, ignoring case.      Args:       |
| ios-simulator | E4B | cpu | q06-spanish | The library opens at nine in the morning. | ✓ Here are a few ways to translate "La biblioteca abre a las nueve de la mañana" into English, depending on the nuance you | ✓ Here are a few ways to translate "La biblioteca abre a las nueve de la mañana," depending on the desired tone:  **Most C |
| ios-simulator | E4B | cpu | q07-json | {"city": "Lyon", "country": "France"} | ✓ ```json {   "city": "Lyon",   "country": "France" } ``` | ✓ ```json {   "city": "Lyon",   "country": "France" } ``` |
| ios-simulator | E4B | cpu | q08-summary |  | Volunteers used lime mortar to repair the lighthouse wall instead of cement to prevent the harder cement from cracking t | The volunteers used lime mortar to repair the lighthouse wall instead of cement because the harder cement would risk cra |
| ios-simulator | E4B | cpu | q09-list | 2, 3, 5, 7, 11 | ✓ 2, 3, 5, 7, 11 | ✓ 2, 3, 5, 7, 11 |
| ios-simulator | E4B | cpu | q10-science |  | Ice floats on water because it is less dense than liquid water. This is due to the unique crystalline structure of ice,  | Ice floats because when water freezes, its molecules arrange themselves into a crystalline structure that is less dense  |
| ios-simulator | E4B | cpu | q11-date | Thursday | ✓ Thursday | ✓ Thursday |
| ios-simulator | E4B | cpu | q12-instruction |  | Vast, blue, restless. | Vast, blue, restless |
| ios-simulator | E4B | gpu | q01-capital | Canberra | ✓ Canberra | ✓ Canberra |
| ios-simulator | E4B | gpu | q02-arithmetic | 1.80 | ✗ 3.00 | ✗ 3.00 |
| ios-simulator | E4B | gpu | q03-reasoning | Carla | ✓ Carla | ✓ Carla |
| ios-simulator | E4B | gpu | q04-units | 10800 | ✓ 10800 | ✓ 10800 |
| ios-simulator | E4B | gpu | q05-code |  | ```python def is_palindrome(s):     return s.lower() == s.lower()[::-1] ``` | ```python def is_palindrome(s):     """     Checks if a string reads the same backwards, ignoring case.      Args:       |
| ios-simulator | E4B | gpu | q06-spanish | The library opens at nine in the morning. | ✓ Here are a few ways to translate "La biblioteca abre a las nueve de la mañana" to English, depending on the nuance you w | ✓ Here are a few ways to translate "La biblioteca abre a las nueve de la mañana," depending on the desired tone:  **Most C |
| ios-simulator | E4B | gpu | q07-json | {"city": "Lyon", "country": "France"} | ✓ ```json {   "city": "Lyon",   "country": "France" } ``` | ✓ ```json {   "city": "Lyon",   "country": "France" } ``` |
| ios-simulator | E4B | gpu | q08-summary |  | Volunteers repaired the lighthouse wall using lime mortar instead of cement to prevent the harder cement from cracking t | The volunteers used lime mortar to repair the lighthouse wall instead of cement to prevent the harder cement from cracki |
| ios-simulator | E4B | gpu | q09-list | 2, 3, 5, 7, 11 | ✓ 2, 3, 5, 7, 11 | ✓ 2, 3, 5, 7, 11 |
| ios-simulator | E4B | gpu | q10-science |  | Ice floats on water because it is less dense than liquid water. This is due to the unique molecular structure of water,  | Ice floats because when water freezes, its molecules arrange themselves into a crystalline structure that is less dense  |
| ios-simulator | E4B | gpu | q11-date | Thursday | ✓ Thursday | ✓ Thursday |
| ios-simulator | E4B | gpu | q12-instruction |  | Vast, blue, restless. | Vast, blue, restless |
| macos | E2B | cpu | q01-capital | Canberra | ✓ Canberra | ✓ Canberra |
| macos | E2B | cpu | q02-arithmetic | 1.80 | ✗ 10.00 | ✓ 1. **Find the cost of one pencil:**    3 pencils cost 45 cents.    Cost of 1 pencil = $45 / 3 = 15$ cents.  2. **Find th |
| macos | E2B | cpu | q03-reasoning | Carla | ✓ Carla | ✓ Carla |
| macos | E2B | cpu | q04-units | 10800 | ✓ 10800 | ✓ 10800 |
| macos | E2B | cpu | q05-code |  | ```python def is_palindrome(s):     """     Checks if a string reads the same backwards, ignoring case.      Args:       | ```python def is_palindrome(s):     return s.lower() == s[::-1].lower() ``` |
| macos | E2B | cpu | q06-spanish | The library opens at nine in the morning. | ✓ Here are a few ways to translate "La biblioteca abre a las nueve de la mañana," depending on the nuance you want:  **Mos | ✓ "The library opens at nine in the morning." |
| macos | E2B | cpu | q07-json | {"city": "Lyon", "country": "France"} | ✓ ```json {   "city": "Lyon",   "country": "France" } ``` | ✓ ```json {   "city": "Lyon",   "country": "France" } ``` |
| macos | E2B | cpu | q08-summary |  | Volunteers used lime mortar to repair the lighthouse wall instead of cement because cement is too hard and would cause t | The volunteers used lime mortar to repair the lighthouse wall instead of cement to prevent cracking, as cement is harder |
| macos | E2B | cpu | q09-list | 2, 3, 5, 7, 11 | ✓ 2, 3, 5, 7, 11 | ✓ 2, 3, 5, 7, 11 |
| macos | E2B | cpu | q10-science |  | Ice floats on water because it is less dense than liquid water. This difference in density causes the ice to occupy a la | Ice floats on water because, during the freezing process, water expands and becomes less dense. This less dense ice laye |
| macos | E2B | cpu | q11-date | Thursday | ✗ Wednesday | ✓ Thursday |
| macos | E2B | cpu | q12-instruction |  | Vast, deep, endless. | Vast, blue, deep. |
| macos | E2B | gpu | q01-capital | Canberra | ✓ Canberra | ✓ Canberra |
| macos | E2B | gpu | q02-arithmetic | 1.80 | ✗ 10.00 | ✓ 1. **Find the cost of one pencil:**    3 pencils cost 45 cents.    Cost of 1 pencil = $\frac{45 \text{ cents}}{3} = 15 \ |
| macos | E2B | gpu | q03-reasoning | Carla | ✓ Carla | ✓ Carla |
| macos | E2B | gpu | q04-units | 10800 | ✓ 10800 | ✓ 10800 |
| macos | E2B | gpu | q05-code |  | ```python def is_palindrome(s):     """     Checks if a string reads the same backwards, ignoring case.      Args:       | ```python def is_palindrome(s):     return s.lower() == s[::-1].lower() ``` |
| macos | E2B | gpu | q06-spanish | The library opens at nine in the morning. | ✓ Here are a few ways to translate "La biblioteca abre a las nueve de la mañana," depending on the desired nuance:  **Most | ✓ "The library opens at nine in the morning." |
| macos | E2B | gpu | q07-json | {"city": "Lyon", "country": "France"} | ✓ ```json {   "city": "Lyon",   "country": "France" } ``` | ✓ ```json {   "city": "Lyon",   "country": "France" } ``` |
| macos | E2B | gpu | q08-summary |  | Volunteers repaired the lighthouse wall using lime mortar instead of cement to prevent cracking caused by the cement bei | The volunteers used lime mortar to repair the lighthouse wall instead of cement to prevent cracking, as cement was harde |
| macos | E2B | gpu | q09-list | 2, 3, 5, 7, 11 | ✓ 2, 3, 5, 7, 11 | ✓ 2, 3, 5, 7, 11 |
| macos | E2B | gpu | q10-science |  | Ice floats on water because it is less dense than liquid water. This difference in density causes the ice to be buoyant, | Ice floats on water because, during the freezing process, water expands and becomes less dense. This less dense ice laye |
| macos | E2B | gpu | q11-date | Thursday | ✗ Wednesday | ✓ Thursday |
| macos | E2B | gpu | q12-instruction |  | Vast, deep, wild. | Vast, blue, deep. |
| macos | E4B | cpu | q01-capital | Canberra | ✓ Canberra | ✓ Canberra |
| macos | E4B | cpu | q02-arithmetic | 1.80 | ✗ 3.00 | ✗ 3.00 |
| macos | E4B | cpu | q03-reasoning | Carla | ✓ Carla | ✓ Carla |
| macos | E4B | cpu | q04-units | 10800 | ✓ 10800 | ✓ 10800 |
| macos | E4B | cpu | q05-code |  | ```python def is_palindrome(s):     return s.lower() == s.lower()[::-1] ``` | ```python def is_palindrome(s):     """     Checks if a string reads the same backwards, ignoring case.      Args:       |
| macos | E4B | cpu | q06-spanish | The library opens at nine in the morning. | ✓ Here are a few ways to translate "La biblioteca abre a las nueve de la mañana" into English, depending on the nuance you | ✓ Here are a few ways to translate "La biblioteca abre a las nueve de la mañana," depending on the desired tone:  **Most C |
| macos | E4B | cpu | q07-json | {"city": "Lyon", "country": "France"} | ✓ ```json {   "city": "Lyon",   "country": "France" } ``` | ✓ ```json {   "city": "Lyon",   "country": "France" } ``` |
| macos | E4B | cpu | q08-summary |  | Volunteers used lime mortar to repair the lighthouse wall instead of cement to prevent the harder cement from cracking t | The volunteers used lime mortar to repair the lighthouse wall instead of cement because the harder cement would risk cra |
| macos | E4B | cpu | q09-list | 2, 3, 5, 7, 11 | ✓ 2, 3, 5, 7, 11 | ✓ 2, 3, 5, 7, 11 |
| macos | E4B | cpu | q10-science |  | Ice floats on water because it is less dense than liquid water. This is due to the unique crystalline structure of ice,  | Ice floats because when water freezes, its molecules arrange themselves into a crystalline structure that is less dense  |
| macos | E4B | cpu | q11-date | Thursday | ✓ Thursday | ✓ Thursday |
| macos | E4B | cpu | q12-instruction |  | Vast, blue, restless. | Vast, blue, restless |
| macos | E4B | gpu | q01-capital | Canberra | ✓ Canberra | ✓ Canberra |
| macos | E4B | gpu | q02-arithmetic | 1.80 | ✗ 3.00 | ✗ 3.00 |
| macos | E4B | gpu | q03-reasoning | Carla | ✓ Carla | ✓ Carla |
| macos | E4B | gpu | q04-units | 10800 | ✓ 10800 | ✓ 10800 |
| macos | E4B | gpu | q05-code |  | ```python def is_palindrome(s):     return s.lower() == s.lower()[::-1] ``` | ```python def is_palindrome(s):     """     Checks if a string reads the same backwards, ignoring case.      Args:       |
| macos | E4B | gpu | q06-spanish | The library opens at nine in the morning. | ✓ Here are a few ways to translate "La biblioteca abre a las nueve de la mañana" into English, depending on the nuance you | ✓ Here are a few ways to translate "La biblioteca abre a las nueve de la mañana," depending on the desired tone:  **Most C |
| macos | E4B | gpu | q07-json | {"city": "Lyon", "country": "France"} | ✓ ```json {   "city": "Lyon",   "country": "France" } ``` | ✓ ```json {   "city": "Lyon",   "country": "France" } ``` |
| macos | E4B | gpu | q08-summary |  | Volunteers used lime mortar to repair the lighthouse wall instead of cement to prevent the harder cement from cracking t | The volunteers used lime mortar to repair the lighthouse wall instead of cement to prevent the harder cement from cracki |
| macos | E4B | gpu | q09-list | 2, 3, 5, 7, 11 | ✓ 2, 3, 5, 7, 11 | ✓ 2, 3, 5, 7, 11 |
| macos | E4B | gpu | q10-science |  | Ice floats on water because it is less dense than liquid water. This is due to the unique molecular structure of water,  | Ice floats because when water freezes, its molecules arrange themselves into a crystalline structure that is less dense  |
| macos | E4B | gpu | q11-date | Thursday | ✓ Thursday | ✓ Thursday |
| macos | E4B | gpu | q12-instruction |  | Vast, blue, restless. | Vast, blue, restless |

| platform | model | device | Google ✓ | ours ✓ |
|---|---|---|---|---|
| android-emulator | E2B | cpu | 6/8 | 7/8 |
| android-emulator | E2B | gpu | – | 8/8 |
| android-emulator | E4B | cpu | 7/8 | 7/8 |
| android-emulator | E4B | gpu | – | 7/8 |
| ios-simulator | E2B | cpu | 6/8 | 8/8 |
| ios-simulator | E2B | gpu | 6/8 | 8/8 |
| ios-simulator | E4B | cpu | 7/8 | 7/8 |
| ios-simulator | E4B | gpu | 7/8 | 7/8 |
| macos | E2B | cpu | 6/8 | 8/8 |
| macos | E2B | gpu | 6/8 | 8/8 |
| macos | E4B | cpu | 7/8 | 7/8 |
| macos | E4B | gpu | 7/8 | 7/8 |

## Tool calls (greedy)

Gemma 4 cases on both sides; Mobile Actions (model `MA`: FunctionGemma 270M Mobile Actions)
on ours only, since Google's Mobile Actions `.litertlm` is gated. ✓ name and every expected
argument right; ~ the right function, some argument different; ✗ wrong or no call.

| platform | model | device | case | expected | Google | ours |
|---|---|---|---|---|---|---|
| android-emulator | E2B | cpu | t01-weather | get_weather({"city": "Lisbon", "unit": "celsius"}) | ✓ get_weather({"city": "Lisbon", "unit": "celsius"}) | ✓ get_weather({"city": "Lisbon", "unit": "celsius"}) |
| android-emulator | E2B | cpu | t02-alarm | set_alarm({"time": "06:45", "label": "gym"}) | ✓ set_alarm({"label": "gym", "time": "06:45"}) | ✓ set_alarm({"label": "gym", "time": "06:45"}) |
| android-emulator | E2B | cpu | t03-currency | convert_currency({"amount": 250, "from_currency": "USD", "to_currency": "EUR"}) | ✓ convert_currency({"amount": 250, "from_currency": "USD", "to_currency": "EUR"}) | ✓ convert_currency({"amount": 250, "from_currency": "USD", "to_currency": "EUR"}) |
| android-emulator | E2B | cpu | t04-pick-one | send_message({"recipient": "Maria"}) | ✓ send_message({"recipient": "Maria", "text": "I'll be ten minutes late."}) | ✓ send_message({"recipient": "Maria", "text": "I'll be ten minutes late."}) |
| android-emulator | E2B | cpu | t05-no-tool | no call: 144 | ✓ text: 144 | ✓ text: 144 |
| android-emulator | E2B | cpu | t06-date | create_event({"title": "Dentist appointment", "date": "2026-12-22", "time": "15:00"}) | ✗ text: I need to know today's date to determine what "next Tuesday" | ~ create_event({"date": "2026-12-21", "time": "15:00", "title": "Dentist appointment"}) |
| android-emulator | E2B | gpu | t01-weather | get_weather({"city": "Lisbon", "unit": "celsius"}) | – | ✓ get_weather({"city": "Lisbon", "unit": "celsius"}) |
| android-emulator | E2B | gpu | t02-alarm | set_alarm({"time": "06:45", "label": "gym"}) | – | ✓ set_alarm({"label": "gym", "time": "06:45"}) |
| android-emulator | E2B | gpu | t03-currency | convert_currency({"amount": 250, "from_currency": "USD", "to_currency": "EUR"}) | – | ✓ convert_currency({"amount": 250, "from_currency": "USD", "to_currency": "EUR"}) |
| android-emulator | E2B | gpu | t04-pick-one | send_message({"recipient": "Maria"}) | – | ✓ send_message({"recipient": "Maria", "text": "I'll be ten minutes late."}) |
| android-emulator | E2B | gpu | t05-no-tool | no call: 144 | – | ✓ text: 144 |
| android-emulator | E2B | gpu | t06-date | create_event({"title": "Dentist appointment", "date": "2026-12-22", "time": "15:00"}) | – | ~ create_event({"date": "2026-12-21", "time": "15:00", "title": "Dentist appointment"}) |
| android-emulator | E4B | cpu | t01-weather | get_weather({"city": "Lisbon", "unit": "celsius"}) | ✓ get_weather({"city": "Lisbon", "unit": "celsius"}) | ✓ get_weather({"city": "Lisbon", "unit": "celsius"}) |
| android-emulator | E4B | cpu | t02-alarm | set_alarm({"time": "06:45", "label": "gym"}) | ✓ set_alarm({"label": "gym", "time": "06:45"}) | ✓ set_alarm({"label": "gym", "time": "06:45"}) |
| android-emulator | E4B | cpu | t03-currency | convert_currency({"amount": 250, "from_currency": "USD", "to_currency": "EUR"}) | ✓ convert_currency({"amount": 250, "from_currency": "USD", "to_currency": "EUR"}) | ✓ convert_currency({"amount": 250, "from_currency": "USD", "to_currency": "EUR"}) |
| android-emulator | E4B | cpu | t04-pick-one | send_message({"recipient": "Maria"}) | ✓ send_message({"recipient": "Maria", "text": "I'll be ten minutes late."}) | ✓ send_message({"recipient": "Maria", "text": "I'll be ten minutes late."}) |
| android-emulator | E4B | cpu | t05-no-tool | no call: 144 | ✓ text: 144 | ✓ text: 144 |
| android-emulator | E4B | cpu | t06-date | create_event({"title": "Dentist appointment", "date": "2026-12-22", "time": "15:00"}) | ✗ text: What is the date of next Tuesday? | ✗ text: What is the date for next Tuesday? |
| android-emulator | E4B | gpu | t01-weather | get_weather({"city": "Lisbon", "unit": "celsius"}) | – | ✓ get_weather({"city": "Lisbon", "unit": "celsius"}) |
| android-emulator | E4B | gpu | t02-alarm | set_alarm({"time": "06:45", "label": "gym"}) | – | ✓ set_alarm({"label": "gym", "time": "06:45"}) |
| android-emulator | E4B | gpu | t03-currency | convert_currency({"amount": 250, "from_currency": "USD", "to_currency": "EUR"}) | – | ✓ convert_currency({"amount": 250, "from_currency": "USD", "to_currency": "EUR"}) |
| android-emulator | E4B | gpu | t04-pick-one | send_message({"recipient": "Maria"}) | – | ✓ send_message({"recipient": "Maria", "text": "I'll be ten minutes late."}) |
| android-emulator | E4B | gpu | t05-no-tool | no call: 144 | – | ✓ text: 144 |
| android-emulator | E4B | gpu | t06-date | create_event({"title": "Dentist appointment", "date": "2026-12-22", "time": "15:00"}) | – | ✗ text: What is the date for next Tuesday? |
| android-emulator | MA | cpu | m01-flash-on | turnOnFlashlight({}) | – | ✓ turnOnFlashlight({}) |
| android-emulator | MA | cpu | m02-flash-off | turnOffFlashlight({}) | – | ✓ turnOffFlashlight({}) |
| android-emulator | MA | cpu | m03-contact | createContact({"firstName": "John", "lastName": "Smith", "phoneNumber": "555-0100", "email | – | ✓ createContact({"email": "john.smith@example.com", "firstName": "John", "lastName": "Smith", "phoneNumber": "55 |
| android-emulator | MA | cpu | m04-email | sendEmail({"to": "anna@example.com", "subject": "Lunch"}) | – | ✓ sendEmail({"body": "see you at noon", "subject": "Lunch", "to": "anna@example.com"}) |
| android-emulator | MA | cpu | m05-map | showLocationOnMap({"location": "Eiffel Tower"}) | – | ✓ showLocationOnMap({"location": "Eiffel Tower"}) |
| android-emulator | MA | cpu | m06-wifi | openWifiSettings({}) | – | ✓ openWifiSettings({}) |
| android-emulator | MA | cpu | m07-calendar | createCalendarEvent({"datetime": "2026-12-18T09:00:00", "title": "Team sync"}) | – | ~ createCalendarEvent({"datetime": "2026-12-18T09:00:00", "title": "Team sync tomorrow at 9am"}) |
| android-emulator | MA | cpu | m08-map-business | showLocationOnMap({"location": "pharmacy"}) | – | ~ showLocationOnMap({"location": "nearest pharmacy"}) |
| android-emulator | MA | gpu | m01-flash-on | turnOnFlashlight({}) | – | ✓ turnOnFlashlight({}) |
| android-emulator | MA | gpu | m02-flash-off | turnOffFlashlight({}) | – | ✓ turnOffFlashlight({}) |
| android-emulator | MA | gpu | m03-contact | createContact({"firstName": "John", "lastName": "Smith", "phoneNumber": "555-0100", "email | – | ✓ createContact({"email": "john.smith@example.com", "firstName": "John", "lastName": "Smith", "phoneNumber": "55 |
| android-emulator | MA | gpu | m04-email | sendEmail({"to": "anna@example.com", "subject": "Lunch"}) | – | ✓ sendEmail({"body": "see you at noon", "subject": "Lunch", "to": "anna@example.com"}) |
| android-emulator | MA | gpu | m05-map | showLocationOnMap({"location": "Eiffel Tower"}) | – | ✓ showLocationOnMap({"location": "Eiffel Tower"}) |
| android-emulator | MA | gpu | m06-wifi | openWifiSettings({}) | – | ✓ openWifiSettings({}) |
| android-emulator | MA | gpu | m07-calendar | createCalendarEvent({"datetime": "2026-12-18T09:00:00", "title": "Team sync"}) | – | ~ createCalendarEvent({"datetime": "2026-12-18T09:00:00", "title": "Team sync tomorrow at 9am"}) |
| android-emulator | MA | gpu | m08-map-business | showLocationOnMap({"location": "pharmacy"}) | – | ~ showLocationOnMap({"location": "nearest pharmacy"}) |
| ios-simulator | E2B | cpu | t01-weather | get_weather({"city": "Lisbon", "unit": "celsius"}) | ✓ get_weather({"city": "Lisbon", "unit": "celsius"}) | ✓ get_weather({"city": "Lisbon", "unit": "celsius"}) |
| ios-simulator | E2B | cpu | t02-alarm | set_alarm({"time": "06:45", "label": "gym"}) | ✓ set_alarm({"label": "gym", "time": "06:45"}) | ✓ set_alarm({"label": "gym", "time": "06:45"}) |
| ios-simulator | E2B | cpu | t03-currency | convert_currency({"amount": 250, "from_currency": "USD", "to_currency": "EUR"}) | ✓ convert_currency({"amount": 250, "from_currency": "USD", "to_currency": "EUR"}) | ✓ convert_currency({"amount": 250, "from_currency": "USD", "to_currency": "EUR"}) |
| ios-simulator | E2B | cpu | t04-pick-one | send_message({"recipient": "Maria"}) | ✓ send_message({"recipient": "Maria", "text": "I'll be ten minutes late."}) | ✓ send_message({"recipient": "Maria", "text": "I'll be ten minutes late."}) |
| ios-simulator | E2B | cpu | t05-no-tool | no call: 144 | ✓ text: 144 | ✓ text: 144 |
| ios-simulator | E2B | cpu | t06-date | create_event({"title": "Dentist appointment", "date": "2026-12-22", "time": "15:00"}) | ✗ text: I need to know today's date to determine what "next Tuesday" | ~ create_event({"date": "2026-12-21", "time": "15:00", "title": "Dentist appointment"}) |
| ios-simulator | E2B | gpu | t01-weather | get_weather({"city": "Lisbon", "unit": "celsius"}) | ✓ get_weather({"city": "Lisbon", "unit": "celsius"}) | ✓ get_weather({"city": "Lisbon", "unit": "celsius"}) |
| ios-simulator | E2B | gpu | t02-alarm | set_alarm({"time": "06:45", "label": "gym"}) | ✓ set_alarm({"label": "gym", "time": "06:45"}) | ✓ set_alarm({"label": "gym", "time": "06:45"}) |
| ios-simulator | E2B | gpu | t03-currency | convert_currency({"amount": 250, "from_currency": "USD", "to_currency": "EUR"}) | ✓ convert_currency({"amount": 250, "from_currency": "USD", "to_currency": "EUR"}) | ✓ convert_currency({"amount": 250, "from_currency": "USD", "to_currency": "EUR"}) |
| ios-simulator | E2B | gpu | t04-pick-one | send_message({"recipient": "Maria"}) | ✓ send_message({"recipient": "Maria", "text": "I'll be ten minutes late."}) | ✓ send_message({"recipient": "Maria", "text": "I'll be ten minutes late."}) |
| ios-simulator | E2B | gpu | t05-no-tool | no call: 144 | ✓ text: 144 | ✓ text: 144 |
| ios-simulator | E2B | gpu | t06-date | create_event({"title": "Dentist appointment", "date": "2026-12-22", "time": "15:00"}) | ✗ text: I need to know the date of "next Tuesday" to schedule the ap | ~ create_event({"date": "2026-12-21", "time": "15:00", "title": "Dentist appointment"}) |
| ios-simulator | E4B | cpu | t01-weather | get_weather({"city": "Lisbon", "unit": "celsius"}) | ✓ get_weather({"city": "Lisbon", "unit": "celsius"}) | ✓ get_weather({"city": "Lisbon", "unit": "celsius"}) |
| ios-simulator | E4B | cpu | t02-alarm | set_alarm({"time": "06:45", "label": "gym"}) | ✓ set_alarm({"label": "gym", "time": "06:45"}) | ✓ set_alarm({"label": "gym", "time": "06:45"}) |
| ios-simulator | E4B | cpu | t03-currency | convert_currency({"amount": 250, "from_currency": "USD", "to_currency": "EUR"}) | ✓ convert_currency({"amount": 250, "from_currency": "USD", "to_currency": "EUR"}) | ✓ convert_currency({"amount": 250, "from_currency": "USD", "to_currency": "EUR"}) |
| ios-simulator | E4B | cpu | t04-pick-one | send_message({"recipient": "Maria"}) | ✓ send_message({"recipient": "Maria", "text": "I'll be ten minutes late."}) | ✓ send_message({"recipient": "Maria", "text": "I'll be ten minutes late."}) |
| ios-simulator | E4B | cpu | t05-no-tool | no call: 144 | ✓ text: 144 | ✓ text: 144 |
| ios-simulator | E4B | cpu | t06-date | create_event({"title": "Dentist appointment", "date": "2026-12-22", "time": "15:00"}) | ✗ text: What is the date of next Tuesday? | ✗ text: What is the date for next Tuesday? |
| ios-simulator | E4B | gpu | t01-weather | get_weather({"city": "Lisbon", "unit": "celsius"}) | ✓ get_weather({"city": "Lisbon", "unit": "celsius"}) | ✓ get_weather({"city": "Lisbon", "unit": "celsius"}) |
| ios-simulator | E4B | gpu | t02-alarm | set_alarm({"time": "06:45", "label": "gym"}) | ✓ set_alarm({"label": "gym", "time": "06:45"}) | ✓ set_alarm({"label": "gym", "time": "06:45"}) |
| ios-simulator | E4B | gpu | t03-currency | convert_currency({"amount": 250, "from_currency": "USD", "to_currency": "EUR"}) | ✓ convert_currency({"amount": 250, "from_currency": "USD", "to_currency": "EUR"}) | ✓ convert_currency({"amount": 250, "from_currency": "USD", "to_currency": "EUR"}) |
| ios-simulator | E4B | gpu | t04-pick-one | send_message({"recipient": "Maria"}) | ✓ send_message({"recipient": "Maria", "text": "I'll be ten minutes late."}) | ✓ send_message({"recipient": "Maria", "text": "I'll be ten minutes late."}) |
| ios-simulator | E4B | gpu | t05-no-tool | no call: 144 | ✓ text: 144 | ✓ text: 144 |
| ios-simulator | E4B | gpu | t06-date | create_event({"title": "Dentist appointment", "date": "2026-12-22", "time": "15:00"}) | ✗ text: What is the date of next Tuesday? | ✗ text: What is the date for next Tuesday? |
| ios-simulator | MA | cpu | m01-flash-on | turnOnFlashlight({}) | – | ✓ turnOnFlashlight({}) |
| ios-simulator | MA | cpu | m02-flash-off | turnOffFlashlight({}) | – | ✓ turnOffFlashlight({}) |
| ios-simulator | MA | cpu | m03-contact | createContact({"firstName": "John", "lastName": "Smith", "phoneNumber": "555-0100", "email | – | ✓ createContact({"email": "john.smith@example.com", "firstName": "John", "lastName": "Smith", "phoneNumber": "55 |
| ios-simulator | MA | cpu | m04-email | sendEmail({"to": "anna@example.com", "subject": "Lunch"}) | – | ✓ sendEmail({"body": "see you at noon", "subject": "Lunch", "to": "anna@example.com"}) |
| ios-simulator | MA | cpu | m05-map | showLocationOnMap({"location": "Eiffel Tower"}) | – | ✓ showLocationOnMap({"location": "Eiffel Tower"}) |
| ios-simulator | MA | cpu | m06-wifi | openWifiSettings({}) | – | ✓ openWifiSettings({}) |
| ios-simulator | MA | cpu | m07-calendar | createCalendarEvent({"datetime": "2026-12-18T09:00:00", "title": "Team sync"}) | – | ~ createCalendarEvent({"datetime": "2026-12-18T09:00:00", "title": "Team sync tomorrow at 9am"}) |
| ios-simulator | MA | cpu | m08-map-business | showLocationOnMap({"location": "pharmacy"}) | – | ~ showLocationOnMap({"location": "nearest pharmacy"}) |
| ios-simulator | MA | gpu | m01-flash-on | turnOnFlashlight({}) | – | ✓ turnOnFlashlight({}) |
| ios-simulator | MA | gpu | m02-flash-off | turnOffFlashlight({}) | – | ✓ turnOffFlashlight({}) |
| ios-simulator | MA | gpu | m03-contact | createContact({"firstName": "John", "lastName": "Smith", "phoneNumber": "555-0100", "email | – | ✓ createContact({"email": "john.smith@example.com", "firstName": "John", "lastName": "Smith", "phoneNumber": "55 |
| ios-simulator | MA | gpu | m04-email | sendEmail({"to": "anna@example.com", "subject": "Lunch"}) | – | ✓ sendEmail({"body": "see you at noon", "subject": "Lunch", "to": "anna@example.com"}) |
| ios-simulator | MA | gpu | m05-map | showLocationOnMap({"location": "Eiffel Tower"}) | – | ✓ showLocationOnMap({"location": "Eiffel Tower"}) |
| ios-simulator | MA | gpu | m06-wifi | openWifiSettings({}) | – | ✓ openWifiSettings({}) |
| ios-simulator | MA | gpu | m07-calendar | createCalendarEvent({"datetime": "2026-12-18T09:00:00", "title": "Team sync"}) | – | ~ createCalendarEvent({"datetime": "2026-12-18T09:00:00", "title": "Team sync tomorrow at 9am"}) |
| ios-simulator | MA | gpu | m08-map-business | showLocationOnMap({"location": "pharmacy"}) | – | ~ showLocationOnMap({"location": "nearest pharmacy"}) |
| macos | E2B | cpu | t01-weather | get_weather({"city": "Lisbon", "unit": "celsius"}) | ✓ get_weather({"city": "Lisbon", "unit": "celsius"}) | ✓ get_weather({"city": "Lisbon", "unit": "celsius"}) |
| macos | E2B | cpu | t02-alarm | set_alarm({"time": "06:45", "label": "gym"}) | ✓ set_alarm({"label": "gym", "time": "06:45"}) | ✓ set_alarm({"label": "gym", "time": "06:45"}) |
| macos | E2B | cpu | t03-currency | convert_currency({"amount": 250, "from_currency": "USD", "to_currency": "EUR"}) | ✓ convert_currency({"amount": 250, "from_currency": "USD", "to_currency": "EUR"}) | ✓ convert_currency({"amount": 250, "from_currency": "USD", "to_currency": "EUR"}) |
| macos | E2B | cpu | t04-pick-one | send_message({"recipient": "Maria"}) | ✓ send_message({"recipient": "Maria", "text": "I'll be ten minutes late."}) | ✓ send_message({"recipient": "Maria", "text": "I'll be ten minutes late."}) |
| macos | E2B | cpu | t05-no-tool | no call: 144 | ✓ text: 144 | ✓ text: 144 |
| macos | E2B | cpu | t06-date | create_event({"title": "Dentist appointment", "date": "2026-12-22", "time": "15:00"}) | ✗ text: I need to know today's date to determine what "next Tuesday" | ~ create_event({"date": "2026-12-21", "time": "15:00", "title": "Dentist appointment"}) |
| macos | E2B | gpu | t01-weather | get_weather({"city": "Lisbon", "unit": "celsius"}) | ✓ get_weather({"city": "Lisbon", "unit": "celsius"}) | ✓ get_weather({"city": "Lisbon", "unit": "celsius"}) |
| macos | E2B | gpu | t02-alarm | set_alarm({"time": "06:45", "label": "gym"}) | ✓ set_alarm({"label": "gym", "time": "06:45"}) | ✓ set_alarm({"label": "gym", "time": "06:45"}) |
| macos | E2B | gpu | t03-currency | convert_currency({"amount": 250, "from_currency": "USD", "to_currency": "EUR"}) | ✓ convert_currency({"amount": 250, "from_currency": "USD", "to_currency": "EUR"}) | ✓ convert_currency({"amount": 250, "from_currency": "USD", "to_currency": "EUR"}) |
| macos | E2B | gpu | t04-pick-one | send_message({"recipient": "Maria"}) | ✓ send_message({"recipient": "Maria", "text": "I'll be ten minutes late."}) | ✓ send_message({"recipient": "Maria", "text": "I'll be ten minutes late."}) |
| macos | E2B | gpu | t05-no-tool | no call: 144 | ✓ text: 144 | ✓ text: 144 |
| macos | E2B | gpu | t06-date | create_event({"title": "Dentist appointment", "date": "2026-12-22", "time": "15:00"}) | ✗ text: I need a specific date for "next Tuesday" to add the appoint | ~ create_event({"date": "2026-12-21", "time": "15:00", "title": "Dentist appointment"}) |
| macos | E4B | cpu | t01-weather | get_weather({"city": "Lisbon", "unit": "celsius"}) | ✓ get_weather({"city": "Lisbon", "unit": "celsius"}) | ✓ get_weather({"city": "Lisbon", "unit": "celsius"}) |
| macos | E4B | cpu | t02-alarm | set_alarm({"time": "06:45", "label": "gym"}) | ✓ set_alarm({"label": "gym", "time": "06:45"}) | ✓ set_alarm({"label": "gym", "time": "06:45"}) |
| macos | E4B | cpu | t03-currency | convert_currency({"amount": 250, "from_currency": "USD", "to_currency": "EUR"}) | ✓ convert_currency({"amount": 250, "from_currency": "USD", "to_currency": "EUR"}) | ✓ convert_currency({"amount": 250, "from_currency": "USD", "to_currency": "EUR"}) |
| macos | E4B | cpu | t04-pick-one | send_message({"recipient": "Maria"}) | ✓ send_message({"recipient": "Maria", "text": "I'll be ten minutes late."}) | ✓ send_message({"recipient": "Maria", "text": "I'll be ten minutes late."}) |
| macos | E4B | cpu | t05-no-tool | no call: 144 | ✓ text: 144 | ✓ text: 144 |
| macos | E4B | cpu | t06-date | create_event({"title": "Dentist appointment", "date": "2026-12-22", "time": "15:00"}) | ✗ text: What is the date of next Tuesday? | ✗ text: What is the date for next Tuesday? |
| macos | E4B | gpu | t01-weather | get_weather({"city": "Lisbon", "unit": "celsius"}) | ✓ get_weather({"city": "Lisbon", "unit": "celsius"}) | ✓ get_weather({"city": "Lisbon", "unit": "celsius"}) |
| macos | E4B | gpu | t02-alarm | set_alarm({"time": "06:45", "label": "gym"}) | ✓ set_alarm({"label": "gym", "time": "06:45"}) | ✓ set_alarm({"label": "gym", "time": "06:45"}) |
| macos | E4B | gpu | t03-currency | convert_currency({"amount": 250, "from_currency": "USD", "to_currency": "EUR"}) | ✓ convert_currency({"amount": 250, "from_currency": "USD", "to_currency": "EUR"}) | ✓ convert_currency({"amount": 250, "from_currency": "USD", "to_currency": "EUR"}) |
| macos | E4B | gpu | t04-pick-one | send_message({"recipient": "Maria"}) | ✓ send_message({"recipient": "Maria", "text": "I'll be ten minutes late."}) | ✓ send_message({"recipient": "Maria", "text": "I'll be ten minutes late."}) |
| macos | E4B | gpu | t05-no-tool | no call: 144 | ✓ text: 144 | ✓ text: 144 |
| macos | E4B | gpu | t06-date | create_event({"title": "Dentist appointment", "date": "2026-12-22", "time": "15:00"}) | ✗ text: What is the date of next Tuesday? | ✗ text: What is the date for next Tuesday? |
| macos | MA | cpu | m01-flash-on | turnOnFlashlight({}) | – | ✓ turnOnFlashlight({}) |
| macos | MA | cpu | m02-flash-off | turnOffFlashlight({}) | – | ✓ turnOffFlashlight({}) |
| macos | MA | cpu | m03-contact | createContact({"firstName": "John", "lastName": "Smith", "phoneNumber": "555-0100", "email | – | ✓ createContact({"email": "john.smith@example.com", "firstName": "John", "lastName": "Smith", "phoneNumber": "55 |
| macos | MA | cpu | m04-email | sendEmail({"to": "anna@example.com", "subject": "Lunch"}) | – | ✓ sendEmail({"body": "see you at noon", "subject": "Lunch", "to": "anna@example.com"}) |
| macos | MA | cpu | m05-map | showLocationOnMap({"location": "Eiffel Tower"}) | – | ✓ showLocationOnMap({"location": "Eiffel Tower"}) |
| macos | MA | cpu | m06-wifi | openWifiSettings({}) | – | ✓ openWifiSettings({}) |
| macos | MA | cpu | m07-calendar | createCalendarEvent({"datetime": "2026-12-18T09:00:00", "title": "Team sync"}) | – | ~ createCalendarEvent({"datetime": "2026-12-18T09:00:00", "title": "Team sync tomorrow at 9am"}) |
| macos | MA | cpu | m08-map-business | showLocationOnMap({"location": "pharmacy"}) | – | ~ showLocationOnMap({"location": "nearest pharmacy"}) |
| macos | MA | gpu | m01-flash-on | turnOnFlashlight({}) | – | ✓ turnOnFlashlight({}) |
| macos | MA | gpu | m02-flash-off | turnOffFlashlight({}) | – | ✓ turnOffFlashlight({}) |
| macos | MA | gpu | m03-contact | createContact({"firstName": "John", "lastName": "Smith", "phoneNumber": "555-0100", "email | – | ✓ createContact({"email": "john.smith@example.com", "firstName": "John", "lastName": "Smith", "phoneNumber": "55 |
| macos | MA | gpu | m04-email | sendEmail({"to": "anna@example.com", "subject": "Lunch"}) | – | ✓ sendEmail({"body": "see you at noon", "subject": "Lunch", "to": "anna@example.com"}) |
| macos | MA | gpu | m05-map | showLocationOnMap({"location": "Eiffel Tower"}) | – | ✓ showLocationOnMap({"location": "Eiffel Tower"}) |
| macos | MA | gpu | m06-wifi | openWifiSettings({}) | – | ✓ openWifiSettings({}) |
| macos | MA | gpu | m07-calendar | createCalendarEvent({"datetime": "2026-12-18T09:00:00", "title": "Team sync"}) | – | ~ createCalendarEvent({"datetime": "2026-12-18T09:00:00", "title": "Team sync tomorrow at 9am"}) |
| macos | MA | gpu | m08-map-business | showLocationOnMap({"location": "pharmacy"}) | – | ~ showLocationOnMap({"location": "nearest pharmacy"}) |

| platform | model | device | Google ✓ / right function | ours ✓ / right function |
|---|---|---|---|---|
| android-emulator | E2B | cpu | 5 / 5 of 6 | 5 / 6 of 6 |
| android-emulator | E2B | gpu | – | 5 / 6 of 6 |
| android-emulator | E4B | cpu | 5 / 5 of 6 | 5 / 5 of 6 |
| android-emulator | E4B | gpu | – | 5 / 5 of 6 |
| android-emulator | MA | cpu | – | 6 / 8 of 8 |
| android-emulator | MA | gpu | – | 6 / 8 of 8 |
| ios-simulator | E2B | cpu | 5 / 5 of 6 | 5 / 6 of 6 |
| ios-simulator | E2B | gpu | 5 / 5 of 6 | 5 / 6 of 6 |
| ios-simulator | E4B | cpu | 5 / 5 of 6 | 5 / 5 of 6 |
| ios-simulator | E4B | gpu | 5 / 5 of 6 | 5 / 5 of 6 |
| ios-simulator | MA | cpu | – | 6 / 8 of 8 |
| ios-simulator | MA | gpu | – | 6 / 8 of 8 |
| macos | E2B | cpu | 5 / 5 of 6 | 5 / 6 of 6 |
| macos | E2B | gpu | 5 / 5 of 6 | 5 / 6 of 6 |
| macos | E4B | cpu | 5 / 5 of 6 | 5 / 5 of 6 |
| macos | E4B | gpu | 5 / 5 of 6 | 5 / 5 of 6 |
| macos | MA | cpu | – | 6 / 8 of 8 |
| macos | MA | gpu | – | 6 / 8 of 8 |

## First image and first sound turn

The first turn with an image (and the first with a sound) in a process, before the cases
below: it includes preparing the vision (audio) tower or encoder, which both runtimes do on
first use. Whole turn, wall clock, seconds; ours also gives the tower's own time.

| platform | model | device | first | Google s | ours s | ours tower ms |
|---|---|---|---|---|---|---|
| android-emulator | E2B | cpu | audio | 0.68 | 0.85 | 566 |
| android-emulator | E2B | cpu | image | 3.05 | 1.91 | 1584 |
| android-emulator | E2B | gpu | audio | – | 1.10 | 595 |
| android-emulator | E2B | gpu | image | – | 1.73 | 1225 |
| android-emulator | E4B | cpu | audio | 1.37 | 1.38 | 664 |
| android-emulator | E4B | cpu | image | 4.63 | 2.91 | 1794 |
| android-emulator | E4B | gpu | audio | – | 2.16 | 1013 |
| android-emulator | E4B | gpu | image | – | 3.02 | 1367 |
| ios-simulator | E2B | cpu | audio | 0.72 | 0.33 | 100 |
| ios-simulator | E2B | cpu | image | 1.46 | 2.03 | 1663 |
| ios-simulator | E2B | gpu | audio | 0.71 | 0.41 | 105 |
| ios-simulator | E2B | gpu | image | 0.66 | 0.42 | 265 |
| ios-simulator | E4B | cpu | audio | 1.39 | 1.03 | 443 |
| ios-simulator | E4B | cpu | image | 2.59 | 2.91 | 1696 |
| ios-simulator | E4B | gpu | audio | 1.29 | 0.65 | 113 |
| ios-simulator | E4B | gpu | image | 1.17 | 0.64 | 251 |
| macos | E2B | cpu | audio | 0.72 | 0.35 | 107 |
| macos | E2B | cpu | image | 1.44 | 1.89 | 1532 |
| macos | E2B | gpu | audio | 0.29 | 0.23 | 95 |
| macos | E2B | gpu | image | 0.58 | 0.22 | 141 |
| macos | E4B | cpu | audio | 1.38 | 1.19 | 518 |
| macos | E4B | cpu | image | 2.30 | 3.01 | 1818 |
| macos | E4B | gpu | audio | 0.45 | 0.34 | 100 |
| macos | E4B | gpu | image | 0.69 | 0.33 | 140 |

## Image and audio questions (greedy)

Images: 384x384 PNGs drawn by `prompts/media/make_media.py`; audio: 16 kHz WAVs spoken by
macOS `say`. ✓ the answer matches the case's pattern; s: the whole turn (encode, prefill, decode)
on the wall clock, with the towers already prepared. ✗ with a message: the turn failed.

| platform | model | device | case | Google | ours |
|---|---|---|---|---|---|
| android-emulator | E2B | cpu | a01-transcribe | ✓ 0.67 s: The meeting has been moved to Thursday at 3:00. | ✓ 0.33 s: The meeting has been moved to Thursday at three o'clock. |
| android-emulator | E2B | cpu | a02-items | ✓ 0.48 s: Milk, eggs, bread | ✓ 0.23 s: milk, eggs, bread |
| android-emulator | E2B | cpu | i01-shape | ✓ 2.84 s: A red circle. | ✓ 1.76 s: Red circle. |
| android-emulator | E2B | cpu | i02-count | ✓ 2.78 s: 3 | ✓ 1.67 s: 3 |
| android-emulator | E2B | cpu | i03-stripes | ✓ 3.42 s: The colors of the stripes, from top to bottom, are:  1. **Green** 2. **White** 3. **Red** | ✓ 2.14 s: The colors of the three horizontal stripes, from top to bottom, are:  1. **Green** 2. **Wh |
| android-emulator | E2B | gpu | a01-transcribe | – | ✓ 0.54 s: The meeting has been moved to Thursday at three o'clock. |
| android-emulator | E2B | gpu | a02-items | – | ✓ 0.41 s: milk, eggs, bread |
| android-emulator | E2B | gpu | i01-shape | – | ✓ 1.43 s: Red circle. |
| android-emulator | E2B | gpu | i02-count | – | ✓ 1.37 s: 3 |
| android-emulator | E2B | gpu | i03-stripes | – | ✓ 2.14 s: The colors of the three horizontal stripes, from top to bottom, are:  1. **Green** 2. **Wh |
| android-emulator | E4B | cpu | a01-transcribe | ✓ 1.41 s: The meeting has been moved to Thursday at 3:00. | ✓ 0.76 s: The meeting has been moved to Thursday at 3:00. |
| android-emulator | E4B | cpu | a02-items | ✓ 1.03 s: milk, eggs, bread | ✓ 0.58 s: Milk, eggs, bread |
| android-emulator | E4B | cpu | i01-shape | ✓ 4.67 s: A red circle. | ✓ 2.65 s: Circle, red |
| android-emulator | E4B | cpu | i02-count | ✓ 4.31 s: 3 | ✓ 2.56 s: 3 |
| android-emulator | E4B | cpu | i03-stripes | ✓ 5.34 s: The colors of the three horizontal stripes, from top to bottom, are:  1. **Green** 2. **Wh | ✓ 3.58 s: The colors of the three horizontal stripes, from top to bottom, are:  1. **Green** 2. **Wh |
| android-emulator | E4B | gpu | a01-transcribe | – | ✓ 1.12 s: The meeting has been moved to Thursday at 3:00. |
| android-emulator | E4B | gpu | a02-items | – | ✓ 0.87 s: Milk, eggs, bread |
| android-emulator | E4B | gpu | i01-shape | – | ✓ 2.57 s: A red circle. |
| android-emulator | E4B | gpu | i02-count | – | ✓ 2.43 s: 3 |
| android-emulator | E4B | gpu | i03-stripes | – | ✓ 3.52 s: The colors of the three horizontal stripes, from top to bottom, are:  1. **Green** 2. **Wh |
| ios-simulator | E2B | cpu | a01-transcribe | ✓ 0.71 s: The meeting has been moved to Thursday at 3:00. | ✓ 0.28 s: The meeting has been moved to Thursday at three o'clock. |
| ios-simulator | E2B | cpu | a02-items | ✓ 0.47 s: Milk, eggs, bread | ✓ 0.20 s: milk, eggs, bread |
| ios-simulator | E2B | cpu | i01-shape | ✓ 1.32 s: A red circle. | ✓ 1.88 s: Red circle. |
| ios-simulator | E2B | cpu | i02-count | ✓ 1.22 s: 3 | ✓ 1.80 s: 3 |
| ios-simulator | E2B | cpu | i03-stripes | ✓ 2.08 s: The colors of the stripes, from top to bottom, are:  1. **Green** 2. **White** 3. **Red** | ✓ 2.14 s: The colors of the three horizontal stripes, from top to bottom, are:  1. **Green** 2. **Wh |
| ios-simulator | E2B | gpu | a01-transcribe | ✓ 0.69 s: The meeting has been moved to Thursday at 3:00. | ✓ 0.35 s: The meeting has been moved to Thursday at three o'clock. |
| ios-simulator | E2B | gpu | a02-items | ✓ 0.37 s: Milk, eggs, bread | ✓ 0.17 s: milk, eggs, bread |
| ios-simulator | E2B | gpu | i01-shape | ✓ 0.62 s: A red circle. | ✓ 0.33 s: Red circle. |
| ios-simulator | E2B | gpu | i02-count | ✓ 0.50 s: 3 | ✓ 0.28 s: 3 |
| ios-simulator | E2B | gpu | i03-stripes | ✓ 1.58 s: The colors of the stripes, from top to bottom, are:  1. **Green** 2. **White** 3. **Red** | ✓ 0.93 s: The colors of the three horizontal stripes, from top to bottom, are:  1. **Green** 2. **Wh |
| ios-simulator | E4B | cpu | a01-transcribe | ✓ 1.37 s: The meeting has been moved to Thursday at 3:00. | ✓ 0.64 s: The meeting has been moved to Thursday at 3:00. |
| ios-simulator | E4B | cpu | a02-items | ✓ 0.84 s: Milk, eggs, bread | ✓ 0.50 s: Milk, eggs, bread |
| ios-simulator | E4B | cpu | i01-shape | ✓ 1.98 s: A red circle. | ✓ 2.69 s: A red circle. |
| ios-simulator | E4B | cpu | i02-count | ✓ 1.76 s: 3 | ✓ 2.54 s: 3 |
| ios-simulator | E4B | cpu | i03-stripes | ✓ 3.78 s: The colors of the three horizontal stripes, from top to bottom, are:  1. **Green** 2. **Wh | ✓ 3.16 s: The colors of the three horizontal stripes, from top to bottom, are:  1. **Green** 2. **Wh |
| ios-simulator | E4B | gpu | a01-transcribe | ✓ 1.29 s: The meeting has been moved to Thursday at 3:00. | ✓ 0.62 s: The meeting has been moved to Thursday at 3:00. |
| ios-simulator | E4B | gpu | a02-items | ✓ 0.68 s: milk, eggs, bread | ✓ 0.30 s: Milk, eggs, bread |
| ios-simulator | E4B | gpu | i01-shape | ✓ 1.13 s: A red circle. | ✓ 0.55 s: A red circle. |
| ios-simulator | E4B | gpu | i02-count | ✓ 0.92 s: 3 | ✓ 0.46 s: 3 |
| ios-simulator | E4B | gpu | i03-stripes | ✓ 3.03 s: The colors of the three horizontal stripes, from top to bottom, are:  1. **Green** 2. **Wh | ✓ 1.49 s: The colors of the three horizontal stripes, from top to bottom, are:  1. **Green** 2. **Wh |
| macos | E2B | cpu | a01-transcribe | ✓ 0.74 s: The meeting has been moved to Thursday at 3:00. | ✓ 0.29 s: The meeting has been moved to Thursday at three o'clock. |
| macos | E2B | cpu | a02-items | ✓ 0.47 s: Milk, eggs, bread | ✓ 0.21 s: milk, eggs, bread |
| macos | E2B | cpu | i01-shape | ✓ 1.36 s: A red circle. | ✓ 1.82 s: Red circle. |
| macos | E2B | cpu | i02-count | ✓ 1.24 s: 3 | ✓ 1.78 s: 3 |
| macos | E2B | cpu | i03-stripes | ✓ 2.11 s: The colors of the stripes, from top to bottom, are:  1. **Green** 2. **White** 3. **Red** | ✓ 2.15 s: The colors of the three horizontal stripes, from top to bottom, are:  1. **Green** 2. **Wh |
| macos | E2B | gpu | a01-transcribe | ✓ 0.26 s: The meeting has been moved to Thursday at 3:00. | ✓ 0.18 s: The meeting has been moved to Thursday at three o'clock. |
| macos | E2B | gpu | a02-items | ✓ 0.20 s: Milk, eggs, bread | ✓ 0.11 s: milk, eggs, bread |
| macos | E2B | gpu | i01-shape | ✓ 0.35 s: A red circle. | ✓ 0.18 s: Red circle. |
| macos | E2B | gpu | i02-count | ✓ 0.33 s: 3 | ✓ 0.16 s: 3 |
| macos | E2B | gpu | i03-stripes | ✓ 0.57 s: The colors of the stripes, from top to bottom, are:  1. **Green** 2. **White** 3. **Red** | ✓ 0.44 s: The colors of the three horizontal stripes, from top to bottom, are:  1. **Green** 2. **Wh |
| macos | E4B | cpu | a01-transcribe | ✓ 1.41 s: The meeting has been moved to Thursday at 3:00. | ✓ 0.86 s: The meeting has been moved to Thursday at 3:00. |
| macos | E4B | cpu | a02-items | ✓ 0.86 s: Milk, eggs, bread | ✓ 0.67 s: Milk, eggs, bread |
| macos | E4B | cpu | i01-shape | ✓ 1.92 s: A red circle. | ✓ 2.58 s: A red circle. |
| macos | E4B | cpu | i02-count | ✓ 1.74 s: 3 | ✓ 2.52 s: 3 |
| macos | E4B | cpu | i03-stripes | ✓ 3.75 s: The colors of the three horizontal stripes, from top to bottom, are:  1. **Green** 2. **Wh | ✓ 3.64 s: The colors of the three horizontal stripes, from top to bottom, are:  1. **Green** 2. **Wh |
| macos | E4B | gpu | a01-transcribe | ✓ 0.44 s: The meeting has been moved to Thursday at 3:00. | ✓ 0.31 s: The meeting has been moved to Thursday at 3:00. |
| macos | E4B | gpu | a02-items | ✓ 0.32 s: milk, eggs, bread | ✓ 0.16 s: Milk, eggs, bread |
| macos | E4B | gpu | i01-shape | ✓ 0.61 s: A red circle. | ✓ 0.28 s: A red circle. |
| macos | E4B | gpu | i02-count | ✓ 0.57 s: 3 | ✓ 0.23 s: 3 |
| macos | E4B | gpu | i03-stripes | ✓ 1.02 s: The colors of the three horizontal stripes, from top to bottom, are:  1. **Green** 2. **Wh | ✓ 0.69 s: The colors of the three horizontal stripes, from top to bottom, are:  1. **Green** 2. **Wh |

Median whole-turn time of the warm turns, seconds, image cases and sound cases apart.

| platform | model | device | Google ✓ | ours ✓ | image s | sound s |
|---|---|---|---|---|---|---|
| android-emulator | E2B | cpu | 5/5 | 5/5 | 2.84 \| 1.76 | 0.57 \| 0.28 |
| android-emulator | E2B | gpu | – | 5/5 | – \| 1.43 | – \| 0.48 |
| android-emulator | E4B | cpu | 5/5 | 5/5 | 4.67 \| 2.65 | 1.22 \| 0.67 |
| android-emulator | E4B | gpu | – | 5/5 | – \| 2.57 | – \| 1.00 |
| ios-simulator | E2B | cpu | 5/5 | 5/5 | 1.32 \| 1.88 | 0.59 \| 0.24 |
| ios-simulator | E2B | gpu | 5/5 | 5/5 | 0.62 \| 0.33 | 0.53 \| 0.26 |
| ios-simulator | E4B | cpu | 5/5 | 5/5 | 1.98 \| 2.69 | 1.11 \| 0.57 |
| ios-simulator | E4B | gpu | 5/5 | 5/5 | 1.13 \| 0.55 | 0.98 \| 0.46 |
| macos | E2B | cpu | 5/5 | 5/5 | 1.36 \| 1.82 | 0.61 \| 0.25 |
| macos | E2B | gpu | 5/5 | 5/5 | 0.35 \| 0.18 | 0.23 \| 0.14 |
| macos | E4B | cpu | 5/5 | 5/5 | 1.92 \| 2.58 | 1.13 \| 0.76 |
| macos | E4B | gpu | 5/5 | 5/5 | 0.61 \| 0.28 | 0.38 \| 0.23 |

## Host load per block

Highest 1-minute load average and highest CPU of other programs (%, summed; not the
harnesses, the emulator, the simulator or the apps under test), taken before and after every
entry of the block. The load average includes the benchmark's own threads. Other jobs:
builds, tests or JVMs outside the benchmark seen at 50 % CPU or more at one of those moments.
A busy GPU does not show here.

| side | platform | model | device | entries | max load (1 min) | max others' CPU % | other jobs |
|---|---|---|---|---|---|---|---|
| google | android-emulator | E2B | cpu | 12 | 16.7 | 754 | – |
| google | android-emulator | E2B | gpu | 2 | 13.2 | 664 | – |
| google | android-emulator | E4B | cpu | 12 | 18.0 | 970 | idf_tools.py |
| google | android-emulator | E4B | gpu | 2 | 18.0 | 755 | – |
| google | ios-simulator | E2B | cpu | 10 | 10.2 | 404 | – |
| google | ios-simulator | E2B | gpu | 10 | 8.2 | 535 | – |
| google | ios-simulator | E4B | cpu | 10 | 8.5 | 507 | – |
| google | ios-simulator | E4B | gpu | 10 | 9.0 | 273 | – |
| google | macos | E2B | cpu | 10 | 9.5 | 235 | – |
| google | macos | E2B | gpu | 10 | 9.5 | 487 | rustc |
| google | macos | E4B | cpu | 10 | 13.0 | 308 | clang, rustc |
| google | macos | E4B | gpu | 10 | 7.8 | 410 | cc1plus, idf.py, rustc |
| ours | android-emulator | E2B | cpu | 9 | 9.3 | 571 | cc1plus, java, ldgen.py |
| ours | android-emulator | E2B | gpu | 8 | 8.7 | 261 | – |
| ours | android-emulator | E4B | cpu | 9 | 12.9 | 565 | cc1plus, rustc |
| ours | android-emulator | E4B | gpu | 8 | 11.8 | 420 | ld, rustc |
| ours | android-emulator | MA | cpu | 2 | 4.8 | 129 | – |
| ours | android-emulator | MA | gpu | 1 | 6.4 | 102 | – |
| ours | ios-simulator | E2B | cpu | 9 | 10.0 | 578 | rustc |
| ours | ios-simulator | E2B | gpu | 8 | 9.9 | 452 | – |
| ours | ios-simulator | E4B | cpu | 9 | 10.7 | 378 | – |
| ours | ios-simulator | E4B | gpu | 8 | 10.7 | 639 | – |
| ours | ios-simulator | MA | cpu | 2 | 8.0 | 378 | – |
| ours | ios-simulator | MA | gpu | 1 | 8.0 | 250 | – |
| ours | macos | E2B | cpu | 9 | 10.5 | 250 | – |
| ours | macos | E2B | gpu | 8 | 10.5 | 438 | java, ldgen.py, rustc |
| ours | macos | E4B | cpu | 9 | 12.4 | 754 | rustc |
| ours | macos | E4B | gpu | 8 | 11.5 | 597 | rustc |
| ours | macos | MA | cpu | 2 | 9.7 | 308 | cmake |
| ours | macos | MA | gpu | 1 | 8.8 | 243 | – |

## Every row

| side | platform | model | backend | kind | prompt tok | load s | TTFT s | prefill tok/s | decode tok/s | peak RSS GiB | status |
|---|---|---|---|---|---|---|---|---|---|---|---|
| google | android-emulator | E4B | cpu | cold_load | 128 | 6.67 | 1.75 | 85.5 | 28.3 | 2.85 | ok |
| google | android-emulator | E4B | cpu | prompt | 128 | 0.31 | 1.43 | 101.1 | 27.2 | 2.85 | ok |
| google | android-emulator | E4B | cpu | prompt | 512 | 0.25 | 3.12 | 171.6 | 29.3 | 2.91 | ok |
| google | android-emulator | E4B | cpu | prompt | 1024 | 0.25 | 6.13 | 170.4 | 31.8 | 3.46 | ok |
| google | android-emulator | E4B | cpu | synthetic | 128 | 0.31 | 0.72 | 187.0 | 25.4 | 2.75 | ok |
| google | android-emulator | E4B | cpu | synthetic | 512 | 0.36 | 2.66 | 194.7 | 28.0 | 2.75 | ok |
| google | android-emulator | E4B | cpu | synthetic | 1024 | 0.27 | 5.95 | 173.2 | 25.4 | 3.20 | ok |
| google | android-emulator | E4B | gpu | cold_load | 128 | 0.00 | – | – | – | 0.36 | error: engine_create: UNKNOWN UNKNOWN: ERROR: [third_party/odml/litert_lm/runtime/execu |
| google | android-emulator | E2B | gpu | cold_load | 128 | 0.00 | – | – | – | 0.28 | error: engine_create: UNKNOWN UNKNOWN: ERROR: [third_party/odml/litert_lm/runtime/execu |
| google | android-emulator | E4B | cpu | gallery app | 128 | – | – | – | – | – | crashed: Fatal signal 4 (SIGILL), code 1 (ILL_ILLOPC), fault addr 0x75b4e71470 in tid 28736 (Defaul |
| google | android-emulator | E4B | cpu | gallery app (workaround) | 128 | 10.68 | 0.98 | 139.3 | 17.2 | – | ok |
| google | android-emulator | E4B | cpu | gallery app (workaround) | 512 | 10.24 | 3.50 | 148.5 | 17.4 | – | ok |
| google | android-emulator | E4B | cpu | gallery app (workaround) | 1024 | 9.10 | 7.54 | 136.8 | 17.2 | – | ok |
| google | android-emulator | E4B | gpu | gallery app | 128 | – | – | – | – | – | crashed: Exception: Failed to create engine: UNKNOWN: ERROR: [third_party/odml/litert_lm/runtime/ex |
| google | android-emulator | E2B | cpu | gallery app | 128 | – | – | – | – | – | crashed: Fatal signal 4 (SIGILL), code 1 (ILL_ILLOPC), fault addr 0x75bba71470 in tid 3452 (executi |
| google | android-emulator | E2B | cpu | gallery app (workaround) | 128 | 3.87 | 0.43 | 322.2 | 27.7 | – | ok |
| google | android-emulator | E2B | cpu | gallery app (workaround) | 512 | 3.51 | 1.41 | 371.9 | 31.0 | – | ok |
| google | android-emulator | E2B | cpu | gallery app (workaround) | 1024 | 2.66 | 2.53 | 408.1 | 38.4 | – | ok |
| google | android-emulator | E2B | gpu | gallery app | 128 | – | – | – | – | – | crashed: Exception: Failed to create engine: UNKNOWN: ERROR: [third_party/odml/litert_lm/runtime/ex |
| google | android-emulator | E2B | cpu | cold_load | 128 | 2.30 | 0.73 | 204.2 | 53.5 | 1.36 | ok |
| google | android-emulator | E2B | cpu | prompt | 128 | 0.16 | 0.59 | 254.1 | 50.3 | 1.37 | ok |
| google | android-emulator | E2B | cpu | prompt | 512 | 0.17 | 1.12 | 483.0 | 55.2 | 1.45 | ok |
| google | android-emulator | E2B | cpu | prompt | 1024 | 0.15 | 2.25 | 466.7 | 55.8 | 2.01 | ok |
| google | android-emulator | E2B | cpu | synthetic | 128 | 0.16 | 0.23 | 601.6 | 54.9 | 1.25 | ok |
| google | android-emulator | E2B | cpu | synthetic | 512 | 0.16 | 0.87 | 602.1 | 56.0 | 1.25 | ok |
| google | android-emulator | E2B | cpu | synthetic | 1024 | 0.16 | 2.02 | 510.9 | 54.7 | 1.71 | ok |
| google | ios-simulator | E4B | cpu | cold_load | 128 | 5.24 | 1.19 | 137.1 | 15.7 | 4.83 | ok |
| google | ios-simulator | E4B | cpu | prompt | 128 | 0.28 | 0.80 | 204.5 | 16.0 | 2.79 | ok |
| google | ios-simulator | E4B | cpu | prompt | 512 | 0.24 | 1.80 | 311.3 | 16.0 | 2.83 | ok |
| google | ios-simulator | E4B | cpu | prompt | 1024 | 0.24 | 3.44 | 311.9 | 16.1 | 3.36 | ok |
| google | ios-simulator | E4B | cpu | synthetic | 128 | 0.26 | 0.39 | 386.0 | 16.0 | 2.74 | ok |
| google | ios-simulator | E4B | cpu | synthetic | 512 | 0.26 | 1.40 | 383.7 | 16.0 | 2.74 | ok |
| google | ios-simulator | E4B | cpu | synthetic | 1024 | 0.26 | 3.12 | 335.4 | 15.8 | 3.20 | ok |
| google | ios-simulator | E4B | gpu | cold_load | 128 | 9.75 | 0.50 | 382.3 | 15.1 | 2.71 | ok |
| google | ios-simulator | E4B | gpu | prompt | 128 | 6.13 | 0.48 | 397.5 | 15.0 | 0.62 | ok |
| google | ios-simulator | E4B | gpu | prompt | 512 | 6.11 | 1.07 | 564.1 | 14.4 | 0.71 | ok |
| google | ios-simulator | E4B | gpu | prompt | 1024 | 6.29 | 1.26 | 916.1 | 14.9 | 0.74 | ok |
| google | ios-simulator | E4B | gpu | synthetic | 128 | 6.37 | 0.25 | 737.0 | 14.2 | 0.57 | ok |
| google | ios-simulator | E4B | gpu | synthetic | 512 | 7.05 | 0.97 | 567.9 | 14.4 | 0.62 | ok |
| google | ios-simulator | E4B | gpu | synthetic | 1024 | 6.37 | 1.00 | 1095.2 | 14.5 | 0.62 | ok |
| google | ios-simulator | E2B | cpu | cold_load | 128 | 3.04 | 0.83 | 189.3 | 28.8 | 2.01 | ok |
| google | ios-simulator | E2B | cpu | prompt | 128 | 0.15 | 0.41 | 398.0 | 31.0 | 1.30 | ok |
| google | ios-simulator | E2B | cpu | prompt | 512 | 0.14 | 0.99 | 562.1 | 26.3 | 1.34 | ok |
| google | ios-simulator | E2B | cpu | prompt | 1024 | 0.16 | 1.84 | 580.7 | 32.9 | 1.88 | ok |
| google | ios-simulator | E2B | cpu | synthetic | 128 | 0.17 | 0.20 | 768.3 | 33.8 | 1.25 | ok |
| google | ios-simulator | E2B | cpu | synthetic | 512 | 0.17 | 0.70 | 761.2 | 33.2 | 1.25 | ok |
| google | ios-simulator | E2B | cpu | synthetic | 1024 | 0.16 | 1.56 | 668.5 | 33.7 | 1.70 | ok |
| google | ios-simulator | E2B | gpu | cold_load | 128 | 6.86 | 0.23 | 970.5 | 26.4 | 1.27 | ok |
| google | ios-simulator | E2B | gpu | prompt | 128 | 4.88 | 0.20 | 1092.6 | 27.0 | 0.52 | ok |
| google | ios-simulator | E2B | gpu | prompt | 512 | 5.21 | 0.33 | 2041.0 | 26.5 | 0.60 | ok |
| google | ios-simulator | E2B | gpu | prompt | 1024 | 5.04 | 0.41 | 3076.5 | 26.8 | 0.64 | ok |
| google | ios-simulator | E2B | gpu | synthetic | 128 | 4.48 | 0.14 | 2058.4 | 27.9 | 0.47 | ok |
| google | ios-simulator | E2B | gpu | synthetic | 512 | 4.82 | 0.32 | 2079.0 | 1148.9 | 0.51 | ok |
| google | ios-simulator | E2B | gpu | synthetic | 1024 | 6.05 | 0.34 | 3877.2 | 3538.8 | 0.50 | ok |
| google | macos | E2B | cpu | cold_load | 128 | 3.59 | 0.73 | 212.1 | 32.5 | 2.08 | ok |
| google | macos | E2B | cpu | prompt | 128 | 0.14 | 0.40 | 407.0 | 33.1 | 1.26 | ok |
| google | macos | E2B | cpu | prompt | 512 | 0.14 | 0.90 | 618.5 | 33.4 | 1.31 | ok |
| google | macos | E2B | cpu | prompt | 1024 | 0.14 | 1.79 | 598.4 | 33.6 | 1.93 | ok |
| google | macos | E2B | cpu | synthetic | 128 | 0.17 | 0.20 | 761.7 | 33.4 | 1.21 | ok |
| google | macos | E2B | cpu | synthetic | 512 | 0.16 | 0.71 | 756.6 | 33.3 | 1.21 | ok |
| google | macos | E2B | cpu | synthetic | 1024 | 0.16 | 1.63 | 639.3 | 32.8 | 1.76 | ok |
| google | macos | E2B | gpu | cold_load | 128 | 1.37 | 0.11 | 1629.5 | 125.4 | 1.38 | ok |
| google | macos | E2B | gpu | prompt | 128 | 0.33 | 0.08 | 2089.7 | 129.7 | 0.56 | ok |
| google | macos | E2B | gpu | prompt | 512 | 0.31 | 0.23 | 2491.1 | 128.8 | 0.68 | ok |
| google | macos | E2B | gpu | prompt | 1024 | 0.31 | 0.27 | 4090.6 | 128.5 | 0.72 | ok |
| google | macos | E2B | gpu | synthetic | 128 | 0.33 | 0.05 | 3765.8 | 125.3 | 0.50 | ok |
| google | macos | E2B | gpu | synthetic | 512 | 0.33 | 0.22 | 2475.6 | 127.0 | 0.59 | ok |
| google | macos | E2B | gpu | synthetic | 1024 | 0.33 | 0.23 | 4711.7 | 126.1 | 0.59 | ok |
| google | macos | E4B | cpu | cold_load | 128 | 7.99 | 1.18 | 138.5 | 14.7 | 4.75 | ok |
| google | macos | E4B | cpu | prompt | 128 | 0.23 | 0.78 | 209.3 | 16.2 | 2.76 | ok |
| google | macos | E4B | cpu | prompt | 512 | 0.25 | 1.79 | 313.8 | 15.0 | 2.80 | ok |
| google | macos | E4B | cpu | prompt | 1024 | 0.26 | 3.74 | 287.0 | 13.4 | 3.31 | ok |
| google | macos | E4B | cpu | synthetic | 128 | 0.26 | 0.40 | 381.4 | 15.8 | 2.71 | ok |
| google | macos | E4B | cpu | synthetic | 512 | 0.26 | 1.38 | 388.6 | 16.0 | 2.71 | ok |
| google | macos | E4B | cpu | synthetic | 1024 | 0.26 | 3.22 | 324.9 | 14.8 | 3.15 | ok |
| google | macos | E4B | gpu | cold_load | 128 | 3.35 | 0.33 | 492.5 | 66.2 | 2.75 | ok |
| google | macos | E4B | gpu | prompt | 128 | 0.48 | 0.27 | 581.8 | 65.4 | 0.68 | ok |
| google | macos | E4B | gpu | prompt | 512 | 0.51 | 0.74 | 736.1 | 67.9 | 0.84 | ok |
| google | macos | E4B | gpu | prompt | 1024 | 0.48 | 0.87 | 1232.9 | 68.8 | 0.85 | ok |
| google | macos | E4B | gpu | synthetic | 128 | 0.44 | 0.13 | 1088.4 | 68.7 | 0.64 | ok |
| google | macos | E4B | gpu | synthetic | 512 | 0.45 | 0.71 | 735.0 | 70.5 | 0.74 | ok |
| google | macos | E4B | gpu | synthetic | 1024 | 0.47 | 0.73 | 1433.1 | 70.4 | 0.74 | ok |
| ours | android-emulator | E4B | cpu | cold_load | 128 | 3.82 | 0.66 | 210.2 | 34.4 | 3.08 | ok |
| ours | android-emulator | E4B | cpu | prompt | 128 | 0.90 | 0.52 | 265.0 | 33.9 | 3.09 | ok |
| ours | android-emulator | E4B | cpu | prompt | 512 | 0.91 | 1.93 | 270.5 | 37.8 | 3.08 | ok |
| ours | android-emulator | E4B | cpu | prompt | 1024 | 0.71 | 3.83 | 269.9 | 39.2 | 3.08 | ok |
| ours | android-emulator | E4B | gpu | cold_load | 128 | 5.56 | 0.92 | 150.0 | 31.7 | 0.53 | ok |
| ours | android-emulator | E4B | gpu | prompt | 128 | 1.75 | 0.88 | 155.5 | 32.0 | 0.53 | ok |
| ours | android-emulator | E4B | gpu | prompt | 512 | 1.56 | 2.43 | 214.9 | 25.0 | 0.53 | ok |
| ours | android-emulator | E4B | gpu | prompt | 1024 | 1.96 | 4.71 | 219.5 | 19.9 | 0.53 | ok |
| ours | android-emulator | E2B | cpu | prompt | 128 | 0.62 | 0.16 | 852.4 | 61.7 | 1.64 | ok |
| ours | android-emulator | E2B | cpu | prompt | 512 | 0.52 | 0.62 | 847.6 | 58.3 | 1.64 | ok |
| ours | android-emulator | E2B | cpu | prompt | 1024 | 0.50 | 1.15 | 899.8 | 66.7 | 1.64 | ok |
| ours | android-emulator | E2B | gpu | cold_load | 128 | 2.89 | 0.36 | 384.5 | 45.0 | 0.39 | ok |
| ours | android-emulator | E2B | gpu | prompt | 128 | 1.04 | 0.28 | 496.2 | 43.9 | 0.39 | ok |
| ours | android-emulator | E2B | gpu | prompt | 512 | 1.16 | 0.73 | 716.4 | 31.5 | 0.39 | ok |
| ours | android-emulator | E2B | gpu | prompt | 1024 | 1.13 | 1.32 | 783.1 | 23.6 | 0.39 | ok |
| ours | android-emulator | E2B | cpu | cold_load | 128 | 1.59 | 0.19 | 734.2 | 68.9 | 1.64 | ok |
| ours | ios-simulator | E4B | cpu | cold_load | 128 | 0.63 | 0.62 | 222.8 | 49.4 | 5.37 | ok |
| ours | ios-simulator | E4B | cpu | prompt | 128 | 0.58 | 0.53 | 261.1 | 51.6 | 5.37 | ok |
| ours | ios-simulator | E4B | cpu | prompt | 512 | 0.64 | 2.11 | 247.6 | 49.3 | 5.49 | ok |
| ours | ios-simulator | E4B | cpu | prompt | 1024 | 0.57 | 4.14 | 249.5 | 48.0 | 5.60 | ok |
| ours | ios-simulator | E4B | gpu | cold_load | 128 | 0.38 | 0.19 | 741.5 | 35.8 | 0.18 | ok |
| ours | ios-simulator | E4B | gpu | prompt | 128 | 0.31 | 0.13 | 1035.3 | 36.4 | 0.18 | ok |
| ours | ios-simulator | E4B | gpu | prompt | 512 | 0.34 | 0.44 | 1202.5 | 34.0 | 0.24 | ok |
| ours | ios-simulator | E4B | gpu | prompt | 1024 | 0.48 | 0.86 | 1208.7 | 34.7 | 0.25 | ok |
| ours | ios-simulator | E2B | cpu | cold_load | 128 | 0.49 | 0.18 | 771.7 | 74.7 | 2.70 | ok |
| ours | ios-simulator | E2B | cpu | prompt | 128 | 0.52 | 0.15 | 913.7 | 83.6 | 2.71 | ok |
| ours | ios-simulator | E2B | cpu | prompt | 512 | 0.47 | 0.58 | 898.3 | 88.4 | 2.76 | ok |
| ours | ios-simulator | E2B | cpu | prompt | 1024 | 0.43 | 1.17 | 888.3 | 81.4 | 2.80 | ok |
| ours | ios-simulator | E2B | gpu | cold_load | 128 | 0.33 | 0.08 | 1757.6 | 51.3 | 0.20 | ok |
| ours | ios-simulator | E2B | gpu | prompt | 128 | 0.32 | 0.05 | 3127.4 | 51.1 | 0.20 | ok |
| ours | ios-simulator | E2B | gpu | prompt | 512 | 0.33 | 0.14 | 3778.8 | 48.1 | 0.24 | ok |
| ours | ios-simulator | E2B | gpu | prompt | 1024 | 0.40 | 0.27 | 3824.6 | 48.6 | 0.24 | ok |
| ours | macos | E2B | gpu | cold_load | 128 | 0.38 | 0.07 | 2183.9 | 116.2 | 0.22 | ok |
| ours | macos | E2B | gpu | prompt | 128 | 0.38 | 0.03 | 5839.8 | 116.1 | 0.22 | ok |
| ours | macos | E2B | gpu | prompt | 512 | 0.36 | 0.06 | 8781.1 | 110.7 | 0.29 | ok |
| ours | macos | E2B | gpu | prompt | 1024 | 0.37 | 0.11 | 9525.1 | 113.5 | 0.31 | ok |
| ours | macos | E4B | gpu | cold_load | 128 | 0.66 | 0.12 | 1195.4 | 61.9 | 0.21 | ok |
| ours | macos | E4B | gpu | prompt | 128 | 0.51 | 0.07 | 1997.1 | 68.1 | 0.21 | ok |
| ours | macos | E4B | gpu | prompt | 512 | 0.41 | 0.17 | 3162.4 | 67.5 | 0.28 | ok |
| ours | macos | E4B | gpu | prompt | 1024 | 0.49 | 0.30 | 3427.4 | 70.1 | 0.31 | ok |
| ours | macos | E2B | cpu | cold_load | 128 | 0.46 | 0.15 | 918.0 | 95.3 | 2.71 | ok |
| ours | macos | E2B | cpu | prompt | 128 | 0.47 | 0.14 | 959.5 | 95.9 | 2.72 | ok |
| ours | macos | E2B | cpu | prompt | 512 | 0.44 | 0.55 | 958.0 | 93.3 | 2.81 | ok |
| ours | macos | E2B | cpu | prompt | 1024 | 0.47 | 1.16 | 894.9 | 89.4 | 2.85 | ok |
| ours | macos | E4B | cpu | cold_load | 128 | 0.66 | 0.59 | 233.9 | 54.8 | 5.37 | ok |
| ours | macos | E4B | cpu | prompt | 128 | 0.62 | 0.51 | 271.0 | 53.6 | 5.40 | ok |
| ours | macos | E4B | cpu | prompt | 512 | 0.62 | 1.98 | 264.0 | 51.5 | 5.50 | ok |
| ours | macos | E4B | cpu | prompt | 1024 | 0.63 | 3.99 | 259.3 | 51.4 | 5.67 | ok |

Files:

- `results/google/android-emulator/20261218T123444.json`: every entry replaced by a newer file
- `results/google/android-emulator/20261218T134827.json` (google, android-emulator; app_size, cache_dir, cold_load, gallery_app, media, prompt, quality, synthetic, tools; 8 older entries replaced): final run: declared quiet machine (no builds running)
- `results/google/android-emulator/20261218T150619.json` (google, android-emulator; cache_dir, cold_load, prompt, synthetic): final run: declared quiet machine (no builds running)
- `results/google/ios-simulator/20261218T120518.json`: every entry replaced by a newer file
- `results/google/ios-simulator/20261218T132200.json` (google, ios-simulator; cache_dir, cold_load, media, prompt, quality, synthetic, tools): final run: declared quiet machine (no builds running)
- `results/google/macos/20261218T114617.json`: every entry replaced by a newer file
- `results/google/macos/20261218T130858.json` (google, macos; cache_dir, cold_load, media, prompt, quality, synthetic, tools; 22 older entries replaced): final run: declared quiet machine (no builds running)
- `results/google/macos/20261218T145211.json` (google, macos; cache_dir, cold_load, media, prompt, quality, synthetic, tools): final run: declared quiet machine (no builds running)
- `results/ours/android-emulator/20261218T124559.json`: every entry replaced by a newer file
- `results/ours/android-emulator/20261218T140441.json` (ours, android-emulator; cold_load, data_dir, media, prompt, pull, quality, tools; 7 older entries replaced): final run: declared quiet machine (no builds running)
- `results/ours/android-emulator/20261218T144149.json` (ours, android-emulator; prompt; 3 older entries replaced): final run: declared quiet machine (no builds running)
- `results/ours/android-emulator/20261218T144754.json` (ours, android-emulator; cold_load, iag_app, media, prompt, quality, tools; 5 older entries replaced): final run: declared quiet machine (no builds running)
- `results/ours/android-emulator/20261218T145100.json` (ours, android-emulator; iag_app; 1 older entries replaced): final run: declared quiet machine (no builds running)
- `results/ours/android-emulator/20261218T145918.json`: every entry replaced by a newer file
- `results/ours/android-emulator/20261218T150940.json` (ours, android-emulator; app_size, iag_app): final run: declared quiet machine (no builds running)
- `results/ours/android-emulator/20261218T151826.json` (ours, android-emulator; cold_load, data_dir, media, pull, quality, tools): final run: declared quiet machine (no builds running)
- `results/ours/ios-simulator/20261218T122351.json`: every entry replaced by a newer file
- `results/ours/ios-simulator/20261218T133944.json` (ours, ios-simulator; app_size, cold_load, data_dir, iag_app, media, prompt, pull, quality, tools): final run: declared quiet machine (no builds running)
- `results/ours/macos/20261218T115843.json`: every entry replaced by a newer file
- `results/ours/macos/20261218T131932.json` (ours, macos; cold_load, media, prompt, quality, tools; 5 older entries replaced): final run: declared quiet machine (no builds running)
- `results/ours/macos/20261218T132017.json` (ours, macos; iag_app; 1 older entries replaced): final run: declared quiet machine (no builds running)
- `results/ours/macos/20261218T144304.json` (ours, macos; cold_load, media, prompt, quality, tools; 9 older entries replaced): final run: declared quiet machine (no builds running)
- `results/ours/macos/20261218T144548.json` (ours, macos; cold_load, data_dir, media, prompt, pull, quality, tools): final run: declared quiet machine (no builds running)
- `results/ours/macos/20261218T144653.json` (ours, macos; app_size, iag_app): final run: declared quiet machine (no builds running)
- `results/ours/macos/20261218T150458.json` (ours, macos; cold_load, data_dir, prompt, pull): final run: declared quiet machine (no builds running)
