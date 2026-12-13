package com.omnigameai.overlay

import android.content.Context

enum class AiProvider(val displayName: String, val defaultModel: String, val defaultUrl: String) {
    GEMINI(
        "Google Gemini",
        "gemini-2.5-flash",
        "https://generativelanguage.googleapis.com/v1beta"
    ),
    OPENROUTER(
        "OpenRouter (100+ Models)",
        "google/gemini-2.5-flash",
        "https://openrouter.ai/api/v1/chat/completions"
    ),
    OPENAI(
        "OpenAI (GPT-4o)",
        "gpt-4o-mini",
        "https://api.openai.com/v1/chat/completions"
    ),
    GROQ(
        "Groq (Llama Vision)",
        "meta-llama/llama-4-scout-17b-16e-instruct",
        "https://api.groq.com/openai/v1/chat/completions"
    ),
    ANTHROPIC(
        "Anthropic Claude",
        "claude-sonnet-4-20250514",
        "https://api.anthropic.com/v1/messages"
    ),
    CUSTOM(
        "Custom OpenAI-Compatible",
        "llava",
        "http://127.0.0.1:11434/v1/chat/completions"
    );

    companion object {
        fun fromName(name: String?): AiProvider =
            entries.firstOrNull { it.name == name } ?: GEMINI
    }
}

enum class GameMode(val label: String) {
    CHESS_BOT("Chess Bot Mode (Play Bots)"),
    UNIVERSAL("Universal Game Mode");

    companion object {
        fun fromName(name: String?): GameMode =
            entries.firstOrNull { it.name == name } ?: CHESS_BOT
    }
}

object Prefs {
    private const val FILE = "omnigame_ai_prefs"

    val DEFAULT_WATCHED_GAMES = setOf(
        "com.chess",
        "com.StefMorojna.SpaceflightSimulator",
        "com.mkarpenko.worldbox",
        "com.landfall.tabs",
        "com.midjiwan.polytopia",
        "com.teamwood.spacewood.unity"
    )

    private fun sp(ctx: Context) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun getProvider(ctx: Context): AiProvider =
        AiProvider.fromName(sp(ctx).getString("provider", AiProvider.GEMINI.name))

    fun setProvider(ctx: Context, p: AiProvider) {
        sp(ctx).edit().putString("provider", p.name).apply()
    }

    fun getApiKey(ctx: Context): String =
        sp(ctx).getString("api_key", "")?.trim().orEmpty()

    fun setApiKey(ctx: Context, key: String) {
        sp(ctx).edit().putString("api_key", key.trim()).apply()
    }

    fun getModel(ctx: Context): String {
        val saved = sp(ctx).getString("model", "")?.trim().orEmpty()
        return saved.ifEmpty { getProvider(ctx).defaultModel }
    }

    fun setModel(ctx: Context, model: String) {
        sp(ctx).edit().putString("model", model.trim()).apply()
    }

    fun getCustomUrl(ctx: Context): String {
        val saved = sp(ctx).getString("custom_url", "")?.trim().orEmpty()
        return saved.ifEmpty { getProvider(ctx).defaultUrl }
    }

    fun setCustomUrl(ctx: Context, url: String) {
        sp(ctx).edit().putString("custom_url", url.trim()).apply()
    }

    fun getMode(ctx: Context): GameMode =
        GameMode.fromName(sp(ctx).getString("game_mode", GameMode.CHESS_BOT.name))

    fun setMode(ctx: Context, mode: GameMode) {
        sp(ctx).edit().putString("game_mode", mode.name).apply()
    }

    fun getChessSide(ctx: Context): String =
        sp(ctx).getString("chess_side", "white") ?: "white"

    fun setChessSide(ctx: Context, side: String) {
        sp(ctx).edit().putString("chess_side", side).apply()
    }

    fun isAutoTap(ctx: Context): Boolean =
        sp(ctx).getBoolean("auto_tap", true)

    fun setAutoTap(ctx: Context, enabled: Boolean) {
        sp(ctx).edit().putBoolean("auto_tap", enabled).apply()
    }

    fun getIntervalMs(ctx: Context): Long =
        sp(ctx).getLong("interval_ms", 2500L).coerceIn(800L, 10000L)

    fun setIntervalMs(ctx: Context, ms: Long) {
        sp(ctx).edit().putLong("interval_ms", ms.coerceIn(800L, 10000L)).apply()
    }

    fun getMissionPrompt(ctx: Context): String =
        sp(ctx).getString(
            "mission_prompt",
            "Play smart, win the current level/challenge, and give funny 1-sentence commentary."
        ) ?: "Play smart and win."

    fun setMissionPrompt(ctx: Context, prompt: String) {
        sp(ctx).edit().putString("mission_prompt", prompt.trim()).apply()
    }

    fun getWatchedGames(ctx: Context): Set<String> {
        val saved = sp(ctx).getStringSet("watched_games", null)
        return if (saved == null) DEFAULT_WATCHED_GAMES else HashSet(saved)
    }

    fun setWatchedGames(ctx: Context, pkgs: Set<String>) {
        sp(ctx).edit().putStringSet("watched_games", HashSet(pkgs)).apply()
    }

    fun isAutoPopupEnabled(ctx: Context): Boolean =
        sp(ctx).getBoolean("auto_popup", true)

    fun setAutoPopupEnabled(ctx: Context, enabled: Boolean) {
        sp(ctx).edit().putBoolean("auto_popup", enabled).apply()
    }
}
