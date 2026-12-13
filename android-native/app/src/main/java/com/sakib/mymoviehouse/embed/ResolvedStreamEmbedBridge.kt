package com.sakib.mymoviehouse.embed

import android.content.Context
import com.sakib.mymoviehouse.data.remote.ResolvedStream

suspend fun resolveStreamEmbed(context: Context, stream: ResolvedStream): Result<ResolvedStream> {
    if (!stream.isEmbed) return Result.success(stream)
    return when (val result = EmbedResolver.resolve(context, stream.playableUrl, headers = stream.headers)) {
        is ResolveResult.Success -> Result.success(stream.copy(
            playableUrl = result.media.mediaUrl,
            rawUrl = result.media.mediaUrl,
            headers = result.media.headers,
            isHls = result.media.kind == MediaKind.HLS,
            isEmbed = false,
        ))
        is ResolveResult.Failure -> Result.failure(IllegalStateException(result.failure.reason))
    }
}
