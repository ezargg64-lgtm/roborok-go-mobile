package actions

import "testing"

func TestNormalizeBuildingName(t *testing.T) {
	cases := map[string]string{
		"City Hall":      "city_hall",
		"Archery Range":  "archery_range",
		"Builder's Hut":  "builders_hut",
		"Siege Workshop": "siege_workshop",
		"Warehouse":      "storehouse",
		"  Wall ":        "wall",
		"":               "",
	}
	for in, want := range cases {
		if got := NormalizeBuildingName(in); got != want {
			t.Errorf("NormalizeBuildingName(%q) = %q, want %q", in, got, want)
		}
	}
}

func TestChooseUpgradeTarget(t *testing.T) {
	// City Hall always wins when present.
	buildings := map[string]BuildingPos{
		"city_hall": {X: 1, Y: 2, Level: 20},
		"barracks":  {X: 3, Y: 4, Level: 3},
	}
	key, _, _, ok := chooseUpgradeTarget(buildings)
	if !ok || key != "city_hall" {
		t.Errorf("got (%q, %v), want city_hall", key, ok)
	}

	// Without City Hall, the lowest known level from the priority list.
	buildings = map[string]BuildingPos{
		"academy":  {X: 1, Y: 1, Level: 8},
		"barracks": {X: 2, Y: 2, Level: 5},
		"farm":     {X: 3, Y: 3, Level: 1}, // not a fallback target
	}
	key, _, _, ok = chooseUpgradeTarget(buildings)
	if !ok || key != "barracks" {
		t.Errorf("got (%q, %v), want barracks (lowest fallback level)", key, ok)
	}

	// The "warehouse" spelling is accepted for the storehouse slot.
	buildings = map[string]BuildingPos{
		"warehouse": {X: 5, Y: 5, Level: 2},
	}
	key, _, _, ok = chooseUpgradeTarget(buildings)
	if !ok || key != "storehouse" {
		t.Errorf("got (%q, %v), want storehouse via warehouse alias", key, ok)
	}

	// Nothing known.
	if _, _, _, ok := chooseUpgradeTarget(map[string]BuildingPos{"farm": {}}); ok {
		t.Error("expected no target for a map without any known target building")
	}
}
