# TASK: (Q1) BATCH "ALL EPISODES" DOWNLOADS ONLY ONE FILE  (Q2) SAVE LOCATION PICKER  (Q3) SIZE RANGE CHOSEN FIRST PER QUALITY

Project: android-native/ (Kotlin, Compose), package com.sakib.mymoviehouse.
Rules: label every item DONE-AND-TESTED / WRITTEN-NOT-COMPILED / PARTIAL / NOT DONE with file:function. You cannot build here; CI compiles. Never claim "verified by inspection" as done. Never print tokenized URLs (host only). Do not remove existing features; if something exists say "already exists at file:function" and extend it. No silent returns anywhere in the download path.

PHONE EVIDENCE (from the user, build after the last series-download fix):
- Downloading ONE episode from its source row works: file Dark_S1E1_4K.mp4, 1.94 GB, saved in Android/data/com.sakib.mymoviehouse/files/Movies/MMH_Downloads/.
- Selecting ALL episodes in the Batch sheet and pressing Download: only that single file exists in MMH_Downloads. The other episodes did not download (no files, user saw no useful message).
- Suspicious: the file is labelled "4K" but is only 1.94 GB. The 4K window is 2-8 GB per episode, so either the "4K" label came from the title text and not from the real resolution, or the size window was not applied. Check and report.
- The app can only save inside Android/data/<pkg>/files (app-specific folder, hidden by Android 11+ file managers). There is NO setting to choose the save location, and no way to save on the SD card.

======================================================================
Q1 - BATCH DOWNLOADS ONLY ONE EPISODE
======================================================================
Goal: find out WHY episodes 2..N are not downloaded and fix it with evidence.
1. Trace what happens after pressing Download in SeasonBatchDownloadSheet with ALL episodes ticked: DetailScreen.SeasonBatchDownloadSheet -> DetailViewModel.enqueueSeasonBatchDownloads -> BatchPlanner.plan -> DownloadManager.enqueueDownload (per item) -> Room insert -> DownloadService queue -> engine. Write the chain with file:function. Use the existing series-dl hop logs and add: "batch: selected=N planned=N skipped=N(reasons) enqueued=N" and per item "batch-item: ep=S1E2 state=queued/skipped reason=...".
2. Check these suspects one by one, CONFIRMED / RULED OUT with code evidence:
   a. Only the first "ready" episode is taken: the Download button starts only the episodes already finished loading in the sheet (the progress "Finding sources n/N") and ignores the rest; the rest are never enqueued when their fetch finishes later. REQUIRED behaviour: pressing Download with N episodes ticked must enqueue ALL ticked episodes; the ones still loading are enqueued automatically when ready (a background job that survives closing the sheet, in DownloadManager.appScope), and the ones with no source show a visible reason.
   b. Episodes 2..N produce empty source lists because their video id (meta.videos id, e.g. tt1234567:1:2) is not what the stream request uses, or the per-episode fetch timeout (8s) fires on slow addons, or concurrency 3 + retry once is too weak. Report the actual per-episode fetch result (loaded / empty / timeout / error) in the log and in the sheet row ("No source", "Timed out - Retry").
   c. The queue/service runs only ONE download and stops: DownloadService.processDownloadQueue handles the first item then calls stopSelf (or the "global parallel downloads" limit is 1 and the next items stay QUEUED and never restart). Check that after one item finishes the next QUEUED item starts, and that QUEUED items are re-read from Room when the service restarts. Show queued items in the Downloads screen with the state "Queued (position k)".
   d. Duplicate target file path or duplicate key makes enqueueDownload drop episodes 2..N silently (check reservedTargetPaths, file name pattern <Title>_S{s}E{e}_<quality>.mp4, type normalised to "series", and any UNIQUE/ignore-on-conflict in DownloadDao.insertOrUpdateDownload).
   e. BatchPlanner.plan returns only the first item because of a bug in family selection (season consistency picks one release family, then episodes not in that family are dropped instead of using "different source"). Test with fake data: 5 episodes, family covers only E1 -> plan must still contain 5 items (E2..E5 marked "different source").
   f. The size window or Strict size removes episodes without a message.
