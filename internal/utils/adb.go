package utils

import (
	"fmt"
	"os/exec"
	"strings"
	"time"
)

// LocalADBPath is the adb_path config value that switches the device layer
// to on-device mode: commands run directly (the process already holds shell
// privileges on the phone, e.g. when launched through Shizuku inside the
// APK) instead of going through a host-side adb binary.
const LocalADBPath = "local"

// IsLocalMode reports whether the given adb_path selects on-device mode.
func IsLocalMode(adbPath string) bool {
	return adbPath == LocalADBPath
}

// deviceCmd builds a command that runs a shell command on the target device.
// Through ADB it becomes `adb -s <deviceID> shell <args...>`; in local mode
// the command runs directly on the device.
func deviceCmd(adbPath, deviceID string, args ...string) *exec.Cmd {
	if IsLocalMode(adbPath) {
		return exec.Command(args[0], args[1:]...)
	}
	full := append([]string{"-s", deviceID, "shell"}, args...)
	return exec.Command(adbPath, full...)
}

// TapScreen simulates a tap at the given coordinates
func TapScreen(deviceID, adbPath string, x, y int) error {
	cmd := deviceCmd(adbPath, deviceID,
		"input", "tap",
		fmt.Sprintf("%d", x),
		fmt.Sprintf("%d", y),
	)

	return cmd.Run()
}

// SwipeScreen simulates a swipe from (x1, y1) to (x2, y2) with the given duration
func SwipeScreen(deviceID, adbPath string, x1, y1, x2, y2, durationMS int) error {
	cmd := deviceCmd(adbPath, deviceID,
		"input", "swipe",
		fmt.Sprintf("%d", x1),
		fmt.Sprintf("%d", y1),
		fmt.Sprintf("%d", x2),
		fmt.Sprintf("%d", y2),
		fmt.Sprintf("%d", durationMS),
	)

	return cmd.Run()
}

// SendText sends text input to the device
func SendText(deviceID, adbPath, text string) error {
	// Replace spaces with %s
	text = strings.Replace(text, " ", "%s", -1)

	cmd := deviceCmd(adbPath, deviceID,
		"input", "text", text,
	)

	return cmd.Run()
}

// PressKey simulates pressing a key
func PressKey(deviceID, adbPath, keycode string) error {
	cmd := deviceCmd(adbPath, deviceID,
		"input", "keyevent", keycode,
	)

	return cmd.Run()
}

// IsDeviceConnected checks if the device is connected
func IsDeviceConnected(deviceID, adbPath string) bool {
	if IsLocalMode(adbPath) {
		// On-device mode: the process runs on the target device itself.
		return true
	}

	cmd := exec.Command(adbPath, "devices")
	output, err := cmd.Output()
	if err != nil {
		return false
	}

	// Check if device ID is in the output
	return strings.Contains(string(output), deviceID)
}

// RestartApp closes and reopens the ROK app
func RestartApp(deviceID, adbPath string) error {
	// Force stop ROK app
	stopCmd := deviceCmd(adbPath, deviceID,
		"am", "force-stop",
		"com.lilithgame.roc.gp", // ROK package name
	)
	if err := stopCmd.Run(); err != nil {
		return fmt.Errorf("failed to stop ROK app: %w", err)
	}

	// Wait a bit
	time.Sleep(2 * time.Second)

	// Start ROK app
	startCmd := deviceCmd(adbPath, deviceID,
		"monkey",
		"-p",
		"com.lilithgame.roc.gp",
		"-c",
		"android.intent.category.LAUNCHER",
		"1",
	)
	if err := startCmd.Run(); err != nil {
		return fmt.Errorf("failed to start ROK app: %w", err)
	}

	// Wait for app to load
	time.Sleep(10 * time.Second)

	return nil
}
