import { useEffect, useState } from 'react';
import { api, library, progress } from '../api.js';
import {
  ALL_SETTINGS_SECTION_IDS,
  SETTINGS_GROUPS,
  getBoolPref,
  getStringPref,
  setBoolPref,
  setSectionExpanded,
  setStringPref,
} from './androidPrefs.js';
import {
  IconArrowBack,
  IconChevronRight,
  IconExpandLess,
  IconExpandMore,
  IconRefresh,
} from './AndroidIcons.jsx';

function AccordionSection({ id, title, subtitle, expanded, onToggle, children }) {
  return (
    <div className="rounded-2xl border border-white/12 bg-white/[0.05] overflow-hidden">
      <button
        type="button"
        onClick={() => onToggle(id)}
        className="flex w-full items-center justify-between gap-2 px-3.5 py-3 text-left hover:bg-white/[0.04]"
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
        <div className="border-t border-white/10 px-3.5 py-3 space-y-3 text-xs text-white/80">
          {children}
        </div>
      )}
    </div>
  );
}

function ToggleRow({ label, hint, checked, onChange }) {
  return (
    <div className="flex items-center justify-between gap-3">
      <div className="min-w-0 flex-1">
        <div className="text-xs font-semibold text-white">{label}</div>
        {hint && <div className="text-[10px] text-white/50">{hint}</div>}
      </div>
      <button
        type="button"
        role="switch"
        aria-checked={checked}
        onClick={() => onChange(!checked)}
        className={`relative h-6 w-11 shrink-0 rounded-full border transition-colors ${
          checked ? 'border-blue-400 bg-blue-600' : 'border-white/20 bg-white/10'
        }`}
      >
        <span
          className={`block h-4 w-4 rounded-full bg-white shadow transition-transform ${
            checked ? 'translate-x-5' : 'translate-x-1'
          }`}
        />
      </button>
    </div>
  );
}

