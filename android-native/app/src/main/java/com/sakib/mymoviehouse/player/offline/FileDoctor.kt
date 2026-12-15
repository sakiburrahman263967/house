package com.sakib.mymoviehouse.player.offline

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import com.sakib.mymoviehouse.download.MediaContainer
import com.sakib.mymoviehouse.download.MediaContainerDetector
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.Locale

enum class PlayableHint { OK, PARTIAL_OK, BLOCKED }

data class FileProblem(val message: String, val blocking: Boolean = false)

data class FileReport(
    val kind: MediaContainer,
    val sizeBytes: Long,
    val expectedBytes: Long?,
    val complete: Boolean,
    val containerDetails: List<String>,
    val videoCodec: String?,
    val audioCodec: String?,
    val durationMs: Long?,
    val playableHint: PlayableHint,
    val problems: List<FileProblem>,
) {
    val missingBytes: Long
        get() = (expectedBytes?.minus(sizeBytes) ?: 0L).coerceAtLeast(0L)

    fun asText(): String = buildString {
        appendLine("Kind: ${kind.formatLabel}")
        appendLine("Size: $sizeBytes bytes${expectedBytes?.let { " / $it expected" }.orEmpty()}")
        appendLine("Complete: $complete")
        containerDetails.forEach { appendLine(it) }
        videoCodec?.let { appendLine("Video codec: $it") }
        audioCodec?.let { appendLine("Audio codec: $it") }
        durationMs?.let { appendLine("Duration: ${it}ms") }
        appendLine("Playable hint: $playableHint")
        problems.forEach { appendLine("Problem: ${it.message}") }
    }.trim()
}

object FileDoctor {
    private const val HEAD_BYTES = 16 * 1024
    private const val TAIL_BYTES = 512 * 1024
    private const val TAG = "PLAY"

    fun inspect(
        context: Context,
        pathOrUri: String,
        expectedBytes: Long? = null,
        isImage: Boolean = false,
    ): FileReport {
        val uri = runCatching { Uri.parse(pathOrUri) }.getOrNull()
        val source = if (uri?.scheme.equals("content", ignoreCase = true)) uri else null
        val file = if (source == null) {
            File(if (uri?.scheme.equals("file", ignoreCase = true)) uri?.path.orEmpty() else pathOrUri)
        } else null
        val sample = runCatching {
            if (file != null) sampleFile(file) else sampleUri(context, source!!)
        }.getOrDefault(Sample(ByteArray(0), ByteArray(0), 0L))
        val mp4Override = if (file != null && file.isFile && file.canRead() && !isImage) {
            val headKind = MediaContainerDetector.detectFromBytes(sample.head, sample.head.size)
            if (headKind == MediaContainer.MP4 || headKind == MediaContainer.MOV) {
                runCatching { scanMp4File(file) }.getOrNull()
            } else null
        } else null
        val report = analyzeBytes(
            head = sample.head,
            tail = sample.tail,
            size = sample.size,
            expected = expectedBytes?.takeIf { it > 0L },
            isImage = isImage,
            mp4Override = mp4Override,
        )
        if (isImage || report.kind.isImage) {
            Log.d(TAG, "doctor: image kind=${report.kind.formatLabel} complete=${report.complete} missingBytes=${report.missingBytes}")
            return report
        }
        val metadata = readMetadata(context, file, source)
        val hasPlayableMetadata = !metadata.videoCodec.isNullOrBlank() || (metadata.durationMs ?: 0L) > 0L
        val sizeMatchesExpected = expectedBytes == null || expectedBytes <= 0L || report.sizeBytes == expectedBytes
        val refinedProblems = if (hasPlayableMetadata && sizeMatchesExpected && report.kind.isPlayableMedia) {
            report.problems.filterNot {
                it.blocking && (it.message.contains("moov", ignoreCase = true) || it.message.contains("mdat", ignoreCase = true))
            }
        } else {
            report.problems
        }
        val stillBlocking = refinedProblems.any { it.blocking }
        val refinedHint = when {
            stillBlocking -> PlayableHint.BLOCKED
            !sizeMatchesExpected -> PlayableHint.PARTIAL_OK
            hasPlayableMetadata && report.kind.isPlayableMedia -> PlayableHint.OK
            else -> report.playableHint
        }
        val enriched = report.copy(
            videoCodec = metadata.videoCodec,
            audioCodec = metadata.audioCodec,
            durationMs = metadata.durationMs,
            complete = report.complete || (hasPlayableMetadata && sizeMatchesExpected),
            playableHint = refinedHint,
            problems = refinedProblems,
        )
        val missing = enriched.missingBytes
        Log.d(TAG, "doctor: kind=${enriched.kind.formatLabel} complete=${enriched.complete} missingBytes=$missing problems=${enriched.problems.map { it.message }}")
        return enriched
    }

