package vision

import (
	"bytes"
	"encoding/base64"
	"encoding/json"
	"fmt"
	"image"
	"image/jpeg"
	"image/png"
	"io"
	"log"
	"net/http"
	"roborok/internal/common"
	"strings"
	"time"
)

// geminiAPIBaseURL is the base of the Gemini generateContent endpoint.
// It is a var (not a const) so tests can point it at a local server.
var geminiAPIBaseURL = "https://generativelanguage.googleapis.com/v1beta"

// GameplayLabels is the canonical list of detection classes the gameplay
// flows look for — the same classes the Roboflow gameplay model was
// trained on. The AI providers (Gemini, hybrid top-up) are asked for
// exactly these labels so their results drop into the existing
// class-based lookups unchanged.
var GameplayLabels = []string{
	"academy_idle",
	"academy_upgradeable_idle",
	"accept_build_location",
	"alliance_center",
	"alliance_help_available",
	"alliance_help_button",
	"alliance_help_requested",
	"archery_range",
	"archery_range_idle",
	"archery_range_upgradeable_idle",
	"barbarian",
	"barracks",
	"barracks_idle",
	"barracks_upgradeable",
	"barracks_upgradeable_idle",
	"build_available",
	"build_economic",
	"build_military",
	"build_new_button",
	"builders_hut",
	"builders_hut_busy",
	"builders_hut_button",
	"builders_hut_hire_button",
	"builders_hut_hire_success",
	"builders_hut_idle",
	"city_hall",
	"city_hall_upgradeable",
	"click_arrow",
	"click_target",
	"confirm_button",
	"exit_dialog_button",
	"explore_button",
	"farm",
	"goldmine",
	"help_bubble",
	"help_chat_bubble",
	"hospital_clickable",
	"hospital_upgradeable_clickable",
	"in_city",
	"lumber_mill",
	"main_quest_claimable",
	"map_button",
	"march_button",
	"menu_button",
	"on_field",
	"quarry",
	"quests_claimable",
	"resource_node",
	"return_to_city_button",
	"scout_button",
	"scout_camp",
	"scout_camp_idle",
	"scout_camp_upgradeable_idle",
	"siege_workshop",
	"siege_workshop_idle",
	"siege_workshop_upgradeable_idle",
	"stable",
	"stable_idle",
	"stable_upgradeable_idle",
	"tavern",
	"tavern_clickable",
	"tavern_upgradeable_clickable",
	"upgrade_available_button",
	"upgrade_button",
	"upgrade_complete",
	"upgrade_not_available",
	"vip_button",
	"world_map",
}

// --- Gemini generateContent wire types ---

type geminiInlineData struct {
	MimeType string `json:"mime_type"`
	Data     string `json:"data"`
}

type geminiPart struct {
	Text       string            `json:"text,omitempty"`
	InlineData *geminiInlineData `json:"inline_data,omitempty"`
}

type geminiRequest struct {
	Contents []struct {
		Parts []geminiPart `json:"parts"`
	} `json:"contents"`
	GenerationConfig struct {
		ResponseMimeType string  `json:"responseMimeType"`
		Temperature      float64 `json:"temperature"`
	} `json:"generationConfig"`
}

type geminiResponse struct {
	Candidates []struct {
		Content struct {
			Parts []struct {
				Text string `json:"text"`
			} `json:"parts"`
		} `json:"content"`
	} `json:"candidates"`
	Error *struct {
		Message string `json:"message"`
		Status  string `json:"status"`
	} `json:"error,omitempty"`
}

// geminiBox is one object in the model's JSON answer. Box2D is
// [ymin, xmin, ymax, xmax] with coordinates normalized to 0-1000.
type geminiBox struct {
	Label string    `json:"label"`
	Box2D []float64 `json:"box_2d"`
}

