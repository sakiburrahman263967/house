package com.sakib.mymoviehouse.viewmodel

import com.sakib.mymoviehouse.data.model.Catalog

/**
 * Policy helpers for Home default "All Content" catalog selection:
 * By default (when the user has not customized Home sections in Settings),
 * the Home "All" feed shows only Cinemeta catalogs for instant, clean browsing,
 * while other addons, CloudStream repos, BDIX, and Adult catalogs remain
 * accessible in their dedicated tabs, Search, and Catalog Explorer.
 */
object DefaultHomeCatalogPolicy {

    fun isCinemetaCatalog(cat: Catalog): Boolean {
        val id = cat.addonId.orEmpty()
        val name = cat.addonName.orEmpty()
        val base = cat.baseUrl.orEmpty()
        return id.equals("cinemeta", ignoreCase = true) ||
            name.contains("cinemeta", ignoreCase = true) ||
            base.contains("cinemeta", ignoreCase = true)
    }

    fun selectDefaultAllRows(rows: List<Catalog>): List<Catalog> {
        val cinemetaRows = rows
            .filter { !it.isAdult && isCinemetaCatalog(it) }
            .distinctBy { it.catalogKey }

        if (cinemetaRows.isEmpty()) return emptyList()

        val sorted = cinemetaRows.sortedByDescending { rowPriorityScore(it) }
        val movies = sorted.filter { it.type.equals("movie", ignoreCase = true) }
        val series = sorted.filter {
            it.type.equals("series", ignoreCase = true) || it.type.equals("tv", ignoreCase = true)
        }
        val leadRows = buildList {
            movies.firstOrNull()?.let { add(it) }
            series.firstOrNull()?.let { add(it) }
        }
        val used = (leadRows + movies.drop(1) + series.drop(1)).map { it.catalogKey }.toSet()
        val rest = sorted.filter { it.catalogKey !in used }
        return (leadRows + movies.drop(1) + series.drop(1) + rest).distinctBy { it.catalogKey }
    }

    private fun rowPriorityScore(cat: Catalog): Int {
        val name = "${cat.name} ${cat.id}".lowercase()
        return when {
            name.contains("latest") -> 3
            name.contains("trending") || name.contains("new") || cat.id.equals("year", ignoreCase = true) -> 2
            name.contains("popular") || name.contains("top") -> 1
            else -> 0
        }
    }
}
