# STAGE 6 - RESOURCE LIST ORDER (fast first), INSTANT PLAY, DOWNLOAD BUTTON EVERYWHERE, VIVID BLACK-SCREEN FIX

Project: android-native (Kotlin, Compose, Media3 + LibVLC), package com.sakib.mymoviehouse.
Rules: label every item DONE-AND-TESTED / WRITTEN-NOT-COMPILED / PARTIAL / NOT DONE with file:function. Nothing is compiled unless CI ran, so never write "verified" or "100% complete". If an edit fails, say so; never write "conceptually added". Never print tokenized URLs (host only in logs). Do not remove features. If something already exists say "already exists at file:function" and extend it. Prefer NEW small files and 2-3 line edits in big files (large exact-match edits have failed before). Do ONLY this stage, then report and STOP.
NAME RULE (applies to everything you write or change): never put the developer's/user's personal name or handles (for example "Sakib", "Sakibur", "Rahman", "sakiburrahman...") anywhere: not in app UI strings, notifications, about texts, README, LICENSE/NOTICE headers, code comments, file headers, test names, log messages, commit messages, release notes, CI files, examples or reports. Use neutral wording ("the app", "the developer"). The ONLY allowed place is the About / Credits card at the bottom of Settings (Stage 7) and its constants (AppLinks, strings.xml entries used only by that card). Do NOT rename the existing package/application id (com.sakib.mymoviehouse) or any existing identifier, and do NOT delete existing occurrences unless I ask; instead list them (file:line) in your report under "Existing name occurrences". Third-party license credits (for example Apache-2.0 notices) are not my name and stay.

======================================================================
PART 1 - "SMART ORDER" OF THE RESOURCE LIST (the list shown before the player starts)
======================================================================
Goal in the user's words: before playing, the resources list must show first the sources that are 1080p, small in size, low latency, and play the moment I tap them with no extra "ensure/verification" wait. FTP / BDIX servers come first. After those, show the sources with good quality and a sane size (above 700 MB) first.

LOGIC (implement as a pure, unit-testable function, e.g. download/ or data/remote/ResourceRanker.kt; no Android types):
Input per source: quality (parsed from real resolution in name/bingeGroup, not a title word alone), size bytes (videoSizeBytes() / name parse / unknown), host + type (FTP, BDIX/LAN/user-marked BDIX host, direct http(s), debrid/direct CDN, embed, HLS, torrent), addon order, measured latency (TTFB ms, nullable), health (ok / dead / unknown), language match, source family (BluRay > WEB-DL > WEBRip), dirty flags (CAM/TS/SCR/sample/hardcoded subs).
Tiers (a source goes into the FIRST tier it fits; inside a tier sort by the tier score):
 T1 INSTANT: direct playable link (no extraction step) AND (FTP or BDIX/LAN/user-marked-BDIX host OR measured TTFB <= 600 ms) AND quality = user's preferred quality (default 1080p) AND size within the efficient window (default 700 MB - 2.5 GB for a movie, 700 MB - 1.5 GB per episode; editable) AND not dirty AND health not dead. Score: FTP/BDIX first, then lower latency, then size closest to the middle of the window, then family.
 T2 GOOD AND COMPACT: direct link, good quality (preferred quality, else the next lower), size >= 700 MB (tiny files below 700 MB are usually poor encodes, so they are NOT promoted) and not huge, latency unknown or fine. Score: family, size closeness, latency, addon order.
 T3 OTHER DIRECT: remaining direct links (very small, very large, other qualities), by quality desc then latency.
 T4 NEEDS EXTRACTION / UNKNOWN: links that need a resolver step, health unknown.
 T5 POOR BUT WORKING: dirty sources that do play (CAM/TS/SCR/sample/hardcoded subs), very low quality: visible at the very bottom with a one-line reason.
 HIDDEN (never shown as rows): every source that will NOT work. See "HIDE NON-WORKING SOURCES" below. A source is either shown (it should play) or hidden (it will error).
User control: a chip row above the list "Smart | Fastest | Best quality | Smallest | Biggest" (Smart is the default and remembered in PrefsStore) and a setting "Prefer FTP/BDIX first" (default ON). Language filter (Hindi/English/Both) stays and is applied before tiers.
Row badges: FTP / BDIX / Direct, quality (real), size, latency "42 ms", family (WEB-DL), and a small "Instant" mark on T1.