// DetectWithGemini sends a screenshot to the Gemini API and asks it to
// locate every instance of the given labels, returning detections in the
// same shape the Roboflow path produces (pixel coordinates, center x/y).
// Gemini reports no confidence, so detections carry Confidence 1.0.
// Malformed entries in the model's answer are skipped, never fatal.
func DetectWithGemini(screenshot []byte, apiKey, model string, labels []string) ([]common.Detection, error) {
	if apiKey == "" {
		return nil, fmt.Errorf("gemini API key is empty (set gemini_api_key in config)")
	}
	if model == "" {
		model = common.DefaultGeminiModel
	}
	if len(labels) == 0 {
		return nil, nil
	}

	width, height, err := ScreenshotSize(screenshot)
	if err != nil {
		return nil, fmt.Errorf("failed to read screenshot size: %w", err)
	}

	// Prefer JPEG (much smaller payloads than the raw PNG screencap);
	// fall back to the original bytes if the image cannot be decoded.
	imgData, mimeType := encodeForGemini(screenshot)

	prompt := fmt.Sprintf(
		"This is a screenshot of the game Rise of Kingdoms. Find all instances of the "+
			"following game elements: %s. Respond ONLY with a JSON array of objects "+
			"{\"label\": \"<element name>\", \"box_2d\": [ymin, xmin, ymax, xmax]} where "+
			"coordinates are integers normalized to 0-1000. Use the exact element names "+
			"from the list. Omit elements that are not visible. If none are visible, "+
			"respond with [].",
		strings.Join(labels, ", "))

	var reqBody geminiRequest
	reqBody.Contents = append(reqBody.Contents, struct {
		Parts []geminiPart `json:"parts"`
	}{Parts: []geminiPart{
		{InlineData: &geminiInlineData{MimeType: mimeType, Data: base64.StdEncoding.EncodeToString(imgData)}},
		{Text: prompt},
	}})
	reqBody.GenerationConfig.ResponseMimeType = "application/json"
	reqBody.GenerationConfig.Temperature = 0

	payload, err := json.Marshal(reqBody)
	if err != nil {
		return nil, fmt.Errorf("failed to build Gemini request: %w", err)
	}

	url := fmt.Sprintf("%s/models/%s:generateContent", geminiAPIBaseURL, model)
	req, err := http.NewRequest("POST", url, bytes.NewReader(payload))
	if err != nil {
		return nil, fmt.Errorf("failed to create Gemini request: %w", err)
	}
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("x-goog-api-key", apiKey)

	// Gemini is slower than Roboflow's dedicated inference; allow 30s.
	client := &http.Client{Timeout: 30 * time.Second}
	resp, err := client.Do(req)
	if err != nil {
		return nil, fmt.Errorf("failed to send Gemini request: %w", err)
	}
	defer resp.Body.Close()

	respBytes, err := io.ReadAll(resp.Body)
	if err != nil {
		return nil, fmt.Errorf("failed to read Gemini response: %w", err)
	}
	if resp.StatusCode != http.StatusOK {
		return nil, fmt.Errorf("gemini API error (status %d): %s", resp.StatusCode, truncateForLog(string(respBytes)))
	}

	var apiResp geminiResponse
	if err := json.Unmarshal(respBytes, &apiResp); err != nil {
		return nil, fmt.Errorf("failed to parse Gemini response: %w", err)
	}
	if apiResp.Error != nil {
		return nil, fmt.Errorf("gemini API error: %s", apiResp.Error.Message)
	}
	if len(apiResp.Candidates) == 0 || len(apiResp.Candidates[0].Content.Parts) == 0 {
		return nil, nil
	}

	var text strings.Builder
	for _, part := range apiResp.Candidates[0].Content.Parts {
		text.WriteString(part.Text)
	}

	detections := parseGeminiBoxes(text.String(), labels, width, height)
	if len(detections) > 0 {
		log.Printf("Gemini (%s) detected %d objects", model, len(detections))
	} else {
		log.Printf("Gemini (%s) detected no objects", model)
	}
	return detections, nil
}

// askGemini sends a screenshot plus a free-form prompt to Gemini and
// returns the model's raw text answer. It shares DetectWithGemini's
// wire format but leaves the answer unparsed — callers that need a
// specific JSON shape parse it tolerantly themselves.
func askGemini(screenshot []byte, apiKey, model, prompt string) (string, error) {
	if apiKey == "" {
		return "", fmt.Errorf("gemini API key is empty (set gemini_api_key in config)")
	}
	if model == "" {
		model = common.DefaultGeminiModel
	}

	imgData, mimeType := encodeForGemini(screenshot)

	var reqBody geminiRequest
	reqBody.Contents = append(reqBody.Contents, struct {
		Parts []geminiPart `json:"parts"`
	}{Parts: []geminiPart{
		{InlineData: &geminiInlineData{MimeType: mimeType, Data: base64.StdEncoding.EncodeToString(imgData)}},
		{Text: prompt},
	}})
	reqBody.GenerationConfig.ResponseMimeType = "application/json"
	reqBody.GenerationConfig.Temperature = 0

	payload, err := json.Marshal(reqBody)
	if err != nil {
		return "", fmt.Errorf("failed to build Gemini request: %w", err)
	}

	url := fmt.Sprintf("%s/models/%s:generateContent", geminiAPIBaseURL, model)
	req, err := http.NewRequest("POST", url, bytes.NewReader(payload))
	if err != nil {
		return "", fmt.Errorf("failed to create Gemini request: %w", err)
	}
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("x-goog-api-key", apiKey)

	client := &http.Client{Timeout: 30 * time.Second}
	resp, err := client.Do(req)
	if err != nil {
		return "", fmt.Errorf("failed to send Gemini request: %w", err)
	}
	defer resp.Body.Close()

	respBytes, err := io.ReadAll(resp.Body)
	if err != nil {
		return "", fmt.Errorf("failed to read Gemini response: %w", err)
	}
	if resp.StatusCode != http.StatusOK {
		return "", fmt.Errorf("gemini API error (status %d): %s", resp.StatusCode, truncateForLog(string(respBytes)))
	}

	var apiResp geminiResponse
	if err := json.Unmarshal(respBytes, &apiResp); err != nil {
		return "", fmt.Errorf("failed to parse Gemini response: %w", err)
	}
	if apiResp.Error != nil {
		return "", fmt.Errorf("gemini API error: %s", apiResp.Error.Message)
	}
	if len(apiResp.Candidates) == 0 || len(apiResp.Candidates[0].Content.Parts) == 0 {
		return "", nil
	}

	var text strings.Builder
	for _, part := range apiResp.Candidates[0].Content.Parts {
		text.WriteString(part.Text)
	}
	return text.String(), nil
}

