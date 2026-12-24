import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';

import { ToolRequest } from '../core/models/tool';
import { TaskView, Turn } from '../core/services/chat-service';
import { JarvisIcon } from './icon';

export interface SearchResultCard {
  readonly id: string;
  readonly title: string;
  readonly channel: string | null;
  readonly url: string;
  readonly safeThumbnail: string | null;
  readonly playbackLabel: string | null;
  readonly playbackTone: 'verified' | 'partial' | 'blocked' | null;
}

function safeYouTubeUrl(raw: unknown): string | null {
  if (typeof raw !== 'string') return null;
  try {
    const parsed = new URL(raw);
    if (
      parsed.protocol === 'https:' &&
      (parsed.hostname === 'www.youtube.com' || parsed.hostname === 'youtube.com')
    ) {
      return parsed.toString();
    }
  } catch {
    // Reject malformed URLs
  }
  return null;
}

function safeDataThumbnail(raw: unknown): string | null {
  if (typeof raw !== 'string') return null;
  return raw.startsWith('data:image/') ? raw : null;
}

function extractVideoId(url: string): string | null {
  try {
    const u = new URL(url);
    const v = u.searchParams.get('v');
    return v && /^[A-Za-z0-9_-]{11}$/.test(v) ? v : null;
  } catch {
    return null;
  }
}

