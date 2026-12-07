package actions

import (
	"log"
	"roborok/internal/common"
	"roborok/internal/vision"
)

// IsVerificationScreen reports whether the current screen shows a
// verification / captcha dialog.
//
// Pattern ported from the source bots: GabrielAgrela/OSROKBOT runs a
// dedicated state machine that watches for the captcha chest, then
// notifies the owner and pauses the bot until a human solves it;
// ndhao164/Rise-of-Kingdoms-Bot checks for a verification screen before
// every task and stops the bot when verification cannot be passed. Here
// the manager calls this guard every iteration and pauses the instance
// loop (with a clear log line) instead of blindly continuing.
//
// The check uses the local template matcher with the verification
// templates harvested from the Python bot: the verification dialog's
// title banner ("verification_verify_title") or the captcha chest button
// ("verification_chest_button"). The Roboflow detections parameter is
// kept for a future model class check and is currently unused.
//
// TODO(captcha): paid solver APIs used by the Python bot (2captcha, haoi)
// are deliberately NOT integrated; a human must solve the verification
// while the bot stays paused.
func IsVerificationScreen(screenshot []byte, detections []common.Detection) bool {
	if len(screenshot) == 0 {
		return false
	}
	if _, _, _, found := vision.FindTemplate(screenshot, "verification_verify_title"); found {
		log.Println("Verification dialog title detected")
		return true
	}
	if _, _, _, found := vision.FindTemplate(screenshot, "verification_chest_button"); found {
		log.Println("Verification chest button detected")
		return true
	}
	return false
}

// LogCaptchaPause logs the standard message used when the captcha guard
// pauses an instance.
func LogCaptchaPause(instanceID string) {
	log.Printf("[%s] CAPTCHA/VERIFICATION screen detected - pausing automation. "+
		"Solve the verification in-game, then resume with 'r'.", instanceID)
}
