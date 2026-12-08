import { useEffect, useMemo, useState } from 'react';
import { api, progress } from '../api.js';
import AndroidSettingsScreen from './AndroidSettingsScreen.jsx';
import AndroidDetailScreen from './AndroidDetailScreen.jsx';
import AndroidVideoPlayerScreen from './AndroidVideoPlayerScreen.jsx';
import {
  IconExtension,
  IconHome,
  IconLiveTv,
  IconPlay,
  IconRefresh,
  IconSearch,
  IconSettings,
} from './AndroidIcons.jsx';

const CATEGORY_TABS = [
  { key: 'all', label: 'All' },
  { key: 'movie', label: 'Movies' },
  { key: 'series', label: 'Series' },
  { key: 'bangla', label: 'Bangla' },
  { key: 'anime', label: 'Anime' },
];

function PosterTile({ item, onSelect }) {
  const [imgFailed, setImgFailed] = useState(false);
  return (
    <button
      type="button"
      onClick={() => onSelect(item)}
      className="group w-[108px] shrink-0 text-left focus:outline-none"
    >
      <div className="relative aspect-[2/3] w-full overflow-hidden rounded-2xl border border-white/12 bg-gradient-to-br from-slate-800 via-[#10192e] to-[#080d1a] shadow-lg transition-transform group-hover:scale-[1.03]">
        {item.poster && !imgFailed ? (
          <img
            src={item.poster}
            alt={item.name}
            loading="lazy"
            referrerPolicy="no-referrer"
            onError={() => setImgFailed(true)}
            className="h-full w-full object-cover"
          />
        ) : (
          <div className="flex h-full w-full flex-col items-center justify-center p-2 text-center">
            <span className="text-[11px] font-bold text-white/80 line-clamp-3">{item.name}</span>
          </div>
        )}
        <div className="pointer-events-none absolute inset-x-0 bottom-0 h-12 bg-gradient-to-t from-black/80 to-transparent" />
        {item.imdbRating && (
          <span className="absolute right-1.5 top-1.5 rounded-md bg-black/70 px-1.5 py-0.5 text-[9px] font-bold text-amber-300 tabular-nums">
            {item.imdbRating}
          </span>
        )}
      </div>
      <div className="mt-1.5 truncate text-[11px] font-semibold text-white/90">{item.name}</div>
      {(item.year || item.releaseInfo) && (
        <div className="truncate text-[10px] text-white/45 tabular-nums">
          {item.year || String(item.releaseInfo).slice(0, 4)}
        </div>
      )}
    </button>
  );
}

