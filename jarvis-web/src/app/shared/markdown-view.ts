import { ChangeDetectionStrategy, Component, computed, input, signal } from '@angular/core';

import { JarvisIcon } from './icon';

type InlineToken =
  | { type: 'text'; text: string }
  | { type: 'bold'; text: string }
  | { type: 'code'; text: string };

type MarkdownBlock =
  | { type: 'heading'; level: number; tokens: InlineToken[] }
  | { type: 'paragraph'; tokens: InlineToken[] }
  | { type: 'list'; ordered: boolean; items: InlineToken[][] }
  | { type: 'code'; language: string; content: string };

@Component({
  selector: 'jarvis-markdown',
  imports: [JarvisIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="md-root">
      @for (block of blocks(); track $index) {
        @switch (block.type) {
          @case ('heading') {
            <p class="md-heading" [attr.data-level]="block.level">
              @for (tok of block.tokens; track $index) {
                @if (tok.type === 'bold') { <strong>{{ tok.text }}</strong> }
                @else if (tok.type === 'code') { <code>{{ tok.text }}</code> }
                @else { {{ tok.text }} }
              }
            </p>
          }
          @case ('paragraph') {
            <p class="md-p">
              @for (tok of block.tokens; track $index) {
                @if (tok.type === 'bold') { <strong>{{ tok.text }}</strong> }
                @else if (tok.type === 'code') { <code>{{ tok.text }}</code> }
                @else { {{ tok.text }} }
              }
            </p>
          }
          @case ('list') {
            @if (block.ordered) {
              <ol class="md-list">
                @for (item of block.items; track $index) {
                  <li>
                    @for (tok of item; track $index) {
                      @if (tok.type === 'bold') { <strong>{{ tok.text }}</strong> }
                      @else if (tok.type === 'code') { <code>{{ tok.text }}</code> }
                      @else { {{ tok.text }} }
                    }
                  </li>
                }
              </ol>
            } @else {
              <ul class="md-list">
                @for (item of block.items; track $index) {
                  <li>
                    @for (tok of item; track $index) {
                      @if (tok.type === 'bold') { <strong>{{ tok.text }}</strong> }
                      @else if (tok.type === 'code') { <code>{{ tok.text }}</code> }
                      @else { {{ tok.text }} }
                    }
                  </li>
                }
              </ul>
            }
          }
          @case ('code') {
            <div class="md-code-block">
              <div class="md-code-bar">
                <span>{{ block.language || 'code' }}</span>
                <button type="button" class="copy-code" (click)="copyCode(block.content, $index)">
                  <jarvis-icon [name]="copiedIndex() === $index ? 'check' : 'copy'" [size]="13" />
                  {{ copiedIndex() === $index ? 'Đã sao chép' : 'Sao chép' }}
                </button>
              </div>
              <pre><code>{{ block.content }}</code></pre>
            </div>
          }
        }
      }
    </div>
  `,
  styles: `
    .md-root {
      display: grid;
      gap: 0.5rem;
      line-height: 1.6;
      font-size: var(--text-base);
      overflow-wrap: anywhere;
    }

    .md-p,
    .md-heading {
      margin: 0;
      white-space: pre-wrap;
    }

    .md-heading {
      font-weight: 650;
      color: var(--text-primary);
      margin-top: 0.25rem;
    }

    .md-heading[data-level='1'] { font-size: 1.12rem; }
    .md-heading[data-level='2'] { font-size: 1.04rem; }
    .md-heading[data-level='3'] { font-size: 0.98rem; }

    .md-list {
      margin: 0;
      padding-left: 1.25rem;
      display: grid;
      gap: 0.25rem;
    }

    code {
      padding: 1px 6px;
      border-radius: 4px;
      background: var(--nx-bg-subtle);
      border: 1px solid var(--nx-border-subtle);
      font-family: var(--nx-font-mono);
      font-size: 0.86em;
      color: var(--nx-text-strong);
    }

    .md-code-block {
      border: 1px solid var(--nx-border);
      border-radius: var(--nx-radius-md);
      background: var(--nx-input-bg);
      overflow: hidden;
    }

    .md-code-bar {
      display: flex;
      align-items: center;
      justify-content: space-between;
      padding: var(--nx-space-1) var(--nx-space-3);
      border-bottom: 1px solid var(--nx-border-subtle);
      background: var(--nx-bg-subtle);
      color: var(--nx-muted);
      font-family: var(--nx-font-mono);
      font-size: var(--nx-text-xs);
    }

    .copy-code {
      display: inline-flex;
      align-items: center;
      gap: var(--nx-space-1);
      padding: 2px var(--nx-space-2);
      border: 1px solid transparent;
      border-radius: var(--nx-radius-sm);
      background: transparent;
      color: var(--nx-muted);
      font: inherit;
      cursor: pointer;
    }

    .copy-code:hover {
      background: var(--nx-control-hover);
      color: var(--nx-text-strong);
    }

    pre {
      margin: 0;
      padding: var(--nx-space-3);
      overflow-x: auto;
      font-family: var(--nx-font-mono);
      font-size: var(--nx-text-sm);
      line-height: 1.5;
    }

    pre code {
      padding: 0;
      border: 0;
      background: transparent;
      color: var(--nx-text);
      font-size: inherit;
    }
  `,
})
export class MarkdownView {
  readonly content = input.required<string>();
  readonly copiedIndex = signal<number | null>(null);
  readonly blocks = computed(() => parseMarkdown(this.content()));

  copyCode(text: string, index: number): void {
    void navigator.clipboard?.writeText(text).then(() => {
      this.copiedIndex.set(index);
      setTimeout(() => {
        if (this.copiedIndex() === index) this.copiedIndex.set(null);
      }, 1600);
    });
  }
}

function parseInline(text: string): InlineToken[] {
  const tokens: InlineToken[] = [];
  const pattern = /(\*\*[^*]+\*\*|`[^`]+`)/g;
  let lastIndex = 0;
  let match: RegExpExecArray | null;
  while ((match = pattern.exec(text)) !== null) {
    if (match.index > lastIndex) {
      tokens.push({ type: 'text', text: text.slice(lastIndex, match.index) });
    }
    const raw = match[0];
    if (raw.startsWith('**')) {
      tokens.push({ type: 'bold', text: raw.slice(2, -2) });
    } else {
      tokens.push({ type: 'code', text: raw.slice(1, -1) });
    }
    lastIndex = pattern.lastIndex;
  }
  if (lastIndex < text.length) {
    tokens.push({ type: 'text', text: text.slice(lastIndex) });
  }
  return tokens;
}

function parseMarkdown(source: string): MarkdownBlock[] {
  const lines = source.replace(/\r\n/g, '\n').split('\n');
  const blocks: MarkdownBlock[] = [];
  let i = 0;

  while (i < lines.length) {
    const line = lines[i];

    if (line.trimStart().startsWith('```')) {
      const language = line.trimStart().slice(3).trim();
      const codeLines: string[] = [];
      i++;
      while (i < lines.length && !lines[i].trimStart().startsWith('```')) {
        codeLines.push(lines[i]);
        i++;
      }
      if (i < lines.length) i++;
      blocks.push({ type: 'code', language, content: codeLines.join('\n') });
      continue;
    }

    if (!line.trim()) {
      i++;
      continue;
    }

    const headingMatch = /^(#{1,3})\s+(.*)$/.exec(line);
    if (headingMatch) {
      blocks.push({
        type: 'heading',
        level: headingMatch[1].length,
        tokens: parseInline(headingMatch[2]),
      });
      i++;
      continue;
    }

    if (/^\s*[-*]\s+/.test(line)) {
      const items: InlineToken[][] = [];
      while (i < lines.length && /^\s*[-*]\s+/.test(lines[i])) {
        items.push(parseInline(lines[i].replace(/^\s*[-*]\s+/, '')));
        i++;
      }
      blocks.push({ type: 'list', ordered: false, items });
      continue;
    }

    if (/^\s*\d+\.\s+/.test(line)) {
      const items: InlineToken[][] = [];
      while (i < lines.length && /^\s*\d+\.\s+/.test(lines[i])) {
        items.push(parseInline(lines[i].replace(/^\s*\d+\.\s+/, '')));
        i++;
      }
      blocks.push({ type: 'list', ordered: true, items });
      continue;
    }

    const paraLines: string[] = [];
    while (
      i < lines.length &&
      lines[i].trim() !== '' &&
      !lines[i].trimStart().startsWith('```') &&
      !/^(#{1,3})\s+/.test(lines[i]) &&
      !/^\s*[-*]\s+/.test(lines[i]) &&
      !/^\s*\d+\.\s+/.test(lines[i])
    ) {
      paraLines.push(lines[i]);
      i++;
    }
    blocks.push({ type: 'paragraph', tokens: parseInline(paraLines.join('\n')) });
  }

  return blocks;
}

