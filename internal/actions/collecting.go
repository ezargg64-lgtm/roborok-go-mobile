package actions

import (
	"log"
	"roborok/internal/common"
	"roborok/internal/state"
	"roborok/internal/utils"
	"time"
)

// collectibleBuildings lists the city building detection classes whose
// finished output (resources, trained troops, alliance help) is collected by
// tapping the building, mirroring the Collecting task in
// ndhao164/Rise-of-Kingdoms-Bot (tasks/Collecting.py), which taps the
// barracks, archery range, stable, siege workshop, farm, lumber mill,
// quarry, goldmine and alliance center in turn.
var collectibleBuildings = []string{
	"farm",
	"lumber_mill",
	"quarry",
	"goldmine",
	"barracks",
	"barracks_upgradeable",
	"archery_range",
	"stable",
	"siege_workshop",
	"alliance_center",
}

// CollectResources collects finished resources and troops from city
// buildings by tapping each visible collectible building.
//
// Ported from tasks/Collecting.py in ndhao164/Rise-of-Kingdoms-Bot. The
// Python bot locates buildings from a pre-recorded position map; here the
// Roboflow gameplay model detections are used instead. The model has no
// "resource ready" bubble class, so every visible collectible building is
// tapped - tapping a building with nothing to collect is harmless.
func CollectResources(
	deviceID string,
	gameView string,
	detections []common.Detection,
	adbPath string,
	config common.TaskConfig,
	instanceState *state.InstanceState,
) bool {
	log.Printf("Collecting resources on device %s", deviceID)

	// We need to be in city view
	if gameView != "city" {
		log.Println("Not in city view, cannot collect resources")
		return false
	}

	collectedAny := false

	for _, className := range collectibleBuildings {
		for _, det := range detections {
			if det.Class != className || det.Confidence <= common.MinConfidence {
				continue
			}

			log.Printf("Collecting from %s at (%.1f, %.1f)", className, det.X, det.Y)
			if err := utils.TapScreen(deviceID, adbPath, int(det.X), int(det.Y)); err != nil {
				log.Printf("Error tapping %s: %v", className, err)
				continue
			}
			collectedAny = true

			// Wait briefly for the collect animation, then tap an empty
			// corner to dismiss any popup, like the source bot does.
			time.Sleep(500 * time.Millisecond)
			if err := utils.TapScreen(deviceID, adbPath, 105, 125); err != nil {
				log.Printf("Error tapping empty space after collecting: %v", err)
			}
			time.Sleep(300 * time.Millisecond)
			break // One tap per building class per pass is enough
		}
	}

	if !collectedAny {
		log.Println("No collectible buildings detected")
		return false
	}

	log.Println("Resource collection completed")
	return true
}