HIDE NON-WORKING SOURCES (new rule from the user: sources that will give an error must not be shown at all)
Setting Settings > Player > "Hide non-working sources", default ON.
A source is HIDDEN when ANY of these is true (decided by the ranker + probe, pure function HideRules.isHidden(source, probeResult, capabilities) so it is testable):
 H1. Probe says dead: connection refused / DNS failure / TLS failure / timeout on BOTH attempts, or HTTP 404/410, or HTTP 5xx twice, or HTTP 401/403 that stays after retrying WITH the addon's proxyHeaders/referer/user-agent.
 H2. Soft-404: the response is text/html (or JSON) for a link that should be video, or content-length is 0 or < 1 MB, or the first bytes are not a video container/playlist signature when a Range 0-0/0-1023 read is possible.
 H3. Not supported by this app: torrent/magnet-only when no torrent engine is installed; HLS/DASH that the player cannot open (unsupported codec or DRM); embed pages that cannot be loaded in the in-app player; streams flagged notWebReady that need an external app.
 H4. Wrong network: a LAN/BDIX/private-IP host that fails on the current network (for example BDIX while on mobile data) - hidden for now and re-checked when the network changes.
 H5. Runtime failure: a source that failed to start playback in this session is removed from the list (animated) and the player auto-switches to the next best one ("Switched to <host>"); it stays hidden for 10 minutes.
FALSE-NEGATIVE PROTECTION (very important, otherwise good sources vanish):
 - The probe must send exactly what playback sends: behaviorHints.proxyHeaders, referer, user-agent, cookies if any, and must use the right network (Wi-Fi for BDIX/LAN).
 - HEAD refused (405/403/501) is NOT dead: retry with Range: bytes=0-0 before deciding. One slow response is not dead: needs two failures.
 - A source whose probe has not finished or was skipped (metered, beyond top 12) is UNKNOWN, and unknown is SHOWN (ranked in T4), never hidden.
 - Hidden sources are re-checked on pull-to-refresh and on network change; if a re-check succeeds the source returns.
 - Keep a one-line footer under the list "N hidden (dead or unsupported) - Show" ONLY so I can recover from a wrong hide; tapping it lists them greyed with the reason. If the setting is OFF the old behaviour (show everything with reasons) applies. If EVERY source would be hidden, do not show an empty screen: show "No working source found" with Retry, Show hidden, and Check addons.
 - Log under STREAMS: per source host + hide reason code (H1..H5), never full URLs.

LATENCY PROBE (so "low latency" is measured, not guessed):
 - After the list is first shown (ordered from static info only, so the screen is instant), probe the top 12 candidates in parallel (max 6 at once): HEAD, fallback to Range: bytes=0-0 if HEAD is refused; timeout 3 s; record TTFB, status, Accept-Ranges, content-length (also gives a size when the addon gave none).
 - Cache results per host+path-hash for 10 minutes (reuse the existing http_cache/HttpCacheRepository or an in-memory map; no tokenized URL in plain text, use SHA-256 keys). Keep a per-host score (recent success rate + median TTFB) so known-fast hosts rise and failing hosts are demoted next time.
 - Do not probe on metered data if "Wi-Fi only prefetch" is ON, except the top 3. Never probe torrent/embed/HLS.
 - STABLE ORDER: do NOT make rows jump while the user is looking. Apply the refined order once when probes finish or after 3 s, whichever first, with animateItem; never re-sort while the user is scrolling or touching the list; a small "Updated order" pulse is enough.
INSTANT PLAY: tapping a T1/T2 row that was probed OK in the last 5 minutes starts playback at once. The probe IS the verification, so skip the extra "verifyStreamBeforeStart"/health check for that row (keep it only for stale cached links older than 5 minutes). No extraction, no dialogs. If playback fails at start, auto-fall back to the next best row in the list and show "Switched to <host>" (do not loop more than 3 times).

======================================================================
PART 2 - DOWNLOAD BUTTON ON EVERY RESOURCE, EVERYWHERE
======================================================================
Goal: wherever a resource/source row appears, it has a Download button, and one tap starts the download (no question dialog, no extra "ensure" step).
1. Find every place that lists sources (list file:function): the Resources box on the details screen (ResourceStreamsBox.kt), per-episode sources after tapping an episode, the player's right-side "Servers" drawer, the episode sheet, any other. Replace the per-place copies with ONE shared composable ResourceRow (NEW small file) used by all of them: title/badges on the left, Download icon button on the right, tap on the row = play.
2. Tap Download = enqueue immediately through the existing DownloadManager path for a specific source (the same path as the single-episode source-row download that already works), using the save location from Stage 2 if it exists, else the current folder. Show a snackbar "Download started - Open Downloads". It must also work for series (S{s}E{e} in the file name) and movies.
3. State of the button: idle / queued / downloading % / done (tap = open) / failed (tap = retry). Rows that play but cannot be downloaded (embed pages, HLS that plays) show the button disabled with the reason on tap ("Streaming only - not downloadable"). Hidden (non-working) sources have no row, so no button.
4. No silent failure: every failure shows a visible reason.
5. The size-range / quality dialog (batch) is NOT used for a tap on a specific source row.

