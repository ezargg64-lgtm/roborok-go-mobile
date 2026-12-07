package vision

import (
	"fmt"
	"log"
	"os"
	"os/exec"
	"path/filepath"
	"roborok/internal/common"
	"roborok/internal/utils"
	"time"
)

// CaptureScreenshot captures a screenshot from the device
func CaptureScreenshot(deviceID, adbPath string) ([]byte, error) {
	if utils.IsLocalMode(adbPath) {
		// On-device mode (e.g. via Shizuku): screencap runs directly.
		cmd := exec.Command("screencap", "-p")
		return cmd.Output()
	}
	cmd := exec.Command(adbPath, "-s", deviceID, "exec-out", "screencap", "-p")
	return cmd.Output()
}

// SaveScreenshot saves a screenshot to disk
func SaveScreenshot(screenshot []byte, path string) error {
	// Ensure directory exists
	dir := filepath.Dir(path)
	if err := os.MkdirAll(dir, 0755); err != nil {
		return fmt.Errorf("failed to create directory %s: %w", dir, err)
	}

	// Write file
	if err := os.WriteFile(path, screenshot, 0644); err != nil {
		return fmt.Errorf("failed to write screenshot file: %w", err)
	}

	return nil
}

// roboflowDetect runs the Roboflow gameplay model on an already
// captured screenshot and converts the predictions to detections.
func roboflowDetect(screenshot []byte) ([]common.Detection, error) {
	resp, err := SendToRoboflow(screenshot, utils.GetRoboflowAPIKey(), utils.GetRoboflowGameplayModel())
	if err != nil {
		return nil, err
	}
	return roboflowResponseToDetections(resp), nil
}

// roboflowResponseToDetections converts a Roboflow API response into
// the shared detection format.
func roboflowResponseToDetections(resp *RoboflowResponse) []common.Detection {
	var detections []common.Detection
	for _, pred := range resp.Predictions {
		detections = append(detections, common.Detection{
			Class:      pred.Class,
			X:          pred.X,
			Y:          pred.Y,
			Width:      pred.Width,
			Height:     pred.Height,
			Confidence: pred.Confidence,
		})
	}
	return detections
}

// detectScreenshot runs detection on a screenshot through the vision
// provider selected in the config (global.vision_provider):
//   - "roboflow": the Roboflow gameplay model (default; the behaviour
//     of every config written before the provider setting existed)
//   - "gemini":   Gemini locates the gameplay labels instead
//   - "hybrid":   Roboflow first, then Gemini is asked only for the
//     gameplay labels Roboflow returned nothing for
func detectScreenshot(screenshot []byte) ([]common.Detection, error) {
	switch utils.GetVisionProvider() {
	case common.VisionProviderGemini:
		return DetectWithGemini(screenshot, utils.GetGeminiAPIKey(), utils.GetGeminiModel(), GameplayLabels)
	case common.VisionProviderHybrid:
		detections, err := roboflowDetect(screenshot)
		if err != nil {
			return nil, err
		}
		return topUpWithGemini(screenshot, detections), nil
	default:
		return roboflowDetect(screenshot)
	}
}

// topUpWithGemini asks Gemini for the gameplay labels missing from an
// existing detection set and merges its results in. It is best-effort:
// any Gemini failure (including a missing API key) is logged and the
// original detections are returned unchanged.
func topUpWithGemini(screenshot []byte, detections []common.Detection) []common.Detection {
	present := make(map[string]bool, len(detections))
	for _, det := range detections {
		present[det.Class] = true
	}
	var missing []string
	for _, label := range GameplayLabels {
		if !present[label] {
			missing = append(missing, label)
		}
	}
	if len(missing) == 0 {
		return detections
	}
	extra, err := DetectWithGemini(screenshot, utils.GetGeminiAPIKey(), utils.GetGeminiModel(), missing)
	if err != nil {
		log.Printf("Hybrid vision: Gemini top-up failed, continuing with Roboflow results: %v", err)
		return detections
	}
	if len(extra) > 0 {
		log.Printf("Hybrid vision: Gemini added %d detections for labels Roboflow missed", len(extra))
	}
	return append(detections, extra...)
}

