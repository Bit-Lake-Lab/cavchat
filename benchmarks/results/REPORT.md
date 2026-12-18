# Benchmarks: Google's stack and ours

**PRELIMINARY**: 13 of these files were taken while other jobs ran on the host (see
the file list at the end). Their numbers show what works and roughly where; they are not a
comparison. Each pair of cells is Google | ours.

## Speed: Google | ours

Same platform, model, device and prompt. `load` is engine creation from files already on the
device (cold: page cache dropped where allowed); TTFT and decode on the wall clock; prefill as
each engine reports it; peak RSS of the whole process (it counts the mapped model file), and on
macOS the peak footprint (what iOS counts against an app). – : not measured or failed (see below).

| platform | model | device | kind | prompt | load s | TTFT s | prefill tok/s | decode tok/s | peak RSS GiB | peak footprint GiB |
|---|---|---|---|---|---|---|---|---|---|---|
| android-emulator | E2B | cpu | cold load | 128 | 5.64 \| 3.04 | 5.17 \| 0.20 | 45.7 \| 700.0 | 8.7 \| 66.5 | 1.36 \| 3.64 | – \| – |
| android-emulator | E2B | cpu | prompt | 128 | 0.46 \| 1.16 | 1.54 \| 0.16 | 112.0 \| 882.5 | 11.8 \| 55.1 | 1.37 \| 3.64 | – \| – |
| android-emulator | E2B | cpu | prompt | 512 | 1.28 \| 1.26 | 3.54 \| 0.68 | 154.0 \| 772.2 | 21.8 \| 59.5 | 1.45 \| 3.69 | – \| – |
| android-emulator | E2B | cpu | prompt | 1024 | 0.33 \| 1.14 | 6.19 \| 1.29 | 178.9 \| 802.9 | 19.9 \| 56.4 | 2.01 \| 3.72 | – \| – |
| android-emulator | E2B | gpu | cold load | 128 | ✗ \| 3.84 | ✗ \| 0.30 | ✗ \| 468.8 | ✗ \| 43.0 | ✗ \| 2.37 | ✗ \| – |
| android-emulator | E2B | gpu | prompt | 128 | – \| 1.17 | – \| 0.27 | – \| 504.5 | – \| 41.7 | – \| 2.37 | – \| – |
| android-emulator | E2B | gpu | prompt | 512 | – \| 2.76 | – \| 0.79 | – \| 666.0 | – \| 29.6 | – \| 2.40 | – \| – |
| android-emulator | E2B | gpu | prompt | 1024 | – \| 1.25 | – \| 1.47 | – \| 705.9 | – \| 22.6 | – \| 2.41 | – \| – |
| android-emulator | E4B | cpu | cold load | 128 | 80.43 \| 22.70 | 26.82 \| 2.00 | 7.2 \| 69.0 | 3.5 \| 10.3 | 2.86 \| 6.31 | – \| – |
| android-emulator | E4B | cpu | prompt | 128 | 0.78 \| 7.59 | 3.34 \| 0.99 | 44.6 \| 139.6 | 13.4 \| 24.6 | 2.85 \| 6.31 | – \| – |
| android-emulator | E4B | cpu | prompt | 512 | 0.73 \| 4.68 | 10.35 \| 7.45 | 63.9 \| 70.3 | 10.7 \| 7.5 | 2.91 \| 6.40 | – \| – |
| android-emulator | E4B | cpu | prompt | 1024 | 2.67 \| 9.52 | 33.56 \| 16.90 | 37.9 \| 61.4 | 8.8 \| 5.6 | 3.46 \| 6.47 | – \| – |
| android-emulator | E4B | gpu | cold load | 128 | ✗ \| 32.56 | ✗ \| 1.91 | ✗ \| 73.6 | ✗ \| 17.0 | ✗ \| 3.71 | ✗ \| – |
| android-emulator | E4B | gpu | prompt | 128 | – \| 4.73 | – \| 1.30 | – \| 105.9 | – \| 18.8 | – \| 3.71 | – \| – |
| android-emulator | E4B | gpu | prompt | 512 | – \| 4.47 | – \| 3.29 | – \| 160.1 | – \| 12.7 | – \| 3.75 | – \| – |
| android-emulator | E4B | gpu | prompt | 1024 | – \| 5.57 | – \| 6.00 | – \| 172.7 | – \| 13.1 | – \| 3.77 | – \| – |
| ios-simulator | E2B | cpu | cold load | 128 | 5.44 \| 1.52 | 1.22 \| 0.17 | 131.9 \| 792.1 | 17.9 \| 61.6 | 1.91 \| 3.61 | – \| – |
| ios-simulator | E2B | cpu | prompt | 128 | 0.23 \| 12.00 | 0.84 \| 0.16 | 204.3 \| 862.1 | 12.8 \| 64.7 | 1.30 \| 3.35 | – \| – |
| ios-simulator | E2B | cpu | prompt | 512 | 0.24 \| 1.74 | 2.00 \| 0.93 | 284.2 \| 562.0 | 12.9 \| 56.9 | 1.34 \| 3.68 | – \| – |
| ios-simulator | E2B | cpu | prompt | 1024 | 0.23 \| 1.51 | 3.24 \| 1.39 | 337.9 \| 744.6 | 14.6 \| 69.3 | 1.88 \| 3.73 | – \| – |
| ios-simulator | E2B | gpu | cold load | 128 | 14.98 \| 4.32 | 0.94 \| 0.10 | 410.7 \| 1421.8 | 14.3 \| 44.4 | 1.22 \| 2.82 | – \| – |
| ios-simulator | E2B | gpu | prompt | 128 | 3.67 \| 6.14 | 0.29 \| 0.05 | 877.1 \| 2948.7 | 16.1 \| 33.6 | 0.51 \| 2.83 | – \| – |
| ios-simulator | E2B | gpu | prompt | 512 | 3.26 \| 5.01 | 0.45 \| 0.15 | 1675.1 \| 3653.8 | 15.0 \| 40.6 | 0.57 \| 2.29 | – \| – |
| ios-simulator | E2B | gpu | prompt | 1024 | 3.28 \| 9.57 | 0.58 \| 0.29 | 2465.2 \| 3625.4 | 14.3 \| 39.4 | 0.63 \| 2.40 | – \| – |
| ios-simulator | E4B | cpu | cold load | 128 | 5.99 \| 4.34 | 2.53 \| 1.96 | 68.8 \| 70.7 | 4.3 \| 33.2 | 4.84 \| 5.20 | – \| – |
| ios-simulator | E4B | cpu | prompt | 128 | 0.39 \| 12.38 | 0.89 \| 1.24 | 184.7 \| 111.0 | 13.8 \| 16.5 | 2.79 \| 5.51 | – \| – |
| ios-simulator | E4B | cpu | prompt | 512 | 0.42 \| 15.66 | 4.07 \| 5.17 | 143.6 \| 101.0 | 4.6 \| 15.0 | 2.78 \| 5.88 | – \| – |
| ios-simulator | E4B | cpu | prompt | 1024 | 0.38 \| 36.65 | 4.62 \| 8.53 | 244.2 \| 121.4 | 8.4 \| 14.1 | 3.36 \| 3.87 | – \| – |
| ios-simulator | E4B | gpu | cold load | 128 | 22.99 \| ✗ | 2.21 \| ✗ | 104.9 \| ✗ | 7.8 \| ✗ | 1.16 \| ✗ | – \| ✗ |
| ios-simulator | E4B | gpu | prompt | 128 | 1.94 \| – | 0.50 \| – | 381.5 \| – | 14.0 \| – | 0.62 \| – | – \| – |
| ios-simulator | E4B | gpu | prompt | 512 | 2.02 \| – | 1.09 \| – | 547.0 \| – | 15.0 \| – | 0.71 \| – | – \| – |
| ios-simulator | E4B | gpu | prompt | 1024 | 2.26 \| – | 1.72 \| – | 752.2 \| – | 10.3 \| – | 0.74 \| – | – \| – |
| macos | E2B | cpu | cold load | 128 | 4.95 \| 3.72 | 2.96 \| 0.40 | 60.7 \| 348.8 | 4.0 \| 40.5 | 2.05 \| 3.62 | 0.43 \| 1.87 |
| macos | E2B | cpu | prompt | 128 | 0.22 \| 2.97 | 0.58 \| 0.57 | 280.4 \| 243.8 | 24.4 \| 21.0 | 1.26 \| 3.51 | 0.32 \| 1.90 |
| macos | E2B | cpu | prompt | 512 | 0.19 \| 10.84 | 2.11 \| 1.38 | 276.8 \| 379.5 | 9.3 \| 44.9 | 1.30 \| 3.46 | 0.32 \| 2.01 |
| macos | E2B | cpu | prompt | 1024 | 0.22 \| 4.06 | 4.29 \| 4.80 | 259.7 \| 215.9 | 14.2 \| 15.6 | 1.83 \| 3.73 | 0.91 \| 2.04 |
| macos | E2B | gpu | cold load | 128 | 11.64 \| 2.10 | 0.55 \| 0.09 | 435.6 \| 1731.2 | 32.4 \| 73.2 | 1.40 \| 2.60 | 0.72 \| 2.25 |
| macos | E2B | gpu | prompt | 128 | 0.88 \| 1.49 | 0.11 \| 0.03 | 1749.6 \| 4356.6 | 94.4 \| 70.8 | 0.56 \| 2.63 | 0.59 \| 2.25 |
| macos | E2B | gpu | prompt | 512 | 0.87 \| 2.96 | 0.29 \| 0.15 | 2030.8 \| 3643.4 | 92.8 \| 66.7 | 0.68 \| 2.64 | 0.84 \| 2.37 |
| macos | E2B | gpu | prompt | 1024 | 0.83 \| 2.63 | 0.32 \| 0.22 | 3430.9 \| 5225.9 | 93.3 \| 52.0 | 0.72 \| 2.71 | 0.85 \| 2.38 |
| macos | E4B | cpu | cold load | 128 | 12.27 \| 18.99 | 5.95 \| 3.72 | 27.7 \| 37.0 | 3.2 \| 3.8 | 4.61 \| 3.14 | 0.62 \| 3.20 |
| macos | E4B | cpu | prompt | 128 | 1.92 \| 28.97 | 1.99 \| 2.81 | 86.7 \| 50.1 | 4.6 \| 4.6 | 2.58 \| 5.15 | 0.46 \| 3.23 |
| macos | E4B | cpu | prompt | 512 | 0.58 \| 15.44 | 4.19 \| 11.85 | 147.4 \| 44.0 | 6.4 \| 7.3 | 2.79 \| 6.13 | 0.45 \| 3.37 |
| macos | E4B | cpu | prompt | 1024 | 0.25 \| 19.73 | 8.08 \| 7.44 | 135.9 \| 139.1 | 4.9 \| 26.9 | 3.31 \| 5.43 | 1.01 \| 3.52 |
| macos | E4B | gpu | cold load | 128 | 22.98 \| 11.41 | 4.18 \| 0.12 | 61.8 \| 1178.1 | 36.1 \| 35.2 | 1.70 \| 3.75 | 0.83 \| 3.39 |
| macos | E4B | gpu | prompt | 128 | 1.04 \| 3.75 | 0.34 \| 0.12 | 474.9 \| 1210.6 | 55.8 \| 30.8 | 0.67 \| 3.75 | 0.76 \| 3.38 |
| macos | E4B | gpu | prompt | 512 | 0.94 \| 2.40 | 0.98 \| 0.24 | 552.4 \| 2379.2 | 55.8 \| 32.3 | 0.84 \| 3.79 | 1.01 \| 3.55 |
| macos | E4B | gpu | prompt | 1024 | 1.21 \| 3.26 | 1.14 \| 0.59 | 958.3 \| 1826.0 | 56.9 \| 43.4 | 0.85 \| 3.60 | 1.03 \| 3.66 |

