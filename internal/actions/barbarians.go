package actions

import (
	"log"
	"roborok/internal/common"
	"roborok/internal/state"
	"roborok/internal/utils"
	"roborok/internal/vision"
	"time"
)

// setBarbarianSearchLevel sets the barbarian level in the map search
// panel without OCR (the source bot reads the level with OCR and drags
// the slider). Here the slider is tapped at its minimum position — the
// source's slider geometry puts level 1 at (168, 405) in 1280x720 space —
// and the "+" button template is then tapped once per additional level.
func setBarbarianSearchLevel(deviceID, adbPath string, scrW, scrH, level int) {
	if level < 1 {
		level = 1
	}

	// Reset to the minimum level via the slider's left end
	if !tapScaled(deviceID, adbPath, scrW, scrH, 168, 405) {
		return
	}
	time.Sleep(500 * time.Millisecond)

	// Insurance: step down a few times (clamped at level 1) in case the
	// slider tap did not land exactly on the minimum.
	if dx, dy, found := findTemplate(deviceID, adbPath, "decreasing_button"); found {
		for i := 0; i < 3; i++ {
			if err := utils.TapScreen(deviceID, adbPath, dx, dy); err != nil {
				break
			}
			time.Sleep(150 * time.Millisecond)
		}
	}

	if level == 1 {
		return
	}

	ix, iy, found := findTemplate(deviceID, adbPath, "increasing_button")
	if !found {
		log.Printf("Increasing button not found; barbarian level stays at 1 (target %d)", level)
		return
	}
	for i := 1; i < level; i++ {
		if err := utils.TapScreen(deviceID, adbPath, ix, iy); err != nil {
			log.Printf("Error tapping increasing button: %v", err)
			return
		}
		time.Sleep(150 * time.Millisecond)
	}
	log.Printf("Barbarian search level set to %d", level)
}

// farmBarbariansViaSearchPanel runs the source bots' primary flow: open
// the map search panel, pick the barbarian tab, set the level, search,
// tap the found barbarian at screen center, tap Attack and march. It
// returns false when any template-driven step fails so the caller can
// fall back to the Roboflow detection flow; UI it opened is closed again
// in that case.
func farmBarbariansViaSearchPanel(deviceID, adbPath string, level int) bool {
	scrW, scrH := screenSize(deviceID, adbPath)

	cleanup := func() {
		// Leave the search panel / popup again
		utils.PressKey(deviceID, adbPath, "4")
		time.Sleep(500 * time.Millisecond)
	}

	// Open the search panel (magnifier icon, fixed position in the source)
	if !tapScaled(deviceID, adbPath, scrW, scrH, 60, 540) {
		return false
	}
	time.Sleep(1 * time.Second)

	// Pick the barbarian tab
	if !tapScaled(deviceID, adbPath, scrW, scrH, 255, 640) {
		cleanup()
		return false
	}
	time.Sleep(1 * time.Second)

	setBarbarianSearchLevel(deviceID, adbPath, scrW, scrH, level)

	// Run the search
	if !tapTemplate(deviceID, adbPath, "resource_search_button") {
		log.Println("Search button not found in the barbarian search panel")
		cleanup()
		return false
	}
	time.Sleep(2 * time.Second)

	// If the search button is still visible the panel is still open,
	// meaning no barbarian was found at this level (the source bot bumps
	// the level and retries; here the task simply reports failure and the
	// next run tries again).
	if _, _, found := findTemplate(deviceID, adbPath, "resource_search_button"); found {
		log.Println("Barbarian search found no target at this level")
		cleanup()
		return false
	}

	// The game centers on the found barbarian; tap the screen center to
	// select it
	if !tapScaled(deviceID, adbPath, scrW, scrH, 640, 320) {
		cleanup()
		return false
	}
	time.Sleep(1 * time.Second)

	// Tap the Attack button on the barbarian popup
	if !tapTemplate(deviceID, adbPath, "attack_button") {
		log.Println("Attack button not found on the barbarian popup")
		cleanup()
		return false
	}

	if !selectTargetAndMarch(deviceID, adbPath) {
		log.Println("Failed to dispatch barbarian attack march")
		return false
	}

	log.Println("Barbarian attack march dispatched via search panel")
	return true
}

// FarmBarbarians attacks a barbarian on the world map and dispatches a
// march against it.
//
// Ported from tasks/Barbarians.py in ndhao164/Rise-of-Kingdoms-Bot and
// the farm_barb state machine in GabrielAgrela/OSROKBOT. The primary flow
// follows the sources: open the map search panel, set the configured
// level (config.BarbLevel), search and attack — driven by the harvested
// templates (resource_search_button, increasing/decreasing buttons,
// attack_button). When a template step fails, it falls back to finding a
// barbarian directly on the map with the gameplay model's "barbarian"
// class.
//
// TODO(detection): the battle-result tracking of the source bot
// (victory/defeat mail via the victory_mail/defeat_mail templates,
// holding position, AP recovery) is still not reproduced.
func FarmBarbarians(
	deviceID string,
	gameView string,
	detections []common.Detection,
	adbPath string,
	config common.TaskConfig,
	instanceState *state.InstanceState,
) bool {
	log.Printf("Farming barbarians on device %s (target level: %d)", deviceID, config.BarbLevel)

	// If we're in city view, we need to go to the map view first
	if gameView == "city" {
		if !NavigateToMap(deviceID, gameView, detections, adbPath, config, instanceState) {
			log.Println("Failed to navigate to map view")
			return false
		}
		// We need fresh detections after navigation
		return false
	}

	// Primary flow: the search panel, as in the source bots
	if farmBarbariansViaSearchPanel(deviceID, adbPath, config.BarbLevel) {
		return true
	}
	log.Println("Search panel flow failed, falling back to on-map barbarian detection")

	// Fallback: find a barbarian already visible on the map
	barbarian := vision.FindDetectionByClass(detections, "barbarian", common.MinConfidence)
	if barbarian == nil {
		log.Println("No barbarian detected on the map")
		return false
	}

	// Tap the barbarian to select it
	log.Printf("Selecting barbarian at (%.1f, %.1f)", barbarian.X, barbarian.Y)
	if err := utils.TapScreen(deviceID, adbPath, int(barbarian.X), int(barbarian.Y)); err != nil {
		log.Printf("Error tapping barbarian: %v", err)
		return false
	}

	// The popup's Attack button, when it appears, is template-matched;
	// either way the shared march dispatch takes over from here.
	tapTemplate(deviceID, adbPath, "attack_button")

	if !selectTargetAndMarch(deviceID, adbPath) {
		log.Println("Failed to dispatch barbarian attack march")
		return false
	}

	log.Println("Barbarian attack march dispatched successfully")
	return true
}