    fun analyzeBytes(bytes: ByteArray, expectedBytes: Long? = null, isImage: Boolean = false): FileReport {
        val head = bytes.copyOfRange(0, minOf(HEAD_BYTES, bytes.size))
        val tailStart = (bytes.size - TAIL_BYTES).coerceAtLeast(0)
        val tail = bytes.copyOfRange(tailStart, bytes.size)
        return analyzeBytes(head, tail, bytes.size.toLong(), expectedBytes, isImage = isImage)
    }

    private fun analyzeBytes(
        head: ByteArray,
        tail: ByteArray,
        size: Long,
        expected: Long?,
        isImage: Boolean = false,
        mp4Override: Mp4Scan? = null,
    ): FileReport {
        val kind = MediaContainerDetector.detectFromBytes(head, head.size)
        val details = mutableListOf<String>()
        val problems = mutableListOf<FileProblem>()
        var structurallyComplete = kind.isPlayableMedia
        var inferredPartial = false

        val blockedKind = kind in setOf(
            MediaContainer.HTML, MediaContainer.HLS, MediaContainer.DASH,
            MediaContainer.JSON, MediaContainer.TEXT, MediaContainer.UNKNOWN,
        )

        if (isImage || kind.isImage) {
            if (size <= 0L) {
                problems += FileProblem("Downloaded image is empty", blocking = true)
            } else if (blockedKind) {
                problems += FileProblem("${kind.formatLabel} is not a valid image file", blocking = true)
            } else {
                details += "Image container: ${kind.formatLabel} ($size bytes)"
            }
            val missing = expected?.let { (it - size).coerceAtLeast(0L) } ?: 0L
            if (expected != null && expected > 0 && size != expected) {
                inferredPartial = true
                problems += FileProblem("truncated: $missing bytes missing (${percentMissing(size, expected)}%)")
            }
            val blocking = problems.any { it.blocking }
            val complete = !blocking && size > 0L && (expected == null || expected <= 0L || size == expected)
            val hint = when {
                blocking -> PlayableHint.BLOCKED
                !complete -> PlayableHint.PARTIAL_OK
                else -> PlayableHint.OK
            }
            return FileReport(kind, size, expected, complete, details, null, null, null, hint, problems.distinct())
        }

        when (kind) {
            MediaContainer.MP4, MediaContainer.MOV -> {
                val boxes = mp4Override ?: scanMp4Boxes(head, tail, size)
                details += boxes.boxes.map { "${it.type}: offset=${it.offset} size=${it.size}" }
                if (boxes.fragmented) details += "fragmented MP4 (moof) - playable"
                if (boxes.sparseZeroed) {
                    problems += FileProblem("Corrupted download (zeroed video data) • Tap Retry to re-download", blocking = true)
                }
                if (!boxes.hasMoov && !boxes.fragmented) {
                    problems += FileProblem("moov missing (video index missing)", blocking = true)
                }
                if (!boxes.hasMdat) {
                    if (!boxes.sparseZeroed && boxes.nonZeroMediaData && (boxes.hasMoov || boxes.fragmented)) {
                        problems += FileProblem("mdat atom header not aligned (playback may still work)", blocking = false)
                    } else {
                        problems += FileProblem("mdat missing (video data missing)", blocking = true)
                    }
                }
                val mdatEffective = boxes.hasMdat || (!boxes.sparseZeroed && boxes.nonZeroMediaData)
                structurallyComplete = !boxes.sparseZeroed && (boxes.hasMoov || boxes.fragmented) && mdatEffective && !boxes.mdatShort
                if (boxes.mdatShort) {
                    inferredPartial = true
                    problems += FileProblem("mdat shorter than declared")
                }
                if (boxes.moovAfterMdat && boxes.mdatShort) {
                    problems += FileProblem("moov after mdat but file truncated")
                }
            }
            MediaContainer.MKV, MediaContainer.WEBM -> {
                val scan = scanMkv(head, tail, size)
                details += scan.details
                if (!scan.hasCues) details += "Cues missing; tolerant playback may still work"
                if (!scan.hasSeekHead) details += "SeekHead missing; seeking may be limited"
                if (scan.declaredEnd != null && scan.declaredEnd > size) inferredPartial = true
                structurallyComplete = scan.segmentFound && (scan.declaredEnd == null || scan.declaredEnd <= size)
            }
            MediaContainer.TS -> {
                details += "MPEG-TS sync packets detected"
                structurallyComplete = size >= 188L && size % 188L == 0L
            }
            MediaContainer.AVI -> {
                details += "RIFF/AVI header detected"
                structurallyComplete = size >= 12L
            }
            else -> Unit
        }

        val missing = expected?.let { (it - size).coerceAtLeast(0L) } ?: 0L
        if (expected != null && expected > 0 && size != expected) {
            inferredPartial = true
            problems += FileProblem("truncated: $missing bytes missing (${percentMissing(size, expected)}%)")
        }
        val complete = if (expected != null && expected > 0) size == expected else structurallyComplete
        if (blockedKind) problems += FileProblem("${kind.formatLabel} is not a playable video file", blocking = true)
        val blocking = problems.any { it.blocking }
        val hint = when {
            blocking -> PlayableHint.BLOCKED
            inferredPartial || (expected != null && expected > size) -> PlayableHint.PARTIAL_OK
            complete -> PlayableHint.OK
            else -> PlayableHint.PARTIAL_OK
        }
        return FileReport(kind, size, expected, complete, details, null, null, null, hint, problems.distinct())
    }