======================================================================
PART 3 - PLAYER: "VIVID" MODE MAKES THE SCREEN BLACK (Normal is fine)
======================================================================
Symptom: switching the picture mode to Vivid turns the video black; going back to Normal fixes it. This must be found by reading code, not guessed.
1. Find how Vivid is implemented (file:function): Media3 video effects (ExoPlayer.setVideoEffects / OpenGL ColorMatrix / RgbMatrix), a Compose/GL overlay, SurfaceView colorFilter, LibVLC filter/adjust, or window brightness. Report the pipeline and the exact lines.
2. Check the usual causes and report CONFIRMED / RULED OUT with file:line:
   a. setVideoEffects (Media3 effects) used together with a SurfaceView or with hardware-decoder surface output that the effect chain cannot process, or effects set while the player is already playing without re-preparing -> black output.
   b. Effect applied before the first frame / before a Surface exists, or set on the wrong player (the LibVLC player vs the Media3 player).
   c. An invalid matrix (contrast/saturation values out of range, NaN, alpha 0) or a brightness of 0.
   d. HDR/10-bit/Dolby Vision or 4K source on a device that cannot run the effect; or a secure/DRM surface.
   e. The mode change recreates the player/surface and the new surface is never attached.
3. Fix the confirmed cause. Required safety net regardless of cause: after enabling any picture mode, if no new frame is rendered within 2 s (use onRenderedFirstFrame / video size / position advancing, whichever the engine offers), AUTOMATICALLY revert to Normal and show "Vivid not supported on this video/device". Clamp all effect values to safe ranges. Apply effects only after the first frame. Never apply the effect chain to unsupported sources. Log under tag PLAYER (mode, engine, result).
4. If Vivid can be done safely with simple per-frame color math on a TextureView or with Media3 RgbMatrix on a supported path, implement it that way and say which; if the engine cannot support it for some streams, disable the Vivid option for those streams with the reason.

======================================================================
PART 4 - EXTRA IMPROVEMENTS THE ASSISTANT ADDS (do them, small and safe)
======================================================================
1. Remember per host: "last played OK" and "failed" so the next episode of the same series puts the same working host first.
2. Next-episode behaviour: when playing S1E3 from host H, for S1E4 prefer a source from the same host/family/quality/size band ("same as last time" chip).
3. A dead/slow source gets a "Report slow" long-press that demotes the host for 1 hour.
4. A small "Why this order?" info icon on the list that explains the tiers in one short sheet.
5. All thresholds (preferred quality, 700 MB floor, window max, 600 ms latency, prefer FTP/BDIX) in Settings > Player > "Source order", with Reset to defaults.

======================================================================
TESTS (pure JVM)
======================================================================
ResourceRankerTest: T1 beats T2 beats T3; BDIX/FTP 1080p 1.2 GB 80 ms is ahead of a CDN 1080p 1.5 GB 700 ms; 1080p 400 MB is NOT promoted to T1/T2 (below the 700 MB floor); huge 9 GB 1080p lands in T3; CAM/TS/hardcoded-sub sources that do play stay visible at the very bottom with a reason; dead (H1), soft-404 (H2), unsupported torrent/HLS/embed (H3), wrong-network (H4) are hidden; HEAD 405 then Range OK is NOT hidden; one timeout is not hidden, two are; unknown (unprobed) is shown; proxyHeaders are sent in the probe; if all are hidden the screen shows the "No working source" state; a source that failed at runtime disappears and playback switches to the next; unknown latency does not outrank a measured-fast one; order stays stable (no reorder while "user is interacting"); language filter applies before tiers; the same host is preferred for the next episode; modes Fastest/Best quality/Smallest/Biggest sort correctly.
Latency-probe parser test with a fake HTTP server (HEAD ok, HEAD 405 -> Range fallback, slow, dead).
Vivid safety-net decision as a pure function (no frame within 2 s -> revert).
ResourceRow state machine test (idle/queued/downloading/done/failed/disabled-with-reason).

======================================================================
REPORT (once, at the end)
======================================================================
Per part: item, honest label, file:function, changed files (1 line each), PARTIAL/NOT DONE with the real reason. For Part 3 report the ROOT CAUSE of the black screen with file:line. Phone test steps:
1. Open a movie with FTP/BDIX + CDN sources: FTP/BDIX 1080p fast ones are first, small 400 MB ones are not on top, badges show latency; tap the first -> plays at once.
1b. Add one dead link (or turn off Wi-Fi so a BDIX host is unreachable): it does NOT appear in the list; the footer says "N hidden"; tapping it shows the reason; turning Wi-Fi back on and pulling to refresh brings it back.
2. Open a series episode, check the same, then check the Servers drawer in the player has the same order and a Download icon on each row.
3. Tap Download on a row in each place -> Downloads shows it; embed row -> disabled with reason.
4. Player: switch to Vivid -> picture is not black (or auto-reverts to Normal after 2 s with the message).
Logcat: adb logcat -c ; adb logcat -d -s STREAMS:D DL:D PLAYER:D > log.txt
Then: "STOP - waiting for next".
