package actions

import (
	"encoding/json"
	"log"
	"os"
	"strings"
	"time"

	"roborok/internal/common"
	"roborok/internal/state"
	"roborok/internal/utils"
	"roborok/internal/vision"
)

// Building scan + auto-upgrade (Lotus roadmap, milestone 1).
//
// ScanBuildings is a port of tasks/LocateBuildings.py from
// ndhao164/Rise-of-Kingdoms-Bot: a one-time grid scan over the city that
// records every building's position into building_pos.json, next to
// config.json in the bot's working directory. UpgradeBuilding then uses
// that map to open one building and start an upgrade.
//
// Deliberate differences from the Python source, forced by this bot's
// stack:
//   - The source reads each building's name from its info panel with
//     Tesseract OCR. There is no OCR in the Go binary, so the panel
//     title is read by the Gemini vision provider instead
//     (vision.ReadBuildingPanel). Without a Gemini key the scan cannot
//     name buildings and records nothing.
//   - The source stores the INFO BUTTON's position as the building
//     position; this port stores the grid tap point that selected the
//     building, which is the point that must be tapped again to
//     re-select it.
//   - The source's home_gui_full_view (zoom to full city view) is not
//     reproduced: the shell `input` command cannot pinch-zoom. The
//     scan instead just closes open panels and assumes the default
//     city framing, like every other task in this bot.

// buildingPosFile is the saved building map, in the working directory.
const buildingPosFile = "building_pos.json"

// BuildingPos is one scanned building: the tap point that selects it
// (screenshot pixels at scan time) and its level when known (0 = the
// panel title could not be read).
type BuildingPos struct {
	X     int `json:"x"`
	Y     int `json:"y"`
	Level int `json:"level"`
}

// buildingAliases maps name variants (mostly Gemini spellings) onto the
// canonical keys used by the Python bot's BuildingNames.
var buildingAliases = map[string]string{
	"warehouse": "storehouse",
}

// NormalizeBuildingName converts a building name as read from the game
// (e.g. "City Hall", "Archery Range", "Builder's Hut") into the
// canonical snake_case key used in building_pos.json.
func NormalizeBuildingName(name string) string {
	s := strings.ToLower(strings.TrimSpace(name))
	s = strings.ReplaceAll(s, "'", "")
	s = strings.ReplaceAll(s, "-", " ")
	s = strings.Join(strings.Fields(s), "_")
	if canonical, ok := buildingAliases[s]; ok {
		return canonical
	}
	return s
}

// loadBuildingMap reads building_pos.json. The second return value is
// false when the file does not exist or cannot be parsed.
func loadBuildingMap() (map[string]BuildingPos, bool) {
	data, err := os.ReadFile(buildingPosFile)
	if err != nil {
		return nil, false
	}
	buildings := make(map[string]BuildingPos)
	if err := json.Unmarshal(data, &buildings); err != nil {
		log.Printf("Scan bangunan: %s rusak, diabaikan: %v", buildingPosFile, err)
		return nil, false
	}
	return buildings, true
}

// saveBuildingMap writes the building map to building_pos.json.
func saveBuildingMap(buildings map[string]BuildingPos) bool {
	data, err := json.MarshalIndent(buildings, "", "  ")
	if err != nil {
		log.Printf("Scan bangunan: gagal menyusun JSON peta bangunan: %v", err)
		return false
	}
	if err := os.WriteFile(buildingPosFile, data, 0644); err != nil {
		log.Printf("Scan bangunan: gagal menyimpan %s: %v", buildingPosFile, err)
		return false
	}
	return true
}

// closeBuildingPanels presses Android back while a building panel (info
// button or upgrade button visible) appears to be open, at most 3
// times. It leaves the city view clean for the next tap.
func closeBuildingPanels(deviceID, adbPath string) {
	for i := 0; i < 3; i++ {
		screenshot, err := vision.CaptureScreenshot(deviceID, adbPath)
		if err != nil {
			return
		}
		_, _, _, infoOpen := vision.FindTemplate(screenshot, "building_info_button")
		_, _, _, upgradeOpen := vision.FindTemplate(screenshot, "upgrade_button")
		if !infoOpen && !upgradeOpen {
			return
		}
		if err := utils.PressKey(deviceID, adbPath, "4"); err != nil {
			return
		}
		time.Sleep(700 * time.Millisecond)
	}
}

