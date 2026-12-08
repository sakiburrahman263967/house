import { useEffect, useRef, useState } from 'react';
import Hls from 'hls.js';
import { api } from '../api.js';
import {
  ALL_PLAYER_SECTION_IDS,
  PLAYER_CONTROL_GROUPS,
  buildInitialPlayerSectionMap,
  setSectionExpanded,
  sortStreamsForResourceBox,
} from './androidPrefs.js';
import AndroidResourceStreamsBox from './AndroidResourceStreamsBox.jsx';
import {
  IconArrowBack,
  IconChevronRight,
  IconCloud,
  IconClose,
  IconExpandLess,
  IconExpandMore,
  IconPause,
  IconPlay,
  IconTune,
} from './AndroidIcons.jsx';

function PlayerAccordion({ id, title, subtitle, expanded, onToggle, children }) {
  return (
    <div className="rounded-xl border border-white/12 bg-white/[0.04] overflow-hidden">
      <button
        type="button"
        onClick={() => onToggle(id)}
        className="flex w-full items-center justify-between gap-2 px-3 py-2.5 text-left hover:bg-white/[0.04]"
      >
        <div className="min-w-0 flex-1">
          <div className="truncate text-xs font-bold text-white">{title}</div>
          {subtitle && <div className="truncate text-[10px] text-white/50">{subtitle}</div>}
        </div>
        {expanded ? (
          <IconExpandLess className="h-4 w-4 shrink-0 text-blue-400" />
        ) : (
          <IconExpandMore className="h-4 w-4 shrink-0 text-white/60" />
        )}
      </button>
      {expanded && (
        <div className="border-t border-white/10 px-3 py-2.5 space-y-2.5 text-[11px] text-white/80">
          {children}
        </div>
      )}
    </div>
  );
}

