package com.sakib.mymoviehouse.data.remote

import com.sakib.mymoviehouse.data.model.IptvChannel
import com.sakib.mymoviehouse.data.model.IptvPlaylist

/**
 * Pure Kotlin defaults, idempotent seeding, restore helpers, and 18+ isolation
 * rules for Live TV playlists and channels.
 */
object DefaultIptvPlaylists {

    const val BUILTIN_ADULT_ID = "builtin-iptv-adult"
    const val BUILTIN_PUBLIC_ID = "builtin-iptv-public"
    const val STALE_TTL_MS = 6L * 60L * 60L * 1000L

    val ADULT_PLAYLIST = IptvPlaylist(
        id = BUILTIN_ADULT_ID,
        name = "Adult 18+ IPTV",
        type = "m3u",
        url = "https://iptvmate.net/files/xxx.m3u",
        enabled = false,
        builtin = true,
        adult = true,
    )

    val PUBLIC_PLAYLIST = IptvPlaylist(
        id = BUILTIN_PUBLIC_ID,
        name = "Public IPTV (Play1)",
        type = "m3u",
        url = "https://raw.githubusercontent.com/sacuar/MyIPTV/main/Play1.m3u",
        enabled = false,
        builtin = true,
        adult = false,
    )

    val ALL_DEFAULTS: List<IptvPlaylist> = listOf(PUBLIC_PLAYLIST, ADULT_PLAYLIST)

    fun seedMissingDefaults(
        existing: List<IptvPlaylist>,
        removedBuiltinIds: Set<String> = emptySet(),
    ): List<IptvPlaylist> {
        val out = existing.toMutableList()
        for (def in ALL_DEFAULTS) {
            if (def.id in removedBuiltinIds) continue
            val alreadyPresent = out.any { cur ->
                cur.id == def.id ||
                    (!cur.url.isNullOrBlank() && cur.url.trim().equals(def.url, ignoreCase = true))
            }
            if (!alreadyPresent) {
                out.add(def)
            }
        }
        return out
    }

    fun restoreDefaults(existing: List<IptvPlaylist>): List<IptvPlaylist> {
        val out = existing.toMutableList()
        for (def in ALL_DEFAULTS) {
            val idx = out.indexOfFirst { cur ->
                cur.id == def.id ||
                    (!cur.url.isNullOrBlank() && cur.url.trim().equals(def.url, ignoreCase = true))
            }
            if (idx >= 0) {
                out[idx] = out[idx].copy(
                    id = def.id,
                    builtin = true,
                    enabled = def.enabled,
                    userRemoved = false,
                )
            } else {
                out.add(def)
            }
        }
        return out
    }

    fun isPlaylistAdult(
        channel: IptvChannel,
        playlistsById: Map<String, IptvPlaylist>,
        playlistsByName: Map<String, IptvPlaylist>,
    ): Boolean {
        val pl = channel.playlistId.takeIf { it.isNotBlank() }?.let { playlistsById[it] }
            ?: channel.playlistName?.takeIf { it.isNotBlank() }?.let { playlistsByName[it.lowercase()] }
        return pl?.adult ?: channel.adult
    }

    fun filterChannelsForSelection(
        channels: List<IptvChannel>,
        playlists: List<IptvPlaylist>,
        adultConfirmed: Boolean,
        selectedCategory: String,
        selectedPlaylist: String = "All",
        searchQuery: String = "",
        categoryDetector: (IptvChannel) -> String = { ch ->
            ch.category?.takeIf { it.isNotBlank() } ?: ch.group?.takeIf { it.isNotBlank() } ?: "Entertainment"
        },
    ): List<IptvChannel> {
        val byId = playlists.associateBy { it.id }
        val byName = playlists.associateBy { it.name.lowercase() }
        val q = searchQuery.trim().lowercase()
        val wantAdultCategory = selectedCategory.equals("Adult 18+", ignoreCase = true) ||
            selectedCategory.equals("Adult", ignoreCase = true)

        return channels.filter { ch ->
            val chAdult = isPlaylistAdult(ch, byId, byName)
            if (chAdult && !adultConfirmed) return@filter false
            // Adult playlist channels stay isolated out of "All" and regular categories
            if (wantAdultCategory) {
                if (!chAdult && !categoryDetector(ch).equals("Adult", ignoreCase = true)) {
                    return@filter false
                }
            } else if (chAdult) {
                return@filter false
            }

            val catMatches = when {
                selectedCategory.equals("All", ignoreCase = true) -> true
                wantAdultCategory -> true
                else -> {
                    val detected = categoryDetector(ch)
                    detected.equals(selectedCategory, ignoreCase = true) ||
                        ch.category.equals(selectedCategory, ignoreCase = true) ||
                        ch.group.equals(selectedCategory, ignoreCase = true)
                }
            }
            val playlistMatches = selectedPlaylist.equals("All", ignoreCase = true) ||
                ch.playlistName.equals(selectedPlaylist, ignoreCase = true)
            val searchMatches = q.isEmpty() ||
                ch.name.lowercase().contains(q) ||
                (ch.group?.lowercase()?.contains(q) == true) ||
                (ch.playlistName?.lowercase()?.contains(q) == true)

            catMatches && playlistMatches && searchMatches
        }
    }

    fun computeVisibleCategoryCounts(
        channels: List<IptvChannel>,
        playlists: List<IptvPlaylist>,
        adultConfirmed: Boolean,
        categoryDetector: (IptvChannel) -> String,
    ): LinkedHashMap<String, Int> {
        val byId = playlists.associateBy { it.id }
        val byName = playlists.associateBy { it.name.lowercase() }
        val counts = linkedMapOf<String, Int>()
        counts["All"] = 0
        var adultCount = 0

        for (ch in channels) {
            val chAdult = isPlaylistAdult(ch, byId, byName)
            if (chAdult) {
                if (adultConfirmed) {
                    adultCount++
                }
                continue
            }
            val cat = categoryDetector(ch)
            if (cat.equals("Adult", ignoreCase = true)) {
                if (adultConfirmed) {
                    adultCount++
                }
                continue
            }
            counts["All"] = (counts["All"] ?: 0) + 1
            counts[cat] = (counts[cat] ?: 0) + 1
        }
        if (adultConfirmed && adultCount > 0) {
            counts["Adult 18+"] = adultCount
        }
        return counts
    }

    fun computeVisiblePlaylistCounts(
        channels: List<IptvChannel>,
        playlists: List<IptvPlaylist>,
        adultConfirmed: Boolean,
        selectedCategory: String = "All",
    ): LinkedHashMap<String, Int> {
        val byId = playlists.associateBy { it.id }
        val byName = playlists.associateBy { it.name.lowercase() }
        val wantAdult = selectedCategory.equals("Adult 18+", ignoreCase = true) ||
            selectedCategory.equals("Adult", ignoreCase = true)
        val counts = linkedMapOf<String, Int>()
        var total = 0
        for (ch in channels) {
            val chAdult = isPlaylistAdult(ch, byId, byName)
            if (chAdult && !adultConfirmed) continue
            if (wantAdult && !chAdult) continue
            if (!wantAdult && chAdult) continue
            total++
            val pName = ch.playlistName?.takeIf { it.isNotBlank() } ?: continue
            counts[pName] = (counts[pName] ?: 0) + 1
        }
        val ordered = linkedMapOf<String, Int>()
        ordered["All"] = total
        counts.forEach { (k, v) -> ordered[k] = v }
        return ordered
    }
}
