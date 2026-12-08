import { useEffect, useRef, useState } from 'react';
import { api } from '../api.js';
import MovieCard from './MovieCard.jsx';

const ROW_CACHE_PREFIX = 'mmh_row_';
const readStorage = (key, fallback = null) => {
  try { const v = localStorage.getItem(key); return v ? JSON.parse(v) : fallback; } catch { return fallback; }
};
const writeStorage = (key, value) => {
  try { localStorage.setItem(key, JSON.stringify(value)); } catch {}
};

export default function ContentRow({ catalog, onSeeMoreSite, lazy = false, isPriority = false }) {
  const [items, setItems] = useState(() => {
    // stale-while-revalidate: hydrate instantly from cache
    const cached = readStorage(ROW_CACHE_PREFIX + [catalog.addonId, catalog.type, catalog.id].join(':'));
    return Array.isArray(cached?.items) ? cached.items.slice(0, 20) : [];
  });
  const [loading, setLoading] = useState(() => {
    const cached = readStorage(ROW_CACHE_PREFIX + [catalog.addonId, catalog.type, catalog.id].join(':'));
    return !(Array.isArray(cached?.items) && cached.items.length > 0); // no spinner when cache available
  });
  const [error, setError] = useState('');
  const [isExpanded, setIsExpanded] = useState(false);
  const scrollRef = useRef(null);
  const sectionRef = useRef(null);
  const [visible, setVisible] = useState(!lazy || isPriority); // lazy rows start hidden
  const hasLoadedRef = useRef(false);

  // Task 3C-2: IntersectionObserver -> load other addon rows lazily near viewport
  useEffect(() => {
    if (!lazy || isPriority || visible) return undefined;
    const el = sectionRef.current;
    if (!el || typeof IntersectionObserver === 'undefined') { setVisible(true); return undefined; }
    const io = new IntersectionObserver((entries) => {
      if (entries.some((e) => e.isIntersecting)) { setVisible(true); io.disconnect(); }
    }, { rootMargin: '400px 0px', threshold: 0.01 });
    io.observe(el);
    return () => io.disconnect();
  }, [lazy, isPriority, visible]);

  useEffect(() => {
    if (!visible) return undefined;                 // don't fetch until near viewport (or TMDB priority)
    if (hasLoadedRef.current) return undefined;
    hasLoadedRef.current = true;
    let active = true;
    const cacheKey = ROW_CACHE_PREFIX + [catalog.addonId, catalog.type, catalog.id].join(':');
    // stale-while-revalidate: show cached, fetch fresh silently
    const cached = readStorage(cacheKey);
    if (Array.isArray(cached?.items) && cached.items.length > 0) {
      setItems(cached.items.slice(0, 20));
      setLoading(false);
    } else {
      setLoading(true);
    }
    setError('');
    api.getCatalog(catalog.addonId, catalog.type, catalog.id)
      .then((data) => {
        if (!active) return;
        const list = Array.isArray(data) ? data : [];
        setItems(list);
        writeStorage(cacheKey, { items: list.slice(0, 20), ts: Date.now() });   // cache first ~20
      })
      .catch((reason) => {
        if (active) { setItems((prev) => (prev.length ? prev : [])); setError(prev => reason.message); }
      })
      .finally(() => { if (active) setLoading(false); });
    return () => { active = false; };
  }, [catalog.addonId, catalog.type, catalog.id, visible]);

  const scroll = (direction) => {
    if (scrollRef.current) {
      const offset = direction === 'left' ? -460 : 460;
      scrollRef.current.scrollBy({ left: offset, behavior: 'smooth' });
    }
  };

  if (!loading && items.length === 0 && !error) return null;

  if (!visible && !isPriority) {
    return (
      <section ref={sectionRef} className="group/row relative mb-8" aria-hidden="true">
        <div className="mb-3.5 h-5 w-40 animate-pulse rounded bg-white/10" />
        <div className="no-scrollbar flex gap-4 overflow-x-auto pb-4 pt-1 px-1">
          {Array.from({ length: 6 }, (_, i) => (
            <div key={i} className="w-36 shrink-0 sm:w-44 md:w-48">
              <div className="aspect-[2/3] animate-pulse rounded-2xl bg-white/5 border border-white/10" />
              <div className="mt-2.5 h-3.5 w-3/4 animate-pulse rounded bg-white/10" />
            </div>
          ))}
        </div>
      </section>
    );
  }

  return (
    <section ref={sectionRef} className="group/row relative mb-8">
      <div className="mb-3.5 flex items-center justify-between">
        <div className="flex items-center gap-2.5">
          <span className="h-4 w-1.5 rounded-full bg-blue-500 shadow-sm shadow-blue-500/50" />
          <h2 className="text-base sm:text-lg md:text-xl font-bold tracking-tight text-white">{catalog.name}</h2>
          {items.length > 0 && (
            <span className="text-[11px] font-mono text-white/40 hidden sm:inline">
              ({items.length} titles)
            </span>
          )}
        </div>
        <div className="flex items-center gap-2">
          {/* Site / Addon Badge - Clickable to view all categories of this site */}
          <button
            type="button"
            onClick={() => onSeeMoreSite && onSeeMoreSite(catalog)}
            title={`Click to view all categories and sections from ${catalog.addonName}`}
            className="chip rounded-full px-2.5 py-0.5 text-[11px] font-semibold text-white/80 hover:text-white bg-white/10 hover:bg-blue-600/40 border border-white/10 hover:border-blue-400/50 transition cursor-pointer flex items-center gap-1 shadow-sm"
          >
            <span>{catalog.addonName}</span>
            <span className="text-[10px] text-blue-300 font-mono hidden sm:inline">All Categories ↗</span>
          </button>

          {/* See More Button: opens all categories of this site */}
          <button
            onClick={() => {
              if (onSeeMoreSite) {
                onSeeMoreSite(catalog);
              } else {
                setIsExpanded((prev) => !prev);
              }
            }}
            className="flex items-center gap-1 rounded-full bg-blue-600/20 hover:bg-blue-600 border border-blue-500/30 hover:border-blue-400 px-3 py-1 text-xs font-bold text-blue-300 hover:text-white transition shadow-sm cursor-pointer"
            title={`View all categories and sections from ${catalog.addonName}`}
          >
            <span>See More →</span>
          </button>

          {!isExpanded && (
            <>
              <button
                onClick={() => scroll('left')}
                aria-label="Scroll left"
                className="spatial-pill hidden sm:grid h-7 w-7 place-items-center text-xs text-white/80 hover:text-white"
              >
                ‹
              </button>
              <button
                onClick={() => scroll('right')}
                aria-label="Scroll right"
                className="spatial-pill hidden sm:grid h-7 w-7 place-items-center text-xs text-white/80 hover:text-white"
              >
                ›
              </button>
            </>
          )}
        </div>
      </div>

      {isExpanded ? (
        <div className="grid grid-cols-2 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5 xl:grid-cols-6 gap-4 py-2 animate-fadeIn">
          {items.map((item) => (
            <MovieCard key={item.id} item={item} />
          ))}
        </div>
      ) : (

      <div ref={scrollRef} className="no-scrollbar flex gap-4 overflow-x-auto pb-4 pt-1 px-1 scroll-smooth">
        {error ? (
          <div className="spatial-card w-full rounded-2xl p-5 text-center text-xs text-rose-300 border border-rose-500/20">
            {error}
          </div>
        ) : loading ? (
          Array.from({ length: 6 }, (_, index) => (
            <div key={index} className="w-36 shrink-0 sm:w-44 md:w-48">
              <div className="aspect-[2/3] animate-pulse rounded-2xl bg-white/5 border border-white/10" />
              <div className="mt-2.5 h-3.5 w-3/4 animate-pulse rounded bg-white/10" />
            </div>
          ))
        ) : (
          items.map((item) => <MovieCard key={item.id} item={item} />)
        )}
      </div>
      )}
    </section>
  );
}
