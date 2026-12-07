package manager

import (
	"bytes"
	"log"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"roborok/internal/actions"
	"roborok/internal/state"
	"roborok/internal/utils"
)

// captureLogs redirects the standard logger into a buffer for the
// duration of one test.
func captureLogs(t *testing.T) *bytes.Buffer {
	t.Helper()
	var buf bytes.Buffer
	log.SetOutput(&buf)
	t.Cleanup(func() { log.SetOutput(os.Stderr) })
	return &buf
}

// newTutorialTestManager builds a Manager whose tutorial runner,
// sleeps and app restarts are stubbed, so RunTutorial can run with
// no device attached.
func newTutorialTestManager(
	t *testing.T,
	runner func(deviceID, roboflowAPIKey, roboflowModelID, adbPath, preferredCivilization string, instanceState *state.InstanceState) actions.TutorialRunResult,
) *Manager {
	t.Helper()
	return &Manager{
		Config:              &utils.Config{},
		Instances:           make(map[string]*Instance),
		StatePath:           filepath.Join(t.TempDir(), "instance_states.json"),
		noActionCount:       make(map[string]int),
		lastBuildSuccessful: make(map[string]bool),
		tutorialRunner:      runner,
		sleep:               func(time.Duration) {},
		restartApp:          func(string, string) {},
	}
}

func newTutorialTestInstance() *Instance {
	return &Instance{
		ID:       "phone",
		DeviceID: "device",
		Config:   utils.InstanceConfig{PreferredCivilization: "china"},
		State:    state.NewInstanceState("phone", "device"),
	}
}

func fixedRunner(result actions.TutorialRunResult, calls *int) func(string, string, string, string, string, *state.InstanceState) actions.TutorialRunResult {
	return func(string, string, string, string, string, *state.InstanceState) actions.TutorialRunResult {
		*calls++
		return result
	}
}

// The deadlock regression test: when every attempt reports that the
// vision provider could not observe the game at all (e.g. the
// configured Roboflow model answers 404 while the owner selected
// Gemini), RunTutorial must warn once in plain terms and return —
// proceeding to the main task loop — instead of treating the failure
// as an unfinished tutorial forever. It must NOT mark the tutorial
// completed either: nothing was ever observed.
func TestRunTutorialDetectionFailureProceedsWithWarning(t *testing.T) {
	logs := captureLogs(t)
	calls := 0
	m := newTutorialTestManager(t, fixedRunner(actions.TutorialRunDetectionFailed, &calls))
	instance := newTutorialTestInstance()

	m.RunTutorial(instance)

	if calls != 3 {
		t.Errorf("runner called %d times, want 3 attempts", calls)
	}
	if instance.State.TutorialCompleted {
		t.Error("tutorial must not be marked completed when detection never succeeded")
	}
	out := logs.String()
	if !strings.Contains(out, "Pemeriksaan tutorial gagal (model tidak dapat dihubungi)") {
		t.Errorf("expected the detection-failure warning in logs, got:\n%s", out)
	}
	if !strings.Contains(out, "melanjutkan ke tugas utama") {
		t.Errorf("expected the proceed-to-main-tasks note in logs, got:\n%s", out)
	}
}

func TestRunTutorialCompletedMarksState(t *testing.T) {
	captureLogs(t)
	calls := 0
	m := newTutorialTestManager(t, fixedRunner(actions.TutorialRunCompleted, &calls))
	instance := newTutorialTestInstance()

	m.RunTutorial(instance)

	if calls != 1 {
		t.Errorf("runner called %d times, want 1", calls)
	}
	if !instance.State.TutorialCompleted {
		t.Error("tutorial should be marked completed")
	}
	if instance.State.CityHallLevel != 2 {
		t.Errorf("CityHallLevel = %d, want 2 after tutorial", instance.State.CityHallLevel)
	}
}

func TestRunTutorialIncompleteHasNoDetectionWarning(t *testing.T) {
	logs := captureLogs(t)
	calls := 0
	m := newTutorialTestManager(t, fixedRunner(actions.TutorialRunIncomplete, &calls))
	instance := newTutorialTestInstance()

	m.RunTutorial(instance)

	if calls != 3 {
		t.Errorf("runner called %d times, want 3 attempts", calls)
	}
	if instance.State.TutorialCompleted {
		t.Error("tutorial must not be marked completed")
	}
	out := logs.String()
	if strings.Contains(out, "Pemeriksaan tutorial gagal") {
		t.Errorf("a genuinely unfinished tutorial must not log the detection-failure warning, got:\n%s", out)
	}
	if !strings.Contains(out, "Failed to complete tutorial after 3 attempts") {
		t.Errorf("expected the exhausted-attempts log, got:\n%s", out)
	}
}

func TestRunTutorialMixedFailuresProceedWithoutWarning(t *testing.T) {
	logs := captureLogs(t)
	results := []actions.TutorialRunResult{
		actions.TutorialRunDetectionFailed,
		actions.TutorialRunIncomplete,
		actions.TutorialRunDetectionFailed,
	}
	calls := 0
	runner := func(string, string, string, string, string, *state.InstanceState) actions.TutorialRunResult {
		r := results[calls]
		calls++
		return r
	}
	m := newTutorialTestManager(t, runner)
	instance := newTutorialTestInstance()

	m.RunTutorial(instance)

	if calls != 3 {
		t.Errorf("runner called %d times, want 3 attempts", calls)
	}
	if strings.Contains(logs.String(), "Pemeriksaan tutorial gagal") {
		t.Errorf("mixed failures must not log the all-detection-failed warning, got:\n%s", logs.String())
	}
}
