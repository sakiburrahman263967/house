package com.sakib.mymoviehouse.viewmodel

import com.sakib.mymoviehouse.data.model.Catalog

/**
 * Policy helpers for the Home "Adult (18+)" tab.
 *
 * By default (Featured mode) only the curated slots below are shown, in this
 * exact order. AzNude intentionally appears twice so both AzNude catalogs
 * (e.g. the built-in CloudStream one and the repo one) stay visible.
 * Slots with no matching catalog in the enabled sources are simply skipped —
 * no other adult catalogs are substituted into the featured list.
 * "Show All Channels" keeps the same pinned order first, then every
 * remaining adult catalog.
 */
object AdultCatalogPolicy {

    /** Curated featured slots, in display order. AzNude is listed twice on purpose. */
    val FEATURED_SLOTS: List<String> = listOf(
        "film1k",
        "aznude",
        "aznude",
        "xnxx",
        "xhamster",
        "pornhub",
        "javporn",
        "hentai",
    )

    /**
     * Picks at most one catalog per featured slot (two for AzNude), in slot
     * order. Returns fewer than 8 rows when a slot has no match in [defs].
     */
    fun featuredCatalogs(defs: List<Catalog>): List<Catalog> {
        val used = mutableSetOf<String>()
        val result = mutableListOf<Catalog>()
        for (slot in FEATURED_SLOTS) {
            val pick = defs.firstOrNull {
                it.catalogKey !in used && matchesSlot(it, slot)
            } ?: continue
            used.add(pick.catalogKey)
            result.add(pick)
        }
        return result
    }

    /**
     * "Show All" ordering: every catalog matching a curated slot first
     * (slot order, all matches per slot — so both AzNude rows are kept),
     * then the remaining adult catalogs de-duplicated by plugin/name + type.
     */
    fun sortPinnedFirst(defs: List<Catalog>): List<Catalog> {
        val used = mutableSetOf<String>()
        val pinned = mutableListOf<Catalog>()
        for (slot in FEATURED_SLOTS.distinct()) {
            defs.filter { it.catalogKey !in used && matchesSlot(it, slot) }
                .forEach {
                    pinned.add(it)
                    used.add(it.catalogKey)
                }
        }
        val rest = defs
            .filter { it.catalogKey !in used }
            .distinctBy {
                val canon = (it.pluginName ?: it.name)
                    .lowercase()
                    .replace(Regex("\\(18\\+\\)|[^a-z0-9]"), "")
                "${it.type.lowercase()}:${canon.ifBlank { it.catalogKey }}"
            }
        return (pinned + rest).distinctBy { it.catalogKey }
    }

    private fun matchesSlot(cat: Catalog, slot: String): Boolean {
        val hay = listOf(
            cat.addonId.orEmpty(),
            cat.addonName.orEmpty(),
            cat.groupName.orEmpty(),
            cat.repoName.orEmpty(),
            cat.pluginName.orEmpty(),
            cat.name,
            cat.id,
        ).joinToString(" ").lowercase()
        return when (slot) {
            "film1k" -> hay.contains("film1k")
            "aznude" -> hay.contains("aznude")
            "xnxx" -> hay.contains("xnxx")
            "xhamster" -> hay.contains("xhamster")
            "pornhub" -> hay.contains("pornhub") || hay.contains("porn hub")
            "javporn" -> hay.contains("javporn") || hay.contains("jav porn") ||
                (hay.contains("jav") && hay.contains("porn"))
            "hentai" -> hay.contains("hentai")
            else -> false
        }
    }
}
