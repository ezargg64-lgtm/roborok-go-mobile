package vision

import (
	"bytes"
	"embed"
	"fmt"
	"image"
	"image/color"
	_ "image/png"
	"math"
	"path"
	"strings"
	"sync"
)

// Template matching: a second, fully local vision layer next to the
// Roboflow detector. Some UI elements the bot needs (production button,
// mystery merchant, alliance gift claims, the map search panel, the
// verification screens, ...) have no class in the Roboflow gameplay model,
// so they are located by matching small template images against the
// screenshot with normalized cross-correlation (NCC) — the same technique
// the Python source bots used via OpenCV, re-implemented here in pure Go
// (stdlib only, no cgo) so the Android build keeps working.
//
// The templates were captured at 1280x720 by the source project (see
// templates/NOTICE.md). Matching is SINGLE SCALE: it works best when the
// game renders at (or near) that resolution. On very different resolutions
// scores drop and templates may not be found — Roboflow detections remain
// the primary vision layer wherever a class exists.

//go:embed templates/*.png
var templateFS embed.FS

// DefaultTemplateThreshold is the minimum NCC score (0..1) for a template
// match to count as found. Callers can override it per call with
// FindTemplateWithThreshold / FindAllTemplatesWithThreshold.
var DefaultTemplateThreshold = 0.85

// TemplateMatch is a single template occurrence: the center of the matched
// region in screenshot pixel coordinates and its NCC score.
type TemplateMatch struct {
	X     int
	Y     int
	Score float64
}

// grayImage is a decoded grayscale image stored as float32 luminance.
type grayImage struct {
	w, h int
	pix  []float32
}

var (
	templatesOnce sync.Once
	templates     map[string]*grayImage
	templatesErr  error
)

// loadTemplates decodes all embedded template PNGs once.
func loadTemplates() (map[string]*grayImage, error) {
	templatesOnce.Do(func() {
		templates = make(map[string]*grayImage)
		entries, err := templateFS.ReadDir("templates")
		if err != nil {
			templatesErr = err
			return
		}
		for _, entry := range entries {
			name := entry.Name()
			if !strings.HasSuffix(name, ".png") {
				continue
			}
			data, err := templateFS.ReadFile(path.Join("templates", name))
			if err != nil {
				templatesErr = err
				return
			}
			gray, err := decodeGray(data)
			if err != nil {
				templatesErr = fmt.Errorf("decoding template %s: %w", name, err)
				return
			}
			key := strings.TrimSuffix(name, ".png")
			templates[key] = gray
		}
	})
	return templates, templatesErr
}

// TemplateNames returns the names of all embedded templates (without the
// .png extension), e.g. "merchant_icon".
func TemplateNames() []string {
	tpls, err := loadTemplates()
	if err != nil {
		return nil
	}
	names := make([]string, 0, len(tpls))
	for name := range tpls {
		names = append(names, name)
	}
	return names
}

// decodeGray decodes PNG bytes into a grayscale float image.
func decodeGray(data []byte) (*grayImage, error) {
	img, _, err := image.Decode(bytes.NewReader(data))
	if err != nil {
		return nil, err
	}
	b := img.Bounds()
	w, h := b.Dx(), b.Dy()
	gray := &grayImage{w: w, h: h, pix: make([]float32, w*h)}
	for y := 0; y < h; y++ {
		for x := 0; x < w; x++ {
			c := color.GrayModel.Convert(img.At(b.Min.X+x, b.Min.Y+y)).(color.Gray)
			gray.pix[y*w+x] = float32(c.Y)
		}
	}
	return gray, nil
}

// ScreenshotSize returns the pixel dimensions of a PNG screenshot without
// fully decoding it.
func ScreenshotSize(screenshot []byte) (int, int, error) {
	cfg, _, err := image.DecodeConfig(bytes.NewReader(screenshot))
	if err != nil {
		return 0, 0, err
	}
	return cfg.Width, cfg.Height, nil
}

// summedArea builds the integral image of pix (and of pix squared when
// squares is true) with a zero border, enabling O(1) rectangle sums.
func summedArea(g *grayImage, squares bool) []float64 {
	w, h := g.w, g.h
	sat := make([]float64, (w+1)*(h+1))
	for y := 0; y < h; y++ {
		rowSum := 0.0
		for x := 0; x < w; x++ {
			v := float64(g.pix[y*w+x])
			if squares {
				v *= v
			}
			rowSum += v
			sat[(y+1)*(w+1)+x+1] = sat[y*(w+1)+x+1] + rowSum
		}
	}
	return sat
}

// rectSum returns the sum over the rectangle [x,x+w) x [y,y+h) from a
// summed-area table built for an image of width imgW.
func rectSum(sat []float64, imgW, x, y, w, h int) float64 {
	stride := imgW + 1
	x1, y1 := x+w, y+h
	return sat[y1*stride+x1] - sat[y*stride+x1] - sat[y1*stride+x] + sat[y*stride+x]
}

