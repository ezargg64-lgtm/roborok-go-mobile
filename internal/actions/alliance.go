package actions

import (
	"log"
	"roborok/internal/common"
	"roborok/internal/state"
	"roborok/internal/utils"
	"roborok/internal/vision"
	"time"
)

// tapAllianceHelpButton takes a fresh screenshot and taps the
// alliance_help_button if one is visible. It is the shared final step of
// requesting and providing alliance help, mirroring the help-button tap the
// build order flow already performs after starting a building.
func tapAllianceHelpButton(deviceID, adbPath string) bool {
	log.Println("Taking screenshot to find alliance help button...")
	detections, err := vision.CaptureAndDetect(deviceID, adbPath)
	if err != nil {
		log.Printf("Error getting detections for alliance help button: %v", err)
		return false
	}

	helpButton := vision.FindDetectionByClass(detections, "alliance_help_button", common.MinConfidence)
	if helpButton == nil {
		log.Println("No alliance help button found")
		return false
	}

	log.Printf("Clicking alliance help button at (%.1f, %.1f)...", helpButton.X, helpButton.Y)
	if err := utils.TapScreen(deviceID, adbPath, int(helpButton.X), int(helpButton.Y)); err != nil {
		log.Printf("Error tapping alliance help button: %v", err)
		return false
	}

	time.Sleep(500 * time.Millisecond)
	return true
}

// RequestAllianceHelp asks alliance members for help with our own building /
// research timers when the game shows that help can be requested
// (alliance_help_available indicator).
//
// Ported from the HELP section of tasks/Alliance.py in
// ndhao164/Rise-of-Kingdoms-Bot, re-implemented with Roboflow detections
// instead of fixed coordinates and template images.
func RequestAllianceHelp(
	deviceID string,
	gameView string,
	detections []common.Detection,
	adbPath string,
	config common.TaskConfig,
	instanceState *state.InstanceState,
) bool {
	log.Printf("Requesting alliance help on device %s", deviceID)

	indicator := vision.FindDetectionByClass(detections, "alliance_help_available", common.MinConfidence)
	if indicator == nil {
		log.Println("No alliance help request indicator detected")
		return false
	}

	// Open the help panel via the indicator
	if err := utils.TapScreen(deviceID, adbPath, int(indicator.X), int(indicator.Y)); err != nil {
		log.Printf("Error tapping alliance help indicator: %v", err)
		return false
	}
	time.Sleep(1 * time.Second)

	if !tapAllianceHelpButton(deviceID, adbPath) {
		return false
	}

	log.Println("Alliance help requested")
	return true
}

// ProvideAllianceHelp helps alliance members whose help requests are
// showing (alliance_help_requested indicator) by opening the help panel and
// pressing the help button.
//
// Ported from the HELP section of tasks/Alliance.py in
// ndhao164/Rise-of-Kingdoms-Bot, re-implemented with Roboflow detections.
func ProvideAllianceHelp(
	deviceID string,
	gameView string,
	detections []common.Detection,
	adbPath string,
	config common.TaskConfig,
	instanceState *state.InstanceState,
) bool {
	log.Printf("Providing alliance help on device %s", deviceID)

	indicator := vision.FindDetectionByClass(detections, "alliance_help_requested", common.MinConfidence)
	if indicator == nil {
		log.Println("No alliance help requested indicator detected")
		return false
	}

	// Open the help panel via the indicator
	if err := utils.TapScreen(deviceID, adbPath, int(indicator.X), int(indicator.Y)); err != nil {
		log.Printf("Error tapping alliance help requested indicator: %v", err)
		return false
	}
	time.Sleep(1 * time.Second)

	if !tapAllianceHelpButton(deviceID, adbPath) {
		return false
	}

	log.Println("Alliance help provided")
	return true
}

// ClaimAllianceGifts is intentionally not implemented yet.
//
// The GIFTS section of tasks/Alliance.py (ndhao164/Rise-of-Kingdoms-Bot)
// navigates the alliance menu with fixed coordinates and template-matched
// claim buttons. The Roboflow gameplay model has no detection classes for
// the alliance menu tabs or the gift claim buttons, so the flow cannot be
// reproduced with detections today.
//
// TODO(detection): train gameplay-model classes for the alliance gifts tab
// and the gift claim / claim-all buttons, then implement this task following
// the source flow: open alliance menu -> GIFTS -> claim rare gifts one by
// one -> claim normal gifts with claim-all -> claim the crystal treasure.