    private data class Mp4Box(val type: String, val offset: Long, val size: Long)
    private data class Mp4Scan(
        val boxes: List<Mp4Box>,
        val hasMoov: Boolean,
        val hasMdat: Boolean,
        val fragmented: Boolean,
        val mdatShort: Boolean,
        val moovAfterMdat: Boolean,
        val sparseZeroed: Boolean = false,
        val nonZeroMediaData: Boolean = false,
    )

    private fun scanMp4File(file: File): Mp4Scan {
        val boxes = mutableListOf<Mp4Box>()
        var mdatOffset = -1L
        var moovOffset = -1L
        var afterMoovOffset = -1L
        var mdatShort = false
        var hasMoof = false
        var sparseZeroed = false
        var nonZeroMediaData = false
        val detailTypes = setOf("ftyp", "moov", "mdat", "moof", "free", "meta", "udta", "sidx")

        RandomAccessFile(file, "r").use { raf ->
            val actualSize = raf.length()
            var offset = 0L
            val headerBuf = ByteArray(16)
            var boxCount = 0
            while (offset + 8L <= actualSize && boxCount < 1024) {
                boxCount++
                raf.seek(offset)
                val readHeader = raf.read(headerBuf, 0, minOf(16L, actualSize - offset).toInt())
                if (readHeader < 8) break
                val shortSize = uint32(headerBuf, 0)
                val type = String(headerBuf, 4, 4, Charsets.US_ASCII)
                var boxSize = shortSize
                var header = 8L
                if (shortSize == 1L) {
                    if (readHeader < 16) break
                    boxSize = uint64(headerBuf, 8)
                    header = 16L
                } else if (shortSize == 0L) {
                    if (type !in detailTypes && offset < actualSize / 2L) break
                    boxSize = actualSize - offset
                }
                if (boxSize < header || offset + boxSize > actualSize) {
                    if (type == "mdat") {
                        mdatShort = true
                        if (mdatOffset < 0L) mdatOffset = offset
                    }
                    if (type in detailTypes) {
                        boxes += Mp4Box(type, offset, boxSize)
                    }
                    break
                }
                if (type in detailTypes) {
                    boxes += Mp4Box(type, offset, boxSize)
                }
                if (type == "mdat" && mdatOffset < 0L) mdatOffset = offset
                if (type == "moov" && moovOffset < 0L) {
                    moovOffset = offset
                    afterMoovOffset = offset + boxSize
                }
                if (type == "moof") hasMoof = true
                offset += boxSize
            }

            if ((moovOffset < 0L && !hasMoof) || mdatOffset < 0L) {
                val resynced = resyncMp4Atoms(raf, actualSize, offset)
                resynced.forEach { box ->
                    if (boxes.none { it.type == box.type && it.offset == box.offset }) {
                        boxes += box
                    }
                    if (box.type == "mdat" && mdatOffset < 0L) mdatOffset = box.offset
                    if (box.type == "moov" && moovOffset < 0L) moovOffset = box.offset
                    if (box.type == "moof") hasMoof = true
                }
            }

            if (actualSize >= 512L * 1024L) {
                val density = probeMediaPayloadDensity(raf, actualSize, afterMoovOffset)
                sparseZeroed = density.first
                nonZeroMediaData = density.second
            }
        }
        return Mp4Scan(
            boxes = boxes,
            hasMoov = moovOffset >= 0L,
            hasMdat = boxes.any { it.type == "mdat" } || mdatOffset >= 0L,
            fragmented = hasMoof,
            mdatShort = mdatShort,
            moovAfterMdat = moovOffset > mdatOffset && mdatOffset >= 0L,
            sparseZeroed = sparseZeroed,
            nonZeroMediaData = nonZeroMediaData,
        )
    }

