package dev.pclink.core.model

import kotlinx.serialization.json.Json

/** Shared JSON configuration for REST, WebSocket and data-channel payloads (PROTOCOL.md §Conventions). */
val PcLinkJson: Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = true
    coerceInputValues = true
    isLenient = false
}