3. Fix every confirmed cause. Hard rule: after pressing Download, the user must always see a result line: "Started 8 of 10 episodes. 2 skipped: E4 no source, E7 outside size range (strict)". Put it in a snackbar AND keep a "Batch result" card on the Downloads screen until dismissed, with Retry for skipped episodes.
4. Quality label truth: show the REAL quality of the chosen file (from resolution in the name, bingeGroup, or probing), and if the name says 4K but the size is below the 4K window show "labelled 4K, only 1.9 GB - maybe not real 4K". Do not claim 4K from a title word alone. Report how the "4K" in Dark_S1E1_4K.mp4 was decided (file:function).
5. Tests (pure JVM): (i) 10 episodes ticked, 3 still loading when Download is pressed -> all 10 end up enqueued or skipped-with-reason, none lost; (ii) family covers 1 of 5 episodes -> 5 items; (iii) queue of 5 with parallel limit 2 -> items 3,4,5 start after 1,2 finish; (iv) duplicate names get distinct target paths; (v) quality label vs size sanity check.

======================================================================
Q2 - SAVE LOCATION PICKER (INTERNAL STORAGE / SD CARD / CUSTOM FOLDER)
======================================================================
User wants: choose where downloads are saved, including the SD card, in Settings > Downloads > "Save location", and optionally per download in the Batch sheet ("Save to: Phone / SD card / Folder...").

Technical rules you must follow (Android scoped storage):
- Direct File access to arbitrary paths is not allowed on Android 11+. Use these two supported mechanisms:
  A) APP-SPECIFIC VOLUMES (no permission needed): ContextCompat.getExternalFilesDirs(context, Environment.DIRECTORY_MOVIES) returns one directory per storage volume (index 0 = internal "phone storage", index 1+ = SD card/USB if present, they live under Android/data/<pkg>/files on that volume). Offer them as radio options "Phone storage (free X GB)" and "SD card (free Y GB)" using StatFs per directory. Hide the SD option when no second volume exists. Files here are deleted when the app is uninstalled; say that in a one-line note. Existing engine (File + RandomAccessFile) works unchanged here.
  B) CUSTOM FOLDER via Storage Access Framework: button "Choose folder..." -> ActivityResultContracts.OpenDocumentTree(), then contentResolver.takePersistableUriPermission(uri, READ|WRITE) and store the tree Uri in PrefsStore. This lets the user pick a public folder (Movies/, Download/, or a folder on the SD card) that survives uninstall.
- Engine integration for B (decide and justify in the report, minimal diff):
  Option 1 (preferred, safest): keep downloading with the existing segmented engine into a staging file in app-specific storage (on the volume with most free space, or the SD volume if it is the target), then on completion COPY/MOVE to the chosen SAF folder using DocumentsContract/DocumentFile.createFile + contentResolver.openOutputStream, with progress ("Saving to SD card 45%"), then delete the staging file. Check free space of BOTH staging and target before starting (need up to 2x the file size on the same volume for copy; for SAF target on another volume just 1x each). Show the state "Moving to chosen folder" in the Downloads item.
  Option 2: write segments directly to the SAF file via contentResolver.openFileDescriptor(uri, "rw") and FileChannel positional writes. Only choose this if the existing SegmentDownloader can be adapted with a small diff; resume must still work (file length / part map stored in Room).
  Say which option you implemented and why.
- Room: add columns to the download row: saveLocationType (APP_PRIMARY / APP_SD / SAF), saveTreeUri (nullable), finalUri/finalPath. Provide a Room migration (do not wipe data). Offline playback in the Downloads screen and the player must work for both File paths and content:// Uris (ExoPlayer accepts content Uris).
- Delete from the Downloads screen must delete the real file (File.delete or DocumentFile.delete) and not leave orphan staging files. Add a startup cleanup of orphan staging files older than 24h that have no Room row.
- Permission failure handling: if the SD card is removed or the SAF permission is revoked, do not crash: show "Save location not available: choose another" and fall back to Phone storage only after asking (snackbar with action). Never silently change location.
- The free-space check (StatFs / DocumentsContract) must use the CHOSEN location, in the single download AND the Batch sheet total ("Free on SD card: 21 GB").
- Default stays "Phone storage (app folder)" so nothing changes unless the user picks another place. Remember the last choice per user in PrefsStore. In the Batch sheet show a "Save to" chip that opens the same picker.
- Log under tag DL: location type, free space, staging/final moves (no full paths with tokens; paths are fine, URLs are not).
- A short info text in Settings: "Android hides Android/data in file managers. Choose a folder (Movies or Download) if you want to see the files in your file manager."