// cropScreenshotRegion cuts the rectangle (x0,y0)-(x1,y1), in screenshot
// pixels, out of a PNG screenshot and returns it re-encoded as PNG.
// Coordinates are clamped to the image bounds.
func cropScreenshotRegion(screenshot []byte, x0, y0, x1, y1 int) ([]byte, error) {
	img, _, err := image.Decode(bytes.NewReader(screenshot))
	if err != nil {
		return nil, fmt.Errorf("decoding screenshot for crop: %w", err)
	}
	b := img.Bounds()
	if x0 < b.Min.X {
		x0 = b.Min.X
	}
	if y0 < b.Min.Y {
		y0 = b.Min.Y
	}
	if x1 > b.Max.X {
		x1 = b.Max.X
	}
	if y1 > b.Max.Y {
		y1 = b.Max.Y
	}
	if x1 <= x0 || y1 <= y0 {
		return nil, fmt.Errorf("empty crop region (%d,%d)-(%d,%d)", x0, y0, x1, y1)
	}
	crop := image.NewRGBA(image.Rect(0, 0, x1-x0, y1-y0))
	for y := y0; y < y1; y++ {
		for x := x0; x < x1; x++ {
			crop.Set(x-x0, y-y0, img.At(x, y))
		}
	}
	var buf bytes.Buffer
	if err := png.Encode(&buf, crop); err != nil {
		return nil, fmt.Errorf("encoding crop: %w", err)
	}
	return buf.Bytes(), nil
}

// ReadBuildingPanel reads the name and level of the building whose info
// panel is open in the screenshot, using Gemini as an OCR substitute.
//
// The Python source bot read the panel title with Tesseract
// (gui.get_windows_name over the title strip (305,68)-(975,100) in its
// 1280x720 frame). This port crops a slightly wider title band from the
// same area and asks Gemini to read it instead, returning the English
// building name (e.g. "City Hall") and its level (0 when unreadable).
// An empty name with a nil error means the panel title could not be
// read; callers should treat the building as unidentified.
func ReadBuildingPanel(screenshot []byte, apiKey, model string) (name string, level int, err error) {
	width, height, err := ScreenshotSize(screenshot)
	if err != nil {
		return "", 0, fmt.Errorf("failed to read screenshot size: %w", err)
	}

	// Title band in the source bot's 1280x720 space, widened a little
	// for context, scaled to the actual screenshot size.
	sx := float64(width) / 1280.0
	sy := float64(height) / 720.0
	crop, err := cropScreenshotRegion(screenshot,
		int(280*sx), int(55*sy), int(1000*sx), int(115*sy))
	if err != nil {
		return "", 0, err
	}

	const prompt = "This is a cropped screenshot of the title bar of a building info panel " +
		"in the game Rise of Kingdoms. The title shows the building's level and name, " +
		"for example \"Level 12 City Hall\". Read it and respond ONLY with a JSON object " +
		"{\"name\": \"City Hall\", \"level\": 12} where name is the building name in English " +
		"without the word \"Level\" and without the number. If the title cannot be read, " +
		"respond with {\"name\": \"\", \"level\": 0}."

	text, err := askGemini(crop, apiKey, model, prompt)
	if err != nil {
		return "", 0, err
	}
	return parseBuildingPanelJSON(text)
}

