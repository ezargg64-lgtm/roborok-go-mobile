package vision

import (
	"bytes"
	"encoding/json"
	"image"
	"image/color"
	"image/png"
	"math"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

// encodeBlankPNG builds a solid-colour PNG screenshot of the given size.
func encodeBlankPNG(t *testing.T, w, h int) []byte {
	t.Helper()
	img := image.NewRGBA(image.Rect(0, 0, w, h))
	for y := 0; y < h; y++ {
		for x := 0; x < w; x++ {
			img.Set(x, y, color.RGBA{30, 60, 30, 255})
		}
	}
	var buf bytes.Buffer
	if err := png.Encode(&buf, img); err != nil {
		t.Fatalf("encode test screenshot: %v", err)
	}
	return buf.Bytes()
}

// TestDetectWithGeminiAgainstMockServer runs DetectWithGemini against a
// local httptest server returning a canned Gemini response: two valid
// boxes (one wrapped in a code fence), one malformed box (3 elements)
// and one label that was never requested. Only the two valid boxes may
// come back, with pixel coordinates scaled to the 1280x720 screenshot.
func TestDetectWithGeminiAgainstMockServer(t *testing.T) {
	const apiKey = "test-key-123"

	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if !strings.HasSuffix(r.URL.Path, "/models/gemini-2.5-flash:generateContent") {
			t.Errorf("unexpected request path: %s", r.URL.Path)
		}
		if got := r.Header.Get("x-goog-api-key"); got != apiKey {
			t.Errorf("x-goog-api-key header = %q, want %q", got, apiKey)
		}
		innerText := "```json\n" +
			`[{"label":"barbarian","box_2d":[0,0,1000,1000]},` +
			`{"label":"goldmine","box_2d":[100,200,300,600]},` +
			`{"label":"barbarian","box_2d":[10,20,30]},` +
			`{"label":"not_requested","box_2d":[0,0,500,500]}]` +
			"\n```"
		respBody := map[string]interface{}{
			"candidates": []interface{}{
				map[string]interface{}{
					"content": map[string]interface{}{
						"parts": []interface{}{
							map[string]interface{}{"text": innerText},
						},
					},
				},
			},
		}
		w.Header().Set("Content-Type", "application/json")
		if err := json.NewEncoder(w).Encode(respBody); err != nil {
			t.Errorf("encode mock response: %v", err)
		}
	}))
	defer server.Close()

	oldBase := geminiAPIBaseURL
	geminiAPIBaseURL = server.URL
	defer func() { geminiAPIBaseURL = oldBase }()

	screenshot := encodeBlankPNG(t, 1280, 720)
	detections, err := DetectWithGemini(screenshot, apiKey, "gemini-2.5-flash",
		[]string{"barbarian", "goldmine"})
	if err != nil {
		t.Fatalf("DetectWithGemini: %v", err)
	}
	if len(detections) != 2 {
		t.Fatalf("got %d detections, want 2 (malformed + unrequested entries skipped): %+v",
			len(detections), detections)
	}

	byClass := make(map[string]int)
	for i, det := range detections {
		byClass[det.Class] = i
		if det.Confidence != 1.0 {
			t.Errorf("%s: confidence = %v, want 1.0", det.Class, det.Confidence)
		}
	}

	// Full-screen box [0,0,1000,1000] on 1280x720 → centre (640,360), 1280x720.
	barb := detections[byClass["barbarian"]]
	assertClose(t, "barbarian X", barb.X, 640)
	assertClose(t, "barbarian Y", barb.Y, 360)
	assertClose(t, "barbarian W", barb.Width, 1280)
	assertClose(t, "barbarian H", barb.Height, 720)

	// Box [ymin=100, xmin=200, ymax=300, xmax=600] → x 256..768, y 72..216.
	gold := detections[byClass["goldmine"]]
	assertClose(t, "goldmine X", gold.X, 512)
	assertClose(t, "goldmine Y", gold.Y, 144)
	assertClose(t, "goldmine W", gold.Width, 512)
	assertClose(t, "goldmine H", gold.Height, 144)
}

// TestDetectWithGeminiEmptyKey ensures a missing API key fails fast with
// a clear error instead of an opaque HTTP 400 from the real API.
func TestDetectWithGeminiEmptyKey(t *testing.T) {
	if _, err := DetectWithGemini([]byte("x"), "", "gemini-2.5-flash", []string{"barbarian"}); err == nil {
		t.Fatal("expected an error for an empty API key")
	}
}

func assertClose(t *testing.T, name string, got, want float64) {
	t.Helper()
	if math.Abs(got-want) > 0.01 {
		t.Errorf("%s = %v, want %v", name, got, want)
	}
}
