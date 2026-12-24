package com.morphix.runtime.definition

import com.morphix.core.api.CapabilityCatalog
import com.morphix.runtime.definition.DefinitionErrorCodes as Codes
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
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
    val oldestSupported: Int = 1
) {
    fun migrate(json: JsonObject): DecodeResult<JsonObject> {
        val version = (json["schemaVersion"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
            ?: return failed(
                Codes.DECODE_FAILED,
                "schemaVersion is missing or not an integer.",
                "Every definition starts with schemaVersion."
            )
        if (version > current) {
            return failed(
                Codes.SCHEMA_TOO_NEW,
                "schemaVersion $version is newer than this app ($current).",
                "Update the app or restore an older version."
            )
        }
        if (version < oldestSupported) {
            return failed(
                Codes.SCHEMA_UNSUPPORTED,
                "schemaVersion $version is older than $oldestSupported.",
                "Reset to the default experience."
            )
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
        val Default = ExperienceMigrations(
            steps = mapOf(
                1 to MigrationStep(::upgradeV1ToV2),
                2 to MigrationStep(::upgradeV2ToV3),
                3 to MigrationStep(::upgradeV3ToV4),
                4 to MigrationStep(::upgradeV4ToV5),
                5 to MigrationStep(::upgradeV5ToV6)
            )
        )
    }
}

/**
 * Schema 1 → 2. v1 could not describe a Library screen or typeless collections, so the upgrade adds
 * the built-in Library and its per-collection screen (with unique ids if the user already used
 * them), repoints a `native.library` tab at the new screen, and moves navigate targets from
 * `native.library` to `native.settings` because import/export now live in Settings.
 */
private fun upgradeV1ToV2(json: JsonObject): JsonObject {
    val v1 = runCatching { DefinitionJson.decodeFromJsonElement(Experience.serializer(), json) }
        .getOrElse { return json }
    val template = defaultExperience()

    val existingScreens = v1.screens.map { it.id }.toSet()
    val existingNodes = v1.allNodes().map { it.id }.toSet()
    val existingSources = v1.dataSources.keys
    val newScreens = template.screens.filter { it.id == DefaultIds.LIBRARY || it.id == DefaultIds.COLLECTION_SCREEN }
    val newSources = template.dataSources.filterKeys {
        it in setOf(
            DefaultIds.LIBRARY_HISTORY_SOURCE,
            DefaultIds.LIBRARY_SUBSCRIPTIONS_SOURCE,
            DefaultIds.LIBRARY_COLLECTIONS_SOURCE,
            DefaultIds.LIBRARY_HIDDEN_VIDEOS_SOURCE,
            DefaultIds.LIBRARY_HIDDEN_CHANNELS_SOURCE,
            DefaultIds.COLLECTION_ITEMS_SOURCE,
            DefaultIds.COLLECTION_CHANNELS_SOURCE,
            DefaultIds.COLLECTION_CHANNEL_VIDEOS_SOURCE
        )
    }

    val suffix = uniqueSuffix(
        ids = newScreens.flatMap { screen -> screen.root.allNodes().map { it.id } + screen.id },
        names = newSources.keys,
        taken = existingScreens + existingNodes + existingSources
    )
    fun renamed(id: String) = if (suffix.isEmpty()) id else "$id$suffix"

    val addedScreens = newScreens.map { screen ->
        val id = renamed(screen.id)
        screen.copy(
            id = id,
            root = screen.root.renameTree(::renamed)
        ).withActionTargets { target -> if (template.screen(target) != null) renamed(target) else target }
    }
    val libraryId = renamed(DefaultIds.LIBRARY)
    val addedSources = newSources.entries.associate { (name, spec) -> renamed(name) to spec }
    val navigation = v1.navigation.copy(
        tabs = v1.navigation.tabs.map { tab ->
            if (tab.screen == NativeScreens.LEGACY_LIBRARY) tab.copy(screen = libraryId) else tab
        },
        startScreen = if (v1.navigation.startScreen == NativeScreens.LEGACY_LIBRARY) libraryId else v1.navigation.startScreen
    )

    val migrated = v1.copy(
        schemaVersion = 2,
        navigation = navigation,
        dataSources = v1.dataSources + addedSources,
        screens = v1.screens + addedScreens,
        videoScreen = VideoScreenSpec()
    )
    val encoded = DefinitionJson.encodeToJsonElement(Experience.serializer(), migrated)
    return rewriteLegacyNavigate(encoded).jsonObject
}

/**
 * Schema 2 → 3. Adds the default autoplay workflow unless the definition already has a workflow
 * with that id (then the author's workflow wins). Everything else is unchanged.
 */
private fun upgradeV2ToV3(json: JsonObject): JsonObject {
    val v2 = runCatching { DefinitionJson.decodeFromJsonElement(Experience.serializer(), json) }
        .getOrElse { return json }
    val workflow = defaultAutoplayWorkflow()
    val migrated = v2.copy(
        schemaVersion = 3,
        workflows = if (v2.workflows.any { it.id == workflow.id }) v2.workflows else v2.workflows + workflow
    )
    return DefinitionJson.encodeToJsonElement(Experience.serializer(), migrated).jsonObject
}

/**
 * Schema 3 → 4. v3 dropped related-video autoplay; v4 brings it back as a second default workflow
 * (and adds the `notInAnyCollection` condition and `playRelated` action it uses). It is added
 * unless a workflow with that id exists, or the workflow limit is already reached.
 */
private fun upgradeV3ToV4(json: JsonObject): JsonObject {
    val v3 = runCatching { DefinitionJson.decodeFromJsonElement(Experience.serializer(), json) }
        .getOrElse { return json }
    val workflow = defaultRelatedAutoplayWorkflow()
    val skip = v3.workflows.any { it.id == workflow.id } || v3.workflows.size >= Limits.MAX_WORKFLOWS
    val migrated = v3.copy(
        schemaVersion = 4,
        workflows = if (skip) v3.workflows else v3.workflows + workflow
    )
    return DefinitionJson.encodeToJsonElement(Experience.serializer(), migrated).jsonObject
}

/**
 * Schema 4 → 5. v5 only adds optional look-and-feel fields (font, colour style, true black, card
 * surface, tab labels), more tab icons, the `tile` card and `showMenu`. Every one has a default
 * that renders as v4 did, so the document itself is unchanged; a customised Home is never given
 * the new stock sections.
 */
private fun upgradeV4ToV5(json: JsonObject): JsonObject = json

/**
 * Schema 5 → 6. The tabs moved from a bar of icons at the bottom to a row of names at the top. The
 * built-in layout had `labels: never` for the old bar; kept, it would leave a row of bare icons.
 */
private fun upgradeV5ToV6(json: JsonObject): JsonObject {
    val navigation = json["navigation"] as? JsonObject ?: return json
    if ((navigation["labels"] as? JsonPrimitive)?.content != "never") return json
    return JsonObject(json + ("navigation" to JsonObject(navigation - "labels")))
}

/** First suffix (`""`, `-2`, `-3`, …) that keeps every added id and source name unique. */
private fun uniqueSuffix(ids: List<String>, names: Set<String>, taken: Set<String>): String {
    var index = 1
    while (true) {
        val suffix = if (index == 1) "" else "-$index"
        val clash = ids.any { "$it$suffix" in taken } || names.any { "$it$suffix" in taken }
        if (!clash) return suffix
        index++
    }
}

private fun Node.renameTree(rename: (String) -> String): Node = when (this) {
    is Node.Component -> copy(id = rename(id), data = data?.let(rename))
    is Node.Container -> copy(id = rename(id), children = children.map { it.renameTree(rename) })
}

/** Rewrites navigate targets inside the added screens (the collection detail's tap). */
private fun Screen.withActionTargets(rename: (String) -> String): Screen {
    fun ActionSpec.rewrite(): ActionSpec {
        if (action != "navigate") return this
        val screen = (args["screen"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return this
        return copy(args = JsonObject(args + ("screen" to JsonPrimitive(rename(screen)))))
    }
    fun Node.rewrite(): Node = when (this) {
        is Node.Component -> {
            val props = props.toMutableMap()
            (props["emptyAction"] as? JsonObject)?.let { empty ->
                val action = empty["action"] as? JsonObject
                val name = (action?.get("action") as? JsonPrimitive)?.content
                if (action != null && name == "navigate") {
                    val args = action["args"] as? JsonObject ?: JsonObject(emptyMap())
                    val target = (args["screen"] as? JsonPrimitive)?.content
                    if (target != null) {
                        props["emptyAction"] = JsonObject(
                            empty +
                                (
                                    "action" to JsonObject(
                                        action + ("args" to JsonObject(args + ("screen" to JsonPrimitive(rename(target)))))
                                    )
                                    )
                        )
                    }
                }
            }
            copy(props = JsonObject(props), onItemClick = onItemClick?.rewrite(), itemActions = itemActions)
        }

        is Node.Container -> copy(children = children.map { it.rewrite() })
    }
    return copy(root = root.rewrite())
}

/** Rewrites every `navigate` action whose target is the removed native Library screen. */
private fun rewriteLegacyNavigate(element: JsonElement): JsonElement = when (element) {
    is JsonObject -> {
        val rewritten = JsonObject(element.mapValues { (_, value) -> rewriteLegacyNavigate(value) })
        val isNavigate = (rewritten["action"] as? JsonPrimitive)?.content == "navigate"
        val args = rewritten["args"] as? JsonObject
        val target = (args?.get("screen") as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (isNavigate && target == NativeScreens.LEGACY_LIBRARY) {
            JsonObject(rewritten + ("args" to JsonObject(args!! + ("screen" to JsonPrimitive(NativeScreens.SETTINGS)))))
        } else {
            rewritten
        }
    }

    is JsonArray -> JsonArray(element.map(::rewriteLegacyNavigate))

    else -> element
}

object ExperienceCodec {

    /** The schemaVersion stored in [json], or null when the text is not a definition object. */
    fun storedVersion(json: String): Int? = runCatching {
        (DefinitionJson.parseToJsonElement(json) as? JsonObject)
            ?.get("schemaVersion")
            ?.let { it as? JsonPrimitive }
            ?.takeUnless { it.isString }
            ?.intOrNull
    }.getOrNull()

    fun encode(experience: Experience): String = DefinitionJson.encodeToString(Experience.serializer(), experience)

    fun encodePretty(experience: Experience): String = DefinitionJsonPretty.encodeToString(Experience.serializer(), experience)

    /** Parse → migrate → decode. Never throws. */
    fun decode(json: String, migrations: ExperienceMigrations = ExperienceMigrations.Default): DecodeResult<Experience> {
        val element = runCatching { DefinitionJson.parseToJsonElement(json).jsonObject }
            .getOrElse { return decodeFailed("Not a JSON object: ${it.firstLine()}") }
        val migrated = when (val result = migrations.migrate(element)) {
            is DecodeResult.Ok -> result.value
            is DecodeResult.Failed -> return result
        }
        return runCatching { DefinitionJson.decodeFromJsonElement(Experience.serializer(), migrated) }
            .fold(
                onSuccess = { DecodeResult.Ok(it) },
                onFailure = { decodeFailed(it.firstLine()) }
            )
    }

    /** Decode and validate in one step; used for stored heads and pasted definitions. */
    fun decodeValid(
        json: String,
        catalog: CapabilityCatalog = CapabilityCatalog.Default,
        migrations: ExperienceMigrations = ExperienceMigrations.Default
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
                "Check the JSON against the schema; unknown keys are rejected."
            )
        )
    )
}

object PatchCodec {
    fun decode(json: String): DecodeResult<Patch> {
        // A provider often drops the node's "type" or tries to insert a screen. Say that in the
        // error instead of the deserializer's "class discriminator was missing", which models
        // cannot act on.
        patchHint(json)?.let { return DecodeResult.Failed(listOf(it)) }
        return runCatching { DefinitionJson.decodeFromString(Patch.serializer(), json) }
            .fold(
                onSuccess = { DecodeResult.Ok(it) },
                onFailure = {
                    DecodeResult.Failed(listOf(located(json) ?: DefinitionError(Codes.DECODE_FAILED, "patch", it.firstLine(), OPS_HINT)))
                },
            )
    }

    /**
     * The deserializer reports a bad key at the patch's root ("unknown key 'x' at path: $"), which
     * a model cannot act on. Decoding op by op finds the op; walking it finds where the key is.
     */
    private fun located(json: String): DefinitionError? {
        val ops =
            runCatching { DefinitionJson.parseToJsonElement(json) as? JsonObject }.getOrNull()?.get("ops") as? JsonArray ?: return null
        ops.forEachIndexed { index, element ->
            val failure = runCatching { DefinitionJson.decodeFromJsonElement(PatchOp.serializer(), element) }.exceptionOrNull()
                ?: return@forEachIndexed
            val name = ((element as? JsonObject)?.get("op") as? JsonPrimitive)?.content ?: "op"
            val key = UNKNOWN_KEY.find(failure.message.orEmpty())?.groupValues?.get(1)
            val where = key?.let { k -> (element as? JsonObject)?.let { findKey(it, k, "") } }
            return if (key != null && where != null) {
                val (path, siblings) = where
                DefinitionError(
                    Codes.DECODE_FAILED,
                    "ops[$index]$path",
                    "$name: '$key' is not a field of ${if (path.isEmpty()) "this op" else path.removePrefix(".")}.",
                    "Remove '$key' or use a field that exists there (sent: ${siblings.joinToString()}); " +
                        "get_capabilities(patch) shows the op's shape.",
                )
            } else {
                DefinitionError(Codes.DECODE_FAILED, "ops[$index]", "$name: ${failure.firstLine()}", OPS_HINT)
            }
        }
        return null
    }

    /** Where [key] first appears in [obj] outside free-form maps, and the keys beside it. */
    private fun findKey(obj: JsonObject, key: String, path: String): Pair<String, List<String>>? {
        if (key in obj) return path to obj.keys.filter { it != key }
        obj.forEach { (name, value) ->
            if (name in FREE_FORM) return@forEach
            when (value) {
                is JsonObject -> findKey(value, key, "$path.$name")?.let { return it }

                is JsonArray -> value.forEachIndexed { i, item ->
                    (item as? JsonObject)?.let { findKey(it, key, "$path.$name[$i]")?.let { found -> return found } }
                }

                else -> Unit
            }
        }
        return null
    }

    private val UNKNOWN_KEY = Regex("""unknown key '([^']+)'""")

    /** Objects whose keys are open (props, args, params, extras): an extra key there is not a decode error. */
    private val FREE_FORM = setOf("props", "args", "params", "extras", "theme", "rules", "navigation")

    /** The first structural mistake in the raw patch, with a hint the model can follow. */
    private fun patchHint(json: String): DefinitionError? {
        val root = runCatching { DefinitionJson.parseToJsonElement(json) as? JsonObject }.getOrNull() ?: return null
        val ops = root["ops"] as? JsonArray ?: return null
        ops.forEachIndexed { index, element ->
            val target = "ops[$index]"
            val op = element as? JsonObject ?: return failure(target, "Each op must be an object.", OPS_HINT)
            val name = (op["op"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                ?: return failure(target, "This op has no string \"op\".", OPS_HINT)
            when (name) {
                "insert" -> {
                    if ((op["parentId"] as? JsonPrimitive)?.takeIf { it.isString }?.content == "screens") {
                        return failure(
                            target,
                            "insert cannot add a screen; \"screens\" is not a container.",
                            "Use add_screen with {\"id\", \"title\", \"root\"}; insert's parentId is an existing container id such as home_tab or subscriptions_root.",
                        )
                    }
                    val node = op["node"] as? JsonObject
                        ?: return failure(target, "insert needs a \"node\" object.", NODE_HINT)
                    missingType(node, "node")?.let { path ->
                        return failure(target, "The node at \"$path\" has no \"type\".", NODE_HINT)
                    }
                }

                "add_screen" -> {
                    val screen = op["screen"] as? JsonObject
                        ?: return failure(target, "add_screen needs a \"screen\" object.", SCREEN_HINT)
                    val rootNode = screen["root"] as? JsonObject
                        ?: return failure(target, "The screen needs a \"root\" node.", SCREEN_HINT)
                    missingType(rootNode, "screen.root")?.let { path ->
                        return failure(target, "The node at \"$path\" has no \"type\".", NODE_HINT)
                    }
                }
            }
        }
        return null
    }

    /** The path of the first object in a node tree without a string `type`, or null. */
    private fun missingType(node: JsonObject, path: String): String? {
        val type = node["type"] as? JsonPrimitive
        if (type == null || !type.isString) return path
        val children = node["children"] as? JsonArray ?: return null
        children.forEachIndexed { index, child ->
            val obj = child as? JsonObject ?: return@forEachIndexed
            missingType(obj, "$path.children[$index]")?.let { return it }
        }
        return null
    }

    private fun failure(target: String, message: String, hint: String) =
        DefinitionError(Codes.DECODE_FAILED, target, message, hint)

    private const val OPS_HINT =
        "A patch is {\"ops\": [{\"op\": \"<name>\", ...}]}; get_capabilities(patch) lists the ops."
    private const val NODE_HINT =
        "Every node needs \"type\": \"container\" or \"component\". Screens are added with add_screen " +
            "{id, title, root}; insert's parentId is an existing container id, never \"screens\"."
    private const val SCREEN_HINT =
        "A screen is {\"id\": \"...\", \"title\": \"...\", \"root\": <node>} and is added with add_screen."

    fun encode(patch: Patch): String = DefinitionJson.encodeToString(Patch.serializer(), patch)

    fun encodePretty(patch: Patch): String = DefinitionJsonPretty.encodeToString(Patch.serializer(), patch)
}

/** Apply + validate: the only way a patch becomes a new definition. */
object DefinitionPipeline {
    fun apply(experience: Experience, patch: Patch, catalog: CapabilityCatalog = CapabilityCatalog.Default): PatchResult =
        when (val applied = PatchApplier.apply(experience, patch)) {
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

private fun Throwable.firstLine(): String = (message ?: javaClass.simpleName).lineSequence().first().take(300)
