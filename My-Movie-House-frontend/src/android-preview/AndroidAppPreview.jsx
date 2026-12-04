import { useCallback, useState } from 'react';
import AndroidAppShell from './AndroidAppShell.jsx';
import {
  ALL_SETTINGS_SECTION_IDS,
  buildInitialSettingsSectionMap,
  getBoolPref,
  setBoolPref,
  setSectionExpanded,
} from './androidPrefs.js';

export default function AndroidAppPreview({ onSwitchToWebsite }) {
  const [activeTab, setActiveTab] = useState('home');
  const [detailItem, setDetailItem] = useState(null);
  const [playerSession, setPlayerSession] = useState(null);
  const [sampleItem, setSampleItem] = useState({
    id: 'tt0816692',
    type: 'movie',
    name: 'Interstellar',
    year: '2014',
  });

  const [sectionMap, setSectionMap] = useState(() => buildInitialSettingsSectionMap());
  const [trailerPrefs, setTrailerPrefs] = useState(() => ({
    autoplay: getBoolPref('mmh_autoplay_trailers', true),
    muted: getBoolPref('mmh_trailer_sound_muted', true),
    dataSaver: getBoolPref('mmh_data_saver', false),
  }));

  const handleToggleSection = useCallback((sectionId) => {
    setSectionMap((prev) => {
      const next = !prev[sectionId];
      setSectionExpanded(sectionId, next);
      return { ...prev, [sectionId]: next };
    });
  }, []);

  const handleCollapseExpandAll = useCallback((targetIds, expand) => {
    setSectionMap((prev) => {
      const updated = { ...prev };
      targetIds.forEach((id) => {
        updated[id] = expand;
        setSectionExpanded(id, expand);
      });
      return updated;
    });
  }, []);

  const handleUpdateTrailerPrefs = useCallback((nextPrefs) => {
    setTrailerPrefs(nextPrefs);
    setBoolPref('mmh_autoplay_trailers', nextPrefs.autoplay);
    setBoolPref('mmh_trailer_sound_muted', nextPrefs.muted);
    setBoolPref('mmh_data_saver', nextPrefs.dataSaver);
  }, []);

  const jumpToScreen = (target) => {
    if (target === 'detail') {
      setPlayerSession(null);
      setDetailItem(sampleItem);
      return;
    }
    if (target === 'player') {
      setDetailItem(sampleItem);
      setPlayerSession({
        meta: sampleItem,
        streamTargetId: sampleItem.id,
        allStreams: [],
        addonStatuses: [],
      });
      return;
    }
    setPlayerSession(null);
    setDetailItem(null);
    setActiveTab(target);
  };

  const expandedCount = ALL_SETTINGS_SECTION_IDS.filter((id) => sectionMap[id]).length;
  const currentScreenName = playerSession
    ? 'Video Player'
    : detailItem
    ? `Detail · ${detailItem.name}`
    : activeTab.toUpperCase();

  return (
    <div className="min-h-screen bg-[#070a12] text-white flex flex-col">
      {/* Compact 3-Zone Top Bar */}
      <header className="border-b border-white/10 bg-[#0b1020]/90 px-4 sm:px-8 py-3">
        <div className="mx-auto flex max-w-6xl items-center justify-between gap-8">
          <span className="text-base font-black tracking-tight text-white whitespace-nowrap shrink-0">
            My-Movie-House
          </span>

          <nav className="hidden md:flex items-center gap-6 text-xs font-semibold text-white/65">
            <button
              type="button"
              onClick={() => jumpToScreen('home')}
              className={`hover:text-white transition-colors whitespace-nowrap shrink-0 ${
                !detailItem && !playerSession && activeTab === 'home' ? 'text-white underline underline-offset-4' : ''
              }`}
            >
              Home
            </button>
            <button
              type="button"
              onClick={() => jumpToScreen('detail')}
              className={`hover:text-white transition-colors whitespace-nowrap shrink-0 ${
                detailItem && !playerSession ? 'text-white underline underline-offset-4' : ''
              }`}
            >
              Detail & Trailer
            </button>
            <button
              type="button"
              onClick={() => jumpToScreen('player')}
              className={`hover:text-white transition-colors whitespace-nowrap shrink-0 ${
                playerSession ? 'text-white underline underline-offset-4' : ''
              }`}
            >
              Video Player
            </button>
            <button
              type="button"
              onClick={() => jumpToScreen('settings')}
              className={`hover:text-white transition-colors whitespace-nowrap shrink-0 ${
                !detailItem && !playerSession && activeTab === 'settings' ? 'text-white underline underline-offset-4' : ''
              }`}
            >
              Settings
            </button>
          </nav>

          <button
            type="button"
            onClick={onSwitchToWebsite}
            className="rounded-lg border border-white/15 bg-white/10 px-4 py-2 text-xs font-semibold text-white hover:bg-white/15 transition-colors whitespace-nowrap shrink-0"
          >
            Website View
          </button>
        </div>
      </header>

      {/* Main Content: Full-screen on mobile, balanced 2-column Android Simulator on desktop */}
      <main className="mx-auto flex w-full max-w-6xl flex-1 flex-col lg:flex-row lg:items-center lg:gap-10 lg:px-8 lg:py-6">
        {/* Android Device Viewport */}
        <div className="flex w-full flex-1 justify-center lg:w-auto lg:flex-none">
          <div className="h-[calc(100vh-53px)] w-full lg:h-[780px] lg:w-[390px] lg:rounded-[42px] lg:border-[8px] lg:border-[#1b2438] lg:shadow-[0_24px_80px_rgba(0,0,0,0.75)] overflow-hidden">
            <AndroidAppShell
              activeTab={activeTab}
              onSelectTab={(tab) => {
                setPlayerSession(null);
                setDetailItem(null);
                setActiveTab(tab);
              }}
              detailItem={detailItem}
              onOpenDetail={(item) => {
                setPlayerSession(null);
                setDetailItem(item);
              }}
              onCloseDetail={() => setDetailItem(null)}
              playerSession={playerSession}
              onOpenPlayer={(sess) => setPlayerSession(sess)}
              onClosePlayer={() => setPlayerSession(null)}
              sectionMap={sectionMap}
              onToggleSection={handleToggleSection}
              onCollapseExpandAll={handleCollapseExpandAll}
              trailerPrefs={trailerPrefs}
              onUpdateTrailerPrefs={handleUpdateTrailerPrefs}
              onHomeSampleReady={setSampleItem}
            />
          </div>
        </div>

        {/* Desktop Companion Screen & State Panel */}
        <aside className="hidden lg:flex flex-1 flex-col gap-6 border-l border-white/10 pl-10">
          <div className="space-y-2">
            <div className="text-xs font-semibold text-blue-400">Android App Preview</div>
            <h1 className="text-2xl font-black tracking-tight text-white">
              MY_MOVIE_HOUSE Mobile Interface
            </h1>
            <p className="max-w-lg text-sm leading-relaxed text-white/65">
              Interactive preview of the Android app screens backed by the local server API. Tap any poster to test the YouTubio auto-trailer and self-scrolling Resources box, or open Settings and Player Controls.
            </p>
          </div>

          <div className="border-t border-white/10 pt-5 space-y-3">
            <div className="text-xs font-bold text-white/80">Quick Screen Jump</div>
            <div className="grid grid-cols-2 gap-2.5">
              <button
                type="button"
                onClick={() => jumpToScreen('home')}
                className="rounded-xl border border-white/12 bg-white/[0.04] px-4 py-3 text-left hover:bg-white/[0.08]"
              >
                <div className="text-xs font-bold text-white">Home Catalogs</div>
                <div className="mt-0.5 text-[11px] text-white/50">Liquid Glass bar & rails</div>
              </button>
              <button
                type="button"
                onClick={() => jumpToScreen('settings')}
                className="rounded-xl border border-white/12 bg-white/[0.04] px-4 py-3 text-left hover:bg-white/[0.08]"
              >
                <div className="text-xs font-bold text-white">Grouped Settings</div>
                <div className="mt-0.5 text-[11px] text-white/50">4 parent groups & accordions</div>
              </button>
              <button
                type="button"
                onClick={() => jumpToScreen('detail')}
                className="rounded-xl border border-white/12 bg-white/[0.04] px-4 py-3 text-left hover:bg-white/[0.08]"
              >
                <div className="text-xs font-bold text-white">Detail + Auto Trailer</div>
                <div className="mt-0.5 text-[11px] text-white/50">YouTubio & Resources box</div>
              </button>
              <button
                type="button"
                onClick={() => jumpToScreen('player')}
                className="rounded-xl border border-white/12 bg-white/[0.04] px-4 py-3 text-left hover:bg-white/[0.08]"
              >
                <div className="text-xs font-bold text-white">Player & Controls</div>
                <div className="mt-0.5 text-[11px] text-white/50">Resources overlay & Video/Audio</div>
              </button>
            </div>
          </div>

          <div className="border-t border-white/10 pt-5 space-y-2.5 text-xs">
            <div className="font-bold text-white/80">Live App State</div>
            <div className="flex justify-between text-white/65">
              <span>Current Screen</span>
              <span className="font-semibold text-white">{currentScreenName}</span>
            </div>
            <div className="flex justify-between text-white/65 tabular-nums">
              <span>Expanded Settings Accordions</span>
              <span className="font-semibold text-white">
                {expandedCount} / {ALL_SETTINGS_SECTION_IDS.length}
              </span>
            </div>
            <div className="flex justify-between text-white/65">
              <span>Autoplay Trailers</span>
              <span className="font-semibold text-white">{trailerPrefs.autoplay ? 'On' : 'Off'}</span>
            </div>
            <div className="flex justify-between text-white/65">
              <span>Trailer Sound Default</span>
              <span className="font-semibold text-white">{trailerPrefs.muted ? 'Muted' : 'Unmuted'}</span>
            </div>
          </div>
        </aside>
      </main>
    </div>
  );
}
