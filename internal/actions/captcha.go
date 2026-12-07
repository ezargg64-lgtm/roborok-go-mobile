package actions

import (
	"log"
	"roborok/internal/common"
)

// IsVerificationScreen reports whether the current detections show a
// verification / captcha screen.
//
// Pattern ported from the source bots: GabrielAgrela/OSROKBOT runs a
// dedicated state machine that watches for the captcha chest, then notifies
// the owner and pauses the bot until a human solves it;
// ndhao164/Rise-of-Kingdoms-Bot checks for a verification screen before
// every task and stops the bot when verification cannot be passed. Here the
// manager calls this guard every iteration and pauses the instance loop
// (with a clear log line) instead of blindly continuing.
//
// The Roboflow gameplay model does not have a verification/captcha class
// yet, so today this always returns false.
//
// TODO(detection): train a gameplay-model class for the verification
// screens (the captcha chest and the image-matching verification dialog)
// and check for it here.
// TODO(captcha): paid solver APIs used by the Python bot (2captcha, haoi)
// are deliberately NOT integrated; a human must solve the verification
// while the bot stays paused.
func IsVerificationScreen(detections []common.Detection) bool {
	// No verification detection class exists in the gameplay model yet, so
	// no detection can currently match. The parameter is kept so the
	// manager's guard call site is ready for the future class check.
	return false
}

// LogCaptchaPause logs the standard message used when the captcha guard
// pauses an instance.
func LogCaptchaPause(instanceID string) {
	log.Printf("[%s] CAPTCHA/VERIFICATION screen detected - pausing automation. "+
		"Solve the verification in-game, then resume with 'r'.", instanceID)
}