// ScanBuildings runs the one-time grid scan ported from
// LocateBuildings.py: from the city view it taps a 12x10 grid over the
// city area (x 250-950, y 95-615 in the source's 1280x720 frame, scaled
// to the actual screen like the other ported tasks), checks after each
// tap whether the building info button appeared, and if so reads the
// building's name and level from its info panel with Gemini.
//
// It returns the buildings found; the second value reports whether at
// least one building was identified. The map is saved to
// building_pos.json when at least one building was found.
func ScanBuildings(deviceID, adbPath string) (map[string]BuildingPos, bool) {
	log.Println("Scan bangunan: mulai pemindaian grid kota (12x10 titik)...")

	scrW, scrH := screenSize(deviceID, adbPath)
	closeBuildingPanels(deviceID, adbPath)

	geminiKey := utils.GetGeminiAPIKey()
	geminiModel := utils.GetGeminiModel()
	if geminiKey == "" {
		log.Println("Scan bangunan: kunci Gemini belum diisi — nama bangunan tidak bisa dibaca " +
			"(pengganti OCR adalah Gemini), jadi scan tidak akan mencatat bangunan. " +
			"Isi gemini_api_key di aplikasi RoboRok lalu jalankan lagi.")
	}

	// Grid geometry from LocateBuildings.py (1280x720 space).
	const (
		x0, x1 = 250, 950
		y0, y1 = 95, 615
		cols   = 12
		rows   = 10
	)
	xInterval := (x1 - x0) / (cols - 1) // 63
	yInterval := (y1 - y0) / rows       // 52
	total := cols * rows

	found := make(map[string]BuildingPos)
	unknown := 0

scan:
	for row := 0; row < rows; row++ {
		for col := 0; col < cols; col++ {
			idx := row*cols + col + 1
			if idx == 1 || idx%12 == 0 || idx == total {
				log.Printf("Scan bangunan: progres %d%% (%d/%d titik)", idx*100/total, idx, total)
			}
			gx := x0 + xInterval*col
			gy := y0 + yInterval*row

			if !tapScaled(deviceID, adbPath, scrW, scrH, gx, gy) {
				continue
			}
			// Give the selection UI a moment to appear (0.5s in source).
			time.Sleep(600 * time.Millisecond)

			screenshot, err := vision.CaptureScreenshot(deviceID, adbPath)
			if err != nil {
				log.Printf("Scan bangunan: gagal mengambil screenshot: %v", err)
				continue
			}
			if IsVerificationScreen(screenshot, nil) {
				log.Println("Scan bangunan dihentikan: layar verifikasi/captcha terdeteksi. " +
					"Selesaikan verifikasi di game, scan akan diulang pada siklus berikutnya.")
				break scan
			}

			ix, iy, _, hasInfo := vision.FindTemplate(screenshot, "building_info_button")
			if !hasInfo {
				// Nothing selected; the source taps the grid origin to
				// reset the view before moving on.
				tapScaled(deviceID, adbPath, scrW, scrH, x0, y0)
				continue
			}

			// A building is selected: open its info panel and read it.
			if err := utils.TapScreen(deviceID, adbPath, ix, iy); err != nil {
				log.Printf("Scan bangunan: gagal mengetuk tombol info: %v", err)
				continue
			}
			time.Sleep(1200 * time.Millisecond)

			panelShot, err := vision.CaptureScreenshot(deviceID, adbPath)
			if err != nil {
				log.Printf("Scan bangunan: gagal mengambil screenshot panel: %v", err)
				utils.PressKey(deviceID, adbPath, "4")
				continue
			}

			name, level := "", 0
			if geminiKey != "" {
				name, level, err = vision.ReadBuildingPanel(panelShot, geminiKey, geminiModel)
				if err != nil {
					log.Printf("Scan bangunan: Gemini gagal membaca panel: %v", err)
					name, level = "", 0
				}
			}

			key := NormalizeBuildingName(name)
			if key != "" {
				if _, dup := found[key]; dup {
					log.Printf("Scan bangunan: %s sudah tercatat, titik (%d, %d) dilewati", key, gx, gy)
				} else {
					found[key] = BuildingPos{
						X:     scaleX(scrW, gx),
						Y:     scaleY(scrH, gy),
						Level: level,
					}
					log.Printf("Scan bangunan: ditemukan %s (level %d) di (%d, %d)",
						key, level, scaleX(scrW, gx), scaleY(scrH, gy))
				}
			} else {
				unknown++
			}

			// Close the info panel and reset the view (source: back,
			// then tap the grid origin).
			utils.PressKey(deviceID, adbPath, "4")
			time.Sleep(500 * time.Millisecond)
			tapScaled(deviceID, adbPath, scrW, scrH, x0, y0)
		}
	}

	log.Printf("Scan bangunan: selesai — %d bangunan teridentifikasi, %d titik bangunan tidak terbaca namanya",
		len(found), unknown)
	if len(found) == 0 {
		log.Println("Scan bangunan: tidak ada bangunan yang tercatat, peta tidak disimpan; scan akan dicoba lagi nanti")
		return found, false
	}
	if saveBuildingMap(found) {
		log.Printf("Scan bangunan: peta %d bangunan disimpan ke %s", len(found), buildingPosFile)
	}
	return found, true
}

