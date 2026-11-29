package ru.lumen.aigent.data.settings

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import ru.lumen.aigent.domain.model.Provider
import ru.lumen.aigent.domain.model.ProviderKind

/** Формат импорта/экспорта провайдеров (без ключей — ключи вводятся отдельно). */
@Serializable
data class ProviderImport(
    val providers: List<ProviderExport>,
)

@Serializable
data class ProviderExport(
    val name: String,
    val kind: ProviderKind = ProviderKind.OPENAI_COMPATIBLE,
    val baseUrl: String,
    val apiKey: String = "", // опционально: если пользователь решил экспортировать с ключом
    val icon: String = "",
    val order: Int = 0,
    val timeoutSec: Int = 300,
)

private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

object ProviderImportExport {

    fun export(providers: List<Provider>, withKeys: Boolean, keyOf: (String) -> String): String {
        val list = providers.sortedBy { it.order }.map {
            ProviderExport(
                name = it.name,
                kind = it.kind,
                baseUrl = it.baseUrl,
                apiKey = if (withKeys) keyOf(it.id) else "",
                icon = it.icon,
                order = it.order,
                timeoutSec = it.timeoutSec,
            )
        }
        return json.encodeToString(ProviderImport(list))
    }

    /** Парсит JSON (объект {providers:[…]} или массив) → список для добавления. */
    fun parse(text: String): List<ProviderExport> {
        val el = runCatching { json.parseToJsonElement(text) }.getOrNull() ?: return emptyList()
        val obj = el as? kotlinx.serialization.json.JsonObject
        return when {
            obj?.containsKey("providers") == true ->
                runCatching { json.decodeFromString<ProviderImport>(text) }.getOrNull()?.providers ?: emptyList()
            obj?.containsKey("baseUrl") == true ->
                runCatching { listOf(json.decodeFromString<ProviderExport>(text)) }.getOrDefault(emptyList())
            el is kotlinx.serialization.json.JsonArray ->
                runCatching { json.decodeFromString<List<ProviderExport>>(text) }.getOrDefault(emptyList())
            else -> emptyList()
        }
    }
}
