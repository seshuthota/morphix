package com.morphix.runtime.definition

import com.morphix.core.api.CapabilityCatalog
import com.morphix.runtime.definition.DefinitionErrorCodes as Codes
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

/**
 * The JSON configuration for definitions and patches. Values equal to their schema default are not
 * written, so the stored form, the docs and the agent all see canonical, minimal JSON. Decoding
 * accepts both the canonical form and a fully expanded one (defaults are filled in). Unknown keys
 * are rejected and the `type` discriminator stays pinned.
 */
val DefinitionJson: Json = Json {
    classDiscriminator = "type"
    encodeDefaults = false
    explicitNulls = false
    ignoreUnknownKeys = false
}

/** Human-readable variant for docs and the debug panel. */
val DefinitionJsonPretty: Json = Json(DefinitionJson) {
    prettyPrint = true
    prettyPrintIndent = "  "
}

sealed interface DecodeResult<out T> {
    data class Ok<T>(val value: T) : DecodeResult<T>

    data class Failed(val errors: List<DefinitionError>) : DecodeResult<Nothing>
}

/**
 * One versioned migration step, applied to raw JSON so it can rename or restructure fields that
 * the current classes no longer know.
 */
fun interface MigrationStep {
    fun migrate(json: JsonObject): JsonObject
}

/**
 * Migrates a stored definition from its `schemaVersion` to [current]. `steps[v]` turns version
 * `v` into `v + 1`. Schema v1 is the first, so the shipped chain is empty; later phases add steps
 * (and tests) when they bump the version.
 */
class ExperienceMigrations(
    private val steps: Map<Int, MigrationStep> = emptyMap(),
    val current: Int = SCHEMA_VERSION,
    val oldestSupported: Int = 1,
) {
    fun migrate(json: JsonObject): DecodeResult<JsonObject> {
        val version = (json["schemaVersion"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
            ?: return failed(Codes.DECODE_FAILED, "schemaVersion is missing or not an integer.", "Every definition starts with schemaVersion.")
        if (version > current) {
            return failed(Codes.SCHEMA_TOO_NEW, "schemaVersion $version is newer than this app ($current).", "Update the app or restore an older version.")
        }
        if (version < oldestSupported) {
            return failed(Codes.SCHEMA_UNSUPPORTED, "schemaVersion $version is older than $oldestSupported.", "Reset to the default experience.")
        }
        var result = json
        for (v in version until current) {
            val step = steps[v]
                ?: return failed(Codes.SCHEMA_UNSUPPORTED, "No migration from schemaVersion $v.", "Reset to the default experience.")
            result = step.migrate(result)
            result = JsonObject(result + ("schemaVersion" to JsonPrimitive(v + 1)))
        }
        return DecodeResult.Ok(result)
    }

    private fun failed(code: String, message: String, hint: String) =
        DecodeResult.Failed(listOf(DefinitionError(code, "schemaVersion", message, hint)))

    companion object {
        val Default = ExperienceMigrations()
    }
}

object ExperienceCodec {

    fun encode(experience: Experience): String =
        DefinitionJson.encodeToString(Experience.serializer(), experience)

    fun encodePretty(experience: Experience): String =
        DefinitionJsonPretty.encodeToString(Experience.serializer(), experience)

    /** Parse → migrate → decode. Never throws. */
    fun decode(
        json: String,
        migrations: ExperienceMigrations = ExperienceMigrations.Default,
    ): DecodeResult<Experience> {
        val element = runCatching { DefinitionJson.parseToJsonElement(json).jsonObject }
            .getOrElse { return decodeFailed("Not a JSON object: ${it.firstLine()}") }
        val migrated = when (val result = migrations.migrate(element)) {
            is DecodeResult.Ok -> result.value
            is DecodeResult.Failed -> return result
        }
        return runCatching { DefinitionJson.decodeFromJsonElement(Experience.serializer(), migrated) }
            .fold(
                onSuccess = { DecodeResult.Ok(it) },
                onFailure = { decodeFailed(it.firstLine()) },
            )
    }

    /** Decode and validate in one step; used for stored heads and pasted definitions. */
    fun decodeValid(
        json: String,
        catalog: CapabilityCatalog = CapabilityCatalog.Default,
        migrations: ExperienceMigrations = ExperienceMigrations.Default,
    ): DecodeResult<Experience> = when (val decoded = decode(json, migrations)) {
        is DecodeResult.Failed -> decoded
        is DecodeResult.Ok -> {
            val errors = ExperienceValidator.validate(decoded.value, catalog)
            if (errors.isEmpty()) decoded else DecodeResult.Failed(errors)
        }
    }

    private fun decodeFailed(message: String) = DecodeResult.Failed(
        listOf(
            DefinitionError(
                Codes.DECODE_FAILED,
                "definition",
                message,
                "Check the JSON against the schema; unknown keys are rejected.",
            ),
        ),
    )
}

object PatchCodec {
    fun decode(json: String): DecodeResult<Patch> =
        runCatching { DefinitionJson.decodeFromString(Patch.serializer(), json) }
            .fold(
                onSuccess = { DecodeResult.Ok(it) },
                onFailure = {
                    DecodeResult.Failed(
                        listOf(
                            DefinitionError(
                                Codes.DECODE_FAILED,
                                "patch",
                                it.firstLine(),
                                "A patch is {\"ops\": [{\"op\": \"set_props\", ...}]}.",
                            ),
                        ),
                    )
                },
            )

    fun encode(patch: Patch): String = DefinitionJson.encodeToString(Patch.serializer(), patch)

    fun encodePretty(patch: Patch): String = DefinitionJsonPretty.encodeToString(Patch.serializer(), patch)
}

/** Apply + validate: the only way a patch becomes a new definition. */
object DefinitionPipeline {
    fun apply(
        experience: Experience,
        patch: Patch,
        catalog: CapabilityCatalog = CapabilityCatalog.Default,
    ): PatchResult = when (val applied = PatchApplier.apply(experience, patch)) {
        is PatchResult.Rejected -> applied
        is PatchResult.Applied -> {
            val report = ExperienceValidator.check(applied.experience, catalog)
            if (report.isValid) {
                PatchResult.Applied(applied.experience, report.warnings)
            } else {
                PatchResult.Rejected(report.errors)
            }
        }
    }
}

private fun Throwable.firstLine(): String =
    (message ?: javaClass.simpleName).lineSequence().first().take(300)
