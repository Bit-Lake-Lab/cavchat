# Our side (slot)

The runner for IA Gallery / cavs-kmp / CAVS Mesh goes here, added by the app and SDK
tracks. Its contract (prompts, settings, result file layout) is in
[../README.md](../README.md#our-side-the-slot); Google's runner in
[../google/](../google/) is the reference implementation of that contract.

Expected entry point: `benchmarks/ours/run-all.sh [--quiet-machine]`, writing
`benchmarks/results/ours/<platform>/<timestamp>.json` for `android-emulator`,
`ios-simulator` and `macos`.
