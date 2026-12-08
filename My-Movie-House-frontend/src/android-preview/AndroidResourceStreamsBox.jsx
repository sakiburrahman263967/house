import { useMemo } from 'react';
import {
  extractStreamTags,
  sortStreamsForResourceBox,
} from './androidPrefs.js';
import {
  IconCheckCircle,
  IconCloud,
  IconErrorOutline,
  IconExpandLess,
  IconExpandMore,
  IconPlay,
  IconRefresh,
} from './AndroidIcons.jsx';

export default function AndroidResourceStreamsBox({
  streams = [],
  selectedStreamKey = null,
  addonStatuses = [],
  isLoading = false,
  isExpanded = true,
  onToggleExpand,
  onSelectStream,
  onRetrySource,
  onRefreshAll,
  title = 'Resources & Streams',
  maxListClass = 'max-h-[250px]',
}) {
  const sortedStreams = useMemo(
    () => sortStreamsForResourceBox(streams, selectedStreamKey),
    [streams, selectedStreamKey]
  );

  const failedSources = useMemo(
    () => (addonStatuses || []).filter((s) => s.status === 'error' || s.status === 'timeout'),
    [addonStatuses]
  );

  const loadingCount = useMemo(
    () => (addonStatuses || []).filter((s) => s.status === 'loading').length,
    [addonStatuses]
  );

  const subText = useMemo(() => {
    const parts = [];
    if (isLoading || loadingCount > 0) {
      parts.push(loadingCount > 0 ? `Scanning ${loadingCount} source(s)...` : 'Fetching parallel sources...');
    } else {
      parts.push('Sorted: Selected · Quality · Size');
    }
    if (failedSources.length > 0) {
      parts.push(`${failedSources.length} failed`);
    }
    return parts.join(' · ');
  }, [isLoading, loadingCount, failedSources.length]);

  return (
    <div
      className={`w-full rounded-[20px] border bg-[#0e1629]/90 p-3.5 shadow-xl transition-colors ${
        selectedStreamKey ? 'border-blue-500/45' : 'border-white/15'
      }`}
    >
      {/* Header Row — tap to collapse/expand */}
      <div className="flex items-center justify-between gap-2">
        <button
          type="button"
          onClick={onToggleExpand}
          className="flex min-w-0 flex-1 items-center gap-2.5 text-left"
        >
          {isLoading || loadingCount > 0 ? (
            <span className="h-4 w-4 shrink-0 animate-spin rounded-full border-2 border-cyan-400 border-t-transparent" />
          ) : (
            <IconCloud className="h-4 w-4 shrink-0 text-cyan-400" />
          )}
          <div className="min-w-0 flex-1">
            <div className="truncate text-[13px] font-extrabold text-white tabular-nums">
              {title} ({sortedStreams.length})
            </div>
            <div
              className={`truncate text-[10px] font-medium ${
                isLoading || loadingCount > 0 ? 'text-cyan-300' : 'text-white/50'
              }`}
            >
              {subText}
            </div>
          </div>
        </button>

        <div className="flex shrink-0 items-center gap-1.5">
          <button
            type="button"
            onClick={onRefreshAll}
            title="Refresh all sources"
            className="flex h-8 w-8 items-center justify-center rounded-full border border-white/15 bg-white/10 text-white/80 hover:bg-white/15"
          >
            <IconRefresh className="h-3.5 w-3.5" />
          </button>
          <button
            type="button"
            onClick={onToggleExpand}
            aria-label={isExpanded ? 'Collapse resources' : 'Expand resources'}
            className="flex h-8 w-8 items-center justify-center rounded-full border border-white/15 bg-white/10 text-white/80 hover:bg-white/15"
          >
            {isExpanded ? <IconExpandLess className="h-4 w-4" /> : <IconExpandMore className="h-4 w-4" />}
          </button>
        </div>
      </div>

      {/* Collapsible Self-Scrolling Body */}
      {isExpanded && (
        <div
          className={`mt-3 ${maxListClass} overflow-y-auto overscroll-contain pr-1 space-y-2`}
        >
          {/* Loading Skeleton Rows */}
          {isLoading && sortedStreams.length === 0 && (
            <div className="space-y-2 py-1">
              {[0, 1, 2].map((idx) => (
                <div
                  key={idx}
                  className="flex items-center justify-between rounded-xl border border-white/10 bg-white/[0.04] px-3 py-2.5 animate-pulse"
                >
                  <div className="space-y-1.5">
                    <div className="h-2.5 w-28 rounded bg-white/15" />
                    <div className="h-2 w-40 rounded bg-white/10" />
                  </div>
                  <div className="h-6 w-12 rounded-md bg-white/10" />
                </div>
              ))}
            </div>
          )}

          {/* Stream Rows */}
          {sortedStreams.map((stream, index) => {
            const key = stream.url || stream.externalUrl || `${stream.addonId}:${stream.name}:${index}`;
            const isSelected = Boolean(selectedStreamKey && key === selectedStreamKey);
            const tags = extractStreamTags(stream);
            const sourceLabel = stream.addonName || stream.name || 'Stream Source';
            const detailLine = [tags.quality, tags.size, tags.audioTag].filter(Boolean).join(' · ');

            return (
              <button
                key={key}
                type="button"
                onClick={() => onSelectStream?.(stream, key)}
                className={`w-full rounded-xl border px-3 py-2.5 text-left transition-colors ${
                  isSelected
                    ? 'border-blue-400/70 bg-blue-600/25'
                    : 'border-white/10 bg-white/[0.05] hover:bg-white/[0.09]'
                }`}
              >
                <div className="flex items-center justify-between gap-2">
                  <div className="min-w-0 flex-1">
                    <div className="flex items-center gap-1.5">
                      {isSelected && <IconCheckCircle className="h-3.5 w-3.5 shrink-0 text-blue-400" />}
                      <span className="truncate text-xs font-bold text-white">{sourceLabel}</span>
                    </div>
                    <div className="mt-0.5 truncate text-[11px] font-medium text-white/65 tabular-nums">
                      {detailLine || stream.title || 'Direct Stream'}
                    </div>
                  </div>
                  <span
                    className={`shrink-0 rounded-lg px-2.5 py-1 text-[10px] font-bold ${
                      isSelected
                        ? 'bg-blue-500 text-white'
                        : 'border border-white/15 bg-white/10 text-white/85'
                    }`}
                  >
                    {isSelected ? 'Selected' : 'Play'}
                  </span>
                </div>
              </button>
            );
          })}

          {/* Failed / Timed-Out Source Rows */}
          {failedSources.map((src) => (
            <div
              key={src.addonId || src.addonName}
              className="flex items-center justify-between gap-2 rounded-xl border border-rose-500/30 bg-rose-500/10 px-3 py-2"
            >
              <div className="flex min-w-0 flex-1 items-center gap-2">
                <IconErrorOutline className="h-4 w-4 shrink-0 text-rose-400" />
                <div className="min-w-0">
                  <div className="truncate text-[11px] font-semibold text-rose-200">
                    {src.addonName || src.addonId}
                  </div>
                  <div className="text-[10px] text-rose-300/80">Failed or timed out</div>
                </div>
              </div>
              <button
                type="button"
                onClick={() => onRetrySource?.(src.addonId)}
                className="shrink-0 rounded-lg border border-rose-400/40 bg-rose-500/20 px-2.5 py-1 text-[10px] font-bold text-rose-100 hover:bg-rose-500/30"
              >
                Retry
              </button>
            </div>
          ))}

          {/* Empty State */}
          {!isLoading && loadingCount === 0 && sortedStreams.length === 0 && (
            <div className="rounded-xl border border-white/10 bg-white/[0.03] px-4 py-5 text-center">
              <div className="text-xs font-semibold text-white/75">No streams found for this title</div>
              <div className="mt-1 text-[10px] text-white/45">Check enabled addons or retry all sources</div>
              <button
                type="button"
                onClick={onRefreshAll}
                className="mt-3 inline-flex items-center gap-1.5 rounded-xl bg-blue-600 px-3.5 py-1.5 text-[11px] font-bold text-white hover:bg-blue-500"
              >
                <IconPlay className="h-3 w-3" />
                <span>Retry Sources</span>
              </button>
            </div>
          )}
        </div>
      )}
    </div>
  );
}