// parseBuildingPanelJSON tolerantly extracts {"name", "level"} from a
// model answer: code fences are stripped, an embedded JSON object is
// located when extra prose surrounds it, and level is accepted as a
// number or a numeric string.
func parseBuildingPanelJSON(text string) (string, int, error) {
	text = stripCodeFence(strings.TrimSpace(text))
	if text == "" {
		return "", 0, nil
	}
	if start, end := strings.Index(text, "{"), strings.LastIndex(text, "}"); start >= 0 && end > start {
		text = text[start : end+1]
	}

	var fields map[string]interface{}
	if err := json.Unmarshal([]byte(text), &fields); err != nil {
		return "", 0, fmt.Errorf("could not parse building panel JSON: %w", err)
	}

	name, _ := fields["name"].(string)
	name = strings.TrimSpace(name)

	level := 0
	switch v := fields["level"].(type) {
	case float64:
		level = int(v)
	case string:
		fmt.Sscanf(strings.TrimSpace(v), "%d", &level)
	}
	if level < 0 {
		level = 0
	}
	return name, level, nil
}

// CaptureAndDetectGemini mirrors CaptureAndDetect's capture step, but
// runs detection through Gemini instead of Roboflow.
func CaptureAndDetectGemini(deviceID, adbPath, apiKey, model string, labels []string) ([]common.Detection, error) {
	screenshot, err := CaptureScreenshot(deviceID, adbPath)
	if err != nil {
		return nil, fmt.Errorf("error capturing screenshot: %w", err)
	}
	return DetectWithGemini(screenshot, apiKey, model, labels)
}

// parseGeminiBoxes converts the model's JSON answer into detections.
// Coordinates arrive normalized to 0-1000 in [ymin, xmin, ymax, xmax]
// order and are scaled to real pixels using the screenshot size.
// Entries with an unknown label, a malformed box, or a degenerate
// (empty/inverted) box are skipped.
func parseGeminiBoxes(text string, labels []string, width, height int) []common.Detection {
	text = stripCodeFence(strings.TrimSpace(text))
	if text == "" {
		return nil
	}

	var boxes []geminiBox
	if err := json.Unmarshal([]byte(text), &boxes); err != nil {
		log.Printf("Gemini: could not parse detection JSON: %v", err)
		return nil
	}

	// Canonical label lookup (case-insensitive); the model's spelling is
	// normalized back to the requested label so class lookups match.
	canonical := make(map[string]string, len(labels))
	for _, label := range labels {
		canonical[strings.ToLower(label)] = label
	}

	var detections []common.Detection
	for _, box := range boxes {
		label, ok := canonical[strings.ToLower(strings.TrimSpace(box.Label))]
		if !ok || len(box.Box2D) != 4 {
			continue
		}
		ymin := clampNorm(box.Box2D[0])
		xmin := clampNorm(box.Box2D[1])
		ymax := clampNorm(box.Box2D[2])
		xmax := clampNorm(box.Box2D[3])
		if xmax <= xmin || ymax <= ymin {
			continue
		}
		x0 := xmin / 1000 * float64(width)
		x1 := xmax / 1000 * float64(width)
		y0 := ymin / 1000 * float64(height)
		y1 := ymax / 1000 * float64(height)
		detections = append(detections, common.Detection{
			Class:      label,
			X:          (x0 + x1) / 2,
			Y:          (y0 + y1) / 2,
			Width:      x1 - x0,
			Height:     y1 - y0,
			Confidence: 1.0, // Gemini reports no confidence score
		})
	}
	return detections
}

// encodeForGemini re-encodes a PNG screenshot as JPEG to keep the
// request payload small; on any failure it returns the original bytes.
func encodeForGemini(screenshot []byte) ([]byte, string) {
	img, _, err := image.Decode(bytes.NewReader(screenshot))
	if err != nil {
		return screenshot, "image/png"
	}
	var buf bytes.Buffer
	if err := jpeg.Encode(&buf, img, &jpeg.Options{Quality: 85}); err != nil {
		return screenshot, "image/png"
	}
	return buf.Bytes(), "image/jpeg"
}

// stripCodeFence removes a surrounding ```json ... ``` fence, which the
// model sometimes adds despite the JSON response mode.
func stripCodeFence(s string) string {
	if !strings.HasPrefix(s, "```") {
		return s
	}
	s = strings.TrimPrefix(s, "```")
	s = strings.TrimPrefix(s, "json")
	s = strings.TrimSpace(s)
	s = strings.TrimSuffix(s, "```")
	return strings.TrimSpace(s)
}

func clampNorm(v float64) float64 {
	if v < 0 {
		return 0
	}
	if v > 1000 {
		return 1000
	}
	return v
}

func truncateForLog(s string) string {
	const max = 300
	if len(s) > max {
		return s[:max] + "..."
	}
	return s
}
