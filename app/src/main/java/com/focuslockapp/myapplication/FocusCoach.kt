package com.focuslockapp.myapplication

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.FunctionDeclaration
import com.google.firebase.ai.type.GenerateContentResponse
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.RequestOptions
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.Tool
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import com.google.firebase.ai.type.ThinkingLevel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

sealed class CoachResponse {
    data class Message(val text: String) : CoachResponse()
    data class ScheduleRequest(
        val reason: String,
        val startDate: String?,
        val startTime: String?,
        val endDate: String?,
        val endTime: String?,
    ) : CoachResponse()

    /** "Give me 30 min of TikTok a day": a daily limit for a group of apps (2.1.0). */
    data class LimitRequest(val name: String, val minutes: Int, val apps: String) : CoachResponse()
}

object FocusCoach {

    private val scheduleBlockFunction = FunctionDeclaration(
        name = "schedule_focus_block",
        description = "Call this when the user wants to schedule, block, or lock distracting apps for a " +
            "period of time (e.g. to study, sleep, work, or focus). Do not call this for normal conversation.",
        parameters = mapOf(
            "reason" to Schema.string("Short label for the block, e.g. Sleep, Work, Gym, Study, Focus"),
            "start_date" to Schema.string("Start date in YYYY-MM-DD format"),
            "start_time" to Schema.string("Start time in HH:MM 24-hour format"),
            "end_date" to Schema.string("End date in YYYY-MM-DD format"),
            "end_time" to Schema.string("End time in HH:MM 24-hour format"),
        ),
        optionalParameters = listOf("start_date", "start_time"),
    )

    private val appLimitFunction = FunctionDeclaration(
        name = "set_app_limit",
        description = "Call this when the user wants a DAILY TIME LIMIT on apps (e.g. 'only 30 minutes of TikTok " +
            "a day', 'limit my socials to 1 hour daily', 'cap games at 45 min'). Not for blocking a time window.",
        parameters = mapOf(
            "name" to Schema.string("Short name for the group, e.g. Socials, Games, TikTok"),
            "minutes" to Schema.integer("Minutes allowed per day, shared by all the apps in the group"),
            "apps" to Schema.string(
                "Which apps: 'socials' for all social media apps, 'games' for all games, or app names " +
                    "separated by commas, e.g. 'TikTok, Instagram'"
            ),
        ),
    )

    /** Role names Gemini expects in a multi-turn request. */
    const val ROLE_USER = "user"
    const val ROLE_MODEL = "model"

    /**
     * Recent chat as alternating (role, text) turns, as Gemini expects: starts with a user turn,
     * and back-to-back messages from the same side are joined into one turn.
     */
    fun buildHistory(recentMessages: List<ChatMessage>, maxCharsPerMessage: Int = 300): List<Pair<String, String>> {
        val turns = ArrayList<Pair<String, String>>()
        for (m in recentMessages) {
            val text = m.text.trim().take(maxCharsPerMessage)
            if (text.isEmpty() || text == ChatHistory.THINKING) continue
            val role = if (m.isUser) ROLE_USER else ROLE_MODEL
            if (turns.isEmpty() && role == ROLE_MODEL) continue
            if (turns.isNotEmpty() && turns.last().first == role) {
                turns[turns.size - 1] = role to (turns.last().second + "\n" + text)
            } else {
                turns += role to text
            }
        }
        // The new user message follows, so the history must end on a model turn.
        if (turns.isNotEmpty() && turns.last().first == ROLE_USER) turns.removeAt(turns.size - 1)
        return turns
    }

    fun systemPrompt(coachName: String, userName: String, blockedCount: Int, streakDays: Int, now: Date): String {
        val currentDate = SimpleDateFormat("yyyy-MM-dd (EEEE)", Locale.US).format(now)
        // The time is needed for requests like "block for 2 hours" or "until midnight".
        val currentTime = SimpleDateFormat("HH:mm", Locale.US).format(now)
        return """
            You are "$coachName", the accountability coach inside the omaLOCK app blocker.
            CURRENT DATE: $currentDate
            CURRENT TIME: $currentTime (24-hour, user's local time)
            User name: $userName
            Distractions blocked so far: $blockedCount
            Current focus streak: $streakDays day(s)

            INSTRUCTIONS:
            1. If the user chats normally, reply with short, punchy advice.
            2. If the user asks to schedule or block apps, call the schedule_focus_block tool
               instead of replying with text. Infer the 'reason' from their message; if unsure, use 'Focus'.
               Only set start_date/start_time if the user asked for a later start; otherwise leave them out.
            2b. If the user wants a daily time budget for apps ("30 min of TikTok a day"), call set_app_limit.
               Limits reset at midnight. Raising a limit only takes effect the next day.
            3. Use the earlier turns for context, but answer the latest user message.
            4. Write plain text only: no Markdown (no *, **, # or bullet symbols); the chat shows them as-is.
        """.trimIndent()
    }

