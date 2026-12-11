package io.github.ray.greatpowers.shared.engine

import kotlinx.serialization.json.Json

/** JSON settings for core payloads. Optional core fields (`omitempty` in Go) are null when absent. */
val CoreJson: Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = true
}