// upgradeFallbackPriority orders the fallback targets used when City
// Hall is missing from the building map (from the Lotus roadmap spec).
// "warehouse" from the spec is the storehouse in the game's naming;
// both spellings are consulted when looking a target up.
var upgradeFallbackPriority = []string{
	"wall", "academy", "barracks", "archery_range", "stable",
	"siege_workshop", "watchtower", "hospital", "storehouse", "alliance_center",
}

// chooseUpgradeTarget picks the building to upgrade: City Hall when it
// is in the map, otherwise the lowest-level building from the fallback
// priority list. It returns the map key, the entry, and a short reason.
func chooseUpgradeTarget(buildings map[string]BuildingPos) (string, BuildingPos, string, bool) {
	if pos, ok := buildings["city_hall"]; ok {
		return "city_hall", pos, "target utama (City Hall)", true
	}
	bestKey := ""
	var bestPos BuildingPos
	bestLevel := int(^uint(0) >> 1)
	for _, key := range upgradeFallbackPriority {
		pos, ok := buildings[key]
		if !ok && key == "storehouse" {
			pos, ok = buildings["warehouse"]
		}
		if !ok {
			continue
		}
		// Level 0 means "unknown": rank it last unless everything is
		// unknown, in which case priority order decides.
		level := pos.Level
		if level <= 0 {
			level = int(^uint(0)>>1) - 1
		}
		if level < bestLevel {
			bestKey, bestPos, bestLevel = key, pos, level
		}
	}
	if bestKey == "" {
		return "", BuildingPos{}, "", false
	}
	return bestKey, bestPos, "City Hall tidak ada di peta; fallback level terendah", true
}

// geminiFindLabel runs Gemini detection for a single label on an
// already-captured screenshot and returns the first detection's center.
// It returns false when no Gemini key is configured or nothing is found.
func geminiFindLabel(screenshot []byte, label string) (int, int, bool) {
	key := utils.GetGeminiAPIKey()
	if key == "" || len(screenshot) == 0 {
		return 0, 0, false
	}
	detections, err := vision.DetectWithGemini(screenshot, key, utils.GetGeminiModel(), []string{label})
	if err != nil {
		log.Printf("Upgrade bangunan: deteksi Gemini untuk %q gagal: %v", label, err)
		return 0, 0, false
	}
	for _, det := range detections {
		if det.Class == label {
			return int(det.X), int(det.Y), true
		}
	}
	return 0, 0, false
}

// geminiHasLabel reports whether Gemini sees the given label at all.
func geminiHasLabel(screenshot []byte, label string) bool {
	_, _, found := geminiFindLabel(screenshot, label)
	return found
}

