package actions

import (
	"errors"
	"testing"

	"roborok/internal/common"
)

func det(class string, confidence float64) common.Detection {
	return common.Detection{Class: class, Confidence: confidence}
}

func TestClassifyTutorialDetection(t *testing.T) {
	tests := []struct {
		name       string
		detections []common.Detection
		err        error
		want       TutorialDetectionOutcome
	}{
		{
			name: "provider error is detection failed",
			err:  errors.New("API error (status 404)"),
			want: TutorialOutcomeDetectionFailed,
		},
		{
			name:       "provider error wins even with detections",
			detections: []common.Detection{det("skip button", 0.95)},
			err:        errors.New("boom"),
			want:       TutorialOutcomeDetectionFailed,
		},
		{
			name:       "skip button present",
			detections: []common.Detection{det("skip button", 0.95)},
			want:       TutorialOutcomeElementPresent,
		},
		{
			name:       "counselor text bubble present",
			detections: []common.Detection{det("counselor text bubble", 0.8)},
			want:       TutorialOutcomeElementPresent,
		},
		{
			name:       "confirm button present",
			detections: []common.Detection{det("confirm_button", 0.9)},
			want:       TutorialOutcomeElementPresent,
		},
		{
			name:       "click arrow and target present",
			detections: []common.Detection{det("click_arrow", 0.9), det("click_target", 0.9)},
			want:       TutorialOutcomeElementPresent,
		},
		{
			name:       "upgrade complete present",
			detections: []common.Detection{det("upgrade_complete", 0.9)},
			want:       TutorialOutcomeElementPresent,
		},
		{
			name:       "civilization present",
			detections: []common.Detection{det("china", 0.9)},
			want:       TutorialOutcomeElementPresent,
		},
		{
			name:       "selected civilization present",
			detections: []common.Detection{det("china_selected", 0.9)},
			want:       TutorialOutcomeElementPresent,
		},
		{
			name:       "no detections is clear",
			detections: nil,
			want:       TutorialOutcomeClear,
		},
		{
			name:       "gameplay-only classes are clear",
			detections: []common.Detection{det("barbarian", 0.95), det("city_hall", 0.9)},
			want:       TutorialOutcomeClear,
		},
		{
			name:       "tutorial element below confidence threshold is clear",
			detections: []common.Detection{det("skip button", 0.5)},
			want:       TutorialOutcomeClear,
		},
	}

	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			if got := classifyTutorialDetection(tt.detections, tt.err); got != tt.want {
				t.Errorf("classifyTutorialDetection = %v, want %v", got, tt.want)
			}
		})
	}
}
