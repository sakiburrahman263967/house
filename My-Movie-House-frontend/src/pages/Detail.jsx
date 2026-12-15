import { useEffect, useState } from 'react';
import { useParams, Link } from 'react-router-dom';
import { api, library } from '../api.js';
import VideoPlayer, { parseStreamInfo, isEmbedUrl } from '../components/VideoPlayer.jsx';
import MovieCard from '../components/MovieCard.jsx';

export default function Detail() {
  const { type, id } = useParams();
  const [meta, setMeta] = useState(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [showStreams, setShowStreams] = useState(false);
  const [saved, setSaved] = useState(() => library.has(id));
  const [selectedSeason, setSelectedSeason] = useState(1);
  const [episodes, setEpisodes] = useState([]);
  const [episodesLoading, setEpisodesLoading] = useState(false);
  const [activeEpisode, setActiveEpisode] = useState(null);
  const [availableStreams, setAvailableStreams] = useState([]);
  const [streamsLoading, setStreamsLoading] = useState(false);
  const [selectedStream, setSelectedStream] = useState(null);
  const [addonStatuses, setAddonStatuses] = useState([]);
  const [showAllSources, setShowAllSources] = useState(false);
  const [selectedAddonForModal, setSelectedAddonForModal] = useState(null);
  const [similarItems, setSimilarItems] = useState([]);
  const [selectedActor, setSelectedActor] = useState(null);
  const [actorCredits, setActorCredits] = useState(null);
  const [actorLoading, setActorLoading] = useState(false);

  useEffect(() => {
    let active = true;
    setLoading(true);
    setError('');
    api.getMeta(type, id)
      .then((data) => {
        if (active) {
          setMeta(data);
          if (data?.seasons?.length > 0) {
            const firstSeason = data.seasons.find((s) => s.seasonNumber > 0)?.seasonNumber || data.seasons[0].seasonNumber;
            setSelectedSeason(firstSeason);
          }
        }
      })
      .catch((reason) => { if (active) setError(reason.message); })
      .finally(() => { if (active) setLoading(false); });
    return () => { active = false; };
  }, [type, id]);

  useEffect(() => {
    if (!meta || (meta.type !== 'series' && type !== 'series') || !selectedSeason) return;
    let active = true;
    setEpisodesLoading(true);
    api.getSeasonEpisodes(id, selectedSeason)
      .then((data) => {
        if (active) {
          setEpisodes(data.episodes || []);
        }
      })
      .catch(() => {
        if (active) setEpisodes([]);
      })
      .finally(() => {
        if (active) setEpisodesLoading(false);
      });
    return () => { active = false; };
  }, [id, selectedSeason, meta, type]);

  useEffect(() => {
    if (type === 'series' || meta?.type === 'series') {
      if (!activeEpisode) {
        setAvailableStreams([]);
        setSelectedStream(null);
        setAddonStatuses([]);
        setStreamsLoading(false);
        return () => {};
      }
    }

    let active = true;
    const controller = new AbortController();
    setStreamsLoading(true);
    setAvailableStreams([]);
    setSelectedStream(null);
    setAddonStatuses([]);

    const canAppendEpisode = (s) => { const str = String(s || ''); return str.startsWith('tt') || str.startsWith('tmdb:'); };
    const streamTargetId = activeEpisode ? (activeEpisode.id ? activeEpisode.id : (canAppendEpisode(id) ? `${id}:${activeEpisode.season}:${activeEpisode.episode}` : id)) : id;
    const preferredQuality = (typeof localStorage !== 'undefined' && localStorage.getItem('mmh_preferred_quality')) || '';
    const preferredLang = (typeof localStorage !== 'undefined' && localStorage.getItem('mmh_preferred_audio_lang')) || '';

    const pickBestStream = (streamList) => {
      if (!streamList || streamList.length === 0) return null;

      // 1. First priority: matches preferred audio language if set
      if (preferredLang) {
        const langMatch = streamList.find((s) => {
          const info = parseStreamInfo(s);
          if (info.isMulti || info.isDual) return true;
          return Array.isArray(info.audioLangs) && info.audioLangs.some((l) => l.toLowerCase() === preferredLang.toLowerCase());
        });
        if (langMatch) return langMatch;
      }

      // 2. Second priority: matches preferred quality
      if (preferredQuality) {
        const match = streamList.find((s) => {
          const q = String(s.quality || '').toLowerCase();
          return q === preferredQuality.toLowerCase();
        });
        if (match) return match;
      }
      return streamList[0];
    };

    const cleanup = api.getStreamsLive(type, streamTargetId, {
      onAddonStreams: (chunk) => {
        if (!active || controller.signal.aborted) return;
        setAddonStatuses((prev) => {
          const filtered = prev.filter((a) => a.addonId !== chunk.addonId);
          return [...filtered, {
            addonId: chunk.addonId,
            addonName: chunk.addonName,
            status: chunk.status,
            latency: chunk.latency,
            count: chunk.count || (Array.isArray(chunk.streams) ? chunk.streams.length : 0),
            streams: Array.isArray(chunk.streams) ? chunk.streams : []
          }];
        });

        if (Array.isArray(chunk.streams) && chunk.streams.length > 0) {
          setAvailableStreams((prev) => {
            const map = new Map();
            for (const s of prev) {
              const key = s.url || s.externalUrl;
              if (key) map.set(key, s);
            }
            for (const st of chunk.streams) {
              const s = {
                ...st,
                addonId: st.addonId || chunk.addonId,
                addonName: st.addonName || chunk.addonName
              };
              const key = s.url || s.externalUrl;
              if (key) {
                const existing = map.get(key) || {};
                map.set(key, { ...existing, ...s });
              }
            }
            const combined = Array.from(map.values());
            // Sort by playable priority so MovieBox / Direct streams are always visible first
            combined.sort((a, b) => {
              // Priority: Custom FTP > Direct Links > Embeds
              const aFtp = isCustomFtpSource(a) ? 1 : 0;
              const bFtp = isCustomFtpSource(b) ? 1 : 0;
              if (aFtp !== bFtp) return bFtp - aFtp;
              const aEmbed = (a.url && isEmbedUrl(a.url)) ? 1 : 0;
              const bEmbed = (b.url && isEmbedUrl(b.url)) ? 1 : 0;
              if (aEmbed !== bEmbed) return aEmbed - bEmbed;
              const aDirect = (a.url && !isEmbedUrl(a.url) && (a.url.includes('.mp4') || a.url.includes('.m3u8') || a.url.includes('/api/proxy/stream') || a.url.includes('/api/transcode/stream'))) ? 1 : 0;
              const bDirect = (b.url && !isEmbedUrl(b.url) && (b.url.includes('.mp4') || b.url.includes('.m3u8') || b.url.includes('/api/proxy/stream') || b.url.includes('/api/transcode/stream'))) ? 1 : 0;
              if (aDirect !== bDirect) return bDirect - aDirect;
              return 0;
            });
            setSelectedStream((current) => current || pickBestStream(combined));
            return combined;
          });
        }
      },
      onDone: (data) => {
        if (!active || controller.signal.aborted) return;
        setStreamsLoading(false);
        if (Array.isArray(data?.streams) && data.streams.length > 0) {
          setAvailableStreams((prev) => {
            const map = new Map();
            for (const s of prev) {
              const key = s.url || s.externalUrl;
              if (key) map.set(key, s);
            }
            for (const s of data.streams) {
              const key = s.url || s.externalUrl;
              if (key) {
                const existing = map.get(key) || {};
                map.set(key, {
                  ...existing,
                  ...s,
                  addonId: s.addonId || existing.addonId,
                  addonName: s.addonName || existing.addonName
                });
              }
            }
            const combined = Array.from(map.values());
            combined.sort((a, b) => {
              // Priority: Custom FTP > Direct Links > Embeds
              const aFtp = isCustomFtpSource(a) ? 1 : 0;
              const bFtp = isCustomFtpSource(b) ? 1 : 0;
              if (aFtp !== bFtp) return bFtp - aFtp;
              const aEmbed = (a.url && isEmbedUrl(a.url)) ? 1 : 0;
              const bEmbed = (b.url && isEmbedUrl(b.url)) ? 1 : 0;
              if (aEmbed !== bEmbed) return aEmbed - bEmbed;
              const aDirect = (a.url && !isEmbedUrl(a.url) && (a.url.includes('.mp4') || a.url.includes('.m3u8') || a.url.includes('/api/proxy/stream') || a.url.includes('/api/transcode/stream'))) ? 1 : 0;
              const bDirect = (b.url && !isEmbedUrl(b.url) && (b.url.includes('.mp4') || b.url.includes('.m3u8') || b.url.includes('/api/proxy/stream') || b.url.includes('/api/transcode/stream'))) ? 1 : 0;
              if (aDirect !== bDirect) return bDirect - aDirect;
              return 0;
            });
            setSelectedStream((current) => current || pickBestStream(combined));
            return combined;
          });
        }
      },
      onError: () => {
        if (!active || controller.signal.aborted) return;
        api.getStreams(type, streamTargetId)
          .then((data) => {
            if (!active || controller.signal.aborted) return;
            const valid = (data || []).filter((s) => (
              s &&
              (s.url || s.externalUrl) &&
              !s.isTorrent &&
              !s.infoHash &&
              !s.url?.startsWith('magnet:') &&
              !s.externalUrl?.startsWith('magnet:') &&
              !s.externalUrl?.includes('donate') &&
              !s.name?.toLowerCase().includes('support the project')
            ));
            setAvailableStreams(valid);
            setSelectedStream((current) => current || pickBestStream(valid));
          })
          .catch(() => {})
          .finally(() => {
            if (active && !controller.signal.aborted) setStreamsLoading(false);
          });
      }
    });

    return () => {
      active = false;
      controller.abort();
      cleanup?.();
    };
  }, [type, id, activeEpisode, meta?.type]);

  const isCustomFtpSource = (s) => Boolean(s?.addonId === 'custom-ftp' || String(s?.addonId || '').startsWith('custom-ftp') || /custom[-_ ]?ftp/i.test(s?.addonName || '') || /custom[-_ ]?ftp/i.test(s?.serverName || '') || /\[CustomFTP\]/i.test(s?.name || ''));
  useEffect(() => setSaved(library.has(id)), [id]);

  useEffect(() => {
    let active = true;
    api.getSimilar(type, id)
      .then((data) => {
        if (active) setSimilarItems(data?.results || []);
      })
      .catch(() => {
        if (active) setSimilarItems([]);
      });
    return () => { active = false; };
  }, [type, id]);

  const handleActorClick = async (actor) => {
    setSelectedActor(actor);
    setActorLoading(true);
    setActorCredits(null);
    try {
      const data = await api.getPersonCredits(actor.name);
      setActorCredits(data);
    } catch {
      setActorCredits({ person: { name: actor.name, photo: actor.photo }, cast: [] });
    } finally {
      setActorLoading(false);
    }
  };

  if (loading) {
    return (
      <div className="py-32 text-center">
        <div className="mx-auto mb-4 h-10 w-10 animate-spin rounded-full border-2 border-blue-500 border-t-transparent" />
        <p className="text-sm font-semibold text-white/70">Loading movie details...</p>
      </div>
    );
  }

  if (error || !meta) {
    const fallbackTitle = id?.startsWith('cs:') ? id.split(':').pop() : (id || 'Video');
    return (
      <div className="mx-auto max-w-xl px-4 py-24 text-center">
        <div className="spatial-card rounded-3xl p-8 border border-rose-500/30 text-rose-300">
          <p className="text-base font-bold">{error || 'Details not found for this title.'}</p>
          <p className="mt-2 text-xs text-white/60">
            You can reload this page or directly start streaming sources.
          </p>
          <div className="mt-5 flex flex-wrap items-center justify-center gap-3">
            <button
              onClick={() => window.location.reload()}
              className="btn-spatial-blue rounded-xl px-5 py-2.5 text-xs font-bold text-white shadow-lg shadow-blue-600/30"
            >
              🔄 Try Again / Reload Page
            </button>
            <button
              onClick={() => setShowStreams(true)}
              className="rounded-xl bg-emerald-600 hover:bg-emerald-500 px-5 py-2.5 text-xs font-bold text-white transition shadow-lg shadow-emerald-600/30"
            >
              ▶ Play Stream Directly
            </button>
            <Link to="/" className="btn-glass rounded-xl px-4 py-2.5 text-xs font-semibold text-white/80">
              Back to Home
            </Link>
          </div>
        </div>
        {showStreams && (
          <VideoPlayer
            type={type}
            id={id}
            title={fallbackTitle}
            onClose={() => setShowStreams(false)}
          />
        )}
      </div>
    );
  }

  const title = meta.name || meta.title || 'Untitled';
  const toggleLibrary = () => {
    if (saved) library.remove(id);
    else library.add({ id, type, title, poster: meta.poster });
    setSaved(!saved);
  };

  return (
    <>
      {/* Backdrop Banner with Spatial Vignette */}
      <div className="relative -mt-6 -mx-4 sm:-mx-6 md:-mx-8 h-[40vh] min-h-[280px] overflow-hidden md:h-[48vh]">
        {meta.background && (
          <img src={meta.background} alt="" loading="lazy" decoding="async" width={1280} height={720} style={{ aspectRatio: '16 / 9' }} referrerPolicy="no-referrer" className="h-full w-full object-cover object-center" />
        )}
        <div className="absolute inset-0 bg-gradient-to-t from-[#0e1322] via-[#0e1322]/60 to-transparent" />
        <div className="absolute inset-0 bg-gradient-to-r from-[#0e1322]/90 via-transparent to-[#0e1322]/90" />
      </div>

      <main className="relative mx-auto -mt-28 max-w-7xl px-2 pb-14 md:-mt-36">
        <div className="flex flex-col gap-6 md:flex-row md:items-end">
          {/* Poster Card */}
          {meta.poster ? (
            <div className="w-40 shrink-0 rounded-2xl p-1 spatial-card border border-white/20 shadow-2xl md:w-60">
              <img
                src={meta.poster}
                alt={title}
                loading="lazy"
                decoding="async"
                width={600}
                height={900}
                style={{ aspectRatio: '2 / 3' }}
                referrerPolicy="no-referrer"
                className="w-full rounded-xl object-cover shadow-lg"
              />
            </div>
          ) : (
            <div className="grid h-60 w-40 shrink-0 place-items-center rounded-2xl spatial-card text-center p-4 text-white/50 border border-white/10 md:w-60">
              {title}
            </div>
          )}

          {/* Details Glass Card */}
          <div className="spatial-card flex-1 rounded-3xl p-6 sm:p-8 border border-white/20 bg-[#121828]/85 backdrop-blur-2xl shadow-2xl">
            <div className="flex flex-wrap items-center gap-2 mb-2.5">
              <span className="rounded-full bg-blue-600/30 px-3 py-0.5 text-[11px] font-bold uppercase tracking-wider text-blue-300 border border-blue-400/40">
                Mr Naughty Browser
              </span>
              {(meta.releaseInfo || meta.year) && (
                <span className="chip rounded-full px-2.5 py-0.5 text-xs font-semibold text-white/80">
                  {meta.releaseInfo || meta.year}
                </span>
              )}
              {meta.imdbRating && (
                <span className="chip rounded-full px-2.5 py-0.5 text-xs font-bold text-amber-300 bg-amber-500/10 border border-amber-400/30 flex items-center gap-1">
                  <span>★</span> {meta.imdbRating}
                </span>
              )}
              {meta.runtime && (
                <span className="chip rounded-full px-2.5 py-0.5 text-xs font-medium text-white/60">
                  {meta.runtime}
                </span>
              )}
            </div>

            <h1 className="text-2xl font-black tracking-tight text-white md:text-4xl drop-shadow-md">
              {title}
            </h1>

            {meta.genres?.length > 0 && (
              <div className="mt-3.5 flex flex-wrap gap-1.5">
                {meta.genres.map((genre) => (
                  <span key={genre} className="chip rounded-full px-2.5 py-0.5 text-xs text-white/80">
                    {genre}
                  </span>
                ))}
              </div>
            )}

            {meta.description && (
              <p className="mt-4 max-w-3xl text-xs sm:text-sm leading-relaxed text-slate-300">
                {meta.description}
              </p>
            )}

            {/* Horizontal Cast & Actors List ("pasha pash i tahkbe all actor and click korle odel all movie serise dekhave") */}
            {(() => {
              const seen = new Set();
              const actors = [];
              const addActor = (name, character, photo) => {
                if (!name || typeof name !== 'string') return;
                const clean = name.trim();
                if (!clean || seen.has(clean.toLowerCase())) return;
                seen.add(clean.toLowerCase());
                actors.push({ name: clean, character, photo });
              };
              if (Array.isArray(meta?.cast)) {
                for (const item of meta.cast) {
                  if (typeof item === 'string') addActor(item);
                  else if (item && typeof item === 'object') addActor(item.name || item.title, item.character || item.role, item.photo || item.avatar);
                }
              }
              if (Array.isArray(meta?.links)) {
                for (const link of meta.links) {
                  if (link?.name && (link.category?.toLowerCase() === 'cast' || link.category?.toLowerCase() === 'actors')) {
                    addActor(link.name);
                  }
                }
              }
              if (Array.isArray(meta?.credits)) {
                for (const c of meta.credits) {
                  if (typeof c === 'string') addActor(c);
                  else if (c?.name) addActor(c.name, c.character, c.photo);
                }
              }

              if (actors.length === 0) {
                return (
                  <div className="mt-5 rounded-xl bg-white/[0.02] border border-white/10 p-4 text-center">
                    <p className="text-xs text-white/50">No cast information available for this title.</p>
                  </div>
                );
              }

              return (
                <div className="mt-5">
                  <div className="flex items-center justify-between mb-2.5">
                    <div className="flex items-center gap-2">
                      <span className="h-3 w-1 rounded-full bg-blue-500" />
                      <h3 className="text-xs sm:text-sm font-bold text-white tracking-wide">
                        Starring & Cast
                      </h3>
                      <span className="text-[10px] text-white/40">
                        ({actors.length} actors · Click to view all movies & series)
                      </span>
                    </div>
                  </div>

                  <div className="grid grid-cols-1 sm:grid-cols-2 md:grid-cols-3 gap-2 max-h-60 overflow-y-auto pr-1">
                    {actors.map((actor) => (
                      <button
                        type="button"
                        key={actor.name}
                        onClick={() => handleActorClick(actor)}
                        title={`View all movies & TV series starring ${actor.name}`}
                        className="group flex items-center gap-2.5 rounded-xl bg-white/[0.04] hover:bg-blue-600/20 border border-white/10 hover:border-blue-400/50 px-3 py-2 transition-all duration-200 text-left"
                      >
                        {actor.photo ? (
                          <img
                            src={actor.photo}
                            alt={actor.name}
                            className="h-8 w-8 rounded-full object-cover border border-white/20 shrink-0"
                          />
                        ) : (
                          <div className="grid h-8 w-8 place-items-center rounded-full bg-blue-600/30 border border-blue-400/30 text-blue-300 font-bold text-xs shrink-0 group-hover:bg-blue-600 group-hover:text-white transition">
                            {actor.name.charAt(0).toUpperCase()}
                          </div>
                        )}
                        <div className="min-w-0 flex-1 text-left">
                          <p className="text-xs font-bold text-white group-hover:text-blue-300 transition-colors truncate">
                            {actor.name}
                          </p>
                          {actor.character && (
                            <p className="text-[10px] text-white/50 truncate">
                              {actor.character}
                            </p>
                          )}
                        </div>
                      </button>
                    ))}
                  </div>
                </div>
              );
            })()}

            {/* TV Series Seasons & Episodes Section */}
            {(meta.type === 'series' || type === 'series' || (meta.seasons && meta.seasons.length > 0)) && (
              <div className="mt-6 border-t border-white/10 pt-5">
                <div className="flex flex-wrap items-center justify-between gap-2 mb-3">
                  <div className="flex items-center gap-2">
                    <span className="h-3 w-1 rounded-full bg-emerald-500" />
                    <h3 className="text-xs sm:text-sm font-bold text-white tracking-wide">
                      Seasons & Episodes
                    </h3>
                    {meta.totalEpisodes > 0 && (
                      <span className="text-[10px] text-white/50">
                        ({meta.totalEpisodes} episodes)
                      </span>
                    )}
                  </div>
                  {meta.seasons && meta.seasons.length > 1 && (
                    <div className="flex items-center gap-1.5 overflow-x-auto pb-1 max-w-[280px] sm:max-w-md">
                      {meta.seasons.map((s) => (
                        <button
                          key={s.seasonNumber}
                          onClick={() => setSelectedSeason(s.seasonNumber)}
                          className={`rounded-lg px-2.5 py-1 text-[11px] font-bold transition whitespace-nowrap ${
                            selectedSeason === s.seasonNumber
                              ? 'bg-blue-600 text-white shadow-md shadow-blue-500/40 border border-blue-400'
                              : 'bg-white/5 hover:bg-white/15 text-white/70 border border-white/10'
                          }`}
                        >
                          {s.name || `Season ${s.seasonNumber}`}
                          {s.episodeCount > 0 && (
                            <span className="ml-1 opacity-60 text-[10px]">({s.episodeCount})</span>
                          )}
                        </button>
                      ))}
                    </div>
                  )}
                </div>

                {episodesLoading ? (
                  <div className="py-8 text-center">
                    <div className="mx-auto mb-2 h-6 w-6 animate-spin rounded-full border-2 border-blue-500 border-t-transparent" />
                    <p className="text-[11px] text-white/60">Loading episodes for Season {selectedSeason}...</p>
                  </div>
                ) : episodes.length === 0 ? (
                  <div className="rounded-xl bg-white/5 p-4 text-center border border-white/10 text-xs text-white/50">
                    No episode list available for Season {selectedSeason}. Click &quot;Stream Now&quot; below to search stream sources.
                  </div>
                ) : (
                  <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-3 gap-2.5 max-h-72 overflow-y-auto pr-1">
                    {episodes.map((ep) => (
                      <button
                        key={`${ep.seasonNumber}-${ep.episodeNumber}`}
                        onClick={() => {
                          setActiveEpisode({
                            id: ep.id || null,
                            season: ep.seasonNumber || selectedSeason,
                            episode: ep.episodeNumber,
                            name: ep.name
                          });
                          setSelectedStream(null);
                          setAvailableStreams([]);
                          setAddonStatuses([]);
                          setStreamsLoading(true);
                          setShowStreams(false);
                        }}
                        className={`group flex items-start gap-2.5 rounded-xl p-2 text-left transition-all ${
                          activeEpisode?.season === (ep.seasonNumber || selectedSeason) && activeEpisode?.episode === ep.episodeNumber
                            ? 'bg-blue-600/25 border border-blue-400/70'
                            : 'bg-white/[0.04] hover:bg-blue-600/20 border border-white/10 hover:border-blue-400/50'
                        }`}
                      >
                        <div className="relative h-14 w-24 shrink-0 rounded-lg overflow-hidden bg-black/60 border border-white/10">
                          {ep.stillPath ? (
                            <img src={ep.stillPath} alt="" className="h-full w-full object-cover group-hover:scale-105 transition duration-300" />
                          ) : (
                            <div className="grid h-full w-full place-items-center text-[10px] text-white/40 font-mono">
                              EP {ep.episodeNumber}
                            </div>
                          )}
                          <div className="absolute inset-0 bg-black/30 group-hover:bg-black/10 transition grid place-items-center">
                            <span className="h-5 w-5 rounded-full bg-blue-600/90 text-white grid place-items-center text-[9px] shadow-sm ml-0.5">▶</span>
                          </div>
                        </div>

                        <div className="min-w-0 flex-1">
                          <div className="flex items-center gap-1.5">
                            <span className="text-[10px] font-black text-blue-400 font-mono">
                              E{ep.episodeNumber}
                            </span>
                            <p className="text-xs font-bold text-white group-hover:text-blue-300 transition-colors truncate">
                              {ep.name || `Episode ${ep.episodeNumber}`}
                            </p>
                          </div>
                          {ep.overview && (
                            <p className="text-[10px] text-white/50 line-clamp-2 mt-0.5 leading-snug">
                              {ep.overview}
                            </p>
                          )}
                          {ep.airDate && (
                            <p className="text-[9px] text-slate-400 mt-1">
                              {ep.airDate} {ep.runtime ? `• ${ep.runtime}` : ''}
                            </p>
                          )}
                        </div>
                      </button>
                    ))}
                  </div>
                )}
              </div>
            )}

            {/* ─── Real-Time Live Streaming Sources with File Sizes & Providers ─── */}
            {(type === 'movie' || meta?.type === 'movie' || activeEpisode) && (
            <div className="mt-6 border-t border-white/10 pt-5">
              <div className="flex flex-wrap items-center justify-between gap-2 mb-3">
                <div className="flex items-center gap-2">
                  <span className="h-3 w-1 rounded-full bg-emerald-500 shadow-sm shadow-emerald-500/50" />
                  <h3 className="text-xs sm:text-sm font-bold text-white tracking-wide">
                    Live Streaming Sources & File Sizes
                  </h3>
                  {streamsLoading && (
                    <span className="flex items-center gap-1 text-[10px] text-amber-300 animate-pulse">
                      <span className="h-1.5 w-1.5 rounded-full bg-amber-400 animate-ping" />
                      Scanning MovieLinkBD, HDHub4u, PenguPlay, Sootio, CineFreak...
                    </span>
                  )}
                  {!streamsLoading && availableStreams.length > 0 && (
                    <span className="text-[10px] text-emerald-400 font-mono font-bold">
                      ({availableStreams.length} Live Sources Ready)
                    </span>
                  )}
                </div>
              </div>

              {/* Live Per-Addon Status Indicators (Clickable to pop up sources) */}
              {addonStatuses.length > 0 && (
                <div className="flex flex-wrap items-center gap-2 mb-3">
                  {addonStatuses.map((a) => (
                    <button
                      key={a.addonId}
                      type="button"
                      onClick={() => setSelectedAddonForModal(a)}
                      title={`Click to view all sources from ${a.addonName}`}
                      className={`group inline-flex items-center gap-1.5 px-3 py-1.5 rounded-xl text-[11px] font-semibold border transition-all duration-200 cursor-pointer shadow-sm hover:scale-[1.03] active:scale-95 ${
                        a.status === 'ok'
                          ? 'bg-emerald-500/15 text-emerald-200 border-emerald-500/40 hover:bg-emerald-500/25 hover:border-emerald-400 hover:shadow-emerald-500/20 shadow-md'
                          : a.status === 'failed'
                          ? 'bg-rose-500/10 text-rose-300 border-rose-500/30 hover:bg-rose-500/20'
                          : 'bg-amber-500/10 text-amber-300 border-amber-500/30 hover:bg-amber-500/20 animate-pulse'
                      }`}
                    >
                      <span
                        className={`h-2 w-2 rounded-full ${
                          a.status === 'ok' ? 'bg-emerald-400 shadow-sm shadow-emerald-400' : a.status === 'failed' ? 'bg-rose-400' : 'bg-amber-400 animate-ping'
                        }`}
                      />
                      <span className="font-bold">{a.addonName}</span>
                      {typeof a.latency === 'number' && a.latency > 0 && (
                        <span className="opacity-60 text-[9px] font-mono">{a.latency}ms</span>
                      )}
                      {a.count > 0 && (
                        <span className="rounded-md bg-emerald-500/30 border border-emerald-400/50 px-1.5 py-0.5 text-[9px] font-mono text-emerald-300 font-bold group-hover:bg-emerald-400 group-hover:text-black transition">
                          {a.count}
                        </span>
                      )}
                      <span className="text-[10px] text-white/40 group-hover:text-emerald-300 transition-colors ml-0.5">
                        ↗
                      </span>
                    </button>
                  ))}
                </div>
              )}

              {(type === 'series' || meta?.type === 'series') && !activeEpisode ? (
                <div className="rounded-2xl bg-white/[0.03] border border-white/10 p-3 text-xs text-white/50 text-center">
                  Select an episode to see sources.
                </div>
              ) : streamsLoading ? (
                <div className="rounded-2xl bg-white/[0.03] border border-white/10 p-4 text-center">
                  <div className="mx-auto mb-2 h-5 w-5 animate-spin rounded-full border-2 border-amber-400 border-t-transparent" />
                  <p className="text-xs text-white/70">Scanning live streaming addons for direct links & file sizes...</p>
                </div>
              ) : availableStreams.length === 0 ? (
                <div className="rounded-2xl bg-white/[0.03] border border-white/10 p-3 text-xs text-white/50 text-center">
                  No sources found for this episode. Try selecting another episode or click &quot;Stream Now&quot;.
                </div>
              ) : (
                <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-3 gap-2 max-h-96 overflow-y-auto pr-1">
                  {availableStreams.slice(0, showAllSources ? availableStreams.length : 10).map((s, idx) => {
                    const info = parseStreamInfo(s);
                    const isSelected = selectedStream && selectedStream.url === s.url;
                    return (
                      <button
                        key={`${s.addonId}-${s.url}-${idx}`}
                        onClick={() => {
                          setSelectedStream(s);
                          setShowStreams(true);
                        }}
                        className={`group flex items-center justify-between gap-2.5 rounded-xl p-2.5 text-left transition-all ${
                          isSelected
                            ? 'bg-blue-600/30 border border-blue-400/60 text-white'
                            : 'bg-white/[0.04] hover:bg-blue-600/20 border border-white/10 hover:border-blue-400/50 text-white/80 hover:text-white'
                        }`}
                      >
                        <div className="min-w-0 flex-1">
                          <div className="flex items-center gap-1.5">
                            <span className="h-1.5 w-1.5 rounded-full bg-emerald-400 animate-pulse" />
                            <span className="text-xs font-bold text-white group-hover:text-blue-300 truncate">
                              {info.serverName}
                            </span>
                            <span className="rounded bg-blue-500/20 px-1.5 py-0.2 text-[9px] font-black text-blue-300 border border-blue-400/30">
                              {info.resolution}
                            </span>
                            {(s.url && isEmbedUrl(s.url)) && (
                              <span className="rounded bg-amber-500/20 px-1.5 py-0.2 text-[9px] font-bold text-amber-300 border border-amber-400/30">Embed</span>
                            )}
                            {!isEmbedUrl(s.url) && s.url && (s.url.includes('.mp4') || s.url.includes('.m3u8') || s.url.includes('/api/proxy/stream') || s.url.includes('/api/transcode/stream')) && (
                              <span className="rounded bg-emerald-500/20 px-1.5 py-0.2 text-[9px] font-bold text-emerald-300 border border-emerald-400/30">Direct</span>
                            )}
                            {(s.isLive || s.type === 'live') && (
                              <span className="rounded bg-rose-500/20 px-1.5 py-0.2 text-[9px] font-bold text-rose-300 border border-rose-400/30">Live</span>
                            )}
                            {(s.status === 'ok' || s.health === 'ok' || s.checked === true || (typeof s.latency === 'number' && s.latency > 0 && !s.error)) && (
                              <span className="rounded bg-cyan-500/20 px-1.5 py-0.2 text-[9px] font-bold text-cyan-300 border border-cyan-400/30">Checked</span>
                            )}
                            {info.isDual && (
                              <span className="rounded bg-purple-500/20 px-1.5 py-0.2 text-[9px] font-bold text-purple-300 border border-purple-400/30">
                                🎧 Dual Audio
                              </span>
                            )}
                            {info.isMulti && !info.isDual && (
                              <span className="rounded bg-indigo-500/20 px-1.5 py-0.2 text-[9px] font-bold text-indigo-300 border border-indigo-400/30">
                                🎧 Multi
                              </span>
                            )}
                            {Array.isArray(info.audioLangs) && info.audioLangs.length > 0 && !info.isDual && !info.isMulti && (
                              <span className="rounded bg-cyan-500/20 px-1.5 py-0.2 text-[9px] font-bold text-cyan-300 border border-cyan-400/30">
                                🎙 {info.audioLangs.slice(0, 2).join(', ')}
                              </span>
                            )}
                          </div>
                          <p className="text-[10px] text-slate-400 truncate mt-0.5">
                            {s.title || s.description || s.name}
                          </p>
                        </div>
                        <div className="text-right shrink-0">
                          {info.size ? (
                            <span className="rounded-lg bg-emerald-500/20 px-2 py-0.5 text-[10px] font-mono font-bold text-emerald-300 border border-emerald-400/30 block">
                              💾 {info.size}
                            </span>
                          ) : (
                            <span className="rounded bg-white/10 px-1.5 py-0.5 text-[9px] text-white/60 font-mono block">
                              ⚡ Direct
                            </span>
                          )}
                          <span className="text-[9px] text-blue-400 font-bold group-hover:underline">Play ▶</span>
                        </div>
                      </button>
                    );
                  })}
                  {availableStreams.length > 10 && (
                    <button type="button" onClick={() => setShowAllSources((v) => !v)} className="col-span-full mt-1 rounded-lg bg-white/5 hover:bg-white/15 text-white/70 hover:text-white border border-white/10 px-3 py-1.5 text-[11px] font-bold transition">
                      {showAllSources ? ('Show less (' + availableStreams.length + ')') : ('Show more (' + (availableStreams.length - 10) + ' more of ' + availableStreams.length + ')')}
                    </button>
                  )}
                </div>
                )}
              </div>
            )}

            <div className="mt-6 flex flex-wrap items-center gap-3">
              <button
                onClick={() => {
                  if (!activeEpisode && (meta.type === 'series' || type === 'series')) {
                    alert('Select an episode first');
                    return;
                  }
                  if (!selectedStream && availableStreams.length > 0) {
                    setSelectedStream(availableStreams[0]);
                  }
                  setShowStreams(true);
                }}
                className="btn-spatial-blue flex items-center gap-2.5 rounded-xl px-7 py-3 text-xs sm:text-sm font-bold shadow-lg shadow-blue-600/40"
              >
                <span>▶</span> Stream Now {activeEpisode ? `(S${activeEpisode.season}E${activeEpisode.episode})` : ''}
              </button>
              <button
                onClick={() => {
                  if (!selectedStream && availableStreams.length > 0) {
                    setSelectedStream(availableStreams[0]);
                  }
                  const target = selectedStream?.url;
                  if (!target) {
                    alert('No stream selected to download');
                    return;
                  }
                  const fullUrl = target.startsWith('/') ? `${import.meta.env.VITE_API_BASE_URL || ''}${target}` : target;
                  const a = document.createElement('a');
                  a.href = fullUrl;
                  a.download = `${title || 'video'}.mp4`;
                  a.target = '_blank';
                  a.rel = 'noopener noreferrer';
                  document.body.appendChild(a);
                  a.click();
                  document.body.removeChild(a);
                }}
                className="btn-glass flex items-center gap-2 rounded-xl px-5 py-3 text-xs sm:text-sm font-bold text-emerald-300 hover:text-emerald-400 border border-emerald-500/40 hover:bg-emerald-500/10"
              >
                <span>⬇</span> Download
              </button>
              <button
                onClick={toggleLibrary}
                className="btn-glass flex items-center gap-2 rounded-xl px-5 py-3 text-xs sm:text-sm font-bold text-white/90"
              >
                {saved ? '✓ In Watchlist' : '+ Add to Watchlist'}
              </button>
            </div>

            <div className="mt-6 pt-3.5 border-t border-white/10 flex items-center justify-between text-xs text-slate-400">
              <span className="font-medium">Curated by Sakibur Rahman</span>
              <span>Mr Naughty Browser HD Player</span>
            </div>
          </div>
        </div>

        {/* ─── More Like This (Similar & Recommended Titles) ─── */}
        {similarItems.length > 0 && (
          <div className="mt-10 border-t border-white/10 pt-8">
            <div className="flex items-center justify-between mb-4">
              <div className="flex items-center gap-2.5">
                <span className="h-4 w-1.5 rounded-full bg-blue-500 shadow-sm shadow-blue-500/50" />
                <h2 className="text-base sm:text-lg md:text-xl font-bold tracking-tight text-white">
                  More Like This
                </h2>
                <span className="text-xs text-white/40 hidden sm:inline">
                  (Recommended & Similar Titles)
                </span>
              </div>
              <span className="text-xs font-mono text-blue-400">
                {similarItems.length} Titles
              </span>
            </div>

            <div className="no-scrollbar flex gap-4 overflow-x-auto pb-4 pt-1 px-1 scroll-smooth">
              {similarItems.map((item) => (
                <MovieCard key={item.id} item={item} />
              ))}
            </div>
          </div>
        )}
      </main>

      {/* ─── Direct In-Player Streaming & Resource Scanner ─── */}
      {showStreams && (
        <VideoPlayer
          type={type}
          id={activeEpisode ? (activeEpisode.id || (((id.startsWith('tt') || id.startsWith('tmdb:')) ? `${id}:${activeEpisode.season}:${activeEpisode.episode}` : id))) : id}
          title={activeEpisode ? `${title} - S${activeEpisode.season}E${activeEpisode.episode}: ${activeEpisode.name}` : title}
          poster={meta?.poster}
          stream={selectedStream}
          allStreams={availableStreams}
          onSelectStream={(s) => setSelectedStream(s)}
          onClose={() => {
            setShowStreams(false);
            setActiveEpisode(null);
            setSelectedStream(null);
          }}
        />
      )}

      {/* ─── Actor Filmography & Works Modal ─── */}
      {selectedActor && (
        <div
          className="fixed inset-0 z-50 flex items-center justify-center bg-black/85 p-3 sm:p-5 backdrop-blur-md animate-fadeIn"
          onClick={() => setSelectedActor(null)}
        >
          <div
            className="spatial-card relative max-h-[90vh] w-full max-w-4xl overflow-hidden rounded-3xl border border-white/20 bg-[#0b101e] shadow-2xl flex flex-col"
            onClick={(e) => e.stopPropagation()}
            onWheel={(e) => e.stopPropagation()}
          >
            {/* Header / Actor Profile */}
            <div className="relative border-b border-white/10 p-5 bg-gradient-to-r from-blue-900/40 via-purple-900/20 to-transparent flex items-start gap-4">
              {actorCredits?.person?.photo || selectedActor.photo ? (
                <img
                  src={actorCredits?.person?.photo || selectedActor.photo}
                  alt={selectedActor.name}
                  className="h-20 w-20 sm:h-24 sm:w-24 rounded-2xl object-cover border-2 border-blue-400/50 shadow-xl shrink-0"
                />
              ) : (
                <div className="grid h-20 w-20 sm:h-24 sm:w-24 place-items-center rounded-2xl bg-blue-600/30 border border-blue-400/40 text-blue-300 font-black text-2xl shrink-0">
                  {selectedActor.name.charAt(0)}
                </div>
              )}

              <div className="min-w-0 flex-1">
                <div className="flex items-center gap-2">
                  <span className="rounded bg-blue-500/20 px-2 py-0.5 text-[10px] font-bold uppercase tracking-wider text-blue-300 border border-blue-400/30">
                    {actorCredits?.person?.knownFor || 'Actor'}
                  </span>
                  {actorCredits?.person?.birthday && (
                    <span className="text-[11px] text-white/50">
                      Born: {String(actorCredits.person.birthday).slice(0, 4)}
                    </span>
                  )}
                </div>
                <h2 className="text-lg sm:text-2xl font-black text-white mt-1">
                  {actorCredits?.person?.name || selectedActor.name}
                </h2>
                {selectedActor.character && (
                  <p className="text-xs text-blue-300/80 mt-0.5">
                    Role: <span className="font-semibold text-white">{selectedActor.character}</span>
                  </p>
                )}
                {actorCredits?.person?.biography && (
                  <p className="text-[11px] sm:text-xs text-white/60 line-clamp-2 sm:line-clamp-3 mt-1.5 leading-relaxed">
                    {actorCredits.person.biography}
                  </p>
                )}
              </div>

              <button
                type="button"
                onClick={() => setSelectedActor(null)}
                className="grid h-8 w-8 place-items-center rounded-full bg-white/10 text-white/70 hover:bg-white/20 hover:text-white transition shrink-0"
                aria-label="Close"
              >
                ✕
              </button>
            </div>

            {/* Filmography Grid */}
            <div className="flex-1 overflow-y-auto p-4 sm:p-6" onWheel={(e) => e.stopPropagation()}>
              <div className="flex items-center justify-between mb-4">
                <div className="flex items-center gap-2">
                  <span className="h-3 w-1 rounded-full bg-emerald-500" />
                  <h3 className="text-sm font-bold text-white tracking-wide">
                    All Movies & TV Series
                  </h3>
                  <span className="text-xs text-white/40">
                    ({actorCredits?.cast?.length || 0} titles found)
                  </span>
                </div>
              </div>

              {actorLoading ? (
                <div className="py-16 text-center">
                  <div className="mx-auto mb-3 h-8 w-8 animate-spin rounded-full border-2 border-blue-500 border-t-transparent" />
                  <p className="text-xs text-white/60">Fetching full filmography for {selectedActor.name}...</p>
                </div>
              ) : !actorCredits?.cast || actorCredits.cast.length === 0 ? (
                <div className="py-12 text-center text-xs text-white/50">
                  No additional titles found for this actor.
                </div>
              ) : (
                <div className="grid grid-cols-2 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5 gap-3.5">
                  {actorCredits.cast.map((item) => (
                    <div
                      key={item.id}
                      onClick={() => setSelectedActor(null)}
                    >
                      <MovieCard item={item} />
                    </div>
                  ))}
                </div>
              )}
            </div>
          </div>
        </div>
      )}

      {/* ─── Addon Sources Popup Modal ─── */}
      {selectedAddonForModal && (
        <div
          className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-black/80 backdrop-blur-md animate-fadeIn"
          onClick={() => setSelectedAddonForModal(null)}
        >
          <div
            className="relative w-full max-w-3xl max-h-[85vh] rounded-2xl bg-[#0b1329] border border-emerald-500/40 p-5 shadow-2xl flex flex-col text-left overflow-hidden"
            onClick={(e) => e.stopPropagation()}
          >
            {/* Header */}
            <div className="flex items-center justify-between pb-4 border-b border-white/10 shrink-0">
              <div className="flex items-center gap-2.5">
                <span className="h-3 w-3 rounded-full bg-emerald-400 shadow-md shadow-emerald-400/50 animate-pulse" />
                <div>
                  <h2 className="text-base sm:text-lg font-black text-white flex items-center gap-2">
                    <span>{selectedAddonForModal.addonName}</span>
                    <span className="text-xs px-2 py-0.5 rounded-full bg-emerald-500/20 text-emerald-300 border border-emerald-400/30 font-mono font-normal">
                      {selectedAddonForModal.count || 0} Sources Found
                    </span>
                  </h2>
                  <p className="text-[11px] text-white/50 mt-0.5">
                    Click any source card below to start playing immediately in the player.
                  </p>
                </div>
              </div>
              <button
                type="button"
                onClick={() => setSelectedAddonForModal(null)}
                className="grid h-8 w-8 place-items-center rounded-xl bg-white/10 text-white hover:bg-rose-600 hover:text-white transition font-bold text-sm shadow"
                title="Close (Esc)"
              >
                ✕
              </button>
            </div>

            {/* Stream List */}
            <div className="flex-1 overflow-y-auto py-4 pr-1 space-y-2">
              {(() => {
                let modalStreams = availableStreams.filter((st) => {
                  const targetId = (selectedAddonForModal.addonId || '').toLowerCase();
                  const targetName = (selectedAddonForModal.addonName || '').toLowerCase();
                  const streamAddonId = (st.addonId || '').toLowerCase();
                  const streamAddonName = (st.addonName || '').toLowerCase();
                  const streamServer = (st.serverName || '').toLowerCase();
                  const streamFullText = `${streamAddonId} ${streamAddonName} ${streamServer} ${st.name || ''} ${st.title || ''} ${st.description || ''}`.toLowerCase();

                  if (streamAddonId && (streamAddonId === targetId || streamAddonId.includes(targetId) || targetId.includes(streamAddonId))) return true;
                  if (streamAddonName && targetName && (streamAddonName.includes(targetName) || targetName.includes(streamAddonName))) return true;

                  if (targetId.includes('moviebox') || targetName.includes('moviebox')) {
                    return streamFullText.includes('moviebox') || streamFullText.includes('dramachi');
                  }
                  if (targetId.includes('bdix') || targetName.includes('bdix') || targetName.includes('ftp')) {
                    return streamFullText.includes('bdix') || streamFullText.includes('ftp') || streamFullText.includes('dhaka') || streamFullText.includes('ctg') || streamFullText.includes('ghuri') || streamFullText.includes('ibccl') || streamFullText.includes('circle') || streamFullText.includes('roarzone') || streamFullText.includes('cloud media') || streamFullText.includes('discovery') || streamFullText.includes('tenzing');
                  }
                  if (targetId.includes('cloudstream') || targetName.includes('cloudstream')) {
                    return streamAddonId.includes('cloudstream') || streamAddonName.includes('cloudstream');
                  }
                  if (targetId.includes('hdhub') || targetName.includes('hdhub')) {
                    return streamFullText.includes('hdhub');
                  }
                  if (targetId.includes('cinefreak') || targetName.includes('cinefreak')) {
                    return streamFullText.includes('cinefreak');
                  }
                  if (targetId.includes('flix') || targetName.includes('flix')) {
                    return streamFullText.includes('flix');
                  }
                  if (targetId.includes('pengu') || targetName.includes('pengu')) {
                    return streamFullText.includes('pengu');
                  }
                  if (targetId.includes('mediafusion') || targetName.includes('mediafusion')) {
                    return streamFullText.includes('mediafusion');
                  }
                  if (targetId.includes('sootio') || targetName.includes('sootio')) {
                    return streamFullText.includes('sootio');
                  }
                  if (targetId.includes('webstreamr') || targetName.includes('webstreamr')) {
                    return streamFullText.includes('webstreamr');
                  }
                  return false;
                });

                if (modalStreams.length === 0 && Array.isArray(selectedAddonForModal.streams) && selectedAddonForModal.streams.length > 0) {
                  modalStreams = selectedAddonForModal.streams;
                }

                if (modalStreams.length === 0) {
                  return (
                    <div className="py-12 text-center text-white/60">
                      <div className="text-3xl mb-2">📡</div>
                      <p className="text-sm font-semibold">No direct streams found under this specific filter.</p>
                      <p className="text-xs text-white/40 mt-1">Try clicking on another active provider pill above or view all available sources.</p>
                      <button
                        type="button"
                        onClick={() => setSelectedAddonForModal(null)}
                        className="mt-4 px-4 py-2 rounded-xl bg-emerald-500/20 text-emerald-300 border border-emerald-400/40 text-xs font-bold hover:bg-emerald-500/30 transition shadow"
                      >
                        Browse All {availableStreams.length} Sources
                      </button>
                    </div>
                  );
                }

                return modalStreams.map((st, idx) => {
                  const info = parseStreamInfo(st);
                  const isCurrent = selectedStream && selectedStream.url === st.url;
                  return (
                    <div
                      key={`modal-stream-${st.addonId}-${st.url}-${idx}`}
                      onClick={() => {
                        setSelectedStream(st);
                        setShowStreams(true);
                        setSelectedAddonForModal(null);
                        window.scrollTo({ top: 0, behavior: 'smooth' });
                      }}
                      className={`group flex flex-col sm:flex-row sm:items-center justify-between gap-3 p-3.5 rounded-xl border transition-all cursor-pointer ${
                        isCurrent
                          ? 'bg-emerald-600/25 border-emerald-400 text-white shadow-lg shadow-emerald-500/10'
                          : 'bg-white/[0.04] hover:bg-emerald-600/15 border-white/10 hover:border-emerald-400/50 text-white/90 hover:text-white'
                      }`}
                    >
                      <div className="min-w-0 flex-1">
                        <div className="flex flex-wrap items-center gap-1.5 mb-1">
                          <span className="h-2 w-2 rounded-full bg-emerald-400" />
                          <span className="text-xs font-black text-white group-hover:text-emerald-300">
                            {info.serverName}
                          </span>
                          <span className="rounded-md bg-blue-500/20 px-2 py-0.5 text-[10px] font-black text-blue-300 border border-blue-400/30">
                            {info.resolution}
                          </span>
                          {info.isDual && (
                            <span className="rounded-md bg-purple-500/20 px-2 py-0.5 text-[10px] font-bold text-purple-300 border border-purple-400/30">
                              🎧 Dual Audio
                            </span>
                          )}
                          {info.isMulti && !info.isDual && (
                            <span className="rounded-md bg-indigo-500/20 px-2 py-0.5 text-[10px] font-bold text-indigo-300 border border-indigo-400/30">
                              🎧 Multi Audio
                            </span>
                          )}
                          {Array.isArray(info.audioLangs) && info.audioLangs.length > 0 && !info.isDual && !info.isMulti && (
                            <span className="rounded-md bg-cyan-500/20 px-2 py-0.5 text-[10px] font-bold text-cyan-300 border border-cyan-400/30">
                              🎙 {info.audioLangs.slice(0, 2).join(', ')}
                            </span>
                          )}
                          {info.size && (
                            <span className="rounded-md bg-emerald-500/20 px-2 py-0.5 text-[10px] font-mono font-bold text-emerald-300 border border-emerald-400/30">
                              💾 {info.size}
                            </span>
                          )}
                        </div>
                        <p className="text-xs text-white/70 truncate">
                          {st.title || st.description || st.name}
                        </p>
                      </div>

                      <div className="flex items-center gap-2 shrink-0 self-end sm:self-center">
                        <button
                          type="button"
                          className="rounded-xl bg-gradient-to-r from-emerald-600 to-teal-600 px-4 py-2 text-xs font-black text-white group-hover:from-emerald-500 group-hover:to-teal-500 transition shadow-md flex items-center gap-1.5"
                        >
                          <span>⚡</span>
                          <span>Play Now</span>
                        </button>
                      </div>
                    </div>
                  );
                });
              })()}
            </div>
          </div>
        </div>
      )}
    </>
  );
}
