package com.sakib.mymoviehouse.data.remote

import com.google.gson.JsonParser
import com.sakib.mymoviehouse.data.local.LocalSourcesStore
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

data class Cs3VoteResult(
    val success: Boolean,
    val count: Int,
    val message: String,
)

/**
 * Countify-backed community voting client for CloudStream .cs3 extensions.
 * Matches CloudStream's SHA-256("${url}#funny-salt") ID mapping and api.countify.xyz endpoints.
 */
object CloudStreamVotingApi {

    private const val API_DOMAIN = "https://api.countify.xyz"
    private val votesCache = ConcurrentHashMap<String, Int>()
    private val voteLock = Mutex()

    fun transformUrl(url: String): String {
        val bytes = MessageDigest
            .getInstance("SHA-256")
            .digest("${url.trim()}#funny-salt".toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun hasVoted(pluginUrl: String?): Boolean {
        val clean = pluginUrl?.trim().orEmpty()
        if (clean.isBlank()) return false
        return LocalSourcesStore.hasVotedPlugin(transformUrl(clean))
    }

    fun getCachedVotes(pluginUrl: String?): Int? {
        val clean = pluginUrl?.trim().orEmpty()
        if (clean.isBlank()) return null
        return votesCache[clean]
    }

    fun getCachedVotesMap(): Map<String, Int> = votesCache.toMap()

    suspend fun getVotes(pluginUrl: String, forceRefresh: Boolean = false): Int {
        val clean = pluginUrl.trim()
        if (clean.isBlank()) return 0
        if (!forceRefresh) {
            votesCache[clean]?.let { return it }
        }
        val id = transformUrl(clean)
        val body = HttpClients.getString("$API_DOMAIN/get-total/$id")
        val count = parseCountifyCount(body) ?: (votesCache[clean] ?: 0)
        votesCache[clean] = count
        return count
    }

    suspend fun fetchVotesFor(urls: List<String>): Map<String, Int> = coroutineScope {
        val targets = urls.map { it.trim() }.filter { it.startsWith("http", ignoreCase = true) }.distinct().take(24)
        if (targets.isEmpty()) return@coroutineScope votesCache.toMap()
        targets.map { url ->
            async {
                runCatching { getVotes(url) }
            }
        }.awaitAll()
        votesCache.toMap()
    }

    suspend fun vote(pluginUrl: String, isPluginInstalled: Boolean): Cs3VoteResult = voteLock.withLock {
        val clean = pluginUrl.trim()
        if (!clean.startsWith("http", ignoreCase = true)) {
            return@withLock Cs3VoteResult(false, 0, "Cannot vote for local or URL-less plugin.")
        }
        if (!isPluginInstalled) {
            val current = runCatching { getVotes(clean) }.getOrDefault(0)
            return@withLock Cs3VoteResult(false, current, "Install or load this .cs3 extension first before voting.")
        }
        if (hasVoted(clean)) {
            val current = runCatching { getVotes(clean) }.getOrDefault(0)
            return@withLock Cs3VoteResult(false, current, "You have already voted for this extension.")
        }
        val id = transformUrl(clean)
        val respBody = HttpClients.postEmpty("$API_DOMAIN/increment/$id")
        val updatedCount = parseCountifyCount(respBody)
        if (updatedCount != null) {
            LocalSourcesStore.markPluginVoted(id)
            votesCache[clean] = updatedCount
            Cs3VoteResult(true, updatedCount, "Upvoted extension ($updatedCount votes)!")
        } else {
            val current = runCatching { getVotes(clean, forceRefresh = true) }.getOrDefault(0)
            Cs3VoteResult(false, current, "Voting service temporarily unavailable.")
        }
    }

    internal fun parseCountifyCount(json: String?): Int? {
        if (json.isNullOrBlank()) return null
        return runCatching {
            val el = JsonParser.parseString(json)
            if (el.isJsonObject) {
                el.asJsonObject.get("count")?.takeIf { !it.isJsonNull }?.asInt
            } else null
        }.getOrNull()
    }
}
