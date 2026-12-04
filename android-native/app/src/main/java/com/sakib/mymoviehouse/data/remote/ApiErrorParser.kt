package com.sakib.mymoviehouse.data.remote

import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * Formats standalone on-device networking errors clearly without referencing any backend server.
 */
object ApiErrorParser {

    fun format(throwable: Throwable, contextLabel: String? = null): String {
        val prefix = if (!contextLabel.isNullOrBlank()) "$contextLabel: " else ""

        return when (throwable) {
            is SocketTimeoutException ->
                "${prefix}Connection timed out. Please check your internet connection and try again."
            is UnknownHostException ->
                "${prefix}No internet connection or unreachable host."
            is IOException ->
                "${prefix}Network error: ${throwable.localizedMessage ?: "Connection failed"}"
            else ->
                "${prefix}${throwable.localizedMessage ?: "Unexpected error"}"
        }
    }
}
