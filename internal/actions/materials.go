package actions

import (
	"log"
	"roborok/internal/common"
	"roborok/internal/state"
	"roborok/internal/utils"
	"time"
)

// materialIconPositions are the four material icons in the blacksmith
// production panel, in the source bot's 1280x720 space:
// leather, iron, ebony, bone (left to right).
var materialIconPositions = [][2]int{
	{765, 230},
	{860, 230},
	{950, 230},
	{1045, 230},
}

// ProduceMaterials starts material production at the blacksmith.
//
// Ported from tasks/Materials.py in ndhao164/Rise-of-Kingdoms-Bot. The
// source flow is: return to the city, tap the blacksmith, tap the produce
// button (found by template matching), read the four material amounts
// with OCR, then tap the scarcest material's icon repeatedly.
//
// This port finds the production button with the local template matcher
// (vision.FindTemplate, template "materials_production_button"). The
// blacksmith itself is tapped at its recorded position
// (state.BuildingPositions.Blacksmith) when one is known.
//
// Differences from the source, forced by what this bot can see:
//   - No OCR: the scarcest-material choice is replaced by producing a
//     small batch of every material (round-robin icon taps).
//   - TODO(detection): nothing records the blacksmith position yet — the
//     gameplay model has no blacksmith class and this port does not
//     reproduce the source's one-time grid-scan + OCR building discovery.
//     Until the position is known, the task can only run when the
//     blacksmith panel (and its production button) is already on screen.
func ProduceMaterials(
	deviceID string,
	gameView string,
	detections []common.Detection,
	adbPath string,
	config common.TaskConfig,
	instanceState *state.InstanceState,
) bool {
	log.Printf("Producing materials on device %s", deviceID)

	if gameView != "city" {
		log.Println("Not in city view, cannot produce materials")
		return false
	}

	scrW, scrH := screenSize(deviceID, adbPath)

	// The production button only appears once the blacksmith is selected.
	// If it is not visible yet, tap the blacksmith at its recorded
	// position first.
	if _, _, found := findTemplate(deviceID, adbPath, "materials_production_button"); !found {
		bx, by, isSet := GetMainBuildingPosition("blacksmith", instanceState)
		if !isSet {
			log.Println("Blacksmith position unknown and production button not visible; " +
				"cannot produce materials yet (see TODO in materials.go)")
			return false
		}
		log.Printf("Tapping blacksmith at recorded position (%d, %d)", bx, by)
		if err := utils.TapScreen(deviceID, adbPath, bx, by); err != nil {
			log.Printf("Error tapping blacksmith: %v", err)
			return false
		}
		time.Sleep(2 * time.Second)
	}

	if !tapTemplate(deviceID, adbPath, "materials_production_button") {
		log.Println("Materials production button not found")
		return false
	}
	time.Sleep(2 * time.Second)

	// Produce a small batch of every material. The source bot reads the
	// amounts with OCR and produces only the scarcest one; without OCR we
	// tap each icon the same number of times instead.
	const tapsPerMaterial = 2
	for _, pos := range materialIconPositions {
		for i := 0; i < tapsPerMaterial; i++ {
			if !tapScaled(deviceID, adbPath, scrW, scrH, pos[0], pos[1]) {
				return false
			}
			time.Sleep(500 * time.Millisecond)
		}
	}

	log.Println("Material production started for all four materials")
	return true
}
