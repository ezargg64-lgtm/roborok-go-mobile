package actions

import (
	"log"
	"roborok/internal/common"
	"roborok/internal/state"
)

// ProduceMaterials starts material production at the blacksmith.
//
// Ported from tasks/Materials.py in ndhao164/Rise-of-Kingdoms-Bot. The
// source flow is: return to the city, tap the blacksmith, tap the produce
// button, read the four material amounts (leather, iron, ebony, bone) with
// OCR, then repeatedly tap the icon of the scarcest material to produce it.
//
// The Roboflow gameplay model currently has no detection classes for the
// blacksmith, the materials production button, or the material icons, and
// this bot has no OCR for the amounts, so the flow cannot run yet. The
// handler is wired behind the produce_materials config flag so it starts
// working as soon as the classes exist.
//
// TODO(detection): train gameplay-model classes for the blacksmith
// building, the production button and the four material icons, then
// implement: tap blacksmith -> tap production button -> tap the scarcest
// material's icon (amount comparison needs OCR or fixed "produce the
// configured material" behaviour as a fallback).
func ProduceMaterials(
	deviceID string,
	gameView string,
	detections []common.Detection,
	adbPath string,
	config common.TaskConfig,
	instanceState *state.InstanceState,
) bool {
	log.Printf("Materials production on device %s is waiting on detection classes (blacksmith/production button)", deviceID)

	// We need to be in city view once the flow is implemented
	if gameView != "city" {
		log.Println("Not in city view, cannot produce materials")
		return false
	}

	// TODO(detection): no blacksmith class in the gameplay model yet.
	return false
}
