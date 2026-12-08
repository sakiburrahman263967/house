// Persisted preferences matching Android PrefsStore.kt + SettingsGroup / PlayerControlGroups

export const SETTINGS_GROUPS = [
  {
    id: 'grp_playback_trailers',
    label: 'Playback, Trailers & Local Data',
    subtitle: 'Quality & Audio · Autoplay Trailers & Sound · History & Watchlist',
    sectionIds: ['sec_playback_quality', 'sec_trailer_settings', 'sec_local_storage'],
  },
  {
    id: 'grp_addons_providers',
    label: 'Addons & Stream Sources',
    subtitle: 'Install Custom Addon · Presets · Installed Addons · Providers',
    sectionIds: ['sec_install_addon', 'sec_quick_presets', 'sec_installed_addons', 'sec_unified_providers'],
  },
  {
    id: 'grp_cloudstream_servers',
    label: 'CloudStream, FTP & Emby Servers',
    subtitle: 'CloudStream Engine · BDIX Repos · FTP Scanners · Emby Servers',
    sectionIds: ['sec_cs_engine', 'sec_cs_repos', 'sec_ftp_servers', 'sec_emby_servers'],
  },
  {
    id: 'grp_livetv_home',
    label: 'Live TV, TMDB & Home Catalog',
    subtitle: 'IPTV Playlists · TMDB API Key · Home Catalog Sections',
    sectionIds: ['sec_iptv_manager', 'sec_tmdb_config', 'sec_home_catalogs'],
  },
];

export const PLAYER_CONTROL_GROUPS = [
  {
    id: 'vp_grp_video',
    label: 'Video',
    subtitle: 'Color / EQ · Fit & Aspect · Speed · A-B Loop',
    sectionIds: ['vp_eq', 'vp_fit_quality', 'vp_speed', 'vp_ab_loop'],
  },
  {
    id: 'vp_grp_audio',
    label: 'Audio',
    subtitle: 'Boost & Delay · Audio Modes · Audio Tracks',
    sectionIds: ['vp_audio_boost', 'vp_audio_modes', 'vp_audio_tracks'],
  },
  {
    id: 'vp_grp_subtitles',
    label: 'Subtitles',
    subtitle: 'CC Toggle · Size & Sync · Subtitle Tracks',
    sectionIds: ['vp_sub_cc', 'vp_sub_style_sync', 'vp_sub_tracks'],
  },
  {
    id: 'vp_grp_servers',
    label: 'Servers',
    subtitle: 'Server List · ExoPlayer / LibVLC Engine',
    sectionIds: ['vp_server_list', 'vp_engine_switch'],
  },
];

export const ALL_SETTINGS_SECTION_IDS = SETTINGS_GROUPS.flatMap((g) => g.sectionIds);
export const ALL_PLAYER_SECTION_IDS = PLAYER_CONTROL_GROUPS.flatMap((g) => g.sectionIds);

const SECTION_PREFIX = 'mmh_section_expanded_';

export function isSectionExpanded(sectionId, defaultExpanded = false) {
  try {
    const raw = localStorage.getItem(`${SECTION_PREFIX}${sectionId}`);
    if (raw === null) return defaultExpanded;
    return raw === 'true';
  } catch {
    return defaultExpanded;
  }
}

export function setSectionExpanded(sectionId, expanded) {
  try {
    localStorage.setItem(`${SECTION_PREFIX}${sectionId}`, expanded ? 'true' : 'false');
  } catch {}
}

export function buildInitialSettingsSectionMap() {
  const map = {};
  SETTINGS_GROUPS.forEach((group) => {
    group.sectionIds.forEach((secId, index) => {
      map[secId] = isSectionExpanded(secId, index === 0);
    });
  });
  return map;
}

export function buildInitialPlayerSectionMap() {
  const map = {};
  PLAYER_CONTROL_GROUPS.forEach((group) => {
    group.sectionIds.forEach((secId, index) => {
      map[secId] = isSectionExpanded(secId, index === 0);
    });
  });
  return map;
}

export function getBoolPref(key, defaultValue) {
  try {
    const val = localStorage.getItem(key);
    if (val === null) return defaultValue;
    return val === 'true';
  } catch {
    return defaultValue;
  }
}

export function setBoolPref(key, value) {
  try {
    localStorage.setItem(key, value ? 'true' : 'false');
  } catch {}
}

export function getStringPref(key, defaultValue = '') {
  try {
    const val = localStorage.getItem(key);
    return val === null ? defaultValue : val;
  } catch {
    return defaultValue;
  }
}

export function setStringPref(key, value) {
  try {
    localStorage.setItem(key, value);
  } catch {}
}

// Quality & size sorting helpers mirroring StreamUrlResolver.kt
export function parseQualityScore(stream) {
  const q = `${stream?.quality || ''} ${stream?.name || ''} ${stream?.title || ''}`.toLowerCase();
  if (q.includes('2160') || q.includes('4k') || q.includes('uhd')) return 2160;
  if (q.includes('1440') || q.includes('2k')) return 1440;
  if (q.includes('1080') || q.includes('fhd')) return 1080;
  if (q.includes('720') || q.includes('hd')) return 720;
  if (q.includes('480') || q.includes('sd')) return 480;
  if (q.includes('360')) return 360;
  return 0;
}

export function parseSizeBytes(stream) {
  const txt = `${stream?.size || ''} ${stream?.title || ''} ${stream?.description || ''}`;
  const m = txt.match(/(\d+(?:\.\d+)?)\s*(gb|gib|mb|mib)/i);
  if (!m) return 0;
  const val = parseFloat(m[1]);
  const unit = m[2].toLowerCase();
  if (unit.startsWith('g')) return val * 1024 * 1024 * 1024;
  return val * 1024 * 1024;
}

export function extractStreamTags(stream) {
  const title = String(stream?.title || stream?.description || stream?.name || '');
  const qualityMatch = title.match(/\b(4K|2160p|1440p|1080p|720p|480p|360p|CAM|HDRip|WEB-DL|BluRay)\b/i);
  const sizeMatch = title.match(/\b(\d+(?:\.\d+)?\s?(?:GB|MB))\b/i);
  const langMatch = title.match(/\b(Dual Audio|Multi Audio|Multi|Hindi|Bengali|Bangla|English|ENG|SUB|Dubbed|Tamil|Telugu|Korean|Japanese)\b/i);
  return {
    quality: stream?.quality || (qualityMatch ? qualityMatch[1].toUpperCase() : 'AUTO'),
    size: stream?.size || (sizeMatch ? sizeMatch[1] : null),
    audioTag: stream?.audioTag || (langMatch ? langMatch[1] : null),
  };
}

export function sortStreamsForResourceBox(streams, selectedStreamKey) {
  return [...(streams || [])].sort((a, b) => {
    const keyA = a.url || a.externalUrl || `${a.addonId}:${a.name}`;
    const keyB = b.url || b.externalUrl || `${b.addonId}:${b.name}`;
    const selA = selectedStreamKey && keyA === selectedStreamKey ? 1 : 0;
    const selB = selectedStreamKey && keyB === selectedStreamKey ? 1 : 0;
    if (selA !== selB) return selB - selA;

    const qDiff = parseQualityScore(b) - parseQualityScore(a);
    if (qDiff !== 0) return qDiff;

    return parseSizeBytes(b) - parseSizeBytes(a);
  });
}