// downscale box-averages the image by the integer factor f (f >= 2).
func downscale(g *grayImage, f int) *grayImage {
	w, h := g.w/f, g.h/f
	out := &grayImage{w: w, h: h, pix: make([]float32, w*h)}
	area := float32(f * f)
	for y := 0; y < h; y++ {
		for x := 0; x < w; x++ {
			sum := float32(0)
			for dy := 0; dy < f; dy++ {
				row := (y*f + dy) * g.w
				for dx := 0; dx < f; dx++ {
					sum += g.pix[row+x*f+dx]
				}
			}
			out.pix[y*w+x] = sum / area
		}
	}
	return out
}

// nccAt computes the normalized cross-correlation between the template and
// the image patch whose top-left corner is (x, y), using precomputed
// summed-area tables for the local mean/variance.
func nccAt(img, tpl *grayImage, sat, satSq []float64, tplSum, tplDenom float64, x, y int) float64 {
	n := float64(tpl.w * tpl.h)
	sumI := rectSum(sat, img.w, x, y, tpl.w, tpl.h)
	sumI2 := rectSum(satSq, img.w, x, y, tpl.w, tpl.h)
	varI := sumI2 - sumI*sumI/n
	if varI <= 1e-6 || tplDenom <= 1e-6 {
		return 0
	}
	cross := 0.0
	for ty := 0; ty < tpl.h; ty++ {
		imgRow := (y + ty) * img.w
		tplRow := ty * tpl.w
		for tx := 0; tx < tpl.w; tx++ {
			cross += float64(img.pix[imgRow+x+tx]) * float64(tpl.pix[tplRow+tx])
		}
	}
	num := cross - sumI*tplSum/n
	return num / math.Sqrt(varI*tplDenom*tplDenom)
}

// templateStats returns sum and sqrt(sum of squared deviations) of a
// template, the denominator term of NCC.
func templateStats(tpl *grayImage) (sum, denom float64) {
	n := float64(tpl.w * tpl.h)
	sumSq := 0.0
	for _, v := range tpl.pix {
		sum += float64(v)
		sumSq += float64(v) * float64(v)
	}
	d := sumSq - sum*sum/n
	if d < 0 {
		d = 0
	}
	return sum, math.Sqrt(d)
}

// matchAll runs the coarse-to-fine NCC search and returns up to maxCount
// matches at or above threshold, best first. excluded holds screenshot
// rectangles (x, y, w, h) whose centers must be skipped (used by
// FindAllTemplates to avoid reporting the same occurrence twice).
func matchAll(img, tpl *grayImage, threshold float64, maxCount int) []TemplateMatch {
	if tpl.w > img.w || tpl.h > img.h || maxCount <= 0 {
		return nil
	}

	// Coarse pass: downscale so the template's smaller side stays around
	// 10px; the cross-term cost falls with the fourth power of the factor.
	minDim := tpl.w
	if tpl.h < minDim {
		minDim = tpl.h
	}
	f := minDim / 10
	if f > 4 {
		f = 4
	}
	if f < 1 {
		f = 1
	}

	searchImg, searchTpl := img, tpl
	if f > 1 {
		searchImg = downscale(img, f)
		searchTpl = downscale(tpl, f)
	}
	if searchTpl.w > searchImg.w || searchTpl.h > searchImg.h {
		searchImg, searchTpl = img, tpl
		f = 1
	}

	sat := summedArea(searchImg, false)
	satSq := summedArea(searchImg, true)
	tplSum, tplDenom := templateStats(searchTpl)

	// Score every position once, then greedily pick local maxima.
	scores := make([]float64, searchImg.w*searchImg.h)
	for y := 0; y+searchTpl.h <= searchImg.h; y++ {
		for x := 0; x+searchTpl.w <= searchImg.w; x++ {
			scores[y*searchImg.w+x] = nccAt(searchImg, searchTpl, sat, satSq, tplSum, tplDenom, x, y)
		}
	}

	type candidate struct {
		x, y  int
		score float64
	}
	var candidates []candidate
	used := make([]bool, len(scores))
	wantCandidates := maxCount + 2
	if wantCandidates > 5 {
		wantCandidates = 5
	}
	for len(candidates) < wantCandidates {
		best := candidate{score: -1}
		for i, s := range scores {
			if !used[i] && s > best.score {
				best = candidate{x: i % searchImg.w, y: i / searchImg.w, score: s}
			}
		}
		if best.score < 0.5 {
			break
		}
		candidates = append(candidates, best)
		// Suppress the neighbourhood of this candidate (in template units)
		for y := best.y - searchTpl.h; y <= best.y+searchTpl.h; y++ {
			if y < 0 || y >= searchImg.h {
				continue
			}
			for x := best.x - searchTpl.w; x <= best.x+searchTpl.w; x++ {
				if x < 0 || x >= searchImg.w {
					continue
				}
				used[y*searchImg.w+x] = true
			}
		}
	}

	if f == 1 {
		// The coarse pass already ran at full resolution.
		var out []TemplateMatch
		for _, c := range candidates {
			if c.score >= threshold {
				out = append(out, TemplateMatch{
					X:     c.x + tpl.w/2,
					Y:     c.y + tpl.h/2,
					Score: c.score,
				})
			}
			if len(out) >= maxCount {
				break
			}
		}
		return out
	}

	// Refine each candidate at full resolution in a small window around
	// the mapped-back position.
	fullSat := summedArea(img, false)
	fullSatSq := summedArea(img, true)
	fullTplSum, fullTplDenom := templateStats(tpl)

	var out []TemplateMatch
	for _, c := range candidates {
		cx, cy := c.x*f, c.y*f
		x0 := cx - f
		if x0 < 0 {
			x0 = 0
		}
		y0 := cy - f
		if y0 < 0 {
			y0 = 0
		}
		x1 := cx + f
		if max := img.w - tpl.w; x1 > max {
			x1 = max
		}
		y1 := cy + f
		if max := img.h - tpl.h; y1 > max {
			y1 = max
		}
		bestScore := -1.0
		bestX, bestY := 0, 0
		for y := y0; y <= y1; y++ {
			for x := x0; x <= x1; x++ {
				s := nccAt(img, tpl, fullSat, fullSatSq, fullTplSum, fullTplDenom, x, y)
				if s > bestScore {
					bestScore, bestX, bestY = s, x, y
				}
			}
		}
		if bestScore >= threshold {
			out = append(out, TemplateMatch{
				X:     bestX + tpl.w/2,
				Y:     bestY + tpl.h/2,
				Score: bestScore,
			})
			if len(out) >= maxCount {
				break
			}
		}
	}
	return out
}

