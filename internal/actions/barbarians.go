package actions

import (
	"log"
	"roborok/internal/common"
	"roborok/internal/state"
	"roborok/internal/utils"
	"roborok/internal/vision"
)

// FarmBarbarians attacks a barbarian on the world map and dispatches a
// march against it.
//
// Ported from tasks/Barbarians.py in ndhao164/Rise-of-Kingdoms-Bot and the
// farm_barb state machine in GabrielAgrela/OSROKBOT. The source flow is:
// go to the map, open the search panel, pick the barbarian tab, set the
// level, search, tap the barbarian, tap Attack, create a new troop and
// march, then watch the battle result mail. This port uses the gameplay
// model's "barbarian" class to find a target directly on the map and shares
// the march dispatch with the gathering task.
//
// TODO(detection): the gameplay model has no classes for the map search
// panel (barbarian tab, level +/- buttons, search button) or for the
// popup Attack button, so config.BarbLevel cannot be applied yet and the
// battle-result tracking of the source bot (victory/defeat mail, holding
// position, AP recovery) is not reproduced. Train those classes to enable
// level selection.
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

	// Find a barbarian on the map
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

	if !selectTargetAndMarch(deviceID, adbPath) {
		log.Println("Failed to dispatch barbarian attack march")
		return false
	}

	log.Println("Barbarian attack march dispatched successfully")
	return true
}
