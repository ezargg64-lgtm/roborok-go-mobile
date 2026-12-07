package id.ezar.roborok

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * Builds the bot's config.json from the persisted SharedPreferences values
 * (the "roborok_prefs" file written by MainActivity). Shared by MainActivity
 * and OverlayService so both emit identical config.
 */
object BotConfig {

    const val PREFS_NAME = "roborok_prefs"

    // Per-instance feature flags from the Go core's InstanceConfig
    // (internal/utils/config.go): config key to default. The keys and
    // defaults mirror MainActivity.FEATURES (which also carries the UI
    // labels) — keep the two lists in sync.
    private val FEATURE_DEFAULTS = listOf(
        "claim_quests" to true,
        "claim_only_main_quest" to false,
        "enable_scout_micromanagement" to true,
        "collect_resources" to true,
        "gather_resources" to true,
        "farm_barbarians" to true,
        "produce_materials" to true,
        "buy_mystery_merchant" to true,
        "upgrade_buildings_enabled" to false,
        "enable_captcha_guard" to true
    )

    fun build(prefs: SharedPreferences): String {
        val apiKey = prefs.getString("api_key", "")!!.trim()
        val visionProvider = prefs.getString("vision_provider", "roboflow")
        val geminiKey = prefs.getString("gemini_api_key", "")!!.trim()
        val geminiModel = prefs.getString("gemini_model", "gemini-2.5-flash")
        val civ = prefs.getString("civilization", "china")!!.trim().ifEmpty { "china" }
        val barbLevel = maxOf(1, prefs.getInt("barbarian_level", 1))
        val gatherType = prefs.getString("gather_resource_type", "any")

        val buildingLevels = JSONObject()
        for (b in listOf(
            "city_hall", "barracks", "archery_range", "stable", "siege_workshop", "academy"
        )) buildingLevels.put(b, 25)
        val troopLevels = JSONObject()
        for (t in listOf("infantry", "archers", "cavalry", "siege")) troopLevels.put(t, 0)

        val instance = JSONObject().apply {
            put("device_id", "local")
            put("preferred_civilization", civ)
            for ((key, def) in FEATURE_DEFAULTS) {
                put(key, prefs.getBoolean(key, def))
            }
        }

        val root = JSONObject()
        root.put("global", JSONObject().apply {
            put("roboflow_api_key", apiKey)
            put("roboflow_tutorial_model_id", "rok_tutorial/1")
            put("roboflow_gameplay_model_id", "rok_gameplay/1")
            put("vision_provider", visionProvider)
            put("gemini_api_key", geminiKey)
            put("gemini_model", geminiModel)
            put("refresh_interval_ms", 1000)
            put("report_endpoint", "http://localhost:3000/api/stats")
            put("reporting_interval_s", 300)
        })
        root.put("instances", JSONObject().apply {
            put("phone", instance)
        })
        root.put("gameplay", JSONObject().apply {
            put("adb_path", "local")
            put("barbarian_level", barbLevel)
            put("gather_resource_type", gatherType)
            put("startup_tasks", JSONArray(listOf("clear_trees", "recruit_second_builder")))
            put("max_city_hall_level", 25)
            put("preferred_alliance", "")
            put("join_random_alliance", true)
            put(
                "research_path",
                JSONArray(listOf("agriculture", "military_science", "iron_working", "mathematics"))
            )
            put("building_levels", buildingLevels)
            put("troop_levels", troopLevels)
        })
        return root.toString()
    }
}