    private fun resyncMp4Atoms(raf: RandomAccessFile, actualSize: Long, stopOffset: Long): List<Mp4Box> {
        val found = mutableListOf<Mp4Box>()
        val windows = buildList {
            if (stopOffset in 0L until actualSize) {
                add(stopOffset to minOf(actualSize, stopOffset + 2L * 1024L * 1024L))
            }
            if (actualSize > 4L * 1024L * 1024L) {
                val midStart = (actualSize / 2L - 256L * 1024L).coerceAtLeast(0L)
                add(midStart to minOf(actualSize, midStart + 512L * 1024L))
            }
            val tailStart = (actualSize - 2L * 1024L * 1024L).coerceAtLeast(0L)
            add(tailStart to actualSize)
        }
        val targets = listOf("mdat", "moov", "moof").map { it to it.toByteArray(Charsets.US_ASCII) }
        val buf = ByteArray(256 * 1024)
        for ((wStart, wEnd) in windows) {
            if (wEnd - wStart < 8L) continue
            var pos = wStart
            while (pos < wEnd) {
                val toRead = minOf(buf.size.toLong(), wEnd - pos).toInt()
                raf.seek(pos)
                val read = raf.read(buf, 0, toRead)
                if (read < 8) break
                for ((name, sig) in targets) {
                    if (found.any { it.type == name }) continue
                    val idx = indexOf(buf, sig, limit = read)
                    if (idx >= 4) {
                        val hitOffset = pos + idx - 4L
                        val declared = uint32(buf, idx - 4)
                        val plausible = when (name) {
                            "mdat" -> declared == 0L || declared == 1L || (declared >= 8L && hitOffset + 16L <= actualSize)
                            else -> declared in 8L..(64L * 1024L * 1024L) && hitOffset + declared <= actualSize
                        }
                        if (plausible) {
                            val effectiveSize = if (declared == 0L) actualSize - hitOffset else declared
                            found += Mp4Box(name, hitOffset, effectiveSize)
                        }
                    }
                }
                if (found.any { it.type == "mdat" } && (found.any { it.type == "moov" } || found.any { it.type == "moof" })) {
                    return found
                }
                pos += (read - 16).coerceAtLeast(1)
            }
        }
        return found
    }

    private fun probeMediaPayloadDensity(
        raf: RandomAccessFile,
        actualSize: Long,
        afterMoovOffset: Long,
    ): Pair<Boolean, Boolean> {
        val windowSize = 4096
        val buf = ByteArray(windowSize)
        fun isWindowAllZero(offset: Long): Boolean {
            if (offset < 0L || offset + windowSize > actualSize) return false
            raf.seek(offset)
            val read = raf.read(buf, 0, windowSize)
            if (read <= 0) return false
            for (i in 0 until read) {
                if (buf[i].toInt() != 0) return false
            }
            return true
        }

        val sampleCount = 12
        var zeroWindows = 0
        for (i in 0 until sampleCount) {
            val pct = (i + 1).toDouble() / (sampleCount + 1)
            val off = (actualSize * pct).toLong().coerceIn(0L, actualSize - windowSize)
            if (isWindowAllZero(off)) zeroWindows++
        }
        val afterMoovZeroed = if (afterMoovOffset in 1L..(actualSize - windowSize)) {
            isWindowAllZero(afterMoovOffset)
        } else false
        val sparseZeroed = zeroWindows >= 3 || (afterMoovZeroed && zeroWindows >= 2)
        val nonZeroMediaData = !sparseZeroed && zeroWindows == 0
        return sparseZeroed to nonZeroMediaData
    }