Failures (✗):

- google, android-emulator, E4B gpu: engine_create: UNKNOWN UNKNOWN: ERROR: [third_party/odml/litert_lm/runtime/executor/llm_litert_compiled_model_executor_factory.cc:286]
- google, android-emulator, E2B gpu: engine_create: UNKNOWN UNKNOWN: ERROR: [third_party/odml/litert_lm/runtime/executor/llm_litert_compiled_model_executor_factory.cc:286]
- ours, ios-simulator, E4B gpu: ensure: {"error":{"code":"MESH-E-ENGINE","message":"engine: native: unsupported: token_embd.weight is 377487360 bytes; a buffer on Apple iOS simulator GPU holds

## Download and storage

Ours: an empty data directory, the model pulled from CAVS DB, verified, materialized and
loaded. Google: the `.litertlm` download (Gallery downloads it whole) and LiteRT-LM's cache
directory after the runs. GB = 10^9 bytes.

| platform | model | ours: fetched GB | pull s (fetch, verify, materialize) | load s | data dir GB | Google: file GB | Google: cache dir GB |
|---|---|---|---|---|---|---|---|
| android-emulator | E4B | 4.06 | 45.9 (45.6, 0.0, 0.0) | 14.22 | 4.32 | 3.66 | 2.21 |
| android-emulator | E2B | 2.46 | 19.2 (19.1, 0.0, 0.0) | 6.00 | 2.71 | 2.59 | 0.79 |
| android-emulator | MA | 0.29 | 2.8 (2.8, 0.0, 0.0) | 0.27 | 0.30 | – | – |
| ios-simulator | E4B | 4.06 | 14.5 (14.4, 0.0, 0.0) | 3.71 | 4.31 | 3.66 | 2.25 |
| ios-simulator | E2B | 2.46 | 12.5 (12.4, 0.0, 0.0) | 1.14 | 2.70 | 2.59 | 0.82 |
| ios-simulator | MA | 0.29 | 3.4 (3.4, 0.0, 0.0) | 0.21 | 0.29 | – | – |
| macos | E4B | 4.06 | 14.8 (14.7, 0.0, 0.0) | 3.68 | 4.31 | 3.66 | 2.23 |
| macos | E2B | 2.46 | 11.7 (11.4, 0.0, 0.0) | 0.97 | 2.70 | 2.59 | 0.80 |
| macos | MA | 0.29 | 2.2 (2.1, 0.0, 0.0) | 0.20 | 0.29 | – | – |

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
| ios-simulator | E4B | gpu | q01-capital | Canberra | ✓ Canberra | – |
| ios-simulator | E4B | gpu | q02-arithmetic | 1.80 | ✗ 3.00 | – |
| ios-simulator | E4B | gpu | q03-reasoning | Carla | ✓ Carla | – |
| ios-simulator | E4B | gpu | q04-units | 10800 | ✓ 10800 | – |
| ios-simulator | E4B | gpu | q05-code |  | ```python def is_palindrome(s):     return s.lower() == s.lower()[::-1] ``` | – |
| ios-simulator | E4B | gpu | q06-spanish | The library opens at nine in the morning. | ✓ Here are a few ways to translate "La biblioteca abre a las nueve de la mañana" to English, depending on the nuance you w | – |
| ios-simulator | E4B | gpu | q07-json | {"city": "Lyon", "country": "France"} | ✓ ```json {   "city": "Lyon",   "country": "France" } ``` | – |
| ios-simulator | E4B | gpu | q08-summary |  | Volunteers repaired the lighthouse wall using lime mortar instead of cement to prevent the harder cement from cracking t | – |
| ios-simulator | E4B | gpu | q09-list | 2, 3, 5, 7, 11 | ✓ 2, 3, 5, 7, 11 | – |
| ios-simulator | E4B | gpu | q10-science |  | Ice floats on water because it is less dense than liquid water. This is due to the unique molecular structure of water,  | – |
| ios-simulator | E4B | gpu | q11-date | Thursday | ✓ Thursday | – |
| ios-simulator | E4B | gpu | q12-instruction |  | Vast, blue, restless. | – |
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
| ios-simulator | E4B | gpu | 7/8 | – |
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
| ios-simulator | E4B | gpu | t01-weather | get_weather({"city": "Lisbon", "unit": "celsius"}) | ✓ get_weather({"city": "Lisbon", "unit": "celsius"}) | – |
| ios-simulator | E4B | gpu | t02-alarm | set_alarm({"time": "06:45", "label": "gym"}) | ✓ set_alarm({"label": "gym", "time": "06:45"}) | – |
| ios-simulator | E4B | gpu | t03-currency | convert_currency({"amount": 250, "from_currency": "USD", "to_currency": "EUR"}) | ✓ convert_currency({"amount": 250, "from_currency": "USD", "to_currency": "EUR"}) | – |
| ios-simulator | E4B | gpu | t04-pick-one | send_message({"recipient": "Maria"}) | ✓ send_message({"recipient": "Maria", "text": "I'll be ten minutes late."}) | – |
| ios-simulator | E4B | gpu | t05-no-tool | no call: 144 | ✓ text: 144 | – |
| ios-simulator | E4B | gpu | t06-date | create_event({"title": "Dentist appointment", "date": "2026-12-22", "time": "15:00"}) | ✗ text: What is the date of next Tuesday? | – |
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
| ios-simulator | E4B | gpu | 5 / 5 of 6 | – |
| ios-simulator | MA | cpu | – | 6 / 8 of 8 |
| ios-simulator | MA | gpu | – | 6 / 8 of 8 |
| macos | E2B | cpu | 5 / 5 of 6 | 5 / 6 of 6 |
| macos | E2B | gpu | 5 / 5 of 6 | 5 / 6 of 6 |
| macos | E4B | cpu | 5 / 5 of 6 | 5 / 5 of 6 |
| macos | E4B | gpu | 5 / 5 of 6 | 5 / 5 of 6 |
| macos | MA | cpu | – | 6 / 8 of 8 |
| macos | MA | gpu | – | 6 / 8 of 8 |

## Image and audio questions (greedy)

Images: 384x384 PNGs drawn by `prompts/media/make_media.py`; audio: 16 kHz WAVs spoken by
macOS `say`. ✓ the answer matches the case's pattern; s: the whole turn (encode, prefill, decode)
on the wall clock. ✗ with a message: the turn failed.

| platform | model | device | case | Google | ours |
|---|---|---|---|---|---|
| android-emulator | E2B | cpu | a01-transcribe | ✓ 1.09 s: The meeting has been moved to Thursday at 3:00. | ✓ 1.09 s: The meeting has been moved to Thursday at three o'clock. |
| android-emulator | E2B | cpu | a02-items | ✓ 0.83 s: Milk, eggs, bread | ✓ 0.71 s: milk, eggs, bread |
| android-emulator | E2B | cpu | i01-shape | ✓ 4.18 s: A red circle. | ✓ 2.18 s: Red circle. |
| android-emulator | E2B | cpu | i02-count | ✓ 3.28 s: 3 | ✓ 2.21 s: 3 |
| android-emulator | E2B | cpu | i03-stripes | ✓ 5.60 s: The colors of the stripes, from top to bottom, are:  1. **Green** 2. **White** 3. **Red** | ✓ 5.21 s: The colors of the three horizontal stripes, from top to bottom, are:  1. **Green** 2. **Wh |
| android-emulator | E2B | gpu | a01-transcribe | – | ✓ 0.55 s: The meeting has been moved to Thursday at three o'clock. |
| android-emulator | E2B | gpu | a02-items | – | ✓ 0.40 s: milk, eggs, bread |
| android-emulator | E2B | gpu | i01-shape | – | ✓ 2.55 s: Red circle. |
| android-emulator | E2B | gpu | i02-count | – | ✓ 2.77 s: 3 |
| android-emulator | E2B | gpu | i03-stripes | – | ✓ 3.10 s: The colors of the three horizontal stripes, from top to bottom, are:  1. **Green** 2. **Wh |
| android-emulator | E4B | cpu | a01-transcribe | ✓ 2.52 s: The meeting has been moved to Thursday at 3:00. | ✓ 4.83 s: The meeting has been moved to Thursday at 3:00. |
| android-emulator | E4B | cpu | a02-items | ✓ 2.84 s: milk, eggs, bread | ✓ 7.90 s: Milk, eggs, bread |
| android-emulator | E4B | cpu | i01-shape | ✓ 8.96 s: A red circle. | ✓ 12.94 s: Circle, red |
| android-emulator | E4B | cpu | i02-count | ✓ 5.44 s: 3 | ✓ 16.19 s: 3 |
| android-emulator | E4B | cpu | i03-stripes | ✓ 7.33 s: The colors of the three horizontal stripes, from top to bottom, are:  1. **Green** 2. **Wh | ✓ 16.60 s: The colors of the three horizontal stripes, from top to bottom, are:  1. **Green** 2. **Wh |
| android-emulator | E4B | gpu | a01-transcribe | – | ✓ 1.27 s: The meeting has been moved to Thursday at 3:00. |
| android-emulator | E4B | gpu | a02-items | – | ✓ 1.04 s: Milk, eggs, bread |
| android-emulator | E4B | gpu | i01-shape | – | ✓ 3.32 s: A red circle. |
| android-emulator | E4B | gpu | i02-count | – | ✓ 3.19 s: 3 |
| android-emulator | E4B | gpu | i03-stripes | – | ✓ 4.50 s: The colors of the three horizontal stripes, from top to bottom, are:  1. **Green** 2. **Wh |
| ios-simulator | E2B | cpu | a01-transcribe | ✓ 2.01 s: The meeting has been moved to Thursday at 3:00. | ✓ 0.36 s: The meeting has been moved to Thursday at three o'clock. |
| ios-simulator | E2B | cpu | a02-items | ✓ 1.12 s: Milk, eggs, bread | ✓ 0.25 s: milk, eggs, bread |
| ios-simulator | E2B | cpu | i01-shape | ✓ 2.99 s: A red circle. | ✓ 3.44 s: Red circle. |
| ios-simulator | E2B | cpu | i02-count | ✓ 3.00 s: 3 | ✓ 2.80 s: 3 |
| ios-simulator | E2B | cpu | i03-stripes | ✓ 6.25 s: The colors of the stripes, from top to bottom, are:  1. **Green** 2. **White** 3. **Red** | ✓ 2.68 s: The colors of the three horizontal stripes, from top to bottom, are:  1. **Green** 2. **Wh |
| ios-simulator | E2B | gpu | a01-transcribe | ✓ 1.38 s: The meeting has been moved to Thursday at 3:00. | ✓ 0.65 s: The meeting has been moved to Thursday at three o'clock. |
| ios-simulator | E2B | gpu | a02-items | ✓ 0.72 s: Milk, eggs, bread | ✓ 0.39 s: milk, eggs, bread |
| ios-simulator | E2B | gpu | i01-shape | ✓ 1.27 s: A red circle. | ✓ 2.79 s: Red circle. |
| ios-simulator | E2B | gpu | i02-count | ✓ 0.78 s: 3 | ✓ 3.34 s: 3 |
| ios-simulator | E2B | gpu | i03-stripes | ✓ 2.83 s: The colors of the stripes, from top to bottom, are:  1. **Green** 2. **White** 3. **Red** | ✓ 4.73 s: The colors of the three horizontal stripes, from top to bottom, are:  1. **Green** 2. **Wh |
| ios-simulator | E4B | cpu | a01-transcribe | ✓ 3.35 s: The meeting has been moved to Thursday at 3:00. | ✓ 1.10 s: The meeting has been moved to Thursday at 3:00. |
| ios-simulator | E4B | cpu | a02-items | ✓ 1.63 s: Milk, eggs, bread | ✓ 0.80 s: Milk, eggs, bread |
| ios-simulator | E4B | cpu | i01-shape | ✓ 4.90 s: A red circle. | ✓ 5.51 s: A red circle. |
| ios-simulator | E4B | cpu | i02-count | ✓ 3.78 s: 3 | ✓ 4.12 s: 3 |
| ios-simulator | E4B | cpu | i03-stripes | ✓ 7.79 s: The colors of the three horizontal stripes, from top to bottom, are:  1. **Green** 2. **Wh | ✓ 6.13 s: The colors of the three horizontal stripes, from top to bottom, are:  1. **Green** 2. **Wh |
| ios-simulator | E4B | gpu | a01-transcribe | ✓ 3.80 s: The meeting has been moved to Thursday at 3:00. | – |
| ios-simulator | E4B | gpu | a02-items | ✓ 1.42 s: milk, eggs, bread | – |
| ios-simulator | E4B | gpu | i01-shape | ✓ 3.91 s: A red circle. | – |
| ios-simulator | E4B | gpu | i02-count | ✓ 1.44 s: 3 | – |
| ios-simulator | E4B | gpu | i03-stripes | ✓ 5.36 s: The colors of the three horizontal stripes, from top to bottom, are:  1. **Green** 2. **Wh | – |
| macos | E2B | cpu | a01-transcribe | ✓ 9.59 s: The meeting has been moved to Thursday at 3:00. | ✓ 0.48 s: The meeting has been moved to Thursday at three o'clock. |
| macos | E2B | cpu | a02-items | ✓ 3.50 s: Milk, eggs, bread | ✓ 0.31 s: milk, eggs, bread |
| macos | E2B | cpu | i01-shape | ✓ 18.98 s: A red circle. | ✓ 8.37 s: Red circle. |
| macos | E2B | cpu | i02-count | ✓ 42.16 s: 3 | ✓ 6.08 s: 3 |
| macos | E2B | cpu | i03-stripes | ✓ 30.67 s: The colors of the stripes, from top to bottom, are:  1. **Green** 2. **White** 3. **Red** | ✓ 3.77 s: The colors of the three horizontal stripes, from top to bottom, are:  1. **Green** 2. **Wh |
| macos | E2B | gpu | a01-transcribe | ✓ 1.66 s: The meeting has been moved to Thursday at 3:00. | ✓ 0.63 s: The meeting has been moved to Thursday at three o'clock. |
| macos | E2B | gpu | a02-items | ✓ 0.83 s: Milk, eggs, bread | ✓ 0.64 s: milk, eggs, bread |
| macos | E2B | gpu | i01-shape | ✓ 0.51 s: A red circle. | ✓ 5.78 s: Red circle. |
| macos | E2B | gpu | i02-count | ✓ 0.35 s: 3 | ✓ 7.72 s: 3 |
| macos | E2B | gpu | i03-stripes | ✓ 1.04 s: The colors of the stripes, from top to bottom, are:  1. **Green** 2. **White** 3. **Red** | ✓ 9.47 s: The colors of the three horizontal stripes, from top to bottom, are:  1. **Green** 2. **Wh |
| macos | E4B | cpu | a01-transcribe | ✓ 10.02 s: The meeting has been moved to Thursday at 3:00. | ✓ 1.24 s: The meeting has been moved to Thursday at 3:00. |
| macos | E4B | cpu | a02-items | ✓ 7.46 s: Milk, eggs, bread | ✓ 1.32 s: Milk, eggs, bread |
| macos | E4B | cpu | i01-shape | ✓ 28.53 s: A red circle. | ✓ 20.98 s: A red circle. |
| macos | E4B | cpu | i02-count | ✓ 15.55 s: 3 | ✓ 14.70 s: 3 |
| macos | E4B | cpu | i03-stripes | ✓ 24.63 s: The colors of the three horizontal stripes, from top to bottom, are:  1. **Green** 2. **Wh | ✓ 12.44 s: The colors of the three horizontal stripes, from top to bottom, are:  1. **Green** 2. **Wh |
| macos | E4B | gpu | a01-transcribe | ✓ 2.19 s: The meeting has been moved to Thursday at 3:00. | ✓ 0.62 s: The meeting has been moved to Thursday at 3:00. |
| macos | E4B | gpu | a02-items | ✓ 1.14 s: milk, eggs, bread | ✓ 0.52 s: Milk, eggs, bread |
| macos | E4B | gpu | i01-shape | ✓ 3.54 s: A red circle. | ✓ 8.38 s: A red circle. |
| macos | E4B | gpu | i02-count | ✓ 0.92 s: 3 | ✓ 3.36 s: 3 |
| macos | E4B | gpu | i03-stripes | ✓ 2.08 s: The colors of the three horizontal stripes, from top to bottom, are:  1. **Green** 2. **Wh | ✓ 3.94 s: The colors of the three horizontal stripes, from top to bottom, are:  1. **Green** 2. **Wh |

| platform | model | device | Google ✓ | ours ✓ |
|---|---|---|---|---|
| android-emulator | E2B | cpu | 5/5 | 5/5 |
| android-emulator | E2B | gpu | – | 5/5 |
| android-emulator | E4B | cpu | 5/5 | 5/5 |
| android-emulator | E4B | gpu | – | 5/5 |
| ios-simulator | E2B | cpu | 5/5 | 5/5 |
| ios-simulator | E2B | gpu | 5/5 | 5/5 |
| ios-simulator | E4B | cpu | 5/5 | 5/5 |
| ios-simulator | E4B | gpu | 5/5 | – |
| macos | E2B | cpu | 5/5 | 5/5 |
| macos | E2B | gpu | 5/5 | 5/5 |
| macos | E4B | cpu | 5/5 | 5/5 |
| macos | E4B | gpu | 5/5 | 5/5 |

## Every row

| side | platform | model | backend | kind | prompt tok | load s | TTFT s | prefill tok/s | decode tok/s | peak RSS GiB | status |
|---|---|---|---|---|---|---|---|---|---|---|---|
| google | android-emulator | E4B | cpu | prompt | 128 | 0.78 | 3.34 | 44.6 | 13.4 | 2.85 | ok |
| google | android-emulator | E4B | cpu | prompt | 512 | 0.73 | 10.35 | 63.9 | 10.7 | 2.91 | ok |
| google | android-emulator | E4B | cpu | prompt | 1024 | 2.67 | 33.56 | 37.9 | 8.8 | 3.46 | ok |
| google | android-emulator | E4B | cpu | synthetic | 128 | 0.76 | 1.40 | 97.3 | 13.0 | 2.75 | ok |
| google | android-emulator | E4B | cpu | synthetic | 512 | 0.53 | 4.62 | 120.5 | 12.0 | 2.75 | ok |
| google | android-emulator | E4B | cpu | synthetic | 1024 | 0.48 | 9.12 | 113.2 | 15.2 | 3.20 | ok |
| google | android-emulator | E2B | cpu | prompt | 128 | 0.46 | 1.54 | 112.0 | 11.8 | 1.37 | ok |
| google | android-emulator | E2B | cpu | prompt | 512 | 1.28 | 3.54 | 154.0 | 21.8 | 1.45 | ok |
| google | android-emulator | E2B | cpu | prompt | 1024 | 0.33 | 6.19 | 178.9 | 19.9 | 2.01 | ok |
| google | android-emulator | E2B | cpu | synthetic | 128 | 0.40 | 0.34 | 407.6 | 38.9 | 1.25 | ok |
| google | android-emulator | E2B | cpu | synthetic | 512 | 0.19 | 1.08 | 491.0 | 40.9 | 1.25 | ok |
| google | android-emulator | E2B | cpu | synthetic | 1024 | 0.18 | 4.24 | 302.4 | 25.1 | 1.71 | ok |
| google | android-emulator | E4B | cpu | gallery app | 128 | – | – | – | – | – | crashed: Fatal signal 4 (SIGILL), code 1 (ILL_ILLOPC), fault addr 0x75ae271470 in tid 14434 (execut |
| google | android-emulator | E4B | cpu | gallery app (workaround) | 128 | 20.06 | 1.39 | 99.0 | 11.9 | – | ok |
| google | android-emulator | E4B | cpu | gallery app (workaround) | 512 | 9.07 | 6.15 | 97.4 | 9.5 | – | ok |
| google | android-emulator | E4B | cpu | gallery app (workaround) | 1024 | 15.09 | 12.22 | 84.6 | 11.6 | – | ok |
| google | android-emulator | E2B | cpu | gallery app | 128 | – | – | – | – | – | crashed: Fatal signal 4 (SIGILL), code 1 (ILL_ILLOPC), fault addr 0x75b2271470 in tid 16982 (execut |
| google | android-emulator | E2B | cpu | gallery app (workaround) | 128 | 2.38 | 0.28 | 492.7 | 45.2 | – | ok |
| google | android-emulator | E2B | cpu | gallery app (workaround) | 512 | 2.38 | 2.02 | 288.8 | 27.8 | – | ok |
| google | android-emulator | E2B | cpu | gallery app (workaround) | 1024 | 5.92 | 9.38 | 134.7 | 10.3 | – | ok |
| google | android-emulator | E2B | gpu | gallery app | 128 | – | – | – | – | – | crashed: Exception: Failed to create engine: UNKNOWN: ERROR: [third_party/odml/litert_lm/runtime/ex |
| google | android-emulator | E4B | gpu | gallery app | 128 | – | – | – | – | – | crashed: Exception: Failed to create engine: UNKNOWN: ERROR: [third_party/odml/litert_lm/runtime/ex |
| google | android-emulator | E4B | cpu | cold_load | 128 | 80.43 | 26.82 | 7.2 | 3.5 | 2.86 | ok |
| google | android-emulator | E4B | gpu | cold_load | 128 | 0.01 | – | – | – | 0.36 | error: engine_create: UNKNOWN UNKNOWN: ERROR: [third_party/odml/litert_lm/runtime/execu |
| google | android-emulator | E2B | cpu | cold_load | 128 | 5.64 | 5.17 | 45.7 | 8.7 | 1.36 | ok |
| google | android-emulator | E2B | gpu | cold_load | 128 | 0.01 | – | – | – | 0.28 | error: engine_create: UNKNOWN UNKNOWN: ERROR: [third_party/odml/litert_lm/runtime/execu |
| google | ios-simulator | E4B | cpu | prompt | 128 | 0.39 | 0.89 | 184.7 | 13.8 | 2.79 | ok |
| google | ios-simulator | E4B | cpu | prompt | 512 | 0.42 | 4.07 | 143.6 | 4.6 | 2.78 | ok |
| google | ios-simulator | E4B | cpu | prompt | 1024 | 0.38 | 4.62 | 244.2 | 8.4 | 3.36 | ok |
| google | ios-simulator | E4B | gpu | prompt | 128 | 1.94 | 0.50 | 381.5 | 14.0 | 0.62 | ok |
| google | ios-simulator | E4B | gpu | prompt | 512 | 2.02 | 1.09 | 547.0 | 15.0 | 0.71 | ok |
| google | ios-simulator | E4B | gpu | prompt | 1024 | 2.26 | 1.72 | 752.2 | 10.3 | 0.74 | ok |
| google | ios-simulator | E2B | cpu | prompt | 128 | 0.23 | 0.84 | 204.3 | 12.8 | 1.30 | ok |
| google | ios-simulator | E2B | cpu | prompt | 512 | 0.24 | 2.00 | 284.2 | 12.9 | 1.34 | ok |
| google | ios-simulator | E2B | cpu | prompt | 1024 | 0.23 | 3.24 | 337.9 | 14.6 | 1.88 | ok |
| google | ios-simulator | E2B | gpu | prompt | 128 | 3.67 | 0.29 | 877.1 | 16.1 | 0.51 | ok |
| google | ios-simulator | E2B | gpu | prompt | 512 | 3.26 | 0.45 | 1675.1 | 15.0 | 0.57 | ok |
| google | ios-simulator | E2B | gpu | prompt | 1024 | 3.28 | 0.58 | 2465.2 | 14.3 | 0.63 | ok |
| google | ios-simulator | E4B | cpu | cold_load | 128 | 5.99 | 2.53 | 68.8 | 4.3 | 4.84 | ok |
| google | ios-simulator | E4B | gpu | cold_load | 128 | 22.99 | 2.21 | 104.9 | 7.8 | 1.16 | ok |
| google | ios-simulator | E2B | cpu | cold_load | 128 | 5.44 | 1.22 | 131.9 | 17.9 | 1.91 | ok |
| google | ios-simulator | E2B | gpu | cold_load | 128 | 14.98 | 0.94 | 410.7 | 14.3 | 1.22 | ok |
| google | macos | E4B | cpu | prompt | 128 | 1.92 | 1.99 | 86.7 | 4.6 | 2.58 | ok |
| google | macos | E4B | cpu | prompt | 512 | 0.58 | 4.19 | 147.4 | 6.4 | 2.79 | ok |
| google | macos | E4B | cpu | prompt | 1024 | 0.25 | 8.08 | 135.9 | 4.9 | 3.31 | ok |
| google | macos | E4B | gpu | prompt | 128 | 1.04 | 0.34 | 474.9 | 55.8 | 0.67 | ok |
| google | macos | E4B | gpu | prompt | 512 | 0.94 | 0.98 | 552.4 | 55.8 | 0.84 | ok |
| google | macos | E4B | gpu | prompt | 1024 | 1.21 | 1.14 | 958.3 | 56.9 | 0.85 | ok |
| google | macos | E2B | cpu | prompt | 128 | 0.22 | 0.58 | 280.4 | 24.4 | 1.26 | ok |
| google | macos | E2B | cpu | prompt | 512 | 0.19 | 2.11 | 276.8 | 9.3 | 1.30 | ok |
| google | macos | E2B | cpu | prompt | 1024 | 0.22 | 4.29 | 259.7 | 14.2 | 1.83 | ok |
| google | macos | E2B | gpu | prompt | 128 | 0.88 | 0.11 | 1749.6 | 94.4 | 0.56 | ok |
| google | macos | E2B | gpu | prompt | 512 | 0.87 | 0.29 | 2030.8 | 92.8 | 0.68 | ok |
| google | macos | E2B | gpu | prompt | 1024 | 0.83 | 0.32 | 3430.9 | 93.3 | 0.72 | ok |
| google | macos | E4B | cpu | cold_load | 128 | 12.27 | 5.95 | 27.7 | 3.2 | 4.61 | ok |
| google | macos | E4B | gpu | cold_load | 128 | 22.98 | 4.18 | 61.8 | 36.1 | 1.70 | ok |
| google | macos | E2B | cpu | cold_load | 128 | 4.95 | 2.96 | 60.7 | 4.0 | 2.05 | ok |
| google | macos | E2B | gpu | cold_load | 128 | 11.64 | 0.55 | 435.6 | 32.4 | 1.40 | ok |
| ours | android-emulator | E4B | cpu | cold_load | 128 | 22.70 | 2.00 | 69.0 | 10.3 | 6.31 | ok |
| ours | android-emulator | E4B | cpu | prompt | 128 | 7.59 | 0.99 | 139.6 | 24.6 | 6.31 | ok |
| ours | android-emulator | E4B | cpu | prompt | 512 | 4.68 | 7.45 | 70.3 | 7.5 | 6.40 | ok |
| ours | android-emulator | E4B | cpu | prompt | 1024 | 9.52 | 16.90 | 61.4 | 5.6 | 6.47 | ok |
| ours | android-emulator | E4B | gpu | cold_load | 128 | 32.56 | 1.91 | 73.6 | 17.0 | 3.71 | ok |
| ours | android-emulator | E4B | gpu | prompt | 128 | 4.73 | 1.30 | 105.9 | 18.8 | 3.71 | ok |
| ours | android-emulator | E4B | gpu | prompt | 512 | 4.47 | 3.29 | 160.1 | 12.7 | 3.75 | ok |
| ours | android-emulator | E4B | gpu | prompt | 1024 | 5.57 | 6.00 | 172.7 | 13.1 | 3.77 | ok |
| ours | android-emulator | E2B | cpu | cold_load | 128 | 3.04 | 0.20 | 700.0 | 66.5 | 3.64 | ok |
| ours | android-emulator | E2B | cpu | prompt | 128 | 1.16 | 0.16 | 882.5 | 55.1 | 3.64 | ok |
| ours | android-emulator | E2B | cpu | prompt | 512 | 1.26 | 0.68 | 772.2 | 59.5 | 3.69 | ok |
| ours | android-emulator | E2B | cpu | prompt | 1024 | 1.14 | 1.29 | 802.9 | 56.4 | 3.72 | ok |
| ours | android-emulator | E2B | gpu | cold_load | 128 | 3.84 | 0.30 | 468.8 | 43.0 | 2.37 | ok |
| ours | android-emulator | E2B | gpu | prompt | 128 | 1.17 | 0.27 | 504.5 | 41.7 | 2.37 | ok |
| ours | android-emulator | E2B | gpu | prompt | 512 | 2.76 | 0.79 | 666.0 | 29.6 | 2.40 | ok |
| ours | android-emulator | E2B | gpu | prompt | 1024 | 1.25 | 1.47 | 705.9 | 22.6 | 2.41 | ok |
| ours | ios-simulator | E4B | cpu | cold_load | 128 | 4.34 | 1.96 | 70.7 | 33.2 | 5.20 | ok |
| ours | ios-simulator | E4B | cpu | prompt | 128 | 12.38 | 1.24 | 111.0 | 16.5 | 5.51 | ok |
| ours | ios-simulator | E4B | cpu | prompt | 512 | 15.66 | 5.17 | 101.0 | 15.0 | 5.88 | ok |
| ours | ios-simulator | E4B | cpu | prompt | 1024 | 36.65 | 8.53 | 121.4 | 14.1 | 3.87 | ok |
| ours | ios-simulator | E4B | gpu | cold_load | 128 | 4.78 | – | – | – | 2.85 | error: ensure: {"error":{"code":"MESH-E-ENGINE","message":"engine: native: unsupported: |
| ours | ios-simulator | E2B | cpu | cold_load | 128 | 1.52 | 0.17 | 792.1 | 61.6 | 3.61 | ok |
| ours | ios-simulator | E2B | cpu | prompt | 128 | 12.00 | 0.16 | 862.1 | 64.7 | 3.35 | ok |
| ours | ios-simulator | E2B | cpu | prompt | 512 | 1.74 | 0.93 | 562.0 | 56.9 | 3.68 | ok |
| ours | ios-simulator | E2B | cpu | prompt | 1024 | 1.51 | 1.39 | 744.6 | 69.3 | 3.73 | ok |
| ours | ios-simulator | E2B | gpu | cold_load | 128 | 4.32 | 0.10 | 1421.8 | 44.4 | 2.82 | ok |
| ours | ios-simulator | E2B | gpu | prompt | 128 | 6.14 | 0.05 | 2948.7 | 33.6 | 2.83 | ok |
| ours | ios-simulator | E2B | gpu | prompt | 512 | 5.01 | 0.15 | 3653.8 | 40.6 | 2.29 | ok |
| ours | ios-simulator | E2B | gpu | prompt | 1024 | 9.57 | 0.29 | 3625.4 | 39.4 | 2.40 | ok |
| ours | macos | E4B | cpu | cold_load | 128 | 18.99 | 3.72 | 37.0 | 3.8 | 3.14 | ok |
| ours | macos | E4B | cpu | prompt | 128 | 28.97 | 2.81 | 50.1 | 4.6 | 5.15 | ok |
| ours | macos | E4B | cpu | prompt | 512 | 15.44 | 11.85 | 44.0 | 7.3 | 6.13 | ok |
| ours | macos | E4B | cpu | prompt | 1024 | 19.73 | 7.44 | 139.1 | 26.9 | 5.43 | ok |
| ours | macos | E4B | gpu | cold_load | 128 | 11.41 | 0.12 | 1178.1 | 35.2 | 3.75 | ok |
| ours | macos | E4B | gpu | prompt | 128 | 3.75 | 0.12 | 1210.6 | 30.8 | 3.75 | ok |
| ours | macos | E4B | gpu | prompt | 512 | 2.40 | 0.24 | 2379.2 | 32.3 | 3.79 | ok |
| ours | macos | E4B | gpu | prompt | 1024 | 3.26 | 0.59 | 1826.0 | 43.4 | 3.60 | ok |
| ours | macos | E2B | cpu | cold_load | 128 | 3.72 | 0.40 | 348.8 | 40.5 | 3.62 | ok |
| ours | macos | E2B | cpu | prompt | 128 | 2.97 | 0.57 | 243.8 | 21.0 | 3.51 | ok |
| ours | macos | E2B | cpu | prompt | 512 | 10.84 | 1.38 | 379.5 | 44.9 | 3.46 | ok |
| ours | macos | E2B | cpu | prompt | 1024 | 4.06 | 4.80 | 215.9 | 15.6 | 3.73 | ok |
| ours | macos | E2B | gpu | cold_load | 128 | 2.10 | 0.09 | 1731.2 | 73.2 | 2.60 | ok |
| ours | macos | E2B | gpu | prompt | 128 | 1.49 | 0.03 | 4356.6 | 70.8 | 2.63 | ok |
| ours | macos | E2B | gpu | prompt | 512 | 2.96 | 0.15 | 3643.4 | 66.7 | 2.64 | ok |
| ours | macos | E2B | gpu | prompt | 1024 | 2.63 | 0.22 | 5225.9 | 52.0 | 2.71 | ok |

Files:

- `results/google/android-emulator/20261218T001840.json` (google, android-emulator; prompt, synthetic; 6 older entries replaced): PRELIMINARY: taken while other jobs (Rust/Gradle builds, other agents) were running on the host; load average 34.81 at start, 26.75 at end. Do not compare these numbers with a quiet-machine run. Gallery app entries removed from this file: during this run another app on the shared emulator took the screen, the driver's taps went to it, and its crash logs mixed in earlier crashes. The driver was fixed (focus guard, crash log since run start) and the Gallery part re-run: see 20261218T004858.json and 20261218T010125.json (E4B GPU).
- `results/google/android-emulator/20261218T004858.json` (google, android-emulator; gallery_app; 1 older entries replaced): PRELIMINARY: taken while other jobs (Rust/Gradle builds, other agents) were running on the host; load average 25.36 at start, 86.92 at end. Do not compare these numbers with a quiet-machine run. Gallery-only pass (--gallery-only). The E4B GPU entry failed in the driver (BACK pressed with no keyboard up, fixed since); it was re-run in 20261218T010125.json.
- `results/google/android-emulator/20261218T010125.json` (google, android-emulator; gallery_app): PRELIMINARY: taken while other jobs (Rust/Gradle builds, other agents) were running on the host; load average 63.26 at start, 31.4 at end. Do not compare these numbers with a quiet-machine run.
- `results/google/android-emulator/20261218T020622.json` (google, android-emulator; cache_dir, cold_load, media, quality, tools): PRELIMINARY: taken while other jobs (Rust/Gradle builds, other agents) were running on the host; load average 55.29 at start, 31.24 at end. Do not compare these numbers with a quiet-machine run.
- `results/google/ios-simulator/20261218T000546.json` (google, ios-simulator; prompt; 12 older entries replaced): PRELIMINARY: taken while other jobs (Rust/Gradle builds, other agents) were running on the host; load average 57.52 at start, 34.81 at end. Do not compare these numbers with a quiet-machine run.
- `results/google/ios-simulator/20261218T015728.json` (google, ios-simulator; cache_dir, cold_load, media, quality, tools): PRELIMINARY: taken while other jobs (Rust/Gradle builds, other agents) were running on the host; load average 109.76 at start, 55.29 at end. Do not compare these numbers with a quiet-machine run.
- `results/google/macos/20261217T235532.json` (google, macos; prompt; 12 older entries replaced): PRELIMINARY: taken while other jobs (Rust/Gradle builds, other agents) were running on the host; load average 44.85 at start, 57.52 at end. Do not compare these numbers with a quiet-machine run.
- `results/google/macos/20261218T014142.json` (google, macos; cache_dir, cold_load, media, quality, tools): PRELIMINARY: taken while other jobs (Rust/Gradle builds, other agents) were running on the host; load average 55.58 at start, 109.76 at end. Do not compare these numbers with a quiet-machine run.
- `results/ours/android-emulator/20261218T023900.json` (ours, android-emulator; cold_load, data_dir, media, prompt, pull, quality, tools): PRELIMINARY: taken while other jobs (Rust/Gradle builds, other agents) were running on the host; load average 35.78 at start, 21.78 at end. Do not compare these numbers with a quiet-machine run.
- `results/ours/ios-simulator/20261218T022057.json` (ours, ios-simulator; cold_load, data_dir, media, prompt, quality, tools; 3 older entries replaced): PRELIMINARY: taken while other jobs (Rust/Gradle builds, other agents) were running on the host; load average 43.9 at start, 25.37 at end. Do not compare these numbers with a quiet-machine run.
- `results/ours/ios-simulator/20261218T025847.json` (ours, ios-simulator; pull): PRELIMINARY: taken while other jobs (Rust/Gradle builds, other agents) were running on the host; load average 15.17 at start, 12.36 at end. Do not compare these numbers with a quiet-machine run.
- `results/ours/macos/20261218T015820.json` (ours, macos; cold_load, data_dir, media, prompt, quality, tools; 3 older entries replaced): PRELIMINARY: taken while other jobs (Rust/Gradle builds, other agents) were running on the host; load average 90.99 at start, 42.06 at end. Do not compare these numbers with a quiet-machine run.
- `results/ours/macos/20261218T025809.json` (ours, macos; pull): PRELIMINARY: taken while other jobs (Rust/Gradle builds, other agents) were running on the host; load average 21.78 at start, 15.17 at end. Do not compare these numbers with a quiet-machine run.
