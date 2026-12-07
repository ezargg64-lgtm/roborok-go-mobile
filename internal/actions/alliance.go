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

// The remaining sections of tasks/Alliance.py (ndhao164/Rise-of-Kingdoms-Bot)
// — GIFTS and TECHNOLOGY — navigate the alliance menu with fixed
// coordinates and template-matched buttons. The coordinates below are the
// source's, in its 1280x720 space, scaled to the actual screen by the
// helpers in template_helpers.go. The flows assume the city home GUI (with
// its bottom menu) is showing, as in the source.

// allianceButtonPos is the alliance button on the city home GUI.
var allianceButtonPos = [2]int{1030, 670}

// openAllianceMenu taps the alliance button on the home GUI.
func openAllianceMenu(deviceID, adbPath string, scrW, scrH int) bool {
	if !tapScaled(deviceID, adbPath, scrW, scrH, allianceButtonPos[0], allianceButtonPos[1]) {
		return false
	}
	time.Sleep(3 * time.Second)
	return true
}

// closeAllianceMenu leaves the alliance screens with the back key.
func closeAllianceMenu(deviceID, adbPath string) {
	if err := utils.PressKey(deviceID, adbPath, "4"); err != nil {
		log.Printf("Error leaving alliance menu: %v", err)
	}
	time.Sleep(1 * time.Second)
}

// ClaimAllianceGifts claims the alliance gifts: rare gifts one by one via
// the claim button template, then normal gifts with claim-all, then the
// white crystal treasure.
//
// Ported from the GIFTS section of tasks/Alliance.py in
// ndhao164/Rise-of-Kingdoms-Bot.
func ClaimAllianceGifts(
	deviceID string,
	gameView string,
	detections []common.Detection,
	adbPath string,
	config common.TaskConfig,
	instanceState *state.InstanceState,
) bool {
	log.Printf("Claiming alliance gifts on device %s", deviceID)

	if gameView != "city" {
		log.Println("Not in city view, cannot claim alliance gifts")
		return false
	}

	scrW, scrH := screenSize(deviceID, adbPath)

	if !openAllianceMenu(deviceID, adbPath, scrW, scrH) {
		return false
	}
	defer closeAllianceMenu(deviceID, adbPath)

	// Enter the gifts page
	if !tapScaled(deviceID, adbPath, scrW, scrH, 885, 560) {
		return false
	}
	time.Sleep(2 * time.Second)

	claimed := 0

	// Rare gifts: claim one by one while claim buttons are visible
	if !tapScaled(deviceID, adbPath, scrW, scrH, 930, 205) {
		return false
	}
	time.Sleep(1 * time.Second)
	for i := 0; i < 20; i++ {
		if !tapTemplate(deviceID, adbPath, "alliance_gifts_claim_button") {
			break
		}
		claimed++
	}

	// Normal gifts: claim all at once
	if !tapScaled(deviceID, adbPath, scrW, scrH, 670, 205) {
		return false
	}
	time.Sleep(1 * time.Second)
	if !tapScaled(deviceID, adbPath, scrW, scrH, 1110, 205) {
		return false
	}
	time.Sleep(1 * time.Second)

	// White crystal treasure
	if !tapScaled(deviceID, adbPath, scrW, scrH, 330, 410) {
		return false
	}
	time.Sleep(1 * time.Second)

	log.Printf("Alliance gifts claimed (rare gifts tapped: %d)", claimed)
	return true
}

// DonateAllianceTechnology donates to the officer-recommended alliance
// technology: open the technology page, tap the recommended technology
// (just below its "recommended" marker), then tap the donate button
// repeatedly.
//
// Ported from the TECHNOLOGY section of tasks/Alliance.py in
// ndhao164/Rise-of-Kingdoms-Bot.
func DonateAllianceTechnology(
	deviceID string,
	gameView string,
	detections []common.Detection,
	adbPath string,
	config common.TaskConfig,
	instanceState *state.InstanceState,
) bool {
	log.Printf("Donating alliance technology on device %s", deviceID)

	if gameView != "city" {
		log.Println("Not in city view, cannot donate alliance technology")
		return false
	}

	scrW, scrH := screenSize(deviceID, adbPath)

	if !openAllianceMenu(deviceID, adbPath, scrW, scrH) {
		return false
	}
	defer closeAllianceMenu(deviceID, adbPath)

	// Enter the technology page
	if !tapScaled(deviceID, adbPath, scrW, scrH, 760, 560) {
		return false
	}
	time.Sleep(5 * time.Second)

	// The recommended technology sits just below its marker; the source
	// taps 60px (in 720p space) under the marker.
	rx, ry, found := findTemplate(deviceID, adbPath, "alliance_tech_recommend")
	if !found {
		log.Println("No officer's recommendation marker found")
		return false
	}
	if err := utils.TapScreen(deviceID, adbPath, rx, ry+scaleY(scrH, 60)); err != nil {
		log.Printf("Error tapping recommended technology: %v", err)
		return false
	}
	time.Sleep(1 * time.Second)

	dx, dy, found := findTemplate(deviceID, adbPath, "alliance_tech_donate")
	if !found {
		log.Println("Alliance technology donate button not found")
		return false
	}
	// Donate as many times as the button allows (source taps 20 times)
	for i := 0; i < 20; i++ {
		if err := utils.TapScreen(deviceID, adbPath, dx, dy); err != nil {
			log.Printf("Error tapping donate button: %v", err)
			return false
		}
		time.Sleep(50 * time.Millisecond)
	}

	log.Println("Alliance technology donations sent")
	return true
}