    // Requests go through Firebase AI Logic: the Gemini key stays in the Firebase project,
    // never in the app, and each call is verified with App Check. The model is built per request
    // because the system instruction carries the current date/time and the user's stats.
    // Model name, thinking level and timeout come from Remote Config (CoachRemoteConfig), with
    // tested built-in defaults in CoachModelConfig. See firebase.google.com/docs/ai-logic/models.
    private fun model(systemText: String, settings: CoachModelConfig.Settings) =
        Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(
            modelName = settings.model,
            generationConfig = generationConfig {
                // Gemini 3.x always thinks and ignores thinkingBudget = 0 (flash-lite rejects it with
                // "invalid argument"). MINIMAL keeps replies fast. Thinking tokens count toward the
                // cap, so leave headroom or replies come back empty (MAX_TOKENS).
                maxOutputTokens = 1024
                thinkingConfig = thinkingConfig { thinkingLevel = thinkingLevelOf(settings.thinkingLevel) }
            },
            tools = listOf(Tool.functionDeclarations(listOf(scheduleBlockFunction, appLimitFunction))),
            systemInstruction = content { text(systemText) },
            // Fail fast instead of leaving the user on "Thinking..." for minutes.
            requestOptions = RequestOptions(timeoutInMillis = settings.timeoutMs),
        )

    private fun thinkingLevelOf(name: String): ThinkingLevel = when (name) {
        "LOW" -> ThinkingLevel.LOW
        "MEDIUM" -> ThinkingLevel.MEDIUM
        "HIGH" -> ThinkingLevel.HIGH
        else -> ThinkingLevel.MINIMAL
    }

    suspend fun getAdvice(
        coachName: String,
        userMessage: String,
        userName: String,
        blockedCount: Int,
        streakDays: Int,
        recentMessages: List<ChatMessage>,
    ): CoachResponse {
        return withContext(Dispatchers.IO) {
            val system = systemPrompt(coachName, userName, blockedCount, streakDays, Date())
            val turns = buildHistory(recentMessages).map { (role, text) -> content(role) { text(text) } } +
                content(ROLE_USER) { text(userMessage) }
            val settings = CoachRemoteConfig.current()
            val attempts = if (settings == CoachModelConfig.DEFAULTS) listOf(settings)
            else listOf(settings, CoachModelConfig.DEFAULTS) // console model failed? retry once on the default
            for (s in attempts) {
                try {
                    val response = model(system, s).generateContent(turns.first(), *turns.drop(1).toTypedArray())
                    return@withContext parse(response)
                } catch (e: CancellationException) {
                    throw e // the user left the chat; don't retry or report
                } catch (t: Throwable) {
                    // Log details for debugging, but don't show raw API errors to the user.
                    Log.w("FocusCoach", "Gemini request failed (${s.model}, ${s.thinkingLevel})", t)
                }
            }
            CoachResponse.Message("I couldn't reach my coaching brain right now. Try again in a bit.")
        }
    }

    private fun parse(response: GenerateContentResponse): CoachResponse {
        val scheduleCall = response.functionCalls.firstOrNull { it.name == "schedule_focus_block" }
        if (scheduleCall != null) {
            val args = scheduleCall.args
            return CoachResponse.ScheduleRequest(
                reason = args.str("reason") ?: "Focus",
                startDate = args.str("start_date"),
                startTime = args.str("start_time"),
                endDate = args.str("end_date"),
                endTime = args.str("end_time"),
            )
        }
        val limitCall = response.functionCalls.firstOrNull { it.name == "set_app_limit" }
        if (limitCall != null) {
            val args = limitCall.args
            val minutes = args.str("minutes")?.toDoubleOrNull()?.toInt()
            val apps = args.str("apps")
            if (minutes != null && !apps.isNullOrBlank()) {
                return CoachResponse.LimitRequest(
                    name = args.str("name")?.takeIf { it.isNotBlank() } ?: "My limit",
                    minutes = minutes,
                    apps = apps,
                )
            }
        }
        return CoachResponse.Message(response.text ?: "Focus.")
    }

    private fun Map<String, JsonElement>.str(key: String): String? =
        this[key]?.jsonPrimitive?.contentOrNull
}