export default function AndroidSettingsScreen({
  sectionMap,
  onToggleSection,
  onCollapseExpandAll,
  onOpenLiveTv,
  trailerPrefs,
  onUpdateTrailerPrefs,
}) {
  const [activeGroupId, setActiveGroupId] = useState(null);
  const [addons, setAddons] = useState([]);
  const [csRepos, setCsRepos] = useState([]);
  const [csEnabled, setCsEnabled] = useState(true);
  const [playlists, setPlaylists] = useState([]);
  const [tmdbKey, setTmdbKey] = useState('');
  const [catalogCount, setCatalogCount] = useState(0);
  const [newAddonUrl, setNewAddonUrl] = useState('');
  const [statusMsg, setStatusMsg] = useState('');
  const [preferredQuality, setPreferredQuality] = useState(() => getStringPref('mmh_preferred_quality', 'Auto'));
  const [preferredAudio, setPreferredAudio] = useState(() => getStringPref('mmh_preferred_audio_lang', 'Auto'));
  const [loading, setLoading] = useState(false);

  const loadSettingsData = async () => {
    setLoading(true);
    try {
      const [addonsRes, csRes, iptvRes, cfgRes, catsRes] = await Promise.all([
        api.getAddons().catch(() => []),
        api.getCloudStreamRepos().catch(() => ({ repos: [], masterEnabled: true })),
        api.getIptvPlaylists().catch(() => ({ playlists: [] })),
        api.getConfig().catch(() => ({})),
        api.getCatalogs().catch(() => []),
      ]);
      setAddons(Array.isArray(addonsRes) ? addonsRes : []);
      setCsRepos(Array.isArray(csRes?.repos) ? csRes.repos : []);
      setCsEnabled(csRes?.masterEnabled ?? true);
      setPlaylists(Array.isArray(iptvRes?.playlists) ? iptvRes.playlists : []);
      setTmdbKey(cfgRes?.tmdbApiKey || '');
      setCatalogCount(Array.isArray(catsRes) ? catsRes.length : 0);
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    loadSettingsData();
  }, []);

  const activeGroup = SETTINGS_GROUPS.find((g) => g.id === activeGroupId) || null;
  const targetSectionIds = activeGroup ? activeGroup.sectionIds : ALL_SETTINGS_SECTION_IDS;
  const anyExpanded = targetSectionIds.some((id) => Boolean(sectionMap[id]));

  const handleInstallAddon = async (e) => {
    e.preventDefault();
    if (!newAddonUrl.trim()) return;
    setStatusMsg('Installing addon...');
    try {
      await api.addAddon(newAddonUrl.trim());
      setNewAddonUrl('');
      setStatusMsg('Addon installed');
      loadSettingsData();
    } catch (err) {
      setStatusMsg(err.message || 'Install failed');
    }
  };

  const handleToggleAddon = async (addonId) => {
    await api.toggleAddon(addonId);
    loadSettingsData();
  };

  const handleSaveTmdb = async () => {
    setStatusMsg('Validating TMDB key...');
    try {
      await api.saveConfig({ tmdbApiKey: tmdbKey.trim() });
      setStatusMsg('TMDB API key saved');
    } catch (err) {
      setStatusMsg(err.message || 'Invalid TMDB key');
    }
  };

  return (
    <div className="flex flex-col gap-3 px-4 pb-24 pt-2">
      {/* Header + Collapse All / Expand All */}
      <div className="flex items-center justify-between gap-2">
        <div className="flex min-w-0 items-center gap-2">
          {activeGroup && (
            <button
              type="button"
              onClick={() => setActiveGroupId(null)}
              className="flex h-8 w-8 shrink-0 items-center justify-center rounded-full border border-white/15 bg-white/10 text-white hover:bg-white/15"
              aria-label="Back to settings groups"
            >
              <IconArrowBack className="h-4 w-4" />
            </button>
          )}
          <div className="min-w-0">
            <h2 className="truncate text-base font-black text-white">
              {activeGroup ? activeGroup.label : 'Settings'}
            </h2>
            <p className="truncate text-[10px] text-white/50">
              {activeGroup ? 'Tap sections to expand or collapse' : 'Grouped settings · persisted accordion state'}
            </p>
          </div>
        </div>

        <button
          type="button"
          onClick={() => onCollapseExpandAll(targetSectionIds, !anyExpanded)}
          className="shrink-0 rounded-full border border-blue-400/40 bg-blue-600/20 px-3 py-1.5 text-[10px] font-bold text-blue-200 hover:bg-blue-600/30 whitespace-nowrap"
        >
          {anyExpanded ? 'Collapse all' : 'Expand all'}
        </button>
      </div>

      {statusMsg && (
        <div className="rounded-xl border border-blue-400/30 bg-blue-500/15 px-3 py-2 text-[11px] text-blue-200">
          {statusMsg}
        </div>
      )}

      {/* Root View: 4 Parent Group Entries */}
      {!activeGroup ? (
        <div className="space-y-2.5">
          {SETTINGS_GROUPS.map((group) => {
            const openCount = group.sectionIds.filter((id) => sectionMap[id]).length;
            return (
              <button
                key={group.id}
                type="button"
                onClick={() => setActiveGroupId(group.id)}
                className="flex w-full items-center justify-between gap-3 rounded-2xl border border-white/14 bg-white/[0.06] px-4 py-3.5 text-left hover:bg-white/[0.1] transition-colors"
              >
                <div className="min-w-0 flex-1">
                  <div className="truncate text-[13px] font-extrabold text-white">{group.label}</div>
                  <div className="mt-0.5 truncate text-[10px] text-white/55">{group.subtitle}</div>
                  <div className="mt-1 text-[10px] font-semibold text-blue-300 tabular-nums">
                    {openCount}/{group.sectionIds.length} expanded
                  </div>
                </div>
                <IconChevronRight className="h-4 w-4 shrink-0 text-white/60" />
              </button>
            );
          })}
        </div>
      ) : null}

      {/* Group 1: Playback, Trailers & Local Data */}
      {activeGroup?.id === 'grp_playback_trailers' && (
        <div className="space-y-2.5">
          <AccordionSection
            id="sec_playback_quality"
            title="Preferred Quality & Audio"
            subtitle={`Quality: ${preferredQuality} · Audio: ${preferredAudio}`}
            expanded={Boolean(sectionMap.sec_playback_quality)}
            onToggle={onToggleSection}
          >
            <div>
              <div className="mb-1.5 text-[11px] font-semibold text-white/70">Default Stream Quality</div>
              <div className="flex flex-wrap gap-1.5">
                {['Auto', '4K', '1080p', '720p', '480p'].map((q) => (
                  <button
                    key={q}
                    type="button"
                    onClick={() => {
                      setPreferredQuality(q);
                      setStringPref('mmh_preferred_quality', q === 'Auto' ? '' : q);
                    }}
                    className={`rounded-lg px-2.5 py-1 text-[11px] font-bold ${
                      preferredQuality === q
                        ? 'bg-blue-600 text-white'
                        : 'border border-white/15 bg-white/5 text-white/70'
                    }`}
                  >
                    {q}
                  </button>
                ))}
              </div>
            </div>
            <div>
              <div className="mb-1.5 text-[11px] font-semibold text-white/70">Preferred Audio Language</div>
              <div className="flex flex-wrap gap-1.5">
                {['Auto', 'English', 'Hindi', 'Bengali', 'Dual Audio'].map((lang) => (
                  <button
                    key={lang}
                    type="button"
                    onClick={() => {
                      setPreferredAudio(lang);
                      setStringPref('mmh_preferred_audio_lang', lang === 'Auto' ? '' : lang);
                    }}
                    className={`rounded-lg px-2.5 py-1 text-[11px] font-bold ${
                      preferredAudio === lang
                        ? 'bg-blue-600 text-white'
                        : 'border border-white/15 bg-white/5 text-white/70'
                    }`}
                  >
                    {lang}
                  </button>
                ))}
              </div>
            </div>
          </AccordionSection>

          <AccordionSection
            id="sec_trailer_settings"
            title="Autoplay Trailers & Sound (YouTubio)"
            subtitle={`${trailerPrefs.autoplay ? 'Autoplay On' : 'Autoplay Off'} · ${
              trailerPrefs.muted ? 'Muted' : 'Unmuted'
            }`}
            expanded={Boolean(sectionMap.sec_trailer_settings)}
            onToggle={onToggleSection}
          >
            <ToggleRow
              label="Autoplay trailers"
              hint="Automatically resolve & play YouTubio trailer on details open"
              checked={trailerPrefs.autoplay}
              onChange={(val) => onUpdateTrailerPrefs({ ...trailerPrefs, autoplay: val })}
            />
            <ToggleRow
              label="Trailer sound"
              hint={trailerPrefs.muted ? 'Currently muted by default' : 'Starts unmuted (remembered from toggle)'}
              checked={!trailerPrefs.muted}
              onChange={(val) => onUpdateTrailerPrefs({ ...trailerPrefs, muted: !val })}
            />
            <ToggleRow
              label="Data Saver mode"
              hint="Skip trailer autoplay when enabled"
              checked={trailerPrefs.dataSaver}
              onChange={(val) => onUpdateTrailerPrefs({ ...trailerPrefs, dataSaver: val })}
            />
          </AccordionSection>

          <AccordionSection
            id="sec_local_storage"
            title="Local Watchlist & History"
            subtitle={`${library.get().length} saved · ${progress.getAll().length} in progress`}
            expanded={Boolean(sectionMap.sec_local_storage)}
            onToggle={onToggleSection}
          >
            <div className="flex items-center justify-between text-[11px]">
              <span className="text-white/70">Watchlist items</span>
              <span className="font-bold text-white tabular-nums">{library.get().length}</span>
            </div>
            <div className="flex items-center justify-between text-[11px]">
              <span className="text-white/70">Continue watching entries</span>
              <span className="font-bold text-white tabular-nums">{progress.getAll().length}</span>
            </div>
          </AccordionSection>
        </div>
      )}

      {/* Group 2: Addons & Stream Sources */}
      {activeGroup?.id === 'grp_addons_providers' && (
        <div className="space-y-2.5">
          <AccordionSection
            id="sec_install_addon"
            title="Install Custom Stremio Addon"
            subtitle="Add any manifest.json source URL"
            expanded={Boolean(sectionMap.sec_install_addon)}
            onToggle={onToggleSection}
          >
            <form onSubmit={handleInstallAddon} className="space-y-2">
              <input
                type="url"
                value={newAddonUrl}
                onChange={(e) => setNewAddonUrl(e.target.value)}
                placeholder="https://.../manifest.json"
                className="w-full rounded-xl border border-white/15 bg-white/5 px-3 py-2 text-xs text-white placeholder-white/40 outline-none focus:border-blue-500"
              />
              <button
                type="submit"
                className="w-full rounded-xl bg-blue-600 py-2 text-xs font-bold text-white hover:bg-blue-500"
              >
                Install Addon
              </button>
            </form>
          </AccordionSection>

          <AccordionSection
            id="sec_quick_presets"
            title="Quick Preset Addons"
            subtitle="Torrentio, MediaFusion, YouTubio"
            expanded={Boolean(sectionMap.sec_quick_presets)}
            onToggle={onToggleSection}
          >
            <div className="text-[11px] text-white/70">
              YouTubio Trailer Addon is built-in (`youtubio.elfhosted.com`). Configure additional Stremio addons above.
            </div>
          </AccordionSection>

          <AccordionSection
            id="sec_installed_addons"
            title={`Installed Addons (${addons.length})`}
            subtitle={loading ? 'Refreshing...' : `${addons.filter((a) => a.enabled !== false).length} active`}
            expanded={Boolean(sectionMap.sec_installed_addons)}
            onToggle={onToggleSection}
          >
            <div className="space-y-2 max-h-52 overflow-y-auto pr-1">
              {addons.map((addon) => (
                <div
                  key={addon.id}
                  className="flex items-center justify-between gap-2 rounded-xl border border-white/10 bg-white/[0.04] px-3 py-2"
                >
                  <div className="min-w-0 flex-1">
                    <div className="truncate text-[11px] font-bold text-white">{addon.name || addon.id}</div>
                    <div className="truncate text-[10px] text-white/45">{addon.url}</div>
                  </div>
                  <button
                    type="button"
                    onClick={() => handleToggleAddon(addon.id)}
                    className={`rounded-lg px-2.5 py-1 text-[10px] font-bold ${
                      addon.enabled !== false
                        ? 'bg-emerald-500/20 text-emerald-300 border border-emerald-400/30'
                        : 'bg-white/10 text-white/50 border border-white/10'
                    }`}
                  >
                    {addon.enabled !== false ? 'On' : 'Off'}
                  </button>
                </div>
              ))}
            </div>
          </AccordionSection>

          <AccordionSection
            id="sec_unified_providers"
            title="Unified Stream Providers"
            subtitle="BDIX, MovieBox, Stremio & CloudStream"
            expanded={Boolean(sectionMap.sec_unified_providers)}
            onToggle={onToggleSection}
          >
            <div className="flex items-center justify-between text-[11px]">
              <span>Parallel stream scanning</span>
              <span className="font-bold text-emerald-300">Enabled</span>
            </div>
          </AccordionSection>
        </div>
      )}

      {/* Group 3: CloudStream, FTP & Emby Servers */}
      {activeGroup?.id === 'grp_cloudstream_servers' && (
        <div className="space-y-2.5">
          <AccordionSection
            id="sec_cs_engine"
            title="CloudStream Engine"
            subtitle={csEnabled ? 'Master engine active' : 'Disabled'}
            expanded={Boolean(sectionMap.sec_cs_engine)}
            onToggle={onToggleSection}
          >
            <ToggleRow
              label="Enable CloudStream Providers"
              hint="Scan installed CloudStream repo plugins during stream lookup"
              checked={csEnabled}
              onChange={async () => {
                await api.toggleCloudStreamMaster().catch(() => {});
                loadSettingsData();
              }}
            />
          </AccordionSection>

          <AccordionSection
            id="sec_cs_repos"
            title={`CloudStream Repositories (${csRepos.length})`}
            subtitle="Installed plugin sources"
            expanded={Boolean(sectionMap.sec_cs_repos)}
            onToggle={onToggleSection}
          >
            {csRepos.length === 0 ? (
              <div className="text-[11px] text-white/50">No CloudStream repositories added.</div>
            ) : (
              <div className="space-y-1.5">
                {csRepos.map((r) => (
                  <div key={r.id} className="rounded-xl border border-white/10 bg-white/[0.04] px-3 py-2">
                    <div className="truncate text-[11px] font-bold text-white">{r.name || r.url}</div>
                  </div>
                ))}
              </div>
            )}
          </AccordionSection>

          <AccordionSection
            id="sec_ftp_servers"
            title="FTP / BDIX Servers"
            subtitle="Configured local network movie servers"
            expanded={Boolean(sectionMap.sec_ftp_servers)}
            onToggle={onToggleSection}
          >
            <div className="text-[11px] text-white/60">
              FTP/BDIX servers configured on the backend are automatically scanned in parallel.
            </div>
          </AccordionSection>

          <AccordionSection
            id="sec_emby_servers"
            title="Emby Media Servers"
            subtitle="Private library integration"
            expanded={Boolean(sectionMap.sec_emby_servers)}
            onToggle={onToggleSection}
          >
            <div className="text-[11px] text-white/60">
              Connect Emby servers in the Android device config or backend `.env`.
            </div>
          </AccordionSection>
        </div>
      )}

      {/* Group 4: Live TV, TMDB & Home Catalog */}
      {activeGroup?.id === 'grp_livetv_home' && (
        <div className="space-y-2.5">
          <AccordionSection
            id="sec_iptv_manager"
            title={`IPTV Playlists (${playlists.length})`}
            subtitle="Manage Live TV sources"
            expanded={Boolean(sectionMap.sec_iptv_manager)}
            onToggle={onToggleSection}
          >
            <div className="flex items-center justify-between gap-2">
              <span className="text-[11px] text-white/70">Active playlists: {playlists.length}</span>
              <button
                type="button"
                onClick={onOpenLiveTv}
                className="rounded-lg bg-blue-600 px-3 py-1.5 text-[11px] font-bold text-white"
              >
                Open Live TV
              </button>
            </div>
          </AccordionSection>

          <AccordionSection
            id="sec_tmdb_config"
            title="TMDB API Key"
            subtitle={tmdbKey ? 'Configured' : 'Using default backend key'}
            expanded={Boolean(sectionMap.sec_tmdb_config)}
            onToggle={onToggleSection}
          >
            <div className="space-y-2">
              <input
                type="text"
                value={tmdbKey}
                onChange={(e) => setTmdbKey(e.target.value)}
                placeholder="Enter TMDB v3 API Key"
                className="w-full rounded-xl border border-white/15 bg-white/5 px-3 py-2 text-xs text-white placeholder-white/40 outline-none focus:border-blue-500"
              />
              <button
                type="button"
                onClick={handleSaveTmdb}
                className="w-full rounded-xl bg-blue-600 py-2 text-xs font-bold text-white"
              >
                Save TMDB Key
              </button>
            </div>
          </AccordionSection>

          <AccordionSection
            id="sec_home_catalogs"
            title={`Home Catalog Sections (${catalogCount})`}
            subtitle="Catalog rails displayed on Home"
            expanded={Boolean(sectionMap.sec_home_catalogs)}
            onToggle={onToggleSection}
          >
            <div className="flex items-center justify-between text-[11px]">
              <span className="text-white/70">Loaded catalog feeds</span>
              <button
                type="button"
                onClick={loadSettingsData}
                className="inline-flex items-center gap-1 rounded-lg border border-white/15 bg-white/10 px-2.5 py-1 text-[10px] font-semibold text-white"
              >
                <IconRefresh className="h-3 w-3" />
                <span>Refresh ({catalogCount})</span>
              </button>
            </div>
          </AccordionSection>
        </div>
      )}
    </div>
  );
}
