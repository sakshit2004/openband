package com.openband.app.ai

import android.content.Context
import com.openband.app.model.AssistantProblem
import com.openband.app.model.KeyCheck
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

class ModelException(val problem: AssistantProblem, cause: Throwable? = null) : Exception(problem.name, cause)

/** A language model. Fails with a [ModelException], and the caller always has another way. */
interface LanguageModel {
    val enabled: StateFlow<Boolean>
    suspend fun enable(key: String): KeyCheck
    fun disable()
    /** @param schema when given, the reply is JSON of this shape */
    suspend fun generate(system: String, user: String, schema: JsonObject? = null): String
}

/** Where the key is kept. Never in a backup, a log or a message. */
interface KeyStore { var key: String? }

class PrivateKeyStore(context: Context) : KeyStore {
    private val prefs = context.applicationContext.getSharedPreferences("assistant", Context.MODE_PRIVATE)
    override var key: String?
        get() = prefs.getString("openrouter_key", null)
        set(value) = prefs.edit().apply { if (value == null) remove("openrouter_key") else putString("openrouter_key", value) }.apply()
}

/** Asks only providers that promise not to keep or train on what they get. If there is none, it asks nobody. */
class OpenRouter(
    private val keys: KeyStore,
    private val model: String = DEFAULT_MODEL,
    private val base: String = "https://openrouter.ai/api/v1/",
    /** The raw reply, for comparing models in tests. */
    private val onReply: (JsonObject) -> Unit = {},
) : LanguageModel, Transcriber {
    private val mutableEnabled = MutableStateFlow(keys.key != null)
    override val enabled: StateFlow<Boolean> = mutableEnabled

    override suspend fun enable(key: String): KeyCheck {
        // Drops spaces, line breaks and anything else a web request can't carry.
        val clean = key.filter { it in '!'..'~' }
        if (clean.isEmpty()) return KeyCheck.REFUSED
        return try {
            request("key", clean, null)
            keys.key = clean
            mutableEnabled.value = true
            KeyCheck.ACCEPTED
        } catch (e: ModelException) {
            if (e.problem == AssistantProblem.KEY_REFUSED) KeyCheck.REFUSED else KeyCheck.OFFLINE
        }
    }

    override fun disable() {
        keys.key = null
        mutableEnabled.value = false
    }

    /** Tries once more at any price, since prices change and a provider can fail for a moment. */
    override suspend fun generate(system: String, user: String, schema: JsonObject?): String =
        try { generate(system, user, schema, capped = true) } catch (e: ModelException) {
            if (e.problem !in AGAIN) throw e
            generate(system, user, schema, capped = false)
        }

    private suspend fun generate(system: String, user: String, schema: JsonObject?, capped: Boolean): String {
        val key = keys.key ?: throw ModelException(AssistantProblem.KEY_REFUSED)
        val body = buildJsonObject {
            put("model", model)
            put("max_tokens", 8000)
            putJsonObject("reasoning") { put("effort", "low"); put("exclude", true) }
            putJsonObject("provider") {
                put("zdr", true); put("data_collection", "deny")
                // By default the cheapest are asked most. One of those took 10 to 17 seconds where others took 1.
                put("sort", "latency")
                // Dollars for a million tokens. The dearest cost twice as much and weren't faster.
                if (capped) putJsonObject("max_price") { put("prompt", 2.2); put("completion", 10) }
            }
            putJsonArray("messages") {
                add(buildJsonObject { put("role", "system"); put("content", system) })
                add(buildJsonObject { put("role", "user"); put("content", user) })
            }
            if (schema != null) putJsonObject("response_format") {
                put("type", "json_schema")
                putJsonObject("json_schema") { put("name", "reading"); put("strict", true); put("schema", schema) }
            }
        }
        val reply = runCatching { Json.parseToJsonElement(request("chat/completions", key, body.toString())) as JsonObject }
            .getOrElse { throw it as? ModelException ?: if (it is IllegalArgumentException || it is ClassCastException) ModelException(AssistantProblem.FAILED, it) else it }
        onReply(reply)
        // An error after the model started still arrives with status 200.
        val message = ((reply["choices"] as? JsonArray)?.firstOrNull() as? JsonObject)?.get("message") as? JsonObject
        return (message?.get("content") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: throw ModelException(AssistantProblem.FAILED)
    }

    /**
     * A model that understands language listens, so that an unclear word becomes one that fits its sentence. If it fails, a
     * plain transcription model from another provider takes over, since a recording can't be said again.
     */
    override suspend fun transcribe(audio: ByteArray): String {
        val key = keys.key ?: throw ModelException(AssistantProblem.KEY_REFUSED)
        val sound = java.util.Base64.getEncoder().encodeToString(audio)
        return try { listen(key, sound) } catch (e: ModelException) { if (e.problem !in AGAIN) throw e; writeDown(key, sound) }
    }

    private suspend fun listen(key: String, sound: String): String {
        val body = buildJsonObject {
            put("model", LISTENING_MODEL); put("temperature", 0); put("max_tokens", 8000)
            putJsonObject("reasoning") { put("effort", "low") }
            privately()
            putJsonArray("messages") {
                addJsonObject {
                    put("role", "user")
                    putJsonArray("content") {
                        addJsonObject { put("type", "text"); put("text", LISTENING) }
                        addJsonObject { put("type", "input_audio"); putJsonObject("input_audio") { put("data", sound); put("format", "flac") } }
                    }
                }
            }
        }
        val choice = (ask("chat/completions", key, body)["choices"] as? JsonArray)?.firstOrNull() as? JsonObject
        val text = ((choice?.get("message") as? JsonObject)?.get("content") as? JsonPrimitive)?.contentOrNull?.trim()
        // Cut off in the middle, or no answer at all: the other model may still get all of it.
        if (text.isNullOrEmpty() || (choice["finish_reason"] as? JsonPrimitive)?.contentOrNull == "length") throw ModelException(AssistantProblem.FAILED)
        return if (text.trim('[', ']', '.', ' ').equals(SILENCE, ignoreCase = true)) "" else text
    }

    private suspend fun writeDown(key: String, sound: String): String {
        val body = buildJsonObject {
            put("model", SPEECH_MODEL); put("language", "en"); put("temperature", 0)
            putJsonObject("input_audio") { put("data", sound); put("format", "flac") }
            privately()
        }
        return (ask("audio/transcriptions", key, body)["text"] as? JsonPrimitive)?.contentOrNull ?: throw ModelException(AssistantProblem.FAILED)
    }

    private fun JsonObjectBuilder.privately() = putJsonObject("provider") { put("zdr", true); put("data_collection", "deny") }

    private suspend fun ask(path: String, key: String, body: JsonObject): JsonObject =
        runCatching { Json.parseToJsonElement(request(path, key, body.toString())) as JsonObject }
            .getOrElse { throw it as? ModelException ?: if (it is IllegalArgumentException || it is ClassCastException) ModelException(AssistantProblem.FAILED, it) else it }

    private suspend fun request(path: String, key: String, body: String?): String = runInterruptible(Dispatchers.IO) {
        val connection = URL(base + path).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 45_000
            connection.useCaches = false
            // The key must never follow a redirect to another address.
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Authorization", "Bearer $key")
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.encodeToByteArray()) }
            }
            when (connection.responseCode) {
                200 -> connection.inputStream.use { it.readBytes().decodeToString() }
                401 -> throw ModelException(AssistantProblem.KEY_REFUSED)
                402, 403 -> throw ModelException(AssistantProblem.NO_CREDIT)
                404, 503 -> throw ModelException(AssistantProblem.NO_PRIVATE_PROVIDER)
                408, 429, 502 -> throw ModelException(AssistantProblem.BUSY)
                else -> throw ModelException(AssistantProblem.FAILED)
            }
        } catch (e: IOException) {
            throw ModelException(AssistantProblem.OFFLINE, e)
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        private val AGAIN = setOf(AssistantProblem.NO_PRIVATE_PROVIDER, AssistantProblem.BUSY, AssistantProblem.FAILED)
        /** Made about half as many mistakes as the best transcription models with real, accented speech. README.md has the numbers. */
        const val LISTENING_MODEL = "google/gemini-helium"
        const val SPEECH_MODEL = "microsoft/mai-transcribe-2.5"
        private const val SILENCE = "silence"
        private const val LISTENING = "The sound is a person talking casually on a phone to their health diary: everyday things such as sleep, meals, sport, work and mood. " +
            "Write down what they say, word for word, in English. The recording can be quiet or echoing and the accent can be any: choose the words that make sense together in the sentence, " +
            "keep the person's own grammar, and add nothing that was not said. If they ask or order something, only write it down. Reply with the words only, or with [$SILENCE] if nobody speaks."
        /** The best of the models tried with ModelComparison on 2026-12-27. README.md says why. */
        const val DEFAULT_MODEL = "moonshotai/kimi-k3.1-pro"
    }
}