// RunUpgradeBuildingTask is the milestone-1 auto-upgrade task: it makes sure a
// building map exists (running ScanBuildings when it does not), opens
// one target building, and starts its upgrade, with an optional
// best-effort speedup afterwards. At most one upgrade is started per
// run. Every state transition is logged in Indonesian; the states are
// IDLE -> OPEN_TARGET -> FIND_UPGRADE_BTN -> TAP_UPGRADE -> CONFIRM ->
// SPEEDUP -> DONE/FAIL.
func RunUpgradeBuildingTask(
	deviceID string,
	gameView string,
	detections []common.Detection,
	adbPath string,
	config common.TaskConfig,
	instanceState *state.InstanceState,
) bool {
	// State: IDLE
	if gameView != "city" {
		log.Println("Upgrade bangunan [IDLE]: bukan tampilan kota, dilewati")
		return false
	}

	buildings, ok := loadBuildingMap()
	if !ok || len(buildings) == 0 {
		// State: SCAN (no map yet — build it first; upgrading starts on
		// the next cycle, once positions are known).
		log.Println("Upgrade bangunan [SCAN]: peta bangunan belum ada, menjalankan scan kota dulu")
		scanned, scanOK := ScanBuildings(deviceID, adbPath)
		if scanOK {
			syncBuildingPositions(scanned, instanceState)
		}
		// Return true either way so the task's cooldown applies and a
		// failed scan is not retried every iteration.
		return true
	}
	syncBuildingPositions(buildings, instanceState)

	target, pos, reason, ok := chooseUpgradeTarget(buildings)
	if !ok {
		log.Println("Upgrade bangunan [IDLE]: tidak ada bangunan target yang dikenal di peta, siklus selesai")
		return true
	}
	log.Printf("Upgrade bangunan [IDLE]: target %s (level %d) — %s", target, pos.Level, reason)

	// State: OPEN_TARGET
	closeBuildingPanels(deviceID, adbPath)
	if err := utils.TapScreen(deviceID, adbPath, pos.X, pos.Y); err != nil {
		log.Printf("Upgrade bangunan [OPEN_TARGET -> FAIL]: gagal mengetuk %s di (%d, %d): %v", target, pos.X, pos.Y, err)
		return true
	}
	time.Sleep(1500 * time.Millisecond)

	screenshot, err := vision.CaptureScreenshot(deviceID, adbPath)
	if err != nil {
		log.Printf("Upgrade bangunan [OPEN_TARGET -> FAIL]: gagal mengambil screenshot: %v", err)
		return true
	}
	if IsVerificationScreen(screenshot, detections) {
		log.Println("Upgrade bangunan [OPEN_TARGET -> FAIL]: layar verifikasi/captcha terdeteksi, siklus dibatalkan")
		return false
	}
	_, _, _, infoOpen := vision.FindTemplate(screenshot, "building_info_button")
	ux, uy, _, upgradeVisible := vision.FindTemplate(screenshot, "upgrade_button")
	if !infoOpen && !upgradeVisible {
		log.Printf("Upgrade bangunan [OPEN_TARGET -> FAIL]: panel %s tidak terbuka setelah diketuk", target)
		return true
	}
	log.Printf("Upgrade bangunan [OPEN_TARGET]: panel %s terbuka", target)

	// State: FIND_UPGRADE_BTN
	if !upgradeVisible {
		ux, uy, upgradeVisible = geminiFindLabel(screenshot, "upgrade_button")
	}
	if !upgradeVisible {
		if geminiHasLabel(screenshot, "upgrade_not_available") {
			log.Printf("Upgrade bangunan [FIND_UPGRADE_BTN -> DONE]: %s menampilkan 'upgrade tidak tersedia' — syarat belum terpenuhi, siklus selesai", target)
		} else {
			log.Printf("Upgrade bangunan [FIND_UPGRADE_BTN -> DONE]: tombol Upgrade untuk %s tidak ditemukan — kemungkinan syarat belum terpenuhi atau level sudah maksimum, siklus selesai", target)
		}
		utils.PressKey(deviceID, adbPath, "4")
		return true
	}
	log.Println("Upgrade bangunan [FIND_UPGRADE_BTN]: tombol Upgrade ditemukan")

	// State: TAP_UPGRADE
	if err := utils.TapScreen(deviceID, adbPath, ux, uy); err != nil {
		log.Printf("Upgrade bangunan [TAP_UPGRADE -> FAIL]: gagal mengetuk tombol Upgrade: %v", err)
		return true
	}
	time.Sleep(2000 * time.Millisecond)
	screenshot, err = vision.CaptureScreenshot(deviceID, adbPath)
	if err != nil {
		log.Printf("Upgrade bangunan [TAP_UPGRADE -> FAIL]: gagal mengambil screenshot: %v", err)
		return true
	}
	if IsVerificationScreen(screenshot, detections) {
		log.Println("Upgrade bangunan [TAP_UPGRADE -> FAIL]: layar verifikasi/captcha terdeteksi, siklus dibatalkan")
		return false
	}
	if geminiHasLabel(screenshot, "upgrade_not_available") {
		log.Printf("Upgrade bangunan [TAP_UPGRADE -> DONE]: syarat upgrade %s belum terpenuhi (panel syarat muncul), siklus selesai", target)
		utils.PressKey(deviceID, adbPath, "4")
		return true
	}

	// State: CONFIRM (only when a confirmation dialog actually appears)
	if cx, cy, found := geminiFindLabel(screenshot, "confirm_button"); found {
		log.Println("Upgrade bangunan [CONFIRM]: dialog konfirmasi terdeteksi, mengetuk tombol konfirmasi")
		if err := utils.TapScreen(deviceID, adbPath, cx, cy); err != nil {
			log.Printf("Upgrade bangunan [CONFIRM -> FAIL]: gagal mengetuk konfirmasi: %v", err)
			return true
		}
		time.Sleep(1500 * time.Millisecond)
		screenshot, err = vision.CaptureScreenshot(deviceID, adbPath)
		if err != nil {
			log.Printf("Upgrade bangunan [CONFIRM -> FAIL]: gagal mengambil screenshot: %v", err)
			return true
		}
	} else {
		log.Println("Upgrade bangunan [CONFIRM]: tidak ada dialog konfirmasi, lanjut")
	}

	// Verify the upgrade actually started. The strongest signal we
	// have is the Speed Up button, which only exists while a
	// construction is in progress; a closed panel is a weaker signal.
	// Anything else is reported honestly as unverified.
	speedupX, speedupY, _, speedupVisible := vision.FindTemplate(screenshot, "speed_up_button")
	_, _, _, upgradeStillThere := vision.FindTemplate(screenshot, "upgrade_button")
	_, _, _, infoStillThere := vision.FindTemplate(screenshot, "building_info_button")
	switch {
	case speedupVisible:
		log.Printf("Upgrade bangunan [TAP_UPGRADE]: upgrade %s TERKONFIRMASI berjalan (tombol Speed Up terlihat)", target)
	case !upgradeStillThere && !infoStillThere:
		log.Printf("Upgrade bangunan [TAP_UPGRADE]: panel %s tertutup setelah Upgrade diketuk — kemungkinan upgrade dimulai, tidak terverifikasi penuh", target)
	default:
		log.Printf("Upgrade bangunan [TAP_UPGRADE]: Upgrade %s diketuk, belum terverifikasi — panel masih terbuka", target)
	}

	// State: SPEEDUP (best-effort, mirrors Items.py conservatively:
	// only a clearly identified generic speedup "Use" button is ever
	// tapped; anything ambiguous is skipped, and gem purchases are
	// never touched).
	if speedupVisible {
		if err := utils.TapScreen(deviceID, adbPath, speedupX, speedupY); err != nil {
			log.Printf("Upgrade bangunan [SPEEDUP]: gagal mengetuk tombol Speed Up: %v", err)
		} else {
			time.Sleep(1200 * time.Millisecond)
			panelShot, err := vision.CaptureScreenshot(deviceID, adbPath)
			if err != nil {
				log.Printf("Upgrade bangunan [SPEEDUP]: gagal mengambil screenshot panel speedup: %v", err)
			} else if useX, useY, found := geminiFindLabel(panelShot, "Use button"); found {
				if err := utils.TapScreen(deviceID, adbPath, useX, useY); err != nil {
					log.Printf("Upgrade bangunan [SPEEDUP]: gagal mengetuk tombol Use: %v", err)
				} else {
					log.Println("Upgrade bangunan [SPEEDUP]: satu speedup umum dipakai")
					time.Sleep(1000 * time.Millisecond)
				}
			} else {
				log.Println("Upgrade bangunan [SPEEDUP]: speedup dilewati — tombol Use tidak teridentifikasi dengan jelas")
			}
			utils.PressKey(deviceID, adbPath, "4")
		}
	} else {
		log.Println("Upgrade bangunan [SPEEDUP]: speedup dilewati — tombol Speed Up tidak terlihat")
	}

	// State: DONE
	log.Printf("Upgrade bangunan [DONE]: siklus upgrade selesai untuk %s", target)
	return true
}

// syncBuildingPositions feeds the scanned positions into the instance
// state used by the older tasks (materials production reads the
// blacksmith position from there, for example).
func syncBuildingPositions(buildings map[string]BuildingPos, instanceState *state.InstanceState) {
	if instanceState == nil {
		return
	}
	for name, pos := range buildings {
		UpdateMainBuildingPosition(name, pos.X, pos.Y, instanceState)
	}
}
