# RoboRok-Go Mobile — Rise of Kingdoms bot that runs on your phone

> **Fork of [jnesss/roborok-go](https://github.com/jnesss/roborok-go)** (Apache-2.0). All credit for the original bot, its Roboflow models and training data goes to the upstream author. This fork ports it from BlueStacks/emulator to a **real Android phone**.

## What changed in this fork

- **On-device mode for the Go core** — set `"adb_path": "local"` in the config and the bot runs its shell commands (`input tap`, `screencap`, `am`, `monkey`) directly on the phone instead of through a host PC's ADB. The original ADB mode is unchanged. See `config.mobile.example.json`.
- **Android APK wrapper** (`android-app/`) — a thin app that bundles the Go binary (arm64) and launches it with shell-level privileges via **[Shizuku](https://github.com/RikkaApps/Shizuku)** (no root). You enter your Roboflow API key in the app, press Start, and the bot plays on the phone itself.
  - Kotlin sources: `android-app/app/src/main/java/`
  - Equivalent Java sources used for the manual (Gradle-free) build: `android-app/manual-src/`
  - Prebuilt APK: see the GitHub **Releases** page.
- **Daily-task features ported from two Python bots** (see Credits): collecting, alliance help, world-map gathering, barbarian farming, a captcha guard, plus materials production and mystery merchant wired in behind config flags. All flows were re-implemented with Roboflow detections — no Python, no template matching.

### Ported features & config flags

Per-instance flags (under `instances.<name>` in `config.json`):

| Flag | Feature | Notes |
| --- | --- | --- |
| `collect_resources` | Collect finished resources/troops from city buildings (farm, lumber mill, quarry, goldmine, barracks, ranges, stable, siege workshop, alliance center) | Every 5 min |
| `farm_barbarians` | Attack barbarians found on the world map and dispatch a march | Target level via `gameplay.barbarian_level` (see limitations) |
| `gather_resources` | Send a march to gather from a visible resource node (`gold` prefers goldmine nodes) | Resource type via `gameplay.gather_resource_type`: `food` / `wood` / `stone` / `gold` / `any` |
| `produce_materials` | Material production at the blacksmith | ⚠️ Waiting on detection classes (see limitations) |
| `buy_mystery_merchant` | Buy resource-priced offers at the mystery merchant | ⚠️ Waiting on detection classes (see limitations) |
| `enable_captcha_guard` | Pause the bot and log clearly when a verification/captcha screen is detected, so a human can solve it | No paid solver APIs |

Alliance help (request + provide) is always on: it fires only when the game shows the `alliance_help_available` / `alliance_help_requested` indicators.

**Current limitations** — the Roboflow gameplay model has no classes yet for: the map search panel (resource/barbarian tabs, level +/-, search button), the popup Gather/Attack buttons, the blacksmith & material icons, the mystery merchant icon & buy buttons, alliance gift claim buttons, and the verification screens. The affected steps are marked `TODO(detection)` in the code; the tasks are structured so they start working once those classes are trained into the model.

## Credits

- Original bot, Roboflow models and training data: [jnesss/roborok-go](https://github.com/jnesss/roborok-go)
- Collecting, alliance, gathering, barbarians, materials, mystery merchant and verification flows adapted from [ndhao164/Rise-of-Kingdoms-Bot](https://github.com/ndhao164/Rise-of-Kingdoms-Bot) (MIT)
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
