# CMF Buds 2a Companion (`B185` — Dark Grey)

A complete, **non-root, 100% offline** Android companion app (`minSdk 33`, `targetSdk 36`, Kotlin + Jetpack Compose + Material 3 Expressive, `arm64-v8a`) engineered for the **CMF by Nothing Buds 2a (Dark Grey, Model `B185`)**, designed tablet-first for the **12.1-inch landscape Redmi Pad Pro 5G (Android 16 / HyperOS 3)** while adapting cleanly to portrait.

Zero `INTERNET` permission is requested — any transitive permission is explicitly stripped in `AndroidManifest.xml` and verified in CI.

## Highlights
- **Track 1 — 1:1 PBR Rigged 3D Model (`tools/build_cmf_buds_2a.py`):**
  Headless Blender 4.0+ generator producing `app/src/main/assets/models/cmf_buds_2a.glb` (`848 KB`), exact 1:1 physical dimensions (`54.7 × 54.7 × 23.0 mm` case, `32.5 × 20.3 × 24.3 mm` earbuds), matte charcoal vs. glossy piano-black charging wells & inner chambers, top-left corner glossy dial puck, `"BUDS 2A"` interior dot-matrix print, `"cmf by NOTHING"` top lid mark, gold pogo pins, ringed left vs. smooth right touch dimples, and 60 fps embedded animations (`OpenAndReveal` + looping `IdleHover`).
- **Track 2 — Verified `B185` RFCOMM Engine (`protocol/`):**
  Built from `ear-web`, `nothingctl`, and real Redmi Pad Pro 5G `btsnoop_hci` captures (`docs/B185_PROTOCOL.md`). Dynamic SDP lookup (`aeac4a03-dff5-498f-843a-34487cf133eb` & `df21fe2c-2515-4fdb-8886-f12c4d67927c`), payload-only RX CRC-16/MODBUS verification, verified **Ultra Bass (`0xF051`) levels 1–5** and **1-byte Low Latency (`0xF040`)** writes, passive `0xE0xx` push listener, **Safe Read-Only Opcode Scanner (`0xC000..0xC0FF`)**, and **Live Packet Console (`CMFBuds2a_RFCOMM`)** with 1-tap ZIP export.
- **Track 3 — Shizuku `UID 2000` UserService (`shizuku/`, `automation/`, `audio/`):**
  Android 16 / `UID 2000`-safe `IBluetoothManager` binder proxy reflection (never calls `BluetoothAdapter.getDefaultAdapter()` blindly in shell process). Includes Nothing X conflict guard, single-device disconnect/reconnect (keeps Bluetooth mouse connected), 15-min idle ANC Off + ACK + auto-disconnect engine, per-app codec/EQ/VoIP rules, VoIP HFP Lock, live RF/codec telemetry from `dumpsys bluetooth_manager`, 10-band bass-taming AutoEQ + Night Dialogue Compressor, local Tablet-Mic Conversation Awareness, and screen-off Volume Up + Down ANC chord.
- **Track 4 — Expressive Centered Pop-up & Continuous 120 Hz AGSL Halftone Wave (`popup/`):**
  `CompanionDeviceManager` presence + ACL/A2DP + BLE Fast Pair `0xFE2C` wake-up → `SharedTransitionLayout` morph from luminous top pill to centered `560dp × 330dp` landscape glassmorphic card (`28dp` radius, Android 16 backdrop blur) → continuous zero-recomposition 120 Hz AGSL dot-matrix halftone wave flowing behind and around the interactive 3D SceneView earbuds **even after connected**!
- **Track 5 — Dashboard, Room Analytics, Tiles, Tests & CI:**
  Adaptive 4-tab Material 3 Expressive dashboard (`Home`, `Analytics`, `Automation`, `Setup`), Room DB battery burn rate (`%/hr` ANC On vs. Off) & L/R imbalance chart, 3 Quick Settings Tiles (**ANC Cycle**, **VoIP Lock**, **Disconnect/Reconnect**), Android 16 **Live Updates** ongoing pill notification, JUnit tests, and `.github/workflows/android-build.yml` uploading the ready-to-install `arm64-v8a` APK artifact.

## Build & Download APK (No PC Needed)
1. Open the **Actions** tab on GitHub for this repository.
2. Select the latest **Android ARM64 Build** run (or click **Run workflow**).
3. Download the `cmf-buds-2a-companion-arm64-debug` artifact and install the APK on your Redmi Pad Pro 5G.
4. On HyperOS 3: grant **Allow Restricted Settings** in App Info before enabling **Display Over Other Apps**, enable **Autostart & Unrestricted Battery**, and optionally start **Shizuku**.