export default function AndroidVideoPlayerScreen({
  session,
  onBack,
}) {
  const videoRef = useRef(null);
  const [streams, setStreams] = useState(() => session?.allStreams || []);
  const [addonStatuses, setAddonStatuses] = useState(() => session?.addonStatuses || []);
  const [isScanning, setIsScanning] = useState(false);
  const [activeStream, setActiveStream] = useState(() => session?.stream || null);
  const [selectedKey, setSelectedKey] = useState(() => session?.streamKey || null);

  const [resourcesOpen, setResourcesOpen] = useState(false);
  const [controlsOpen, setControlsOpen] = useState(false);
  const [activeControlGroupId, setActiveControlGroupId] = useState(null);
  const [playerSections, setPlayerSections] = useState(() => buildInitialPlayerSectionMap());

  // Player parameters
  const [isPlaying, setIsPlaying] = useState(true);
  const [playbackSpeed, setPlaybackSpeed] = useState(1.0);
  const [fitMode, setFitMode] = useState('Fit');
  const [brightness, setBrightness] = useState(100);
  const [contrast, setContrast] = useState(100);
  const [saturation, setSaturation] = useState(100);
  const [audioBoost, setAudioBoost] = useState(100);
  const [audioMode, setAudioMode] = useState('Stereo');
  const [ccEnabled, setCcEnabled] = useState(true);
  const [subSize, setSubSize] = useState(16);
  const [engine, setEngine] = useState('ExoPlayer');
  const [loopActive, setLoopActive] = useState(false);
  const [scanNonce, setScanNonce] = useState(0);

  const playableUrl = activeStream?.url || '';
  const isDirectMedia = Boolean(
    playableUrl &&
      /\.(mp4|m3u8|webm|mkv|mov)(\?|$)/i.test(playableUrl)
  );

  // Live stream scanning inside player if opened directly or refreshed
  useEffect(() => {
    const type = session?.meta?.type || 'movie';
    const targetId = session?.streamTargetId || session?.meta?.id;
    if (!targetId) return () => {};
    if (scanNonce === 0 && (session?.allStreams || []).length > 0) return () => {};

    let active = true;
    setIsScanning(true);
    const cleanup = api.getStreamsLive(type, targetId, {
      onAddonStreams: (chunk) => {
        if (!active) return;
        setAddonStatuses((prev) => [
          ...prev.filter((a) => a.addonId !== chunk.addonId),
          {
            addonId: chunk.addonId,
            addonName: chunk.addonName,
            status: chunk.status || (chunk.error ? 'error' : 'ok'),
          },
        ]);
        if (Array.isArray(chunk.streams) && chunk.streams.length > 0) {
          setStreams((prev) => {
            const map = new Map();
            for (const s of prev) map.set(s.url || s.externalUrl || s.name, s);
            for (const st of chunk.streams) {
              const s = { ...st, addonName: st.addonName || chunk.addonName, addonId: st.addonId || chunk.addonId };
              map.set(s.url || s.externalUrl || s.name, s);
            }
            return Array.from(map.values());
          });
        }
      },
      onDone: () => active && setIsScanning(false),
      onError: () => active && setIsScanning(false),
    });
    return () => {
      active = false;
      cleanup?.();
    };
  }, [session?.meta?.id, session?.meta?.type, session?.streamTargetId, scanNonce]);

  // Attach HLS / MP4 when direct media is selected
  useEffect(() => {
    const video = videoRef.current;
    if (!video || !isDirectMedia || !playableUrl) return () => {};
    let hls = null;
    if (playableUrl.includes('.m3u8') && Hls.isSupported()) {
      hls = new Hls();
      hls.loadSource(playableUrl);
      hls.attachMedia(video);
      hls.on(Hls.Events.MANIFEST_PARSED, () => {
        video.play().catch(() => {});
      });
    } else {
      video.src = playableUrl;
      video.play().catch(() => {});
    }
    return () => {
      if (hls) hls.destroy();
    };
  }, [playableUrl, isDirectMedia]);

  useEffect(() => {
    if (videoRef.current) {
      videoRef.current.playbackRate = playbackSpeed;
    }
  }, [playbackSpeed]);

  const togglePlayerSection = (id) => {
    setPlayerSections((prev) => {
      const next = !prev[id];
      setSectionExpanded(id, next);
      return { ...prev, [id]: next };
    });
  };

  const handleCollapseExpandAll = (ids, expand) => {
    setPlayerSections((prev) => {
      const updated = { ...prev };
      ids.forEach((id) => {
        updated[id] = expand;
        setSectionExpanded(id, expand);
      });
      return updated;
    });
  };

  const activeGroup = PLAYER_CONTROL_GROUPS.find((g) => g.id === activeControlGroupId) || null;
  const currentGroupIds = activeGroup ? activeGroup.sectionIds : ALL_PLAYER_SECTION_IDS;
  const anyExpanded = currentGroupIds.some((id) => Boolean(playerSections[id]));

  const sortedCount = sortStreamsForResourceBox(streams, selectedKey).length;
  const titleText = session?.meta?.name || 'Now Playing';
  const epText = session?.episodeLabel ? ` · ${session.episodeLabel}` : '';

  return (
    <div className="relative flex h-full min-h-[680px] flex-col justify-between bg-black text-white overflow-hidden">
      {/* Video Surface */}
      <div className="absolute inset-0 flex items-center justify-center bg-[#03050a]">
        {isDirectMedia ? (
          <video
            ref={videoRef}
            className={`h-full w-full ${fitMode === 'Crop' ? 'object-cover' : 'object-contain'}`}
            style={{
              filter: `brightness(${brightness}%) contrast(${contrast}%) saturate(${saturation}%)`,
            }}
            playsInline
            controls={false}
          />
        ) : (
          <div
            className="relative flex h-full w-full flex-col items-center justify-center p-6 text-center"
            style={{
              filter: `brightness(${brightness}%) contrast(${contrast}%) saturate(${saturation}%)`,
            }}
          >
            {(session?.meta?.backdrop || session?.meta?.poster) && (
              <img
                src={session.meta.backdrop || session.meta.poster}
                alt={titleText}
                referrerPolicy="no-referrer"
                className="absolute inset-0 h-full w-full object-cover opacity-35"
              />
            )}
            <div className="relative z-10 max-w-xs space-y-2 rounded-2xl border border-white/15 bg-black/70 p-4 backdrop-blur-md">
              <div className="text-[10px] font-bold uppercase tracking-wider text-blue-300">
                {engine} · {fitMode} · {playbackSpeed}x
              </div>
              <div className="text-sm font-black text-white">{titleText}{epText}</div>
              <div className="text-[11px] text-white/65">
                {activeStream
                  ? `Active source: ${activeStream.addonName || activeStream.name || 'Direct'}`
                  : 'Select a stream from Resources or test PotPlayer Controls below'}
              </div>
              <button
                type="button"
                onClick={() => setIsPlaying((p) => !p)}
                className="mx-auto mt-2 flex h-11 w-11 items-center justify-center rounded-full bg-blue-600 text-white shadow-lg"
              >
                {isPlaying ? <IconPause className="h-5 w-5" /> : <IconPlay className="h-5 w-5" />}
              </button>
            </div>
          </div>
        )}
      </div>

      {/* Top HUD Bar */}
      <div className="relative z-20 flex items-center justify-between gap-2 bg-gradient-to-b from-black/85 to-transparent px-3 pb-6 pt-3">
        <button
          type="button"
          onClick={onBack}
          className="flex h-9 w-9 shrink-0 items-center justify-center rounded-full border border-white/20 bg-black/50 text-white"
        >
          <IconArrowBack className="h-4 w-4" />
        </button>
        <div className="min-w-0 flex-1">
          <div className="truncate text-xs font-extrabold text-white">{titleText}{epText}</div>
          <div className="truncate text-[10px] text-white/60 tabular-nums">
            {engine} · {audioMode} · CC {ccEnabled ? 'On' : 'Off'}
          </div>
        </div>
        <button
          type="button"
          onClick={() => {
            setControlsOpen(false);
            setResourcesOpen((o) => !o);
          }}
          className={`flex items-center gap-1 rounded-full border px-2.5 py-1.5 text-[10px] font-bold whitespace-nowrap ${
            resourcesOpen
              ? 'border-blue-400 bg-blue-600 text-white'
              : 'border-white/20 bg-black/60 text-white/90'
          }`}
        >
          <IconCloud className="h-3.5 w-3.5" />
          <span>Resources ({sortedCount})</span>
        </button>
      </div>

      {/* Floating ResourceStreamsBox Overlay (stays clear of playback) */}
      {resourcesOpen && (
        <div className="relative z-30 mx-3 my-auto">
          <AndroidResourceStreamsBox
            streams={streams}
            selectedStreamKey={selectedKey}
            addonStatuses={addonStatuses}
            isLoading={isScanning}
            isExpanded={true}
            onToggleExpand={() => setResourcesOpen(false)}
            onSelectStream={(st, k) => {
              setActiveStream(st);
              setSelectedKey(k);
              setResourcesOpen(false);
            }}
            onRetrySource={() => setScanNonce((n) => n + 1)}
            onRefreshAll={() => setScanNonce((n) => n + 1)}
            maxListClass="max-h-[240px]"
          />
        </div>
      )}

      {/* Bottom PotPlayer Bar */}
      <div className="relative z-20 flex items-center justify-between gap-2 bg-gradient-to-t from-black/90 via-black/70 to-transparent px-3 pb-4 pt-6">
        <button
          type="button"
          onClick={() => {
            if (videoRef.current) {
              if (videoRef.current.paused) {
                videoRef.current.play().catch(() => {});
                setIsPlaying(true);
              } else {
                videoRef.current.pause();
                setIsPlaying(false);
              }
            } else {
              setIsPlaying((p) => !p);
            }
          }}
          className="flex h-9 w-9 items-center justify-center rounded-full border border-white/20 bg-white/15 text-white"
        >
          {isPlaying ? <IconPause className="h-4 w-4" /> : <IconPlay className="h-4 w-4" />}
        </button>

        <div className="flex items-center gap-1.5">
          <button
            type="button"
            onClick={() => {
              setResourcesOpen(false);
              setControlsOpen((v) => !v);
            }}
            className="flex items-center gap-1.5 rounded-full border border-blue-400/50 bg-blue-600/30 px-3 py-1.5 text-[11px] font-bold text-white"
          >
            <IconTune className="h-3.5 w-3.5" />
            <span>Controls</span>
          </button>
        </div>
      </div>

      {/* PotPlayer Control Panel Sheet with 4 Grouped Categories & Persisted Accordions */}
      {controlsOpen && (
        <div className="absolute inset-x-0 bottom-0 z-40 max-h-[78%] overflow-y-auto rounded-t-3xl border-t border-white/20 bg-[#0b1224]/95 p-4 backdrop-blur-xl space-y-3">
          {/* Control Panel Header */}
          <div className="flex items-center justify-between gap-2">
            <div className="flex items-center gap-2 min-w-0">
              {activeControlGroupId && (
                <button
                  type="button"
                  onClick={() => setActiveControlGroupId(null)}
                  className="flex h-7 w-7 items-center justify-center rounded-full border border-white/15 bg-white/10 text-white"
                >
                  <IconArrowBack className="h-3.5 w-3.5" />
                </button>
              )}
              <div className="truncate text-sm font-black text-white">
                {activeGroup ? activeGroup.label : 'Player Controls'}
              </div>
            </div>
            <div className="flex items-center gap-1.5">
              <button
                type="button"
                onClick={() => handleCollapseExpandAll(currentGroupIds, !anyExpanded)}
                className="rounded-full border border-blue-400/40 bg-blue-600/20 px-2.5 py-1 text-[10px] font-bold text-blue-200 whitespace-nowrap"
              >
                {anyExpanded ? 'Collapse all' : 'Expand all'}
              </button>
              <button
                type="button"
                onClick={() => setControlsOpen(false)}
                className="flex h-7 w-7 items-center justify-center rounded-full border border-white/15 bg-white/10 text-white"
              >
                <IconClose className="h-3.5 w-3.5" />
              </button>
            </div>
          </div>

          {/* Root: 4 Parent Control Groups */}
          {!activeGroup ? (
            <div className="space-y-2">
              {PLAYER_CONTROL_GROUPS.map((grp) => (
                <button
                  key={grp.id}
                  type="button"
                  onClick={() => setActiveControlGroupId(grp.id)}
                  className="flex w-full items-center justify-between gap-2 rounded-2xl border border-white/12 bg-white/[0.05] px-3.5 py-3 text-left hover:bg-white/[0.09]"
                >
                  <div className="min-w-0 flex-1">
                    <div className="text-xs font-extrabold text-white">{grp.label}</div>
                    <div className="truncate text-[10px] text-white/55">{grp.subtitle}</div>
                  </div>
                  <IconChevronRight className="h-4 w-4 text-white/60" />
                </button>
              ))}
            </div>
          ) : null}

          {/* Group: Video */}
          {activeGroup?.id === 'vp_grp_video' && (
            <div className="space-y-2">
              <PlayerAccordion
                id="vp_eq"
                title="Color & Equalizer"
                subtitle={`B ${brightness}% · C ${contrast}% · S ${saturation}%`}
                expanded={Boolean(playerSections.vp_eq)}
                onToggle={togglePlayerSection}
              >
                <label className="block space-y-1">
                  <span>Brightness ({brightness}%)</span>
                  <input type="range" min="60" max="150" value={brightness} onChange={(e) => setBrightness(Number(e.target.value))} className="w-full" />
                </label>
                <label className="block space-y-1">
                  <span>Contrast ({contrast}%)</span>
                  <input type="range" min="60" max="150" value={contrast} onChange={(e) => setContrast(Number(e.target.value))} className="w-full" />
                </label>
                <label className="block space-y-1">
                  <span>Saturation ({saturation}%)</span>
                  <input type="range" min="50" max="160" value={saturation} onChange={(e) => setSaturation(Number(e.target.value))} className="w-full" />
                </label>
              </PlayerAccordion>

              <PlayerAccordion
                id="vp_fit_quality"
                title="Aspect & Fit Mode"
                subtitle={`Current: ${fitMode}`}
                expanded={Boolean(playerSections.vp_fit_quality)}
                onToggle={togglePlayerSection}
              >
                <div className="flex gap-1.5">
                  {['Fit', 'Crop', 'Fill'].map((m) => (
                    <button
                      key={m}
                      type="button"
                      onClick={() => setFitMode(m)}
                      className={`flex-1 rounded-lg py-1.5 font-bold ${
                        fitMode === m ? 'bg-blue-600 text-white' : 'border border-white/15 bg-white/5 text-white/70'
                      }`}
                    >
                      {m}
                    </button>
                  ))}
                </div>
              </PlayerAccordion>

              <PlayerAccordion
                id="vp_speed"
                title="Playback Speed"
                subtitle={`${playbackSpeed}x`}
                expanded={Boolean(playerSections.vp_speed)}
                onToggle={togglePlayerSection}
              >
                <div className="flex flex-wrap gap-1.5">
                  {[0.75, 1.0, 1.25, 1.5, 2.0].map((sp) => (
                    <button
                      key={sp}
                      type="button"
                      onClick={() => setPlaybackSpeed(sp)}
                      className={`rounded-lg px-3 py-1 font-bold tabular-nums ${
                        playbackSpeed === sp ? 'bg-blue-600 text-white' : 'border border-white/15 bg-white/5 text-white/70'
                      }`}
                    >
                      {sp}x
                    </button>
                  ))}
                </div>
              </PlayerAccordion>

              <PlayerAccordion
                id="vp_ab_loop"
                title="A-B Loop"
                subtitle={loopActive ? 'Active' : 'Off'}
                expanded={Boolean(playerSections.vp_ab_loop)}
                onToggle={togglePlayerSection}
              >
                <button
                  type="button"
                  onClick={() => setLoopActive((l) => !l)}
                  className={`w-full rounded-lg py-1.5 font-bold ${
                    loopActive ? 'bg-blue-600 text-white' : 'border border-white/15 bg-white/5 text-white/80'
                  }`}
                >
                  {loopActive ? 'Clear A-B Loop' : 'Set A-B Loop'}
                </button>
              </PlayerAccordion>
            </div>
          )}

          {/* Group: Audio */}
          {activeGroup?.id === 'vp_grp_audio' && (
            <div className="space-y-2">
              <PlayerAccordion
                id="vp_audio_boost"
                title="Audio Boost & Delay"
                subtitle={`Gain ${audioBoost}%`}
                expanded={Boolean(playerSections.vp_audio_boost)}
                onToggle={togglePlayerSection}
              >
                <input type="range" min="100" max="200" value={audioBoost} onChange={(e) => setAudioBoost(Number(e.target.value))} className="w-full" />
              </PlayerAccordion>

              <PlayerAccordion
                id="vp_audio_modes"
                title="Audio Modes"
                subtitle={audioMode}
                expanded={Boolean(playerSections.vp_audio_modes)}
                onToggle={togglePlayerSection}
              >
                <div className="flex gap-1.5">
                  {['Stereo', 'Night', 'Voice'].map((m) => (
                    <button
                      key={m}
                      type="button"
                      onClick={() => setAudioMode(m)}
                      className={`flex-1 rounded-lg py-1.5 font-bold ${
                        audioMode === m ? 'bg-blue-600 text-white' : 'border border-white/15 bg-white/5 text-white/70'
                      }`}
                    >
                      {m}
                    </button>
                  ))}
                </div>
              </PlayerAccordion>

              <PlayerAccordion
                id="vp_audio_tracks"
                title="Audio Tracks"
                subtitle="Embedded & external tracks"
                expanded={Boolean(playerSections.vp_audio_tracks)}
                onToggle={togglePlayerSection}
              >
                <div className="text-white/60">Track 1 · Default Stereo (AAC)</div>
              </PlayerAccordion>
            </div>
          )}

          {/* Group: Subtitles */}
          {activeGroup?.id === 'vp_grp_subtitles' && (
            <div className="space-y-2">
              <PlayerAccordion
                id="vp_sub_cc"
                title="Closed Captions (CC)"
                subtitle={ccEnabled ? 'Enabled' : 'Disabled'}
                expanded={Boolean(playerSections.vp_sub_cc)}
                onToggle={togglePlayerSection}
              >
                <button
                  type="button"
                  onClick={() => setCcEnabled((c) => !c)}
                  className={`w-full rounded-lg py-1.5 font-bold ${
                    ccEnabled ? 'bg-blue-600 text-white' : 'border border-white/15 bg-white/5 text-white/80'
                  }`}
                >
                  {ccEnabled ? 'Subtitles: ON' : 'Subtitles: OFF'}
                </button>
              </PlayerAccordion>

              <PlayerAccordion
                id="vp_sub_style_sync"
                title="Subtitle Size & Sync"
                subtitle={`${subSize}sp`}
                expanded={Boolean(playerSections.vp_sub_style_sync)}
                onToggle={togglePlayerSection}
              >
                <input type="range" min="12" max="26" value={subSize} onChange={(e) => setSubSize(Number(e.target.value))} className="w-full" />
              </PlayerAccordion>

              <PlayerAccordion
                id="vp_sub_tracks"
                title="Subtitle Tracks"
                subtitle="Addon & embedded subtitles"
                expanded={Boolean(playerSections.vp_sub_tracks)}
                onToggle={togglePlayerSection}
              >
                <div className="text-white/60">Auto-match English / Bengali subtitles</div>
              </PlayerAccordion>
            </div>
          )}

          {/* Group: Servers */}
          {activeGroup?.id === 'vp_grp_servers' && (
            <div className="space-y-2">
              <PlayerAccordion
                id="vp_server_list"
                title={`Server List (${sortedCount})`}
                subtitle="Switch active stream server"
                expanded={Boolean(playerSections.vp_server_list)}
                onToggle={togglePlayerSection}
              >
                <button
                  type="button"
                  onClick={() => {
                    setControlsOpen(false);
                    setResourcesOpen(true);
                  }}
                  className="w-full rounded-lg bg-blue-600 py-1.5 font-bold text-white"
                >
                  Open Resources Box ({sortedCount})
                </button>
              </PlayerAccordion>

              <PlayerAccordion
                id="vp_engine_switch"
                title="Decoder Engine"
                subtitle={engine}
                expanded={Boolean(playerSections.vp_engine_switch)}
                onToggle={togglePlayerSection}
              >
                <div className="flex gap-2">
                  {['ExoPlayer', 'LibVLC'].map((eng) => (
                    <button
                      key={eng}
                      type="button"
                      onClick={() => setEngine(eng)}
                      className={`flex-1 rounded-lg py-1.5 font-bold ${
                        engine === eng ? 'bg-blue-600 text-white' : 'border border-white/15 bg-white/5 text-white/70'
                      }`}
                    >
                      {eng}
                    </button>
                  ))}
                </div>
              </PlayerAccordion>
            </div>
          )}
        </div>
      )}
    </div>
  );
}