// findInScreenshot is the shared implementation behind the public API.
func findInScreenshot(screenshot []byte, name string, threshold float64, maxCount int) ([]TemplateMatch, error) {
	tpls, err := loadTemplates()
	if err != nil {
		return nil, err
	}
	key := strings.TrimSuffix(name, ".png")
	tpl, ok := tpls[key]
	if !ok {
		return nil, fmt.Errorf("unknown template %q", name)
	}
	img, err := decodeGray(screenshot)
	if err != nil {
		return nil, fmt.Errorf("decoding screenshot: %w", err)
	}
	return matchAll(img, tpl, threshold, maxCount), nil
}

// FindTemplate locates a template in a screenshot PNG using
// DefaultTemplateThreshold. It returns the center of the best match.
func FindTemplate(screenshot []byte, name string) (x, y int, score float64, found bool) {
	return FindTemplateWithThreshold(screenshot, name, DefaultTemplateThreshold)
}

// FindTemplateWithThreshold is FindTemplate with a caller-chosen threshold.
func FindTemplateWithThreshold(screenshot []byte, name string, threshold float64) (x, y int, score float64, found bool) {
	matches, err := findInScreenshot(screenshot, name, threshold, 1)
	if err != nil || len(matches) == 0 {
		return 0, 0, 0, false
	}
	m := matches[0]
	return m.X, m.Y, m.Score, true
}

// FindAllTemplates locates up to maxCount occurrences of a template in a
// screenshot PNG using DefaultTemplateThreshold, best first.
func FindAllTemplates(screenshot []byte, name string, maxCount int) []TemplateMatch {
	return FindAllTemplatesWithThreshold(screenshot, name, DefaultTemplateThreshold, maxCount)
}

// FindAllTemplatesWithThreshold is FindAllTemplates with a caller-chosen
// threshold.
func FindAllTemplatesWithThreshold(screenshot []byte, name string, threshold float64, maxCount int) []TemplateMatch {
	matches, err := findInScreenshot(screenshot, name, threshold, maxCount)
	if err != nil {
		return nil
	}
	return matches
}

// CaptureAndFindTemplate captures a fresh screenshot and locates a
// template in it using DefaultTemplateThreshold. It returns the center of
// the best match.
func CaptureAndFindTemplate(deviceID, adbPath, name string) (x, y int, score float64, found bool, err error) {
	screenshot, err := CaptureScreenshot(deviceID, adbPath)
	if err != nil {
		return 0, 0, 0, false, fmt.Errorf("error capturing screenshot: %w", err)
	}
	x, y, score, found = FindTemplate(screenshot, name)
	return x, y, score, found, nil
}

// CaptureAndFindAllTemplates captures a fresh screenshot and locates up to
// maxCount occurrences of a template in it, best first.
func CaptureAndFindAllTemplates(deviceID, adbPath, name string, maxCount int) ([]TemplateMatch, error) {
	screenshot, err := CaptureScreenshot(deviceID, adbPath)
	if err != nil {
		return nil, fmt.Errorf("error capturing screenshot: %w", err)
	}
	return FindAllTemplates(screenshot, name, maxCount), nil
}