    private fun scanMp4Boxes(head: ByteArray, tail: ByteArray, actualSize: Long): Mp4Scan {
        val boxes = mutableListOf<Mp4Box>()
        var offset = 0L
        var mdatOffset = -1L
        var moovOffset = -1L
        var mdatShort = false
        while (offset + 8L <= head.size && offset < actualSize) {
            val at = offset.toInt()
            val shortSize = uint32(head, at)
            val type = String(head, at + 4, 4, Charsets.US_ASCII)
            var boxSize = shortSize
            var header = 8L
            if (shortSize == 1L) {
                if (at + 16 > head.size) break
                boxSize = uint64(head, at + 8)
                header = 16L
            } else if (shortSize == 0L) {
                boxSize = actualSize - offset
            }
            if (boxSize < header || offset + boxSize > actualSize) {
                if (type == "mdat") mdatShort = true
                if (type in setOf("ftyp", "moov", "mdat", "moof", "free")) boxes += Mp4Box(type, offset, boxSize)
                break
            }
            if (type in setOf("ftyp", "moov", "mdat", "moof", "free")) boxes += Mp4Box(type, offset, boxSize)
            if (type == "mdat") mdatOffset = offset
            if (type == "moov") moovOffset = offset
            offset += boxSize
        }
        if (moovOffset < 0L) {
            val index = findTypeInTail(tail, "moov")
            if (index >= 4) {
                moovOffset = (actualSize - tail.size + index - 4).coerceAtLeast(0L)
                boxes += Mp4Box("moov", moovOffset, uint32(tail, index - 4))
            }
        }
        val tailMdat = findTypeInTail(tail, "mdat")
        if (tailMdat >= 4) {
            val declared = uint32(tail, tailMdat - 4)
            val tailOffset = actualSize - tail.size + tailMdat - 4
            if (declared > actualSize - tailOffset) mdatShort = true
        }
        return Mp4Scan(
            boxes = boxes,
            hasMoov = moovOffset >= 0L,
            hasMdat = boxes.any { it.type == "mdat" } || mdatOffset >= 0L,
            fragmented = boxes.any { it.type == "moof" } || findTypeInTail(tail, "moof") >= 0,
            mdatShort = mdatShort,
            moovAfterMdat = moovOffset > mdatOffset && mdatOffset >= 0L,
        )
    }

    private data class MkvScan(val details: List<String>, val segmentFound: Boolean, val hasCues: Boolean, val hasSeekHead: Boolean, val declaredEnd: Long?)

    private fun scanMkv(head: ByteArray, tail: ByteArray, actualSize: Long): MkvScan {
        val segmentId = byteArrayOf(0x18, 0x53, 0x80.toByte(), 0x67)
        val segmentAt = indexOf(head, segmentId)
        val details = mutableListOf("EBML header detected")
        var declaredEnd: Long? = null
        if (segmentAt >= 0) {
            val sizeAt = segmentAt + 4
            if (sizeAt < head.size) {
                val vintLength = leadingVintLength(head[sizeAt])
                if (vintLength > 0 && sizeAt + vintLength <= head.size) {
                    val segmentLength = readVint(head, sizeAt, vintLength)
                    if (segmentLength != null) {
                        declaredEnd = sizeAt.toLong() + vintLength + segmentLength
                        details += "Segment declared end=$declaredEnd actual=$actualSize"
                    } else {
                        details += "Segment size is unknown"
                    }
                }
            }
        }
        val joined = head + tail
        val hasCues = indexOf(joined, byteArrayOf(0x1C, 0x53, 0xBB.toByte(), 0x6B)) >= 0
        val hasSeekHead = indexOf(joined, byteArrayOf(0x11, 0x4D, 0x9B.toByte(), 0x74)) >= 0
        return MkvScan(details, segmentAt >= 0, hasCues, hasSeekHead, declaredEnd)
    }

    private data class Sample(val head: ByteArray, val tail: ByteArray, val size: Long)

    private fun sampleFile(file: File): Sample {
        if (!file.isFile || !file.canRead()) return Sample(ByteArray(0), ByteArray(0), 0L)
        RandomAccessFile(file, "r").use { raf ->
            val length = raf.length()
            val head = ByteArray(minOf(HEAD_BYTES.toLong(), length).toInt())
            raf.readFully(head)
            val tailLength = minOf(TAIL_BYTES.toLong(), length).toInt()
            val tail = ByteArray(tailLength)
            raf.seek((length - tailLength).coerceAtLeast(0L))
            raf.readFully(tail)
            return Sample(head, tail, length)
        }
    }

