# RoboRok Go Mobile

**Open-source automation for Rise of Kingdoms — Android, Shizuku, Go vision engine.**

Repo: `github.com/ezargg64-lgtm/roborok-go-mobile`
Latest release: **v0.8.2**

---

## Status: Open & Stuck — Contributions Welcome

This project is open-source and functional in several areas, but development has hit a wall on a few core features. We are publishing the current state honestly and inviting contributors to help push it forward.

**What works (verified in build/connection layer):**
- Shizuku connection without root
- Vision modes: Roboflow, Gemini, Hybrid
- Local template matching (locked to 1280×720)
- Gather resource on map + collect city resource
- Farm barbarians (level configurable)
- Alliance help, claim alliance gifts, donate technology
- Produce material (blacksmith position must be recorded manually)
- Mystery Merchant (food/wood only, max 3× per session)
- Captcha detection → bot pauses automatically (no auto-solve by design)
- Floating overlay + mini panel
- Settings UI: 9 feature toggles, barbarian level, gather type

**What is stuck / missing:**
- Auto-upgrade buildings / City Hall rush (state machine exists since v0.8.0, but full in-game cycle not yet proven on device; priority queue and second builder not implemented)
- Auto-research in Academy (no working reference found; must be designed from scratch)
- Auto-training troops (reference exists in fork ndhao164, not yet ported)
- Speedup & resource pack manager
- Expedition / Path of Vengeance (reference exists, not ported)
- Commander level-up + tavern chest opening (reference exists, not ported)
- Auto-claim event milestones, daily quests, VIP chest (reference exists, not ported)
- Auto-locate blacksmith
- Resource type/level selection in gather panel (partial; except gold)
- Lyceum (requires OCR; Gemini vision planned)
- Lost Canyon & Sunset Canyon (reference exists, not ported)
- Gather Gem (stub in original bot too)
- War mail tracking + AP recovery for barbarians (templates embedded, flow not wired)
- Multi-scale template matching (currently locked to 1280×720)
- Tutorial flow for new accounts verified in APK (original bot has it, not proven in our build)

**Honest note:** The "what works" list is verified at build and connection level. Reports of the bot actually operating inside the game from your phone have not yet been confirmed — that is the first thing to test when you press Start.

---

## Why This Project Exists

We wanted a mobile-native Rise of Kingdoms automation tool that runs on Android via Shizuku, without root, without emulators, and with a Go-based vision engine. The architecture separates:

- **Vision** (Gemini / Roboflow / local template matching)
- **State machine** (decision logic)
- **Action layer** (Shizuku `input tap`, screenshot)

This separation makes it possible to extend the bot without rewriting everything. But some features require in-game validation and reference implementations that we haven't been able to complete alone.

---

## How to Contribute

We need help in several areas. If you have experience with any of these, please open an issue or submit a pull request.

**1. In-game validation**
- Run v0.8.2 on your device, press Start, and report what happens.
- Share logs, screenshots, or state transitions.
- Help us prove the upgrade cycle works end-to-end.

**2. Porting reference logic**
- The fork `ndhao164/Rise-of-Kingdoms-Bot` has working references for: Training, ClaimQuests, ClaimVip, Items, Tavern, Expedition, Canyon, Scout, LocateBuildings.
- Porting these to our Go action layer would unlock several stuck features.

**3. Designing from scratch**
- Auto-upgrade priority queue + second builder management.
- Auto-research order (verified: Masonry → Writing → Engineering, not the reverse).
- Power tracking + Glory of Battle milestone claiming.

**4. Vision improvements**
- Multi-scale template matching in pure Go (resize template + NCC at multiple scales).
- OCR via Gemini for Lyceum and power reading.

**5. Stability**
- Crash recovery (relaunch game if it closes).
- Session scheduling for battery saving.
- Telegram notifications for milestones/captcha/errors.

**6. Documentation**
- Improve setup guides.
- Document verified workflows.
- Translate instructions.

---

## Technical Constraints (Important for Contributors)

- APK is built manually **without Gradle**.
- Vision engine is a **pure Go binary** — no cgo, no native libraries.
- Shizuku is used for action execution (no root).
- Gemini is the primary OCR/vision path; local template matching is secondary.
- Incompatible: gocv, PP-OCR/ONNX, TouchMux, Gradle/AAR dependencies.

If your contribution requires native libraries or Gradle, it won't fit the current architecture. But ideas and algorithms (like multi-scale matching) are welcome.

---

## Getting Started

1. Download the latest release: `v0.8.2`
2. Enable Shizuku on your Android device.
3. Fill in your Gemini API key in the Vision settings.
4. Turn on the feature toggles you want to test.
5. Press Start and observe.
6. Report back with logs or issues.

---

## License

This project is open-source. See the LICENSE file in the repository.

---

## Acknowledgments

- Fork `ndhao164/Rise-of-Kingdoms-Bot` for reference implementations.
- The open-source community for state machine patterns and automation ideas.
- Everyone who tests and reports back — your feedback is what keeps this moving.

---

**This project is stuck on a few core features. If you can help, please open an issue. Every contribution matters.**