// CaptureAndDetect is a helper function that captures a screenshot,
// runs it through the configured vision provider, dismisses any help
// bubbles, and returns the clean detections.
func CaptureAndDetect(
	deviceID string,
	adbPath string,
) ([]common.Detection, error) {
	// Maximum attempts to dismiss help bubbles
	const maxAttempts = 5

	// Attempt capture and detect
	for attempts := 0; attempts < maxAttempts; attempts++ {
		// Capture screenshot
		screenshot, err := CaptureScreenshot(deviceID, adbPath)
		if err != nil {
			return nil, fmt.Errorf("error capturing screenshot: %w", err)
		}

		// Detect objects with the configured vision provider
		detections, err := detectScreenshot(screenshot)
		if err != nil {
			return nil, fmt.Errorf("error detecting objects: %w", err)
		}

		// Log the results for debugging
		if len(detections) > 0 {
			log.Printf("Detected %d objects:", len(detections))
			for i, det := range detections {
				if det.Confidence > common.MinConfidence {
					log.Printf("  %d. %s (%.2f): (%.1f, %.1f) %.0fx%.0f",
						i+1, det.Class, det.Confidence, det.X, det.Y, det.Width, det.Height)
				}
			}
		} else {
			log.Printf("No objects detected")
		}

		// Check for help bubbles
		helpBubbleFound := false
		for _, det := range detections {
			if (det.Class == "help_chat_bubble" || det.Class == "help_bubble") &&
				det.Confidence > common.MinConfidence {
				// Found a help bubble, click it to dismiss
				log.Printf("Found %s, dismissing popup at (%.1f, %.1f)...",
					det.Class, det.X, det.Y)

				if err := utils.TapScreen(deviceID, adbPath, int(det.X), int(det.Y)); err != nil {
					log.Printf("Error dismissing help bubble: %v", err)
				} else {
					helpBubbleFound = true
					log.Printf("Help bubble dismissed (attempt %d/%d)", attempts+1, maxAttempts)
					// Wait for bubble animation and any subsequent bubbles to appear
					time.Sleep(1 * time.Second)
				}
				break
			}
		}

		// If we found and dismissed a help bubble, try again
		if helpBubbleFound {
			continue
		}

		// No help bubbles found, return the detections
		return detections, nil
	}

	// If we got here, we've reached the maximum attempts
	log.Printf("Maximum help bubble dismissal attempts (%d) reached, continuing anyway", maxAttempts)

	// Try one more time to get clean detections
	screenshot, err := CaptureScreenshot(deviceID, adbPath)
	if err != nil {
		return nil, fmt.Errorf("error capturing final screenshot: %w", err)
	}

	finalDetections, err := detectScreenshot(screenshot)
	if err != nil {
		return nil, fmt.Errorf("error detecting objects in final screenshot: %w", err)
	}

	return finalDetections, nil
}

// FindDetectionByClass finds a detection with the specified class name
// above the minimum confidence threshold
func FindDetectionByClass(
	detections []common.Detection,
	className string,
	minConfidence float64,
) *common.Detection {
	for _, det := range detections {
		if det.Class == className && det.Confidence > minConfidence {
			return &det
		}
	}
	return nil
}

// FindDetectionsByClass finds all detections with the specified class name
// above the minimum confidence threshold
func FindDetectionsByClass(
	detections []common.Detection,
	className string,
	minConfidence float64,
) []common.Detection {
	var result []common.Detection
	for _, det := range detections {
		if det.Class == className && det.Confidence > minConfidence {
			result = append(result, det)
		}
	}
	return result
}

// FindDetectionByClasses finds a detection with any of the specified class names
// above the minimum confidence threshold
func FindDetectionByClasses(
	detections []common.Detection,
	classNames []string,
	minConfidence float64,
) *common.Detection {
	for _, det := range detections {
		for _, className := range classNames {
			if det.Class == className && det.Confidence > minConfidence {
				return &det
			}
		}
	}
	return nil
}