Tests (pure JVM where possible): (i) volume list builder with a fake list of 2 dirs (primary + SD) -> 2 options with free space; (ii) location resolver: SD missing -> returns "unavailable", not primary; (iii) Room migration test if the project has migration test setup, otherwise NOT DONE with reason; (iv) staging-then-move state machine (pure function) incl. failure and retry.

======================================================================
Q3 - SIZE IS CHOSEN FIRST, PER QUALITY, EVERYWHERE
======================================================================

Problem: the size range (min-max GB) exists only inside the season Batch sheet. A single episode or a movie download still picks a file by itself (Dark_S1E1_4K.mp4 came out at 1.94 GB although the 4K window is 2-8 GB). The user wants to choose the size range FIRST, tied to the QUALITY he selected, in every download path.

Required flow (one shared component, not copies):
1. Step 1 - Quality: user picks the quality (2160p / 1080p / 720p / 480p).
2. Step 2 - Size range for THAT quality: the range control (RangeSlider + two GB fields + presets + Limit/Strict switches) appears directly under the quality chips. When the quality changes, the range changes to that quality's saved range (PrefsStore batch_size_min_mb_<quality> / batch_size_max_mb_<quality>) or to the default for that quality (4K 2-8 GB per episode / 4-20 GB movie, 1080p 0.7-3 GB, 720p 0.7-2 GB, lower 0.5-1.5 GB; movie 1080p 0.7-4 GB). Reuse SizeRangeReducer.autoRangeForQuality and DownloadEngine.targetSizeWindow ("already exists at file:function").
3. Step 3 - Language (Hindi / English / Both), then the list/auto-pick happens. Nothing is picked before steps 1-2.
4. Same component is used in: Batch season sheet, single-episode Download (when the user taps Download on an episode, not on a specific source row), movie Download, and "Play Now" auto-pick for streaming (Settings > Player). Tapping Download on ONE specific source row stays direct (no questions), but show its size and an "outside your range" badge if it is outside the saved range.
5. Quality truth: the size window applies to the REAL quality of the file (resolution parsed from the name / bingeGroup / probe), not to a word like "4K" in the title. If a file says 4K but its size is far below the 4K minimum, mark it "labelled 4K, only 1.9 GB - probably not real 4K" and rank it below genuine ones. Report where the "4K" label of Dark_S1E1_4K.mp4 came from (file:function).
6. Show for the chosen range, live: "N sources in range, M outside" and the size of the picked file next to the quality chip.
7. Tests (pure JVM): saved range is restored per quality; changing quality swaps the range; single-episode and movie paths call the same planner as batch (no second selection code); a 1.9 GB file labelled 4K is not picked when 4K range is 2-8 GB and a real in-range file exists; a 1.9 GB 4K-labelled file is picked only if nothing else exists, with the warning.
8. Phone test: pick 4K -> range shows 2-8 GB; switch to 1080p -> range shows 0.7-3 GB; download one episode via the episode Download button -> the file size is inside the range or an orange "Outside size range" line is shown.


======================================================================
FINAL REPORT (once, at the end)
======================================================================
0. Work order: Q1 -> Q3 -> Q2 (Q3 shares the planner with Q1). Report each part separately.
1. ROOT CAUSE of "only one episode downloads in batch": which suspect (a-f) was confirmed with code evidence; if it cannot be known without running, say so and list the exact log lines I must read.
2. Per item: label, file:function, changed files.
3. PARTIAL / NOT DONE with real reasons.
4. Phone test steps:
   a. Series -> Download season -> tick ALL -> Download. Expect the snackbar "Started N of M..." and N items in Downloads (Active/Queued). Close the sheet and the screen: downloads continue.
   b. Settings > Downloads > Save location: see Phone and SD card with free space; choose SD card; download one episode; check the file in a file manager under SD/Android/data/com.sakib.mymoviehouse/files/Movies.
   c. Choose folder... -> pick SD/Movies -> download one episode -> file appears there after "Moving to chosen folder"; play it offline from the Downloads screen; delete it from the app -> file really gone.
   d. Remove the SD card (or revoke access) -> clear message, no crash.
   e. Logcat: adb logcat -c ; adb logcat -d -s DL:D STREAMS:D > log.txt
