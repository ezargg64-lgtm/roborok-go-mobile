package actions

import (
	"log"
	"roborok/internal/common"
	"roborok/internal/state"
	"roborok/internal/utils"
	"roborok/internal/vision"
	"time"
)

// selectTargetAndMarch confirms the march for an already-selected map
// target. It is shared by the gathering and barbarian tasks.
//
// In Rise of Kingdoms, tapping a map target opens a popup with an action
// button (Gather / Attack) — callers tap that button first via template
// matching (resource_gather_button / attack_button). Confirming opens the
// troop panel whose final step is the March button, which the gameplay
// model detects as "march_button" (the same pattern ManageScouts uses).
func selectTargetAndMarch(deviceID, adbPath string) bool {
	// Give the target popup a moment to appear
	time.Sleep(1 * time.Second)

	log.Println("Taking screenshot to find march button...")
	detections, err := vision.CaptureAndDetect(deviceID, adbPath)
	if err != nil {
		log.Printf("Error getting detections for march button: %v", err)
		return false
	}

	marchButton := vision.FindDetectionByClass(detections, "march_button", common.MinConfidence)
	if marchButton == nil {
		log.Println("March button not found after selecting target")
		// Close the popup by tapping an empty corner
		utils.TapScreen(deviceID, adbPath, 10, 10)
		return false
	}

	// Click the march button to open the troop dispatch panel
	if err := utils.TapScreen(deviceID, adbPath, int(marchButton.X), int(marchButton.Y)); err != nil {
		log.Printf("Error tapping march button: %v", err)
		return false
	}
	time.Sleep(1 * time.Second)

	// The dispatch panel has its own march confirmation button
	log.Println("Taking screenshot to confirm march...")
	confirmDetections, err := vision.CaptureAndDetect(deviceID, adbPath)
	if err != nil {
		log.Printf("Error getting detections for march confirmation: %v", err)
		return false
	}

	confirmButton := vision.FindDetectionByClass(confirmDetections, "march_button", common.MinConfidence)
	if confirmButton != nil {
		if err := utils.TapScreen(deviceID, adbPath, int(confirmButton.X), int(confirmButton.Y)); err != nil {
			log.Printf("Error tapping march confirmation button: %v", err)
			return false
		}
	}

	log.Println("March dispatched")
	return true
}

// GatherResources sends a march to gather from a resource node on the world
// map.
//
// Ported from tasks/GatherResource.py in ndhao164/Rise-of-Kingdoms-Bot and
// the farm-resources state machine in GabrielAgrela/OSROKBOT. The source
// bots pick the scarcest resource from OCR'd amounts and drive the map
// search panel (magnifier -> resource tab -> level +/- -> search). The
// gameplay model has no classes for OCR amounts, so this port works with
// the nodes the model can already see on the map ("resource_node",
// "goldmine"); config.GatherResourceType is honoured for gold (the
// "goldmine" class) and otherwise the first visible node is used. The
// popup Gather button is covered by template matching.
//
// TODO(detection): drive the map search panel with the harvested
// templates (as FarmBarbarians now does) to restore the source flow's
// resource-type and node-level selection for all resource types.
func GatherResources(
	deviceID string,
	gameView string,
	detections []common.Detection,
	adbPath string,
	config common.TaskConfig,
	instanceState *state.InstanceState,
) bool {
	log.Printf("Gathering resources on device %s (type: %s)", deviceID, config.GatherResourceType)

	// If we're in city view, we need to go to the map view first
	if gameView == "city" {
		if !NavigateToMap(deviceID, gameView, detections, adbPath, config, instanceState) {
			log.Println("Failed to navigate to map view")
			return false
		}
		// We need fresh detections after navigation
		return false
	}

	// Prefer a goldmine node when gold was requested; otherwise use any
	// visible resource node.
	targetClasses := []string{"resource_node"}
	if config.GatherResourceType == "gold" {
		targetClasses = []string{"goldmine", "resource_node"}
	}

	node := vision.FindDetectionByClasses(detections, targetClasses, common.MinConfidence)
	if node == nil {
		log.Println("No resource node detected on the map")
		return false
	}

	// Tap the resource node to select it
	log.Printf("Selecting resource node (%s) at (%.1f, %.1f)", node.Class, node.X, node.Y)
	if err := utils.TapScreen(deviceID, adbPath, int(node.X), int(node.Y)); err != nil {
		log.Printf("Error tapping resource node: %v", err)
		return false
	}

	// The popup's Gather button is template-matched (the gameplay model
	// has no class for it); if it is not found, the shared march dispatch
	// below still gets its chance via the march button.
	tapTemplate(deviceID, adbPath, "resource_gather_button")

	if !selectTargetAndMarch(deviceID, adbPath) {
		log.Println("Failed to dispatch gathering march")
		return false
	}

	log.Println("Gathering march dispatched successfully")
	return true
}
