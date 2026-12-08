# STAGE 9 - (1) AUTO-PICK FOR PLAYBACK = FAST START, (2) DOWNLOAD FORMAT + OFFLINE PLAY + AZNUDE VIDEO DOWNLOAD, (3) DEFAULT IPTV PLAYLISTS

Project: android-native (Kotlin, Compose, Media3 + LibVLC, Room), package com.sakib.mymoviehouse.
Rules: label every item DONE-AND-TESTED / WRITTEN-NOT-COMPILED / PARTIAL / NOT DONE with file:function. Nothing is compiled unless CI ran, so never write "verified" or "100% complete". If an edit fails, say so; never write "conceptually added". Never print tokenized URLs (host only in logs). Do not remove features. If something exists say "already exists at file:function" and extend it. Prefer NEW small files and 2-3 line edits in big files. Do NOT weaken or delete tests to make them pass. Do only this stage, then report and STOP.
NAME RULE: never put the developer's personal name or handles anywhere (UI, README, comments, logs, commits, reports). Do not rename the package.

PHONE EVIDENCE (from the user, latest build):
 E1. Downloads screen: three AzNude clips ("Love & Death - Clip 1/2/3", 1080P, English, source "AzNude Video") show "Preparing download..." and "Failed: Source returned an HTML webpage instead of a media file." AzNude images download fine as images; AzNude videos do not download at all.
 E2. An offline-play screen for a finished download "The Magicians_S1E1_1080P.mp4" shows "Error: Can't play video - Source error", time 00:00 / 00:00, buttons Exit / Play next video. Downloaded videos do not play offline anywhere. The user cannot tell what file format the app actually saves.
 E3. Streaming the AzNude item "Love & Death Elizabeth Olsen" in the player: header says "Direct Stream - HD - LibVLC HW", time 00:00 / 00:00, "Sources (0)", nothing plays.
 E4. Series downloads are fine: when the user changes the source of one episode, the other episodes automatically follow the same source/family. Keep this behaviour exactly.
 E5. Play Now (auto-pick for playback) picks the BIGGEST file, not the one that starts streaming fast.

======================================================================
PART 1 - PLAY NOW / AUTO-PICK MUST PICK THE FASTEST-TO-START SOURCE, NOT THE BIGGEST
======================================================================
Find (file:function) where Play Now / auto-select chooses a source (Settings > Player "Highest / Balanced / Data saver" and any "highest quality" ranking) and report why it prefers size (quote the sort/score lines).
Required behaviour:
 1. Default mode "Fast start" (new default): choose the top source of the Smart order from Stage 6 (ResourceRanker tiers: direct link, FTP/BDIX or low measured latency, preferred quality 1080p, sane size 0.7-2.5 GB, healthy). Size is only a tie-breaker inside a tier and files above the efficient window are NOT preferred. If Stage 6 does not exist yet in the tree, implement a small pure function FastStartPicker with the same idea and say so.
 2. Keep "Highest quality" and "Data saver" as options, but "Highest" must mean best quality first, then fastest start, never "largest file".
 3. Measure, do not guess: probe the top 6 candidates in parallel (HEAD, fallback Range 0-0, 3 s timeout, same headers/proxyHeaders and network as playback), pick the best by (not dead) -> (quality ok) -> lowest time-to-first-byte. Cache results per host for 10 minutes. Probe result doubles as the verification (no second health check).
 4. Learn: record time-to-first-frame per host after each playback and prefer hosts with a good median next time.
 5. If the chosen source does not start playing within 8 s (existing buffering watchdog may be 20 s: shorten it for the first start only) or errors, auto-switch to the next best and show "Switched to <host>". Max 3 switches.
 6. Never auto-pick a source that is embed/HLS-unplayable/dead. Log under STREAMS: chosen host, tier, latency, reason code (no URLs).
Tests (pure JVM): a 3 GB 1080p on a slow host loses to a 1.2 GB 1080p on a fast host; "Highest" picks best quality, then fastest, not the largest; dead source never picked; unknown-latency source ranks below a measured-fast one.

