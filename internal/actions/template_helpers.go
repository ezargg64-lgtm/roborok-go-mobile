package actions

import (
	"log"
	"roborok/internal/utils"
	"roborok/internal/vision"
	"time"
)

// Helpers shared by the tasks ported from the Python bots, whose flows mix
// template matching (vision.FindTemplate) with fixed UI coordinates. The
// source bots ran at 1280x720, so their hardcoded positions are expressed
// in that space and scaled to the actual screenshot size here.

const (
	sourceWidth  = 1280
	sourceHeight = 720
)

// screenSize captures a screenshot and returns its pixel size, falling
// back to the source bots' 1280x720 space when capture fails.
func screenSize(deviceID, adbPath string) (int, int) {
	screenshot, err := vision.CaptureScreenshot(deviceID, adbPath)
	if err != nil {
		log.Printf("Error capturing screenshot for screen size: %v", err)
		return sourceWidth, sourceHeight
	}
	w, h, err := vision.ScreenshotSize(screenshot)
	if err != nil || w <= 0 || h <= 0 {
		return sourceWidth, sourceHeight
	}
	return w, h
}

// scaleX converts a 1280-space X coordinate to the screenshot's space.
func scaleX(scrW, x int) int { return x * scrW / sourceWidth }

// scaleY converts a 720-space Y coordinate to the screenshot's space.
func scaleY(scrH, y int) int { return y * scrH / sourceHeight }

// tapScaled taps a position given in the source bots' 1280x720 space.
func tapScaled(deviceID, adbPath string, scrW, scrH, x, y int) bool {
	if err := utils.TapScreen(deviceID, adbPath, scaleX(scrW, x), scaleY(scrH, y)); err != nil {
		log.Printf("Error tapping scaled position (%d, %d): %v", x, y, err)
		return false
	}
	return true
}

// findTemplate captures a fresh screenshot and locates a template in it,
// returning the match center in screenshot coordinates.
func findTemplate(deviceID, adbPath, name string) (int, int, bool) {
	x, y, score, found, err := vision.CaptureAndFindTemplate(deviceID, adbPath, name)
	if err != nil {
		log.Printf("Error finding template %s: %v", name, err)
		return 0, 0, false
	}
	if found {
		log.Printf("Template %s found at (%d, %d) with score %.3f", name, x, y, score)
	}
	return x, y, found
}

// tapTemplate locates a template on screen and taps its center. It waits
// briefly afterwards for the UI to react.
func tapTemplate(deviceID, adbPath, name string) bool {
	x, y, found := findTemplate(deviceID, adbPath, name)
	if !found {
		log.Printf("Template %s not found", name)
		return false
	}
	if err := utils.TapScreen(deviceID, adbPath, x, y); err != nil {
		log.Printf("Error tapping template %s: %v", name, err)
		return false
	}
	time.Sleep(500 * time.Millisecond)
	return true
}
