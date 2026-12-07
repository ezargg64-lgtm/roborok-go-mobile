package actions

import (
	"log"
	"roborok/internal/common"
	"roborok/internal/state"
	"roborok/internal/utils"
	"roborok/internal/vision"
	"time"
)

// BuyFromMysteryMerchant buys the resource-priced offers at the mystery
// merchant (courier station).
//
// Ported from tasks/MysteryMerchant.py in ndhao164/Rise-of-Kingdoms-Bot,
// using the local template matcher instead of OpenCV. The source flow is:
// return to the city, open the merchant via its icon, repeatedly tap
// every "buy with food" and "buy with wood" button while scrolling the
// offer list, then use the free refresh and repeat. Offers priced in gems
// are never bought — only the food/wood templates are matched, so gem
// offers are structurally impossible to tap.
//
// The only deliberate deviation from the source is a safety cap on the
// number of free refreshes per run (the source loops until the free
// refresh button disappears).
func BuyFromMysteryMerchant(
	deviceID string,
	gameView string,
	detections []common.Detection,
	adbPath string,
	config common.TaskConfig,
	instanceState *state.InstanceState,
) bool {
	log.Printf("Visiting the mystery merchant on device %s", deviceID)

	if gameView != "city" {
		log.Println("Not in city view, cannot visit the mystery merchant")
		return false
	}

	if !tapTemplate(deviceID, adbPath, "merchant_icon") {
		log.Println("Mystery merchant not found")
		return false
	}
	time.Sleep(2 * time.Second)

	scrW, scrH := screenSize(deviceID, adbPath)
	boughtAny := false

	const maxRefreshes = 3
	for refresh := 0; ; refresh++ {
		// Scroll through the offer list, buying every resource-priced
		// offer on the way, mirroring the source's five swipe passes.
		for pass := 0; pass < 5; pass++ {
			for _, template := range []string{"merchant_buy_with_food", "merchant_buy_with_wood"} {
				matches, err := vision.CaptureAndFindAllTemplates(deviceID, adbPath, template, 6)
				if err != nil {
					log.Printf("Error finding %s buttons: %v", template, err)
					continue
				}
				for _, m := range matches {
					log.Printf("Buying offer via %s at (%d, %d) score %.3f", template, m.X, m.Y, m.Score)
					if err := utils.TapScreen(deviceID, adbPath, m.X, m.Y); err != nil {
						log.Printf("Error tapping buy button: %v", err)
						continue
					}
					boughtAny = true
					time.Sleep(500 * time.Millisecond)
				}
			}

			// Scroll the offer list down (source coordinates, 1280x720)
			if err := utils.SwipeScreen(deviceID, adbPath,
				scaleX(scrW, 730), scaleY(scrH, 575),
				scaleX(scrW, 730), scaleY(scrH, 475), 1000); err != nil {
				log.Printf("Error scrolling merchant offers: %v", err)
			}
			time.Sleep(500 * time.Millisecond)
		}

		if refresh >= maxRefreshes {
			log.Println("Reached free refresh safety cap for this run")
			break
		}
		if !tapTemplate(deviceID, adbPath, "merchant_free_btn") {
			log.Println("No free refresh available, done at the mystery merchant")
			break
		}
		time.Sleep(2 * time.Second)
	}

	if boughtAny {
		log.Println("Mystery merchant purchases completed")
	}
	return boughtAny
}
