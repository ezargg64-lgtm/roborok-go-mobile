package utils

import (
	"os"
	"path/filepath"
	"testing"
)

func writeTestConfig(t *testing.T, globalExtra string) string {
	t.Helper()
	body := `{
		"global": {
			"roboflow_api_key": "test-key"
			` + globalExtra + `
		},
		"instances": {
			"phone": {"device_id": "local"}
		},
		"gameplay": {"adb_path": "local"}
	}`
	path := filepath.Join(t.TempDir(), "config.json")
	if err := os.WriteFile(path, []byte(body), 0644); err != nil {
		t.Fatalf("write test config: %v", err)
	}
	return path
}

// TestLoadConfigVisionDefaultsToRoboflow: configs written before the
// vision_provider field existed must keep behaving exactly as before —
// Roboflow provider, default Gemini model.
func TestLoadConfigVisionDefaultsToRoboflow(t *testing.T) {
	cfg, err := LoadConfig(writeTestConfig(t, ""))
	if err != nil {
		t.Fatalf("LoadConfig: %v", err)
	}
	if cfg.Global.VisionProvider != "roboflow" {
		t.Errorf("VisionProvider = %q, want %q", cfg.Global.VisionProvider, "roboflow")
	}
	if cfg.Global.GeminiModel != "gemini-2.5-flash" {
		t.Errorf("GeminiModel = %q, want default %q", cfg.Global.GeminiModel, "gemini-2.5-flash")
	}
}

// TestLoadConfigVisionProviderValues: explicit providers survive
// loading (case-insensitively), and unknown values fall back to
// roboflow rather than breaking detection.
func TestLoadConfigVisionProviderValues(t *testing.T) {
	cfg, err := LoadConfig(writeTestConfig(t, `, "vision_provider": "Gemini", "gemini_api_key": "gk", "gemini_model": "gemini-2.5-pro"`))
	if err != nil {
		t.Fatalf("LoadConfig: %v", err)
	}
	if cfg.Global.VisionProvider != "gemini" {
		t.Errorf("VisionProvider = %q, want %q", cfg.Global.VisionProvider, "gemini")
	}
	if cfg.Global.GeminiAPIKey != "gk" {
		t.Errorf("GeminiAPIKey = %q, want %q", cfg.Global.GeminiAPIKey, "gk")
	}
	if cfg.Global.GeminiModel != "gemini-2.5-pro" {
		t.Errorf("GeminiModel = %q, want %q", cfg.Global.GeminiModel, "gemini-2.5-pro")
	}

	cfg, err = LoadConfig(writeTestConfig(t, `, "vision_provider": "nonsense"`))
	if err != nil {
		t.Fatalf("LoadConfig: %v", err)
	}
	if cfg.Global.VisionProvider != "roboflow" {
		t.Errorf("VisionProvider = %q, want fallback %q", cfg.Global.VisionProvider, "roboflow")
	}
}