    private fun sampleUri(context: Context, uri: Uri): Sample {
        val descriptorSize = context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
            ?.takeIf { it > 0L }
        val queriedSize = context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            val sizeColumn = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (sizeColumn >= 0 && cursor.moveToFirst()) cursor.getLong(sizeColumn).takeIf { it > 0L } else null
        }
        val size = descriptorSize ?: queriedSize ?: 0L
        val head = context.contentResolver.openInputStream(uri)?.use {
            it.readUpTo(minOf(HEAD_BYTES.toLong(), size.takeIf { value -> value > 0 } ?: HEAD_BYTES.toLong()).toInt())
        } ?: ByteArray(0)
        val tailSize = minOf(TAIL_BYTES.toLong(), size).toInt()
        val tail = if (size > head.size) {
            context.contentResolver.openInputStream(uri)?.use { input ->
                input.skipFully((size - tailSize).coerceAtLeast(0L))
                input.readUpTo(tailSize)
            } ?: head
        } else head
        return Sample(head, tail, size.takeIf { it > 0 } ?: head.size.toLong())
    }

    private data class Metadata(val videoCodec: String?, val audioCodec: String?, val durationMs: Long?)

    private fun readMetadata(context: Context, file: File?, uri: Uri?): Metadata {
        var duration: Long? = null
        val retriever = MediaMetadataRetriever()
        try {
            if (file != null) retriever.setDataSource(file.absolutePath) else if (uri != null) retriever.setDataSource(context, uri)
            duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
        } catch (_: Exception) {
            Unit
        } finally {
            runCatching { retriever.release() }
        }
        var video: String? = null
        var audio: String? = null
        val extractor = MediaExtractor()
        try {
            if (file != null) extractor.setDataSource(file.absolutePath) else if (uri != null) extractor.setDataSource(context, uri, null)
            for (index in 0 until extractor.trackCount) {
                val mime = extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME).orEmpty()
                when {
                    mime.startsWith("video/") && video == null -> video = mime
                    mime.startsWith("audio/") && audio == null -> audio = mime
                }
            }
        } catch (_: Exception) {
            Unit
        } finally {
            runCatching { extractor.release() }
        }
        return Metadata(video, audio, duration)
    }

    private fun percentMissing(size: Long, expected: Long): String =
        if (expected <= 0L) "0" else String.format(Locale.US, "%.1f", (expected - size).coerceAtLeast(0L) * 100.0 / expected)

    private fun uint32(bytes: ByteArray, offset: Int): Long =
        ((bytes[offset].toLong() and 0xff) shl 24) or
            ((bytes[offset + 1].toLong() and 0xff) shl 16) or
            ((bytes[offset + 2].toLong() and 0xff) shl 8) or
            (bytes[offset + 3].toLong() and 0xff)

    private fun uint64(bytes: ByteArray, offset: Int): Long =
        (uint32(bytes, offset) shl 32) or uint32(bytes, offset + 4)

    private fun findTypeInTail(bytes: ByteArray, type: String): Int = indexOf(bytes, type.toByteArray(Charsets.US_ASCII))

    private fun indexOf(bytes: ByteArray, pattern: ByteArray, limit: Int = bytes.size): Int {
        val effectiveLen = minOf(limit, bytes.size)
        if (pattern.isEmpty() || effectiveLen < pattern.size) return -1
        for (start in 0..effectiveLen - pattern.size) {
            var match = true
            for (i in pattern.indices) if (bytes[start + i] != pattern[i]) { match = false; break }
            if (match) return start
        }
        return -1
    }

    private fun leadingVintLength(first: Byte): Int {
        val value = first.toInt() and 0xff
        for (bit in 7 downTo 0) if (value and (1 shl bit) != 0) return 8 - bit
        return 0
    }

    private fun readVint(bytes: ByteArray, offset: Int, length: Int): Long? {
        if (length !in 1..8 || offset + length > bytes.size) return null
        var value = (bytes[offset].toInt() and 0xff) and (0xff ushr length)
        for (index in 1 until length) value = (value shl 8) or (bytes[offset + index].toInt() and 0xff)
        return value.toLong()
    }

    private fun InputStream.readUpTo(maxBytes: Int): ByteArray {
        val output = ByteArray(maxBytes)
        var count = 0
        while (count < maxBytes) {
            val read = read(output, count, maxBytes - count)
            if (read <= 0) break
            count += read
        }
        return output.copyOf(count)
    }

    private fun InputStream.skipFully(bytes: Long) {
        var remaining = bytes
        while (remaining > 0L) {
            val skipped = skip(remaining)
            if (skipped > 0L) remaining -= skipped else if (read() == -1) break else remaining--
        }
    }
}