======================================================================
PART 2 - DOWNLOAD FORMAT, VALID FILES, OFFLINE PLAYBACK, AZNUDE VIDEO DOWNLOAD
======================================================================
2A. ROOT CAUSE for E1/E3 (report with file:line, CONFIRMED / RULED OUT):
   - The AzNude video item carries the PAGE or EMBED URL (HTML) instead of the media URL, and both the downloader and the player (E3: "Sources (0)", "Direct Stream" label) treat it as a direct stream. Find how AzNude playback resolves the real video file today (e.g. DetailViewModel.resolveAndPlayAzNudeClip / DirectSiteScrapers / extractor) and why the download path does not use the same resolver.
   - Is the label "Direct Stream" set before resolution? It must only be shown for a resolved media URL.
   Fix: before enqueue, run the SAME resolver as playback to get the final media URL (mp4/webm/mkv or HLS) plus required headers (Referer, User-Agent, cookies if the player needs them) and store those headers on the download. If resolution fails, show a visible reason ("Could not find the video file on this page") and no FAILED-after-Preparing loop. Detect HTML early: HEAD/Range 0-1023, content-type text/html or first bytes "<!doctype"/"<html" -> do not start; treat as "needs resolving", try the resolver once, else fail with the reason.
   HLS/DASH result: if the resolver returns an .m3u8, either download its segments in order and write one .ts file (state this honestly; playable by Media3/LibVLC) or mark "Streaming only - not downloadable" with the reason. Say which one you implemented. Direct mp4/webm/mkv uses the normal segmented engine.
   AzNude images keep working (do not touch). Batch/multi-select clips (Stage 3) use the same resolver.
2B. WHICH FORMAT IS SAVED (user cannot tell): 
   - Name the file with the real extension from the detected container, not always ".mp4": detect from magic bytes after the first 512 bytes (mp4/mov "ftyp", mkv/webm 1A45DFA3, ts 0x47 sync pattern, avi "RIFF....AVI", flv "FLV", ogg "OggS", jpg/png/webp/gif for images). If the extension in the name disagrees with the real container, rename on completion.
   - On the Downloads item show a small format chip: "MP4 / MKV / TS / WEBM / JPG..." + size + (when known) resolution and codec. Add an item "File info" action: container, duration, resolution, video/audio codec, size, expected vs actual size, save path, source host, Valid yes/no with reason. Use MediaMetadataRetriever / MediaExtractor (no new dependency).
2C. VALIDATE ON COMPLETION (no more fake "Completed"):
   - Before marking COMPLETED: actual size == Content-Length (when known), first bytes are a known media signature, NOT HTML/JSON/text, and MediaMetadataRetriever (or MediaExtractor) reports duration > 0 for video. If not valid: delete the bad file, mark FAILED with the reason ("Downloaded file is a web page, not a video" / "Truncated: 41 MB of 1.2 GB" / "Unsupported or corrupt container") and show Retry.
   - Add a button on the Downloads screen "Verify downloads" that checks all items currently in Completed (the user has 22, some may be fake files from before this fix), marks invalid ones FAILED with the reason, and reports "N checked, M invalid". Do not delete user files silently: ask before deleting invalid ones ("Delete M invalid files?").
