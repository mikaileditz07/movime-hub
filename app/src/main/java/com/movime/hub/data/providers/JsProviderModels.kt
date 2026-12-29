package com.movime.hub.data.providers

data class JsProviderEntry(
    val id: String,
    val name: String,
    val version: String,
    val type: String,
    val lang: String = "multi",
    val nsfw: Boolean = false,
    val scriptUrl: String
)

data class JsProviderManifest(
    val name: String,
    val version: String,
    val providers: List<JsProviderEntry>
)

data class JsDomainEntry(
    val id: String,
    val baseUrl: String,
    val fallbacks: List<String> = emptyList()
)

data class JsLoadedProvider(
    val entry: JsProviderEntry,
    val baseUrl: String,
    val fallbackBaseUrls: List<String>,
    val scriptSource: String
)
