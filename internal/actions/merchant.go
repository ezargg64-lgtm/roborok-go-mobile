package actions

import (
	"log"
	"roborok/internal/common"
	"roborok/internal/state"
)

// BuyFromMysteryMerchant buys the resource-priced offers at the mystery
// merchant (courier station).
//
// Ported from tasks/MysteryMerchant.py in ndhao164/Rise-of-Kingdoms-Bot.
// The source flow is: return to the city, open the merchant via its icon,
// repeatedly tap every "buy with food" and "buy with wood" button while
// scrolling the offer list, then use the free refresh and repeat. Offers
// priced in gems are never bought.
//
// The Roboflow gameplay model currently has no detection classes for the
// merchant icon, the buy-with-food / buy-with-wood buttons, or the free
// refresh button, so the flow cannot run yet. The handler is wired behind
// the buy_mystery_merchant config flag so it starts working as soon as the
// classes exist.
//
// TODO(detection): train gameplay-model classes for the mystery merchant
// icon, the resource buy buttons and the free refresh button, then
// implement the source flow above (resource-priced offers only).
func BuyFromMysteryMerchant(
	deviceID string,
	gameView string,
	detections []common.Detection,
	adbPath string,
	config common.TaskConfig,
	instanceState *state.InstanceState,
) bool {
	log.Printf("Mystery merchant on device %s is waiting on detection classes (merchant icon/buy buttons)", deviceID)

	// We need to be in city view once the flow is implemented
	if gameView != "city" {
		log.Println("Not in city view, cannot visit the mystery merchant")
		return false
	}

	// TODO(detection): no mystery merchant classes in the gameplay model yet.
	return false
}