2D. OFFLINE PLAYBACK ("Can't play video / Source error", E2):
   - Find which screen/player opens a completed download (it looks like a different, simpler player than the main one) and how it passes the file (File path, file:// Uri, FileProvider content Uri, SAF Uri). Report the path/Uri form and the exact lines.
   - Check and report CONFIRMED / RULED OUT: (a) the file is not a valid video (HTML/truncated/zero length: duration 00:00 suggests this), (b) wrong or missing extension / container Media3 cannot detect (.mp4 name on an MKV/TS file), (c) a raw path inside Android/data/<pkg>/files passed where a content Uri is needed or the reverse, (d) the file is still the ".part" file or was renamed before the last segment finished, (e) engine mismatch (Media3 cannot play the codec but LibVLC can).
   - Fix: open offline files in the SAME unified player as streaming (one player, same controls), with automatic engine fallback: try Media3, on Source error retry once with LibVLC (and the reverse), and only then show the error. The error text must be specific ("File is not a valid video", "Unsupported codec"), never just "Source error". Log under tag PLAYER (engine, container, size, result).
   - After Part 2C an invalid file never reaches the player as a "Completed" item.
2E. SAME-SOURCE FOLLOWING (E4): keep the existing series behaviour untouched ("already exists at file:function"). For AzNude multi-clip batches reuse it: when the user changes the source/host of one clip, the remaining clips that have a matching source (same host/family/quality) switch to it automatically; clips without a match keep their own and are marked "different source". Do not change the series code path unless needed.
Tests (pure JVM): container detector from byte arrays (mp4, mkv, ts, html, truncated, zero-length); completion validator decision (size mismatch, html, ok); extension-vs-container rename decision; HTML sniff stops the download before starting; resolver result mapping (page URL -> media URL + headers; failure -> visible reason); HLS decision (segments->ts or streaming-only); "follow the changed source" selection for clips.

======================================================================
PART 3 - TWO DEFAULT IPTV PLAYLISTS IN LIVE TV
======================================================================
Add these two M3U playlists as built-in defaults (public URLs, no token, fine to ship in code as constants in one object, e.g. DefaultIptvPlaylists):
   1. https://iptvmate.net/files/xxx.m3u   (the user gave this exact text; use it literally. If it turns out to be a placeholder the user will replace it.)
   2. https://raw.githubusercontent.com/sacuar/MyIPTV/main/Play1.m3u
Find the existing IPTV code first (LocalSourcesStore.getIptvPlaylists, HomeRepository.fetchIptvPlaylists/addIptvPlaylist/removeIptvPlaylist/toggleIptvPlaylist/refreshIptvChannels, Live TV screen) and extend it ("already exists at file:function").
 - Seed them on first run and on app update if missing, with builtin=true, enabled=true. The user can disable them (toggle) but "Remove" on a built-in only disables it (never deletes it by accident) and a "Restore defaults" action brings them back. Seeding must never duplicate or overwrite the user's own playlists.
 - The "xxx" playlist is adult content by its name: mark it adult=true so its channels appear ONLY in the Adult (18+) section behind the existing one-time age confirmation (adult_age_confirmed) and never in the normal Live TV list. Do not classify other playlists by title words. If the user wants it in normal Live TV he can unmark it in the playlist settings (add a per-playlist "18+" switch if none exists).
 - Loading must not freeze the UI: fetch and parse M3U on a background dispatcher, stream-parse line by line (playlists can have tens of thousands of channels), cap memory, show channels as soon as the first batch is parsed, group by group-title, search box, paging/lazy list. Cache the parsed result (stale-while-revalidate; reuse HttpCacheRepository if present) with a 6 h refresh and pull-to-refresh; a failed refresh keeps the old list and shows a small "using saved list" note, never an empty screen.
 - Per-playlist error (HTTP error, not an M3U, empty) shows a visible reason + Retry on that playlist only; the other playlist keeps working.
 - Play channels with the unified player (Part 2D fallback applies: Media3 then LibVLC), pass #EXTVLCOPT/ headers (user-agent, referer) from the M3U when present.
 - Log under tag LIVETV: playlist host, status, parsed count, ms (no full URLs).
Tests (pure JVM): M3U parser (attributes tvg-name/tvg-logo/group-title, #EXTVLCOPT headers, empty/garbage file, 50k lines speed sanity), seeding does not duplicate, built-in remove = disable, adult flag keeps channels out of the normal list.

======================================================================
REPORT (once, at the end)
======================================================================
Per part: root causes (E1-E5) CONFIRMED / RULED OUT with file:line; per item honest label, file:function; changed files (1 line each); PARTIAL / NOT DONE with the real reason. Phone test steps:
 1. Open a movie with several sources, tap Play Now: it picks a fast-starting 1080p source of normal size (not the biggest) and starts within a few seconds; the log shows host + latency.
 2. AzNude: download "Love & Death - Clip 1": it resolves, downloads, shows a format chip (MP4/TS...), completes, and plays offline in the main player. A page that is not a video shows the visible reason instead of "Preparing" forever.
 3. Downloads > "Verify downloads": invalid "Completed" files are listed with reasons; deleting needs my confirmation. "The Magicians S1E1 1080P" either plays (engine fallback) or says exactly why it cannot.
 4. File info on any finished download shows container, duration, codec, expected vs actual size.
 5. Series: change the source of one episode, the rest follow (unchanged).
 6. Live TV: the playlist 2 channels load progressively; the "xxx" playlist is not in the normal list and appears only in the Adult section after age confirmation; disabling a default works; Restore defaults brings it back.
Logcat: adb logcat -c ; adb logcat -d -s DL:D STREAMS:D PLAYER:D LIVETV:D > log.txt
Then: "STOP - waiting for next".
