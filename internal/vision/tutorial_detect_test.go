package vision

import (
	"errors"
	"testing"

	"roborok/internal/common"
)

// stubTutorialBackends replaces the tutorial detection seams for one
// test and restores them afterwards.
func stubTutorialBackends(
	t *testing.T,
	provider string,
	roboflow func([]byte, string, string) ([]common.Detection, error),
	gemini func([]byte) ([]common.Detection, error),
) {
	t.Helper()
	oldProvider, oldRoboflow, oldGemini := tutorialVisionProvider, detectTutorialRoboflow, detectTutorialGemini
	tutorialVisionProvider = func() string { return provider }
	detectTutorialRoboflow = roboflow
	detectTutorialGemini = gemini
	t.Cleanup(func() {
		tutorialVisionProvider, detectTutorialRoboflow, detectTutorialGemini = oldProvider, oldRoboflow, oldGemini
	})
}

func failIfCalledRoboflow(t *testing.T) func([]byte, string, string) ([]common.Detection, error) {
	return func([]byte, string, string) ([]common.Detection, error) {
		t.Error("Roboflow backend must not be called")
		return nil, errors.New("unexpected Roboflow call")
	}
}

func failIfCalledGemini(t *testing.T) func([]byte) ([]common.Detection, error) {
	return func([]byte) ([]common.Detection, error) {
		t.Error("Gemini backend must not be called")
		return nil, errors.New("unexpected Gemini call")
	}
}

var tutorialStubDetections = []common.Detection{
	{Class: "skip button", X: 10, Y: 10, Confidence: 1.0},
}

func TestDetectTutorialGeminiProviderNeverCallsRoboflow(t *testing.T) {
	stubTutorialBackends(t, common.VisionProviderGemini,
		failIfCalledRoboflow(t),
		func([]byte) ([]common.Detection, error) { return tutorialStubDetections, nil },
	)

	detections, err := DetectTutorial([]byte("img"), "key", "rok_tutorial/7")
	if err != nil {
		t.Fatalf("DetectTutorial returned error: %v", err)
	}
	if len(detections) != 1 || detections[0].Class != "skip button" {
		t.Fatalf("expected Gemini detections, got %+v", detections)
	}
}

func TestDetectTutorialRoboflowProvider(t *testing.T) {
	stubTutorialBackends(t, common.VisionProviderRoboflow,
		func([]byte, string, string) ([]common.Detection, error) { return tutorialStubDetections, nil },
		failIfCalledGemini(t),
	)

	detections, err := DetectTutorial([]byte("img"), "key", "rok_tutorial/7")
	if err != nil {
		t.Fatalf("DetectTutorial returned error: %v", err)
	}
	if len(detections) != 1 {
		t.Fatalf("expected Roboflow detections, got %+v", detections)
	}
}

func TestDetectTutorialGeminiErrorPropagates(t *testing.T) {
	stubTutorialBackends(t, common.VisionProviderGemini,
		failIfCalledRoboflow(t),
		func([]byte) ([]common.Detection, error) { return nil, errors.New("gemini down") },
	)

	if _, err := DetectTutorial([]byte("img"), "key", "rok_tutorial/7"); err == nil {
		t.Fatal("expected the Gemini error to propagate as detection failure")
	}
}

func TestDetectTutorialHybridUsesRoboflowWhenItSeesSomething(t *testing.T) {
	stubTutorialBackends(t, common.VisionProviderHybrid,
		func([]byte, string, string) ([]common.Detection, error) { return tutorialStubDetections, nil },
		failIfCalledGemini(t),
	)

	detections, err := DetectTutorial([]byte("img"), "key", "rok_tutorial/7")
	if err != nil {
		t.Fatalf("DetectTutorial returned error: %v", err)
	}
	if len(detections) != 1 {
		t.Fatalf("expected Roboflow detections, got %+v", detections)
	}
}

func TestDetectTutorialHybridFallsBackToGeminiOnRoboflowError(t *testing.T) {
	stubTutorialBackends(t, common.VisionProviderHybrid,
		func([]byte, string, string) ([]common.Detection, error) {
			return nil, errors.New("API error (status 404)")
		},
		func([]byte) ([]common.Detection, error) { return tutorialStubDetections, nil },
	)

	detections, err := DetectTutorial([]byte("img"), "key", "rok_tutorial/7")
	if err != nil {
		t.Fatalf("DetectTutorial returned error: %v", err)
	}
	if len(detections) != 1 || detections[0].Class != "skip button" {
		t.Fatalf("expected Gemini fallback detections, got %+v", detections)
	}
}

func TestDetectTutorialHybridFallsBackToGeminiOnEmptyRoboflow(t *testing.T) {
	stubTutorialBackends(t, common.VisionProviderHybrid,
		func([]byte, string, string) ([]common.Detection, error) { return nil, nil },
		func([]byte) ([]common.Detection, error) { return tutorialStubDetections, nil },
	)

	detections, err := DetectTutorial([]byte("img"), "key", "rok_tutorial/7")
	if err != nil {
		t.Fatalf("DetectTutorial returned error: %v", err)
	}
	if len(detections) != 1 {
		t.Fatalf("expected Gemini fallback detections, got %+v", detections)
	}
}

func TestDetectTutorialHybridBothFailIsDetectionFailure(t *testing.T) {
	stubTutorialBackends(t, common.VisionProviderHybrid,
		func([]byte, string, string) ([]common.Detection, error) {
			return nil, errors.New("API error (status 404)")
		},
		func([]byte) ([]common.Detection, error) { return nil, errors.New("gemini down") },
	)

	if _, err := DetectTutorial([]byte("img"), "key", "rok_tutorial/7"); err == nil {
		t.Fatal("expected an error when both providers fail")
	}
}

func TestDetectTutorialHybridEmptyRoboflowStandsWhenGeminiFails(t *testing.T) {
	stubTutorialBackends(t, common.VisionProviderHybrid,
		func([]byte, string, string) ([]common.Detection, error) { return nil, nil },
		func([]byte) ([]common.Detection, error) { return nil, errors.New("gemini down") },
	)

	detections, err := DetectTutorial([]byte("img"), "key", "rok_tutorial/7")
	if err != nil {
		t.Fatalf("a successful (empty) Roboflow observation must not become a failure: %v", err)
	}
	if len(detections) != 0 {
		t.Fatalf("expected no detections, got %+v", detections)
	}
}
