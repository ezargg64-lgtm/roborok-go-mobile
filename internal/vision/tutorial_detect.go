package vision

import (
	"fmt"
	"log"
	"roborok/internal/common"
	"roborok/internal/utils"
)

// TutorialLabels is the canonical list of detection classes the
// tutorial sequence consumes — the classes the Roboflow tutorial
// model was trained on. AI providers are asked for exactly these
// labels so their results drop into the tutorial state machine's
// class-based lookups unchanged (including the civilization names
// and their "<civ>_selected" variants used on the selection screen).
var TutorialLabels = []string{
	"skip button",
	"counselor text bubble",
	"confirm_button",
	"click_arrow",
	"click_target",
	"upgrade_complete",
	"arabia", "arabia_selected",
	"britain", "britain_selected",
	"china", "china_selected",
	"egypt", "egypt_selected",
	"france", "france_selected",
	"germany", "germany_selected",
	"greece", "greece_selected",
	"japan", "japan_selected",
	"korea", "korea_selected",
	"maya", "maya_selected",
	"rome", "rome_selected",
	"spain", "spain_selected",
	"vikings", "vikings_selected",
}

// Provider seams for tutorial detection, so tests can substitute the
// backends and the configured provider without a device, a network,
// or the global config (same pattern as geminiAPIBaseURL).
var (
	tutorialVisionProvider = utils.GetVisionProvider

	detectTutorialRoboflow = func(screenshot []byte, apiKey, modelID string) ([]common.Detection, error) {
		resp, err := SendToRoboflow(screenshot, apiKey, modelID)
		if err != nil {
			return nil, err
		}
		return roboflowResponseToDetections(resp), nil
	}

	detectTutorialGemini = func(screenshot []byte) ([]common.Detection, error) {
		return DetectWithGemini(screenshot, utils.GetGeminiAPIKey(), utils.GetGeminiModel(), TutorialLabels)
	}
)

// DetectTutorial runs tutorial detection on a screenshot through the
// vision provider selected in the config (global.vision_provider) —
// the same routing gameplay detection uses:
//
//   - "roboflow": the Roboflow tutorial model (default; the behaviour
//     of every config written before the provider setting existed)
//   - "gemini":   Gemini locates the tutorial labels instead; the
//     Roboflow tutorial model is never called
//   - "hybrid":   Roboflow first; Gemini takes over when Roboflow
//     errors or returns nothing, so an unreachable Roboflow model
//     (e.g. one that answers 404 for this workspace) can never blind
//     the tutorial flow while Gemini is configured
//
// An error is returned only when the selected provider(s) produced
// no observation at all. Callers must treat that as "detection
// failed", never as "no tutorial element present".
func DetectTutorial(screenshot []byte, roboflowAPIKey, roboflowModelID string) ([]common.Detection, error) {
	switch tutorialVisionProvider() {
	case common.VisionProviderGemini:
		return detectTutorialGemini(screenshot)

	case common.VisionProviderHybrid:
		detections, err := detectTutorialRoboflow(screenshot, roboflowAPIKey, roboflowModelID)
		if err == nil && len(detections) > 0 {
			return detections, nil
		}
		if err != nil {
			log.Printf("Hybrid vision: Roboflow tutorial detection failed, falling back to Gemini: %v", err)
		}
		geminiDetections, gerr := detectTutorialGemini(screenshot)
		if gerr != nil {
			if err != nil {
				// Both providers failed: no observation at all.
				return nil, fmt.Errorf("roboflow: %v; gemini: %w", err, gerr)
			}
			// Roboflow succeeded but saw nothing; that empty
			// observation stands even if Gemini is unavailable.
			log.Printf("Hybrid vision: Gemini tutorial fallback failed, keeping empty Roboflow result: %v", gerr)
			return detections, nil
		}
		return geminiDetections, nil

	default:
		return detectTutorialRoboflow(screenshot, roboflowAPIKey, roboflowModelID)
	}
}
