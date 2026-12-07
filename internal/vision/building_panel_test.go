package vision

import "testing"

func TestParseBuildingPanelJSON(t *testing.T) {
	cases := []struct {
		name      string
		input     string
		wantName  string
		wantLevel int
	}{
		{"plain", `{"name": "City Hall", "level": 12}`, "City Hall", 12},
		{"fenced", "```json\n{\"name\": \"Archery Range\", \"level\": 7}\n```", "Archery Range", 7},
		{"prose wrapped", `The title reads {"name": "Stable", "level": 3} as shown.`, "Stable", 3},
		{"string level", `{"name": "Wall", "level": "9"}`, "Wall", 9},
		{"unreadable", `{"name": "", "level": 0}`, "", 0},
		{"empty", ``, "", 0},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			name, level, err := parseBuildingPanelJSON(tc.input)
			if err != nil {
				t.Fatalf("unexpected error: %v", err)
			}
			if name != tc.wantName || level != tc.wantLevel {
				t.Errorf("got (%q, %d), want (%q, %d)", name, level, tc.wantName, tc.wantLevel)
			}
		})
	}
}

func TestParseBuildingPanelJSONInvalid(t *testing.T) {
	if _, _, err := parseBuildingPanelJSON("not json at all"); err == nil {
		t.Error("expected an error for non-JSON input")
	}
}
