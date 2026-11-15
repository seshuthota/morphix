package com.morphix.core.api

import kotlinx.serialization.json.Json

/**
 * The one JSON configuration used for every value that crosses the capability boundary: queries,
 * rows, actions, events and (later) agent tool arguments.
 *
 * The class discriminator is always `type`. Defaults are encoded so a value decodes and re-encodes
 * to the same bytes, which is what tool-result caching and eval fixtures rely on.
 */
val MorphixJson: Json = Json {
    classDiscriminator = "type"
    encodeDefaults = true
    explicitNulls = false
    ignoreUnknownKeys = false
    prettyPrint = false
}
