# IA Gallery — architecture

## Layers

```
 Compose UI (commonMain/ui)          one screen per feature, Material 3, Navigation 3
        │ ViewModels (Koin)
 Features (commonMain/feature/…)     chat sessions, tool loops, games, search indexes
        │
 MeshClient (commonMain/engine)      every model call: the cavs-kmp SDK's CavsMesh API
   ├── SdkMeshClient                 → cavs-kmp → CAVS Mesh runtime (C ABI) → CAVS DB source
   └── DemoMeshClient                → canned answers, for UI work, tests and shim builds
 Catalog (commonMain/catalog)        API.md §3 JSON: bundled, refreshed from the source
 Platform (android/ios/desktopMain)  files dir, RAM, pickers, recorder, speech, device actions
```

- **One door to models.** Screens never touch the SDK directly; they get a `MeshClient` from
  `EngineManager`, which opens `CavsMesh` on the configured source and falls back to the demo
  engine (with the reason shown on the home screen) when the runtime is missing or fails.
- **The SDK switch is one place.** `iag.sdk` in `gradle.properties` selects the shim, a
  composite build of `../cavs/cavs-kmp`, or the published artifacts (`composeApp/build.gradle.kts`).
- **Capabilities gate features.** A catalog entry lists `tasks` and `capabilities` (`text`,
  `image`, `audio`, `tools`, `thinking`, `embed`, `embed_image`, `transcribe`, `speak`,
  `segment`). A feature shows its full UI and says "not supported by this model yet" until a
  model with the capability is in the catalog.
- **State on disk.** Settings, conversations and indexes are JSON files in the platform's data
  directory (Android `filesDir`, iOS `Documents`, desktop `~/Library/Application Support/IA
  Gallery`). The runtime keeps its CAVS DB store under `<data>/mesh`.

## Platforms

| | Android | iOS | desktop |
|---|---|---|---|
| entry | `MainActivity` / `IaGalleryApplication` | `iosApp` (SwiftUI) → `MainViewController()` | `main.kt` |
| default source | `http://10.0.2.2:8787` | `http://127.0.0.1:8787` | `http://127.0.0.1:8787` |
| data dir | `filesDir` | `Documents` | `IAG_DATA_DIR` or the OS app-data folder |
