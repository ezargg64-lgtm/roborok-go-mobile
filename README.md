# RoboRok-Go Mobile — Rise of Kingdoms bot that runs on your phone

> **Fork of [jnesss/roborok-go](https://github.com/jnesss/roborok-go)** (Apache-2.0). All credit for the original bot, its Roboflow models and training data goes to the upstream author. This fork ports it from BlueStacks/emulator to a **real Android phone**.

## What changed in this fork

- **On-device mode for the Go core** — set `"adb_path": "local"` in the config and the bot runs its shell commands (`input tap`, `screencap`, `am`, `monkey`) directly on the phone instead of through a host PC's ADB. The original ADB mode is unchanged. See `config.mobile.example.json`.
- **Android APK wrapper** (`android-app/`) — a thin app that bundles the Go binary (arm64) and launches it with shell-level privileges via **[Shizuku](https://github.com/RikkaApps/Shizuku)** (no root). Its settings screen (Koneksi / Vision / Fitur / Pengaturan / Bot sections) lets you pick the vision provider (Roboflow / Gemini / Hybrid), enter the API keys, flip every per-instance feature flag with switches, and set the barbarian level and gathering resource type — all values persist in SharedPreferences, so nothing has to be re-entered or hand-edited in config files.
  - Kotlin sources: `android-app/app/src/main/java/`
  - Equivalent Java sources used for the manual (Gradle-free) build: `android-app/manual-src/`
  - Prebuilt APK: see the GitHub **Releases** page.
- **Daily-task features ported from two Python bots** (see Credits): collecting, alliance help, alliance gifts & technology donation, world-map gathering, barbarian farming, materials production, mystery merchant, and a captcha guard.
- **Hybrid vision** — Roboflow detections remain the primary "eyes", and a **local template-matching layer** (pure Go, normalized cross-correlation, no OpenCV/cgo) covers the UI elements the Roboflow model has no classes for: the map search panel, the popup Gather/Attack buttons, the blacksmith production button, the mystery merchant, alliance gift claims, and the verification screens. Templates live in `internal/vision/templates/` (captured at 1280x720 by the source project — matching is single-scale, so it works best near that resolution).
- **Pluggable AI vision provider** (`global.vision_provider`: `roboflow` | `gemini` | `hybrid`) — gameplay detection can run on Google Gemini instead of (or alongside) Roboflow: `gemini` asks Gemini to locate the same gameplay classes, `hybrid` runs Roboflow first and asks Gemini only for the labels Roboflow missed. Needs a free Gemini API key from [Google AI Studio](https://aistudio.google.com/app/apikey) in `global.gemini_api_key` (model configurable via `global.gemini_model`, default `gemini-2.5-flash`). The tutorial flow always stays on Roboflow. In the app, the provider and both API keys are set in the **Vision** section.

### Ported features & config flags

Per-instance flags (under `instances.<name>` in `config.json`):

| Flag | Feature | Notes |
| --- | --- | --- |
| `collect_resources` | Collect finished resources/troops from city buildings (farm, lumber mill, quarry, goldmine, barracks, ranges, stable, siege workshop, alliance center) | Every 5 min |
| `farm_barbarians` | Attack barbarians and dispatch a march — primary flow drives the map search panel with templates (level via `gameplay.barbarian_level`), with on-map Roboflow detection as fallback | Target level via `gameplay.barbarian_level` |
| `gather_resources` | Send a march to gather from a visible resource node (`gold` prefers goldmine nodes); the popup Gather button is template-matched | Resource type via `gameplay.gather_resource_type`: `food` / `wood` / `stone` / `gold` / `any` |
| `produce_materials` | Material production at the blacksmith (production button template-matched; produces a balanced batch of all four materials) | Needs the blacksmith position recorded in state, or its panel already open (see limitations) |
| `buy_mystery_merchant` | Buy resource-priced offers at the mystery merchant (food/wood buttons template-matched, free refresh included; gem offers are never tapped) | Every 30 min |
| `enable_captcha_guard` | Pause the bot and log clearly when a verification/captcha screen is detected (template-matched), so a human can solve it | No paid solver APIs |

Alliance help (request + provide) is always on: it fires only when the game shows the `alliance_help_available` / `alliance_help_requested` indicators. Alliance gift claiming and technology donation are also always on, on a 30-minute cooldown, following the source bot's menu flows.

**Current limitations**
- Template matching is **single-scale**: the templates were captured at 1280x720, so scores drop on very different resolutions (Roboflow detections are unaffected). The affected steps are the template-driven ones listed above.
- Materials production needs the blacksmith's position: the gameplay model has no blacksmith class and the source bot's one-time grid-scan + OCR building discovery is not ported, so until a position is recorded in the instance state the task only runs when the blacksmith panel is already open. Without OCR, the source's "produce the scarcest material" choice is replaced by a balanced batch of all four materials.
- Gathering still picks nodes from Roboflow detections (only gold is distinguishable); the source's OCR-driven scarcest-resource choice and search-panel type/level selection for all types are not ported yet.
- Barbarian battle-result tracking (victory/defeat mail, hold position, AP recovery) is not reproduced; the templates for it are embedded but unused so far.
- Remaining gaps are marked `TODO(detection)` / `TODO(captcha)` in the code.

## Credits

- Original bot, Roboflow models and training data: [jnesss/roborok-go](https://github.com/jnesss/roborok-go)
- Collecting, alliance, gathering, barbarians, materials, mystery merchant and verification flows adapted from [ndhao164/Rise-of-Kingdoms-Bot](https://github.com/ndhao164/Rise-of-Kingdoms-Bot) (MIT). The UI template images in `internal/vision/templates/` also come from that project (MIT) — see the NOTICE file there.
- Farm state machines and the captcha pause-and-notify pattern adapted from [GabrielAgrela/OSROKBOT](https://github.com/GabrielAgrela/OSROKBOT) (MIT)

## Requirements

- Android phone (arm64), Rise of Kingdoms installed
- [Shizuku](https://github.com/RikkaApps/Shizuku) installed and activated (wireless debugging works)
- A free [Roboflow](https://roboflow.com) account + API key — the upstream models/datasets are public on Roboflow Universe (`rok_tutorial`, `rok_gameplay`), so no training is needed; fork the dataset and train in one click if you want your own copy.

## Build the Go binary for Android

```
CGO_ENABLED=0 GOOS=android GOARCH=arm64 go build -trimpath -ldflags "-s -w" \
  -o android-app/app/src/main/jniLibs/arm64-v8a/libroborok.so .
```

Then build `android-app/` with Android Studio/Gradle as usual.

## License

Apache-2.0, same as upstream — see `LICENSE`.

---

# RoboRok: Rise of Kingdoms Automation with Roboflow Vision AI

A sophisticated automation system that uses Roboflow's computer vision capabilities to intelligently play Rise of Kingdoms. This project demonstrates integration of computer vision AI with game automation.

![RoboRok in action](images/detecting2.png)

## 🚀 Quickstart Guide (5 Minutes)

1. **Prerequisites:**
   - Go 1.16+
   - BlueStacks emulator
   - ADB tools
   - Roboflow account

2. **Setup:**
   ```bash
   # Clone the repository
   git clone https://github.com/jnesss/roborok.git
   cd roborok

   # Configure your environment
   cp config.example.json config.json
   # Edit config.json with your Roboflow API key and device ID
   
   # Build the application
   go build
   ```

3. **Run:**
   ```bash
   ./roborok
   ```

Watch the [demo video](https://www.youtube.com/watch?v=Z8XkNGI6F4w) to see it in action (9 minutes)!

## 🔍 Project Overview

RoboRok connects Roboflow's powerful computer vision with ADB commands to automate gameplay in Rise of Kingdoms. This initial version automates:

- The tutorial sequence with civilization selection
- Resource gathering and building placement
- Early game optimization

### System Architecture

```
┌─────────────────┐     ┌───────────────┐     ┌────────────────┐
│                 │     │               │     │                │
│ Vision System   │────▶│ Game State    │────▶│ Action System  │
│ (Roboflow API)  │     │ Management    │     │ (ADB Commands) │
│                 │     │               │     │                │
└─────────────────┘     └───────────────┘     └────────────────┘
```

## 🧠 Computer Vision Integration

RoboRok uses two distinct Roboflow models:

1. **Tutorial Detection Model** - Identifies UI elements during the initial, laborious ROK tutorial
2. **Gameplay Detection Model** - Recognizes buildings, resources, and game state during regular game play

[Learn more about the models and training data](./TRAINING_DATA.md)

## 🎮 RoboRok in Action

### Tutorial Automation
![Tutorial Detection](images/detecting2.png)
The system precisely identifies tutorial elements with high confidence scores (often >95%), ensuring reliable automation of the tedious tutorial sequence.

### Gameplay Analysis
![Gameplay Detection](images/detecting3.png)
During normal gameplay, RoboRok analyzes the screen to detect multiple game elements simultaneously, enabling intelligent decision-making.

### Console Interface
![Command Interface](images/running.png)
The intuitive command interface lets you control the automation in real-time.

## ⚙️ Features

- **Computer Vision Integration:** Uses Roboflow's vision AI to detect game elements and make decisions
- **Multi-Instance Management:** Control multiple game instances with a single application
- **Tutorial Automation:** Automatically completes the tutorial with your preferred civilization
- **Building Optimization:** Smart building placement and upgrade sequencing
- **Resource Management:** Efficiently harvests resources and completes tasks (coming soon..)

## 🛠️ Technical Details

RoboRok is built with Go and follows a modular architecture:

- **Instance Manager:** Coordinates multiple game instances
- **Vision System:** Integrates with Roboflow for visual recognition
- **Action System:** Implements game actions (upgrading, training, etc.)
- **State Management:** Tracks and persists game state

## 📊 Results

The system successfully automates the early game with high reliability:
- Tutorial completion: 95% success rate
- Initial city tree clearing rate: 80% success rate
- Building placement accuracy up to City Hall level 5: 60% success rate (improving quickly though!)

## 🔧 Setup and Configuration

See the [detailed setup guide](./SETUP.md) for complete installation instructions.

## 🧪 Training Your Own Models

You can train your own computer vision model for RoboRok! Roboflow is awesome! You'll love using it! Follow our [training guide](./TRAINING_DATA.md).

## 📝 License

This project is licensed under the Apache 2.0 License - see the [LICENSE](LICENSE) file for details.
