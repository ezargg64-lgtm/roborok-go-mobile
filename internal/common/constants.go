package common

// Constants for configuration
const (
	// Default API key placeholder - will be overridden by config
	DefaultRoboflowAPIKey = "YOUR_ROBOFLOW_API_KEY"

	// Model IDs for different phases
	TutorialModelID = "rok_tutorial/7"
	GameplayModelID = "rok_gameplay/1"

	// Vision providers for gameplay detection (config: vision_provider)
	VisionProviderRoboflow = "roboflow"
	VisionProviderGemini   = "gemini"
	VisionProviderHybrid   = "hybrid"

	// Default Gemini model for the AI vision provider
	DefaultGeminiModel = "gemini-2.5-flash"

	// Confidence thresholds
	MinConfidence = 0.7

	// File paths
	DefaultStateFilePath  = "instance_states.json"
	DefaultConfigFilePath = "config.json"
	ScreenshotsDirPath    = "screenshots"
)