export default function AndroidAppShell({
  activeTab,
  onSelectTab,
  detailItem,
  onOpenDetail,
  onCloseDetail,
  playerSession,
  onOpenPlayer,
  onClosePlayer,
  sectionMap,
  onToggleSection,
  onCollapseExpandAll,
  trailerPrefs,
  onUpdateTrailerPrefs,
  onHomeSampleReady,
}) {
  const [homeRows, setHomeRows] = useState([]);
  const [homeLoading, setHomeLoading] = useState(true);
  const [homeError, setHomeError] = useState('');
  const [homeCat, setHomeCat] = useState('all');

  // Search state
  const [searchQuery, setSearchQuery] = useState('');
  const [searchResults, setSearchResults] = useState([]);
  const [searching, setSearching] = useState(false);

  // Live TV state
  const [channels, setChannels] = useState([]);
  const [channelsLoading, setChannelsLoading] = useState(false);
  const [activeChannel, setActiveChannel] = useState(null);

  // Addons state
  const [addonsList, setAddonsList] = useState([]);
  const [addonsLoading, setAddonsLoading] = useState(false);

  const loadHome = async () => {
    setHomeLoading(true);
    setHomeError('');
    try {
      const data = await api.getHome();
      const rows = Array.isArray(data?.rows) ? data.rows.filter((r) => Array.isArray(r.items) && r.items.length > 0) : [];
      setHomeRows(rows);
      const firstItem = rows.find((r) => r.items?.length > 0)?.items?.[0];
      if (firstItem) onHomeSampleReady?.(firstItem);
    } catch (err) {
      setHomeError(err.message || 'Could not load catalogs');
    } finally {
      setHomeLoading(false);
    }
  };

  useEffect(() => {
    loadHome();
  }, []);

  useEffect(() => {
    if (activeTab !== 'livetv') return;
    setChannelsLoading(true);
    api.getIptvChannels({ limit: 40 })
      .then((res) => {
        const list = Array.isArray(res?.channels) ? res.channels : Array.isArray(res) ? res : [];
        setChannels(list);
      })
      .catch(() => setChannels([]))
      .finally(() => setChannelsLoading(false));
  }, [activeTab]);

  useEffect(() => {
    if (activeTab !== 'addons') return;
    setAddonsLoading(true);
    api.getAddons()
      .then((res) => setAddonsList(Array.isArray(res) ? res : []))
      .catch(() => setAddonsList([]))
      .finally(() => setAddonsLoading(false));
  }, [activeTab]);

  const handleSearchSubmit = async (e) => {
    e.preventDefault();
    const q = searchQuery.trim();
    if (!q) return;
    setSearching(true);
    try {
      const res = await api.search(q);
      const flat = Array.isArray(res)
        ? res
        : Array.isArray(res?.results)
        ? res.results
        : Array.isArray(res?.rows)
        ? res.rows.flatMap((r) => r.items || [])
        : [];
      setSearchResults(flat);
    } catch {
      setSearchResults([]);
    } finally {
      setSearching(false);
    }
  };

  const filteredRows = useMemo(() => {
    if (homeCat === 'all') return homeRows;
    return homeRows.filter((row) => {
      const txt = `${row.name || ''} ${row.type || ''} ${row.addonName || ''}`.toLowerCase();
      if (homeCat === 'movie') return row.type === 'movie' || txt.includes('movie');
      if (homeCat === 'series') return row.type === 'series' || txt.includes('series') || txt.includes('tv');
      if (homeCat === 'bangla') return txt.includes('bangla') || txt.includes('bengali') || txt.includes('bdix');
      if (homeCat === 'anime') return txt.includes('anime');
      return true;
    });
  }, [homeRows, homeCat]);

  const continueItems = progress.getAll();

  const renderScreenBody = () => {
    if (playerSession) {
      return <AndroidVideoPlayerScreen session={playerSession} onBack={onClosePlayer} />;
    }

    if (detailItem) {
      return (
        <AndroidDetailScreen
          item={detailItem}
          trailerPrefs={trailerPrefs}
          onToggleTrailerMute={() =>
            onUpdateTrailerPrefs({ ...trailerPrefs, muted: !trailerPrefs.muted })
          }
          onBack={onCloseDetail}
          onPlayVideo={(session) => onOpenPlayer(session)}
        />
      );
    }

    if (activeTab === 'home') {
      return (
        <div className="flex flex-col gap-4 pb-24 pt-2">
          {/* Android Home Header */}
          <div className="px-4 space-y-3">
            <div className="flex items-center justify-between gap-2">
              <div className="min-w-0">
                <h1 className="truncate text-lg font-black tracking-tight text-white">
                  My-Movie-House
                </h1>
                <div className="text-[11px] font-semibold text-cyan-300">
                  Curated by Sakibur Rahman
                </div>
              </div>
              <div className="flex shrink-0 items-center gap-2">
                <button
                  type="button"
                  onClick={() => onSelectTab('search')}
                  aria-label="Search"
                  className="flex h-9 w-9 items-center justify-center rounded-full border border-white/15 bg-white/10 text-blue-300 hover:bg-white/15"
                >
                  <IconSearch className="h-4 w-4" />
                </button>
                <button
                  type="button"
                  onClick={loadHome}
                  className="flex h-9 items-center gap-1.5 rounded-full border border-white/15 bg-white/10 px-3 text-[11px] font-semibold text-white/80 hover:bg-white/15"
                >
                  <IconRefresh className={`h-3.5 w-3.5 ${homeLoading ? 'animate-spin' : ''}`} />
                  <span>Sync</span>
                </button>
              </div>
            </div>

            {/* Category Filter Tabs */}
            <div className="flex gap-1.5 overflow-x-auto no-scrollbar">
              {CATEGORY_TABS.map((cat) => {
                const selected = homeCat === cat.key;
                return (
                  <button
                    key={cat.key}
                    type="button"
                    onClick={() => setHomeCat(cat.key)}
                    className={`shrink-0 rounded-full px-3.5 py-1.5 text-[11px] font-bold transition-colors ${
                      selected
                        ? 'bg-blue-600 text-white shadow-md shadow-blue-600/30'
                        : 'border border-white/12 bg-white/[0.06] text-white/70 hover:text-white'
                    }`}
                  >
                    {cat.label}
                  </button>
                );
              })}
            </div>
          </div>

          {/* Continue Watching */}
          {continueItems.length > 0 && (
            <div className="space-y-2">
              <div className="px-4 text-xs font-extrabold text-white">Continue Watching</div>
              <div className="flex gap-3 overflow-x-auto px-4 no-scrollbar">
                {continueItems.slice(0, 8).map((p) => (
                  <button
                    key={p.id}
                    type="button"
                    onClick={() =>
                      onOpenDetail({
                        id: p.id,
                        type: p.type || 'movie',
                        name: p.title,
                        poster: p.poster,
                      })
                    }
                    className="w-36 shrink-0 rounded-2xl border border-white/12 bg-white/[0.06] p-2 text-left"
                  >
                    <div className="truncate text-[11px] font-bold text-white">{p.title}</div>
                    <div className="text-[10px] text-blue-300">Resume</div>
                  </button>
                ))}
              </div>
            </div>
          )}

          {/* Catalog Rails */}
          {homeLoading ? (
            <div className="space-y-4 px-4">
              {[0, 1, 2].map((r) => (
                <div key={r} className="space-y-2">
                  <div className="h-3.5 w-36 rounded bg-white/15 animate-pulse" />
                  <div className="flex gap-3 overflow-hidden">
                    {[0, 1, 2, 3].map((c) => (
                      <div key={c} className="h-40 w-[108px] shrink-0 rounded-2xl bg-white/[0.06] animate-pulse" />
                    ))}
                  </div>
                </div>
              ))}
            </div>
          ) : homeError ? (
            <div className="mx-4 rounded-2xl border border-rose-500/30 bg-rose-500/10 p-4 text-center">
              <div className="text-xs font-bold text-rose-200">{homeError}</div>
              <button
                type="button"
                onClick={loadHome}
                className="mt-2.5 rounded-xl bg-blue-600 px-4 py-1.5 text-xs font-bold text-white"
              >
                Retry
              </button>
            </div>
          ) : (
            <div className="space-y-5">
              {filteredRows.map((row) => (
                <section key={`${row.addonId}:${row.type}:${row.id}`} className="space-y-2">
                  <div className="flex items-baseline justify-between px-4">
                    <h2 className="truncate text-[13px] font-extrabold text-white">
                      {row.name}
                    </h2>
                    <span className="shrink-0 text-[10px] text-white/45">
                      {row.addonName || row.type}
                    </span>
                  </div>
                  <div className="flex gap-3 overflow-x-auto px-4 no-scrollbar">
                    {(row.items || []).slice(0, 14).map((item) => (
                      <PosterTile
                        key={`${item.type || row.type}:${item.id}`}
                        item={{ ...item, type: item.type || row.type || 'movie' }}
                        onSelect={onOpenDetail}
                      />
                    ))}
                  </div>
                </section>
              ))}
            </div>
          )}
        </div>
      );
    }

    if (activeTab === 'search') {
      return (
        <div className="flex flex-col gap-3 px-4 pb-24 pt-2">
          <h2 className="text-base font-black text-white">Search</h2>
          <form onSubmit={handleSearchSubmit} className="flex gap-2">
            <input
              type="search"
              value={searchQuery}
              onChange={(e) => setSearchQuery(e.target.value)}
              placeholder="Search movies, series, BDIX..."
              className="flex-1 rounded-2xl border border-white/15 bg-white/8 px-3.5 py-2.5 text-xs text-white placeholder-white/40 outline-none focus:border-blue-500"
            />
            <button
              type="submit"
              className="rounded-2xl bg-blue-600 px-4 py-2 text-xs font-bold text-white"
            >
              Go
            </button>
          </form>

          {searching ? (
            <div className="py-12 text-center text-xs text-white/60">Searching catalogs...</div>
          ) : searchResults.length === 0 ? (
            <div className="rounded-2xl border border-white/10 bg-white/[0.04] p-5 text-center text-xs text-white/55">
              Type a movie or series name to search across enabled addons.
            </div>
          ) : (
            <div className="grid grid-cols-3 gap-2.5">
              {searchResults.slice(0, 24).map((item, idx) => (
                <PosterTile
                  key={`${item.id}-${idx}`}
                  item={{ ...item, type: item.type || 'movie' }}
                  onSelect={onOpenDetail}
                />
              ))}
            </div>
          )}
        </div>
      );
    }

    if (activeTab === 'livetv') {
      return (
        <div className="flex flex-col gap-3 px-4 pb-24 pt-2">
          <div className="flex items-center justify-between">
            <h2 className="text-base font-black text-white">Live TV</h2>
            <span className="text-[11px] text-white/50 tabular-nums">{channels.length} channels</span>
          </div>

          {activeChannel && (
            <div className="rounded-2xl border border-blue-400/40 bg-blue-600/20 p-3 flex items-center justify-between gap-2">
              <div className="min-w-0">
                <div className="truncate text-xs font-bold text-white">{activeChannel.name}</div>
                <div className="text-[10px] text-blue-200">{activeChannel.group || 'Live Stream'}</div>
              </div>
              <button
                type="button"
                onClick={() =>
                  onOpenPlayer({
                    stream: { url: activeChannel.url, addonName: 'IPTV' },
                    streamKey: activeChannel.url,
                    allStreams: [{ url: activeChannel.url, name: activeChannel.name, addonName: 'IPTV' }],
                    meta: { id: activeChannel.id, name: activeChannel.name, type: 'tv' },
                  })
                }
                className="flex items-center gap-1 rounded-xl bg-blue-600 px-3 py-1.5 text-[11px] font-bold text-white"
              >
                <IconPlay className="h-3.5 w-3.5" />
                <span>Watch</span>
              </button>
            </div>
          )}

          {channelsLoading ? (
            <div className="py-10 text-center text-xs text-white/60">Loading channels...</div>
          ) : channels.length === 0 ? (
            <div className="rounded-2xl border border-white/10 bg-white/[0.04] p-5 text-center text-xs text-white/55">
              No IPTV channels loaded. Add an M3U playlist in Settings.
            </div>
          ) : (
            <div className="space-y-2">
              {channels.map((ch, idx) => (
                <button
                  key={ch.id || idx}
                  type="button"
                  onClick={() => setActiveChannel(ch)}
                  className="flex w-full items-center justify-between gap-3 rounded-2xl border border-white/12 bg-white/[0.05] px-3.5 py-2.5 text-left hover:bg-white/[0.09]"
                >
                  <div className="min-w-0 flex-1">
                    <div className="truncate text-xs font-bold text-white">{ch.name}</div>
                    <div className="truncate text-[10px] text-white/50">{ch.group || 'IPTV Channel'}</div>
                  </div>
                  <IconPlay className="h-4 w-4 shrink-0 text-blue-400" />
                </button>
              ))}
            </div>
          )}
        </div>
      );
    }

    if (activeTab === 'addons') {
      return (
        <div className="flex flex-col gap-3 px-4 pb-24 pt-2">
          <div className="flex items-center justify-between">
            <h2 className="text-base font-black text-white">Addons</h2>
            <button
              type="button"
              onClick={() => onSelectTab('settings')}
              className="text-[11px] font-bold text-blue-300"
            >
              Manage in Settings
            </button>
          </div>
          {addonsLoading ? (
            <div className="py-10 text-center text-xs text-white/60">Loading addons...</div>
          ) : (
            <div className="space-y-2">
              {addonsList.map((addon) => (
                <div
                  key={addon.id}
                  className="flex items-center justify-between gap-2 rounded-2xl border border-white/12 bg-white/[0.05] px-3.5 py-3"
                >
                  <div className="min-w-0 flex-1">
                    <div className="truncate text-xs font-bold text-white">{addon.name || addon.id}</div>
                    <div className="truncate text-[10px] text-white/45">{addon.description || addon.url}</div>
                  </div>
                  <span
                    className={`shrink-0 text-[10px] font-bold ${
                      addon.enabled !== false ? 'text-emerald-300' : 'text-white/40'
                    }`}
                  >
                    {addon.enabled !== false ? 'Active' : 'Off'}
                  </span>
                </div>
              ))}
            </div>
          )}
        </div>
      );
    }

    return (
      <AndroidSettingsScreen
        sectionMap={sectionMap}
        onToggleSection={onToggleSection}
        onCollapseExpandAll={onCollapseExpandAll}
        onOpenLiveTv={() => onSelectTab('livetv')}
        trailerPrefs={trailerPrefs}
        onUpdateTrailerPrefs={onUpdateTrailerPrefs}
      />
    );
  };

  const showBottomBar = !detailItem && !playerSession;

  return (
    <div className="relative flex h-full w-full flex-col overflow-hidden bg-gradient-to-b from-[#070A12] via-[#0C1222] to-[#06080F] text-white">
      {/* Subtle Ambient VisionOS Orbs */}
      <div className="pointer-events-none absolute -left-16 -top-16 h-52 w-52 rounded-full bg-blue-600/20 blur-3xl" />
      <div className="pointer-events-none absolute -right-16 bottom-24 h-52 w-52 rounded-full bg-cyan-500/15 blur-3xl" />

      {/* Android Status Bar */}
      {!playerSession && (
        <div className="relative z-20 flex h-8 shrink-0 items-center justify-between px-5 text-[11px] font-semibold text-white/80 tabular-nums">
          <span>12:20</span>
          <div className="h-3.5 w-20 rounded-full bg-black/75 border border-white/10" />
          <span>5G · 92%</span>
        </div>
      )}

      {/* Scrollable Screen Viewport */}
      <div className="relative z-10 flex-1 overflow-y-auto no-scrollbar">
        {renderScreenBody()}
      </div>

      {/* LiquidGlassBottomBar matching Android LiquidGlassBottomBar.kt */}
      {showBottomBar && (
        <div className="pointer-events-none absolute inset-x-0 bottom-0 z-30 px-3 pb-3 pt-2">
          <nav className="pointer-events-auto grid grid-cols-5 items-center rounded-[28px] border border-white/20 bg-[#0E1526]/90 p-1.5 shadow-2xl backdrop-blur-xl">
            {[
              { key: 'home', label: 'Home', Icon: IconHome },
              { key: 'search', label: 'Search', Icon: IconSearch },
              { key: 'livetv', label: 'Live TV', Icon: IconLiveTv },
              { key: 'addons', label: 'Addons', Icon: IconExtension },
              { key: 'settings', label: 'Settings', Icon: IconSettings },
            ].map(({ key, label, Icon }) => {
              const selected = activeTab === key;
              return (
                <button
                  key={key}
                  type="button"
                  onClick={() => onSelectTab(key)}
                  className={`flex flex-col items-center justify-center gap-0.5 rounded-full py-1.5 transition-colors ${
                    selected ? 'bg-blue-500/25 text-white' : 'text-white/50 hover:text-white/80'
                  }`}
                >
                  <Icon className={`h-4 w-4 ${selected ? 'text-blue-400' : ''}`} />
                  <span className="text-[9px] font-bold leading-none whitespace-nowrap">{label}</span>
                </button>
              );
            })}
          </nav>
        </div>
      )}
    </div>
  );
}
