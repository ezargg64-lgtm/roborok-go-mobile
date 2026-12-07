package id.ezar.roborok;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Builds the bot's config.json from the persisted SharedPreferences values
 * (the "roborok_prefs" file written by MainActivity). Shared by MainActivity
 * and OverlayService so both emit identical config.
 */
public final class BotConfig {

    public static final String PREFS_NAME = "roborok_prefs";

    // Per-instance feature flags from the Go core's InstanceConfig
    // (internal/utils/config.go): {config key, default}. The keys and
    // defaults mirror MainActivity.FEATURES (which also carries the UI
    // labels) — keep the two lists in sync.
    private static final Object[][] FEATURE_DEFAULTS = {
            {"claim_quests", true},
            {"claim_only_main_quest", false},
            {"enable_scout_micromanagement", true},
            {"collect_resources", true},
            {"gather_resources", true},
            {"farm_barbarians", true},
            {"produce_materials", true},
            {"buy_mystery_merchant", true},
            {"upgrade_buildings_enabled", false},
            {"enable_captcha_guard", true},
    };

    private BotConfig() {
    }

    public static String build(SharedPreferences prefs) throws JSONException {
        String apiKey = prefs.getString("api_key", "").trim();
        String visionProvider = prefs.getString("vision_provider", "roboflow");
        String geminiKey = prefs.getString("gemini_api_key", "").trim();
        String geminiModel = prefs.getString("gemini_model", "gemini-2.5-flash");
        String civ = prefs.getString("civilization", "china").trim();
        if (civ.isEmpty()) civ = "china";
        int barbLevel = Math.max(1, prefs.getInt("barbarian_level", 1));
        String gatherType = prefs.getString("gather_resource_type", "any");

        JSONObject buildingLevels = new JSONObject();
        for (String b : new String[]{
                "city_hall", "barracks", "archery_range", "stable", "siege_workshop", "academy"
        }) buildingLevels.put(b, 25);
        JSONObject troopLevels = new JSONObject();
        for (String t : new String[]{"infantry", "archers", "cavalry", "siege"})
            troopLevels.put(t, 0);

        JSONObject instance = new JSONObject()
                .put("device_id", "local")
                .put("preferred_civilization", civ);
        for (Object[] feature : FEATURE_DEFAULTS) {
            String key = (String) feature[0];
            boolean def = (Boolean) feature[1];
            instance.put(key, prefs.getBoolean(key, def));
        }

        JSONObject root = new JSONObject();
        root.put("global", new JSONObject()
                .put("roboflow_api_key", apiKey)
                .put("roboflow_tutorial_model_id", "rok_tutorial/1")
                .put("roboflow_gameplay_model_id", "rok_gameplay/1")
                .put("vision_provider", visionProvider)
                .put("gemini_api_key", geminiKey)
                .put("gemini_model", geminiModel)
                .put("refresh_interval_ms", 1000)
                .put("report_endpoint", "http://localhost:3000/api/stats")
                .put("reporting_interval_s", 300));
        root.put("instances", new JSONObject().put("phone", instance));
        root.put("gameplay", new JSONObject()
                .put("adb_path", "local")
                .put("barbarian_level", barbLevel)
                .put("gather_resource_type", gatherType)
                .put("startup_tasks", new JSONArray(new String[]{"clear_trees", "recruit_second_builder"}))
                .put("max_city_hall_level", 25)
                .put("preferred_alliance", "")
                .put("join_random_alliance", true)
                .put("research_path", new JSONArray(new String[]{
                        "agriculture", "military_science", "iron_working", "mathematics"}))
                .put("building_levels", buildingLevels)
                .put("troop_levels", troopLevels));
        return root.toString();
    }
}