@Component({
  selector: 'nexa-search-results',
  imports: [JarvisIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (items().length) {
      <section class="search-results" aria-label="Kết quả tìm kiếm">
        @if (verifiedChannel(); as ch) {
          <div class="channel-bar">
            <span class="channel-name">{{ ch.title }}</span>
            @if (ch.handle) {
              <span class="channel-handle">{{ ch.handle }}</span>
            }
            @if (ch.url) {
              <a
                class="channel-link"
                [href]="ch.url"
                target="_blank"
                rel="noopener noreferrer">
                Mở kênh →
              </a>
            }
          </div>
        }

        <div class="result-list">
          @for (item of items(); track item.id) {
            <a
              class="result-row"
              [href]="item.url"
              target="_blank"
              rel="noopener noreferrer">
              <div class="thumb-frame" aria-hidden="true">
                @if (item.safeThumbnail) {
                  <img [src]="item.safeThumbnail" [alt]="item.title" loading="lazy" />
                } @else {
                  <jarvis-icon name="play" [size]="15" />
                }
              </div>

              <div class="result-meta">
                <span class="result-title">{{ item.title }}</span>
                <div class="result-sub">
                  @if (item.channel) {
                    <span>{{ item.channel }}</span>
                    <span>·</span>
                  }
                  <span class="result-domain">youtube.com</span>
                </div>
              </div>

              @if (item.playbackLabel; as status) {
                <span class="playback-pill" [attr.data-tone]="item.playbackTone">
                  {{ status }}
                </span>
              }
            </a>
          }
        </div>
      </section>
    }
  `,
  styles: `
    .search-results {
      display: grid;
      gap: var(--nx-space-2);
      max-width: 580px;
    }

    .channel-bar {
      display: flex;
      align-items: center;
      flex-wrap: wrap;
      gap: var(--nx-space-2);
      font-size: var(--nx-text-sm);
      color: var(--nx-muted);
      padding: 0 2px;
    }

    .channel-name {
      font-weight: 600;
      color: var(--nx-text-strong);
    }

    .channel-handle {
      font-family: var(--nx-font-mono);
      font-size: var(--nx-text-xs);
      color: var(--nx-muted);
    }

    .channel-link {
      margin-left: auto;
      color: var(--nx-accent);
      text-decoration: none;
      font-size: var(--nx-text-sm);
      font-weight: 500;
    }

    .channel-link:hover {
      text-decoration: underline;
    }

    .result-list {
      border-radius: var(--nx-radius-lg);
      border: 1px solid var(--nx-border-subtle);
      background: var(--nx-bg-raised);
      overflow: hidden;
    }

    .result-row {
      display: flex;
      align-items: center;
      gap: var(--nx-space-3);
      padding: var(--nx-space-2) var(--nx-space-3);
      text-decoration: none;
      color: inherit;
      transition: background var(--nx-dur-2) var(--nx-ease);
    }

    .result-row + .result-row {
      border-top: 1px solid var(--nx-border-subtle);
    }

    .result-row:hover {
      background: var(--nx-bg-subtle);
    }

    .thumb-frame {
      width: 56px;
      height: 34px;
      border-radius: var(--nx-radius-sm);
      background: var(--nx-bg-subtle);
      border: 1px solid var(--nx-border-subtle);
      display: grid;
      place-items: center;
      color: var(--nx-accent);
      overflow: hidden;
      flex-shrink: 0;
    }

    .thumb-frame img {
      width: 100%;
      height: 100%;
      object-fit: cover;
      display: block;
    }

    .result-meta {
      flex: 1;
      min-width: 0;
      display: grid;
      gap: 2px;
    }

    .result-title {
      font-size: var(--nx-text-md);
      font-weight: 500;
      color: var(--nx-text-strong);
      white-space: nowrap;
      overflow: hidden;
      text-overflow: ellipsis;
    }

    .result-sub {
      display: flex;
      align-items: center;
      gap: var(--nx-space-1);
      font-size: var(--nx-text-xs);
      color: var(--nx-muted);
    }

    .playback-pill {
      padding: 2px var(--nx-space-2);
      border-radius: 9999px;
      font-size: var(--nx-text-xs);
      font-weight: 500;
      white-space: nowrap;
      flex-shrink: 0;
      border: 1px solid transparent;
    }

    .playback-pill[data-tone='verified'] {
      background: var(--nx-ok-subtle);
      color: var(--nx-ok);
    }

    .playback-pill[data-tone='partial'] {
      background: var(--nx-warn-subtle);
      color: var(--nx-warn);
    }

    .playback-pill[data-tone='blocked'] {
      background: var(--nx-danger-subtle);
      color: var(--nx-danger);
    }

    @media (forced-colors: active) {
      .result-list,
      .playback-pill {
        border: 1px solid CanvasText;
      }
    }
  `,
})
export class NexaSearchResultsComponent {
  readonly turn = input<Turn | null>(null);
  readonly task = input<TaskView | null>(null);
  readonly fallbackTool = input<ToolRequest | null>(null);

  readonly verifiedChannel = computed(() => {
    const t = this.task();
    const steps = t?.steps ?? [];
    for (const step of steps) {
      if (step.code !== 'youtube_entities' || !step.verifiedResult) continue;
      const ch = step.verifiedResult['channel'] as Record<string, unknown> | undefined;
      if (ch && typeof ch['title'] === 'string' && ch['title'].trim()) {
        return {
          title: ch['title'].trim(),
          handle: typeof ch['handle'] === 'string' ? ch['handle'] : null,
          url: safeYouTubeUrl(ch['url']),
        };
      }
    }
    const req = this.fallbackTool();
    if (req?.toolCode === 'youtube_entities' && req.execution?.output) {
      const ch = req.execution.output['channel'] as Record<string, unknown> | undefined;
      if (ch && typeof ch['title'] === 'string' && ch['title'].trim()) {
        return {
          title: ch['title'].trim(),
          handle: typeof ch['handle'] === 'string' ? ch['handle'] : null,
          url: safeYouTubeUrl(ch['url']),
        };
      }
    }
    return null;
  });

  readonly items = computed<SearchResultCard[]>(() => {
    const playbackByVideoId = new Map<string, { label: string; tone: 'verified' | 'partial' | 'blocked' }>();
    const t = this.task();
    const steps = t?.steps ?? [];
    const req = this.fallbackTool();

    const recordPlayback = (stateStr: unknown, videoId: unknown, urlStr: unknown, errStr?: unknown) => {
      const id =
        typeof videoId === 'string' && videoId
          ? videoId
          : typeof urlStr === 'string'
            ? extractVideoId(urlStr)
            : null;
      if (!id) return;
      const s = String(stateStr ?? errStr ?? '');
      if (s === 'PLAYING_VERIFIED') {
        playbackByVideoId.set(id, { label: 'Đã xác minh phát', tone: 'verified' });
      } else if (s === 'PLAYBACK_BLOCKED' || s === 'TARGET_CLOSED') {
        playbackByVideoId.set(id, { label: 'Bị chặn phát', tone: 'blocked' });
      } else if (s === 'PLAYBACK_NOT_VERIFIED' || s === 'PLAYBACK_TIMEOUT' || s === 'OPENED_NOT_VERIFIED') {
        playbackByVideoId.set(id, { label: 'Chưa xác minh phát', tone: 'partial' });
      }
    };

    for (const step of steps) {
      if ((step.code === 'youtube_media' || step.code === 'youtube_find') && step.verifiedResult) {
        recordPlayback(
          step.verifiedResult['state'],
          step.verifiedResult['videoId'],
          step.verifiedResult['url'],
          step.errorCode,
        );
      } else if ((step.code === 'youtube_media' || step.code === 'youtube_find') && step.errorCode) {
        recordPlayback(null, step.arguments?.['videoId'], step.arguments?.['url'], step.errorCode);
      } else if (step.code === 'browser_open_in' && step.state === 'SUCCEEDED' && step.verifiedResult) {
        const openedId = extractVideoId(String(step.verifiedResult['url'] ?? ''));
        if (openedId && !playbackByVideoId.has(openedId)) {
          const isPlaybackUnverified =
            step.errorCode === 'PLAYBACK_NOT_VERIFIED' ||
            this.turn()?.errorCode === 'PLAYBACK_NOT_VERIFIED';
          playbackByVideoId.set(
            openedId,
            isPlaybackUnverified
              ? { label: 'Đã gửi tới trình duyệt · Chưa xác minh phát', tone: 'partial' }
              : step.verifiedResult['launchPid'] !== undefined
                ? { label: 'Đã gửi tới trình duyệt', tone: 'verified' }
                : { label: 'Đã mở trên trình duyệt', tone: 'verified' },
          );
        }
      }
    }
    if (req && (req.toolCode === 'youtube_media' || req.toolCode === 'youtube_find')) {
      recordPlayback(
        req.execution?.output?.['state'],
        req.execution?.output?.['videoId'],
        req.execution?.output?.['url'] ?? req.arguments?.['url'],
        req.errorCode,
      );
    }

    const cards: SearchResultCard[] = [];
    const channelName = this.verifiedChannel()?.title ?? null;

    const pushRawVideos = (rawVideos: unknown) => {
      if (!Array.isArray(rawVideos)) return;
      for (const entry of rawVideos) {
        if (!entry || typeof entry !== 'object') continue;
        const row = entry as Record<string, unknown>;
        const safeUrl = safeYouTubeUrl(row['url']);
        const title = typeof row['title'] === 'string' ? row['title'].trim() : '';
        if (!safeUrl || !title) continue;
        const id = typeof row['id'] === 'string' && row['id'] ? row['id'] : extractVideoId(safeUrl) ?? safeUrl;
        const vidId = extractVideoId(safeUrl) ?? id;
        const pb = playbackByVideoId.get(vidId) ?? null;
        cards.push({
          id,
          title,
          channel: typeof row['channelTitle'] === 'string' ? row['channelTitle'] : channelName,
          url: safeUrl,
          safeThumbnail: safeDataThumbnail(row['thumbnail']),
          playbackLabel: pb?.label ?? null,
          playbackTone: pb?.tone ?? null,
        });
      }
    };

    for (const step of steps) {
      if (step.code === 'youtube_entities' && step.verifiedResult) {
        pushRawVideos(step.verifiedResult['videos']);
      }
    }
    if (!cards.length && req?.toolCode === 'youtube_entities' && req.execution?.output) {
      pushRawVideos(req.execution.output['videos']);
    }

    // Fallback: parse structured "1. Title (https://www.youtube.com/watch?v=...)" text from backend IntelligenceAnswer
    if (!cards.length) {
      const sourceText = `${this.turn()?.toolResult ?? ''}\n${this.turn()?.reply ?? ''}`;
      const regex = /^\d+\.\s+(.+?)\s+\((https:\/\/www\.youtube\.com\/watch\?v=[^)\s]+)\)$/gm;
      let match: RegExpExecArray | null;
      while ((match = regex.exec(sourceText)) !== null && cards.length < 5) {
        const safeUrl = safeYouTubeUrl(match[2]);
        if (!safeUrl || cards.some(card=>card.url===safeUrl)) continue;
        const vidId = extractVideoId(safeUrl) ?? safeUrl;
        const pb = playbackByVideoId.get(vidId) ?? null;
        cards.push({
          id: vidId,
          title: match[1].trim(),
          channel: channelName,
          url: safeUrl,
          safeThumbnail: null,
          playbackLabel: pb?.label ?? null,
          playbackTone: pb?.tone ?? null,
        });
      }
    }

    const unique = [...new Map(cards.map(card=>[card.url,card])).values()];
    // A card with a playback/navigation label is the video this turn opened. The owner asked for that video,
    // so show only it instead of every lookup candidate. Pure searches have no labels and keep the full list.
    const opened = unique.filter(card => card.playbackLabel !== null);
    return (opened.length ? opened : unique).slice(0,5);
  });
}
