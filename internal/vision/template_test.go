package vision

import (
	"bytes"
	"image"
	"image/color"
	"image/draw"
	"image/png"
	"testing"
	"time"
)

// encodeTestScreenshot builds a uniform 1280x720 PNG; when pasteAt is
// non-nil, the named template is drawn with its top-left corner there.
func encodeTestScreenshot(t *testing.T, templateName string, pasteAt *image.Point) []byte {
	t.Helper()
	img := image.NewRGBA(image.Rect(0, 0, 1280, 720))
	draw.Draw(img, img.Bounds(), &image.Uniform{color.RGBA{40, 40, 40, 255}}, image.Point{}, draw.Src)

	if pasteAt != nil {
		data, err := templateFS.ReadFile("templates/" + templateName + ".png")
		if err != nil {
			t.Fatalf("reading template: %v", err)
		}
		tplImg, err := png.Decode(bytes.NewReader(data))
		if err != nil {
			t.Fatalf("decoding template: %v", err)
		}
		dst := tplImg.Bounds().Add(*pasteAt)
		draw.Draw(img, dst, tplImg, tplImg.Bounds().Min, draw.Src)
	}

	var buf bytes.Buffer
	if err := png.Encode(&buf, img); err != nil {
		t.Fatalf("encoding screenshot: %v", err)
	}
	return buf.Bytes()
}

func TestFindTemplateLocatesPastedTemplate(t *testing.T) {
	// resource_search_button.png is 118x30; pasted at (500, 300) its
	// center is (559, 315).
	screenshot := encodeTestScreenshot(t, "resource_search_button", &image.Point{500, 300})

	start := time.Now()
	x, y, score, found := FindTemplate(screenshot, "resource_search_button")
	elapsed := time.Since(start)
	t.Logf("full-screen 1280x720 match took %v", elapsed)

	if !found {
		t.Fatalf("template not found (score %.3f)", score)
	}
	if score < DefaultTemplateThreshold {
		t.Errorf("score %.3f below threshold %.2f", score, DefaultTemplateThreshold)
	}
	if dx, dy := x-559, y-315; dx < -3 || dx > 3 || dy < -3 || dy > 3 {
		t.Errorf("center = (%d, %d), want (559, 315) +/- 3px", x, y)
	}
}

func TestFindTemplateAbsentInBlankScreenshot(t *testing.T) {
	screenshot := encodeTestScreenshot(t, "resource_search_button", nil)

	_, _, score, found := FindTemplate(screenshot, "resource_search_button")
	if found {
		t.Errorf("template reported found in blank screenshot (score %.3f)", score)
	}
}

func TestFindAllTemplatesFindsMultiple(t *testing.T) {
	img := image.NewRGBA(image.Rect(0, 0, 1280, 720))
	draw.Draw(img, img.Bounds(), &image.Uniform{color.RGBA{40, 40, 40, 255}}, image.Point{}, draw.Src)

	data, err := templateFS.ReadFile("templates/merchant_free_btn.png")
	if err != nil {
		t.Fatalf("reading template: %v", err)
	}
	tplImg, err := png.Decode(bytes.NewReader(data))
	if err != nil {
		t.Fatalf("decoding template: %v", err)
	}
	// merchant_free_btn.png is 63x47; paste two copies.
	for _, p := range []image.Point{{200, 200}, {900, 500}} {
		dst := tplImg.Bounds().Add(p)
		draw.Draw(img, dst, tplImg, tplImg.Bounds().Min, draw.Src)
	}

	var buf bytes.Buffer
	if err := png.Encode(&buf, img); err != nil {
		t.Fatalf("encoding screenshot: %v", err)
	}

	matches := FindAllTemplates(buf.Bytes(), "merchant_free_btn", 4)
	if len(matches) != 2 {
		t.Fatalf("got %d matches, want 2: %+v", len(matches), matches)
	}
	want := map[image.Point]bool{{231, 223}: false, {931, 523}: false}
	for _, m := range matches {
		for w := range want {
			if dx, dy := m.X-w.X, m.Y-w.Y; dx >= -3 && dx <= 3 && dy >= -3 && dy <= 3 {
				want[w] = true
			}
		}
	}
	for w, ok := range want {
		if !ok {
			t.Errorf("no match near expected center %v (matches: %+v)", w, matches)
		}
	}
}

func TestAllEmbeddedTemplatesLoad(t *testing.T) {
	names := TemplateNames()
	if len(names) != 20 {
		t.Errorf("loaded %d templates, want 20: %v", len(names), names)
	}
}
