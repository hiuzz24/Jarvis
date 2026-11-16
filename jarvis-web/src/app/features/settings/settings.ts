import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, DestroyRef, effect, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { concatMap, finalize, from, toArray } from 'rxjs';

import { ActionMode, ToolPermission } from '../../core/models/tool';
import { toolLabels, toolName } from '../../core/models/tool-vi';
import { requestError } from '../../core/services/auth-service';
import { DeviceFeed } from '../../core/services/device-feed';
import { SpeechService, VoiceSettings } from '../../core/services/speech-service';
import { ToolService } from '../../core/services/tool-service';
import { WorkspaceState } from '../../core/services/workspace-state';
import { JarvisIcon } from '../../shared/icon';
import { ParticleSphere } from '../../shared/particle-sphere';
import { StatusIndicator } from '../../shared/status-indicator';
import { InstalledApplications } from '../tools/installed-applications';
import { VoiceControls } from './voice-controls';

@Component({
  selector: 'jarvis-settings',
  imports: [
    DatePipe,
    FormsModule,
    InstalledApplications,
    JarvisIcon,
    ParticleSphere,
    RouterLink,
    StatusIndicator,
    VoiceControls,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <main class="settings-page" lang="vi">
      <header class="page-head">
        <div>
          <h1>Cài đặt</h1>
          <p class="sub">Quản lý AI Cloud, Voice Response, quy tắc tự động thực hiện và thiết bị Windows Agent.</p>
        </div>

        <label class="agent-picker">
          <span>Windows Agent</span>
          <select class="j-select" #device [value]="deviceId()" (change)="state.selectDevice(device.value)">
            @for (item of devices(); track item.id) {
              <option [value]="item.id">{{ item.name }} · {{ item.status }}</option>
            }
          </select>
        </label>
      </header>

      <!-- Section 1: AI & Cloud -->
      <section class="panel j-card" aria-labelledby="ai-cloud-title">
        <div class="section-head">
          <div class="title-with-icon">
            <jarvis-icon name="sparkles" [size]="18" />
            <div>
              <h2 id="ai-cloud-title">AI &amp; Cloud</h2>
              <p class="sub">Trạng thái các nhà cung cấp AI và mô hình mặc định trên Server.</p>
            </div>
          </div>
          <span class="j-badge" [class]="state.qwenSummary().configured ? 'success' : 'warning'">
            {{ state.qwenSummary().configured ? 'Qwen Cloud sẵn sàng' : 'Chế độ Mock / Cục bộ' }}
          </span>
        </div>

        <div class="providers-grid">
          @for (p of state.providers(); track p.model) {
            <article class="sub-card">
              <div class="sub-card-top">
                <strong>{{ p.model }}</strong>
                <span class="j-badge" [class]="p.available ? 'success' : 'warning'">
                  {{ p.available ? 'Khả dụng' : 'Chưa khả dụng' }}
                </span>
              </div>
              <p class="sub-meta">
                Nhà cung cấp: {{ p.id === 'mock' ? 'Mock (Phát triển)' : 'Alibaba Qwen Cloud' }}
                @if (p.model === state.defaultModel()) { · Mặc định }
              </p>
              @if (p.reason) {
                <p class="sub-meta">{{ p.reason }}</p>
              }
              @if (p.lastCheck; as chk) {
                <p class="sub-meta">
                  Kiểm tra gần nhất: {{ chk.at | date:'HH:mm:ss dd/MM' }} · {{ chk.latencyMs }} ms
                  @if (chk.errorCode) { · Lỗi: {{ chk.errorCode }} }
                </p>
              }
            </article>
          } @empty {
            <p class="sub-meta">Đang tải thông tin mô hình AI…</p>
          }
        </div>
        <p class="privacy-note">
          Khóa API bí mật được lưu an toàn trong biến môi trường phía Server và không bao giờ hiển thị trên giao diện trình duyệt.
        </p>
      </section>

      @if (deviceId()) {
        <!-- Section 2: Voice Response -->
        <section id="voice" class="panel j-card" aria-labelledby="voice-title">
          <div class="section-head">
            <div class="title-with-icon">
              <jarvis-icon name="speaker" [size]="18" />
              <div>
                <h2 id="voice-title">NEXA Voice Response</h2>
                <p class="sub">Tổng hợp giọng nói tiếng Việt qua Alibaba Cloud TTS và phát trực tiếp trên loa Windows Agent.</p>
              </div>
            </div>
            <span class="j-badge" [class]="savedVoiceEnabled() ? 'success' : ''">
              {{ savedVoiceEnabled() ? 'Đang bật' : 'Đang tắt' }}
            </span>
          </div>

          @if (!configured()) {
            <p class="error-banner" role="alert">Server chưa có API Host hoặc khóa TTS Singapore hợp lệ.</p>
          }

          <form class="voice-form" (submit)="$event.preventDefault(); saveVoice()">
            <div class="toggle-grid">
              <label class="check-card">
                <input type="checkbox" name="enabled" [(ngModel)]="voice.enabled">
                <div>
                  <strong>Bật Voice Response</strong>
                  <span>Cho phép tạo và phát phản hồi giọng nói trên Agent đã chọn.</span>
                </div>
              </label>

              <label class="check-card">
                <input type="checkbox" name="automatic" [(ngModel)]="voice.automatic">
                <div>
                  <strong>Tự động phát sau mỗi phản hồi mới</strong>
                  <span>Không tự phát lại các lượt cũ khi tải lại trang hoặc kết nối lại SSE.</span>
                </div>
              </label>
            </div>

            <div class="form-grid">
              <label class="field">
                <span>Nội dung phát</span>
                <select class="j-select" name="content" [(ngModel)]="voice.includeChat">
                  <option [ngValue]="false">Chỉ phản hồi công cụ</option>
                  <option [ngValue]="true">Công cụ và hội thoại AI</option>
                </select>
              </label>

              <label class="field">
                <span>Giọng tiếng Việt</span>
                <select class="j-select" name="voice" [(ngModel)]="voice.voice">
                  @for (item of voices(); track item.id) {
                    <option [value]="item.id">{{ item.name }}</option>
                  }
                </select>
              </label>

              <label class="field">
                <span>Tốc độ đọc (0.5 – 2.0)</span>
                <input class="j-input" name="speed" type="number" min="0.5" max="2" step="0.1" [(ngModel)]="voice.speed">
              </label>

              <label class="field">
                <span>Âm lượng phát (%)</span>
                <input class="j-input" name="volume" type="number" min="0" max="100" [(ngModel)]="voice.volume">
              </label>
            </div>

            <p class="privacy-note">
              Chỉ đọc phản hồi mới sau khi lưu. Nội dung chứa mẫu khóa bảo mật hoặc dữ liệu nhạy cảm sẽ tự động được giữ lại.
            </p>

            <div class="actions">
              <button class="j-btn" type="submit" [disabled]="voiceBusy()">
                {{ voiceBusy() ? 'Đang lưu…' : 'Lưu Voice Response' }}
              </button>
              <button
                class="j-btn secondary"
                type="button"
                [disabled]="!savedVoiceEnabled() || voiceBusy() || !online()"
                (click)="testVoice()">
                <jarvis-icon name="play" [size]="14" />
                Phát thử giọng đã lưu
              </button>
            </div>
          </form>

          <jarvis-voice-controls [device]="deviceId()" />

          <p class="usage-line">
            Hôm nay: <strong>{{ usage().calls }}</strong> lượt gọi TTS · {{ usage().characters }} ký tự ·
            {{ usage().inputTokens }} input / {{ usage().outputTokens }} output tokens
            (Giới hạn Server: 6 lượt/phút, 60 lượt/ngày, 600 ký tự/lượt).
          </p>
        </section>

        <!-- Section 3: Automatic Execution -->
        <section class="panel j-card" aria-labelledby="automatic-title">
          <div class="section-head">
            <div class="title-with-icon">
              <jarvis-icon name="shield-check" [size]="18" />
              <div>
                <h2 id="automatic-title">Tự động thực hiện</h2>
                <p class="sub">Gửi lệnh một lần. NEXA tự thực hiện đúng phạm vi bạn đã cấp, rồi chờ Windows Agent xác nhận kết quả.</p>
              </div>
            </div>
            <button
              class="j-btn danger sm"
              type="button"
              [disabled]="busy() || !trustedCount()"
              (click)="revokeAll()">
              Tắt tự thực thi · Thu hồi mọi quyền tin cậy
            </button>
          </div>

          <div class="mode-legend">
            <div class="legend-item">
              <span class="j-badge info">Luôn hỏi</span>
              <p>Mọi thao tác đều tạo hộp thoại chờ Owner bấm Cho phép hoặc Từ chối.</p>
            </div>
            <div class="legend-item">
              <span class="j-badge violet">Tin cậy theo phạm vi</span>
              <p>Tự động thực thi ngay trong phạm vi chính xác bạn đã cấp; ngoài phạm vi vẫn hỏi xác nhận.</p>
            </div>
            <div class="legend-item">
              <span class="j-badge danger">Chặn</span>
              <p>Policy Engine từ chối ngay yêu cầu, không bao giờ gửi xuống Windows Agent.</p>
            </div>
          </div>

          <p class="sub-meta">
            Hiện có <strong>{{ trustedCount() }}</strong> công cụ có quyền tin cậy. Không cấp tự động cho shell, executable tùy ý, sửa tệp hoặc thư mục mới.
          </p>

          <div class="scopes">
            @for (item of scopeTools; track item.code) {
              <article class="sub-card">
                <div class="sub-card-top">
                  <strong>{{ item.name }}</strong>
                  <span class="j-badge" [class]="modeClass(permission(item.code))">
                    {{ modeText(permission(item.code)) }}
                  </span>
                </div>

                @if (item.code === 'set_system_volume') {
                  <div class="range-inputs">
                    <label class="field">
                      <span>Âm lượng tối thiểu (%)</span>
                      <input class="j-input" type="number" min="0" max="100" [(ngModel)]="minimum">
                    </label>
                    <label class="field">
                      <span>Âm lượng tối đa (%)</span>
                      <input class="j-input" type="number" min="0" max="100" [(ngModel)]="maximum">
                    </label>
                  </div>
                  <p class="sub-meta">Chỉ mức tuyệt đối trong khoảng này được tự thực hiện. Tăng/giảm tương đối và mute vẫn cần xác nhận.</p>
                }

                <div class="actions">
                  <button class="j-btn sm" type="button" [disabled]="busy()" (click)="policy(item.code, 'TRUSTED_SCOPE')">
                    Cấp phạm vi tự động
                  </button>
                  <button class="j-btn secondary sm" type="button" [disabled]="busy()" (click)="policy(item.code, 'ALWAYS_ASK')">
                    Luôn hỏi
                  </button>
                  <button class="j-btn secondary sm" type="button" [disabled]="busy()" (click)="policy(item.code, 'BLOCKED')">
                    Chặn
                  </button>
                </div>
              </article>
            }
          </div>

          <article class="sub-card">
            <div class="sub-card-top">
              <strong>Tùy chọn Trình duyệt · Website tin cậy</strong>
              <span class="j-badge" [class]="modeClass(permission('browser_open_url'))">
                {{ modeText(permission('browser_open_url')) }}
                @if (permission('browser_open_url')?.trustedUrl; as u) { · {{ u }} }
              </span>
            </div>
            <p class="sub-meta">Kiểm soát mở trình duyệt tự động: chỉ địa chỉ được chọn mới có thể tự mở không cần xác nhận lại.</p>
            <label class="field">
              <span>Chỉ tự mở đúng địa chỉ này</span>
              <select class="j-select" [(ngModel)]="website">
                @for (url of permission('browser_open_url')?.trustedOptions ?? []; track url) {
                  <option [value]="url">{{ url }}</option>
                }
              </select>
            </label>
            <div class="actions">
              <button class="j-btn sm" type="button" [disabled]="busy() || !website" (click)="policy('browser_open_url', 'TRUSTED_SCOPE')">
                Cấp quyền website
              </button>
              <button class="j-btn secondary sm" type="button" [disabled]="busy()" (click)="policy('browser_open_url', 'ALWAYS_ASK')">
                Thu hồi · Luôn hỏi
              </button>
              <button class="j-btn secondary sm" type="button" [disabled]="busy()" (click)="policy('browser_open_url', 'BLOCKED')">
                Chặn
              </button>
            </div>
          </article>

          <jarvis-installed-applications
            [device]="deviceId()"
            [online]="online()"
            [permission]="permission('open_application')"
            (changed)="permissionChanged($event)"
            (request)="notice.set('Đã gửi yêu cầu. Xem trạng thái và phê duyệt trong Công cụ hoặc Lịch sử thực thi.')" />

          <div class="auto-history">
            <h3>Lịch sử hành động tự động gần đây</h3>
            <div class="auto-history-list">
              @for (item of automaticHistory().slice(0, 6); track item.id) {
                <div class="auto-hist-row">
                  <span>{{ name(item) }}</span>
                  <span class="j-badge">{{ labels[item.status] }}</span>
                </div>
              } @empty {
                <p class="sub-meta">Chưa có hành động tự động.</p>
              }
            </div>
          </div>
        </section>
      } @else {
        <section class="panel j-card">
          <p class="sub-meta">Ghép nối Windows Agent trước khi cấu hình Tự động thực hiện và Voice Response.</p>
          <a routerLink="/devices" class="j-btn sm">Đi tới Quản lý thiết bị</a>
        </section>
      }

      <!-- Section 4: Devices -->
      <section class="panel j-card" aria-labelledby="devices-settings-title">
        <div class="section-head">
          <div class="title-with-icon">
            <jarvis-icon name="devices" [size]="18" />
            <div>
              <h2 id="devices-settings-title">Thiết bị Windows Agent</h2>
              <p class="sub">Danh sách Agent đã ghép nối, trạng thái kết nối và khả năng công cụ được hỗ trợ.</p>
            </div>
          </div>
          <a routerLink="/devices" class="j-btn secondary sm">Ghép nối / Thu hồi thiết bị</a>
        </div>

        <div class="providers-grid">
          @for (dev of devices(); track dev.id) {
            <article class="sub-card" [class.selected-dev]="dev.id === deviceId()">
              <div class="sub-card-top">
                <strong>{{ dev.name }}</strong>
                <jarvis-status [value]="feed.connected() ? dev.status : 'UNAVAILABLE'" />
              </div>
              <p class="sub-meta">
                Nền tảng: {{ dev.platform ?? 'Windows' }} · Phiên bản: {{ dev.version ?? '—' }}
              </p>
              <p class="sub-meta">
                Heartbeat: {{ (dev.lastHeartbeatAt | date:'dd/MM/yyyy HH:mm:ss') ?? '—' }}
              </p>
              @if (dev.capabilities?.length) {
                <p class="sub-meta">Hỗ trợ {{ dev.capabilities!.length }} capability công cụ</p>
              }
              <div class="actions">
                <button
                  type="button"
                  class="j-btn secondary sm"
                  [disabled]="dev.id === deviceId()"
                  (click)="state.selectDevice(dev.id)">
                  {{ dev.id === deviceId() ? 'Đang chọn làm mặc định' : 'Chọn làm Agent mặc định' }}
                </button>
              </div>
            </article>
          } @empty {
            <p class="sub-meta">Chưa có Windows Agent nào được ghép nối.</p>
          }
        </div>
      </section>

      <!-- Section 5: Appearance & Particle Sphere -->
      <section class="panel j-card" aria-labelledby="appearance-title">
        <div class="section-head">
          <div class="title-with-icon">
            <jarvis-icon name="dashboard" [size]="18" />
            <div>
              <h2 id="appearance-title">Giao diện &amp; Particle Sphere AI Core</h2>
              <p class="sub">Tùy chỉnh tông nền tối desktop và chế độ hiển thị hiệu ứng lõi hạt Particle Sphere.</p>
            </div>
          </div>
          <span class="j-badge info">
            {{ state.themeVariant() === 'graphite' ? 'Graphite Slate' : 'Deep Navy' }}
          </span>
        </div>

        <div class="appearance-grid">
          <article class="sub-card">
            <div class="sub-card-top">
              <strong>Bảng màu Dark Mode</strong>
            </div>
            <p class="sub-meta">Giữ độ tương phản cao, bề mặt trung tính sạch và tối ưu đọc chữ tiếng Việt.</p>
            <div class="actions">
              <button
                type="button"
                class="j-btn sm"
                [class.secondary]="state.themeVariant() !== 'navy'"
                (click)="state.setThemeVariant('navy')">
                Deep Navy (Mặc định)
              </button>
              <button
                type="button"
                class="j-btn sm"
                [class.secondary]="state.themeVariant() !== 'graphite'"
                (click)="state.setThemeVariant('graphite')">
                Graphite Slate
              </button>
            </div>
          </article>

          <article class="sub-card sphere-pref-card">
            <div class="sphere-pref-copy">
              <div class="sub-card-top">
                <strong>Chất lượng Particle Sphere</strong>
                <span class="j-badge" [class]="state.effectiveSphereMode() === 'reduced' ? 'warning' : 'violet'">
                  {{ state.effectiveSphereMode() === 'reduced' ? 'Giảm chuyển động' : '60fps' }}
                </span>
              </div>
              <p class="sub-meta">
                Tự động tạm dừng khi ẩn tab hoặc ngoài khung hình; tôn trọng cài đặt prefers-reduced-motion của Windows.
              </p>
              <div class="actions">
                <button
                  type="button"
                  class="j-btn sm"
                  [class.secondary]="state.sphereQuality() !== 'auto'"
                  (click)="state.setSphereQuality('auto')">
                  Tự động theo hệ thống
                </button>
                <button
                  type="button"
                  class="j-btn sm"
                  [class.secondary]="state.sphereQuality() !== 'high'"
                  (click)="state.setSphereQuality('high')">
                  Chất lượng cao
                </button>
                <button
                  type="button"
                  class="j-btn sm"
                  [class.secondary]="state.sphereQuality() !== 'reduced'"
                  (click)="state.setSphereQuality('reduced')">
                  Tiết kiệm / Giảm chuyển động
                </button>
              </div>
            </div>
            <jarvis-particle-sphere
              [state]="state.aiState()"
              size="md"
              [quality]="state.effectiveSphereMode()" />
          </article>
        </div>
      </section>

      @if (notice()) {
        <p class="notice-banner" role="status">{{ notice() }}</p>
      }
      @if (error()) {
        <p class="error-banner" role="alert">{{ error() }}</p>
      }
    </main>
  `,
  styles: `
    .settings-page {
      display: grid;
      gap: 1.25rem;
      max-width: 1320px;
      margin-inline: auto;
    }

    .page-head {
      display: flex;
      align-items: flex-end;
      justify-content: space-between;
      flex-wrap: wrap;
      gap: 1rem;
    }

    h1 {
      margin: 0;
      font-size: var(--text-2xl);
      font-weight: 700;
    }

    .sub {
      margin: 0.25rem 0 0;
      font-size: var(--text-xs);
      color: var(--text-secondary);
    }

    .agent-picker {
      min-width: 260px;
      display: grid;
      gap: 0.3rem;
    }

    .agent-picker span {
      font-size: var(--text-xs);
      font-weight: 600;
      color: var(--text-secondary);
    }

    .panel {
      padding: 1.25rem 1.35rem;
      display: grid;
      gap: 1rem;
    }

    .section-head {
      display: flex;
      align-items: flex-start;
      justify-content: space-between;
      flex-wrap: wrap;
      gap: 0.75rem;
    }

    .title-with-icon {
      display: flex;
      align-items: flex-start;
      gap: 0.7rem;
    }

    .title-with-icon jarvis-icon {
      color: var(--accent-primary);
      margin-top: 0.2rem;
    }

    h2 {
      margin: 0;
      font-size: var(--text-lg);
      font-weight: 650;
    }

    h3 {
      margin: 0 0 0.5rem;
      font-size: var(--text-sm);
      font-weight: 620;
    }

    .providers-grid,
    .scopes {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(min(100%, 300px), 1fr));
      gap: 0.85rem;
    }

    .sub-card {
      padding: 0.95rem 1rem;
      border-radius: var(--radius-md);
      border: 1px solid var(--border-subtle);
      background: var(--surface-2);
      display: grid;
      gap: 0.55rem;
      align-content: start;
    }

    .sub-card.selected-dev {
      border-color: rgba(56, 189, 248, 0.38);
    }

    .sub-card-top {
      display: flex;
      align-items: center;
      justify-content: space-between;
      flex-wrap: wrap;
      gap: 0.5rem;
    }

    .sub-meta,
    .privacy-note,
    .usage-line {
      margin: 0;
      font-size: var(--text-xs);
      color: var(--text-secondary);
    }

    .mode-legend {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
      gap: 0.75rem;
    }

    .legend-item {
      padding: 0.75rem 0.9rem;
      border-radius: var(--radius-md);
      border: 1px solid var(--border-subtle);
      background: var(--surface-2);
      display: grid;
      gap: 0.35rem;
      justify-items: start;
    }

    .legend-item p {
      margin: 0;
      font-size: var(--text-xs);
      color: var(--text-secondary);
    }

    .voice-form {
      display: grid;
      gap: 1rem;
    }

    .toggle-grid {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(260px, 1fr));
      gap: 0.75rem;
    }

    .check-card {
      display: flex;
      align-items: flex-start;
      gap: 0.65rem;
      padding: 0.85rem;
      border-radius: var(--radius-md);
      border: 1px solid var(--border-subtle);
      background: var(--surface-2);
      cursor: pointer;
    }

    .check-card strong {
      display: block;
      font-size: var(--text-sm);
    }

    .check-card span {
      font-size: var(--text-xs);
      color: var(--text-secondary);
    }

    .form-grid,
    .range-inputs {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(200px, 1fr));
      gap: 0.75rem;
    }

    .field {
      display: grid;
      gap: 0.35rem;
    }

    .field span {
      font-size: var(--text-xs);
      font-weight: 600;
      color: var(--text-secondary);
    }

    .actions {
      display: flex;
      flex-wrap: wrap;
      gap: 0.5rem;
    }

    .auto-history-list {
      display: grid;
      gap: 0.45rem;
    }

    .auto-hist-row {
      display: flex;
      align-items: center;
      justify-content: space-between;
      padding: 0.5rem 0.75rem;
      border-radius: var(--radius-sm);
      background: var(--surface-2);
      font-size: var(--text-xs);
    }

    .appearance-grid {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(290px, 1fr));
      gap: 0.75rem;
    }

    .sphere-pref-card {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 1rem;
    }

    .sphere-pref-copy {
      display: grid;
      gap: 0.65rem;
      min-width: 0;
    }

    .notice-banner {
      margin: 0;
      padding: 0.75rem 1rem;
      border-radius: var(--radius-md);
      border: 1px solid rgba(56, 189, 248, 0.35);
      background: var(--accent-primary-soft);
      color: #bae6fd;
      font-size: var(--text-sm);
    }

    .error-banner {
      margin: 0;
      padding: 0.75rem 1rem;
      border-radius: var(--radius-md);
      border: 1px solid rgba(248, 113, 113, 0.35);
      background: var(--danger-soft);
      color: #fecaca;
      font-size: var(--text-sm);
    }
  `,
})
export class Settings {
  readonly feed = inject(DeviceFeed);
  readonly state = inject(WorkspaceState);
  private readonly tools = inject(ToolService);
  private readonly speech = inject(SpeechService);
  private readonly destroy = inject(DestroyRef);

  readonly devices = this.state.devices;
  readonly deviceId = this.state.selectedDeviceId;
  readonly online = this.state.deviceOnline;
  readonly permissions = signal<ToolPermission[]>([]);
  readonly trustedCount = computed(() => this.permissions().filter((p) => p.mode === 'TRUSTED_SCOPE').length);
  readonly automaticHistory = computed(() =>
    this.feed.toolHistory().filter((t) => t.deviceId === this.deviceId() && t.trusted),
  );
  readonly busy = signal(false);
  readonly voiceBusy = signal(false);
  readonly error = signal('');
  readonly notice = signal('');
  readonly configured = signal(false);
  readonly voices = signal<{ id: string; name: string }[]>([]);
  readonly savedVoiceEnabled = signal(false);
  readonly usage = signal({ calls: 0, characters: 0, inputTokens: 0, outputTokens: 0 });
  readonly name = toolName;
  readonly labels = toolLabels;

  minimum = 0;
  maximum = 60;
  website = '';
  voice: VoiceSettings = {
    enabled: false,
    automatic: true,
    includeChat: false,
    voice: 'longanhuan_v3.1',
    speed: 1,
    volume: 70,
  };

  readonly scopeTools = [
    { code: 'get_system_metrics', name: 'Xem CPU và RAM' },
    { code: 'get_disk_information', name: 'Xem dung lượng ổ đĩa' },
    { code: 'get_battery_information', name: 'Xem trạng thái pin' },
    { code: 'get_system_volume', name: 'Đọc âm lượng' },
    { code: 'set_system_volume', name: 'Đặt âm lượng trong phạm vi' },
  ];

  private readonly permissionRevision = computed(() => this.state.selectedDevice()?.permissionRevision);

  constructor() {
    this.speech
      .catalog()
      .pipe(takeUntilDestroyed())
      .subscribe({
        next: (c) => {
          this.configured.set(c.configured);
          this.voices.set(c.voices);
        },
        error: () => {},
      });

    effect((cleanup) => {
      const id = this.deviceId();
      if (!id) return;
      this.permissionRevision();
      const sub = this.tools.permissions(id).subscribe({
        next: (p) => {
          this.permissions.set(p);
          this.website =
            p.find((item) => item.toolCode === 'browser_open_url')?.trustedUrl ??
            p.find((item) => item.toolCode === 'browser_open_url')?.trustedOptions?.[0] ??
            '';
          const volume = p.find((item) => item.toolCode === 'set_system_volume')?.trustedScope;
          this.minimum = volume?.['minPercent'] ?? 0;
          this.maximum = volume?.['maxPercent'] ?? 60;
        },
        error: (e) => this.fail(e),
      });
      const voice = this.speech.settings(id).subscribe({
        next: (s) => {
          this.voice = { ...s };
          this.savedVoiceEnabled.set(s.enabled);
        },
        error: (e) => this.fail(e),
      });
      cleanup(() => {
        sub.unsubscribe();
        voice.unsubscribe();
      });
    });

    effect((cleanup) => {
      const id = this.deviceId();
      this.feed.speechChange();
      if (!id) return;
      const sub = this.speech.usage(id).subscribe({
        next: (u) => this.usage.set(u),
        error: () => {},
      });
      cleanup(() => sub.unsubscribe());
    });
  }

  permission(code: string) {
    return this.permissions().find((p) => p.toolCode === code);
  }

  permissionChanged(value: ToolPermission) {
    this.permissions.update((items) => items.map((p) => (p.toolCode === value.toolCode ? value : p)));
  }

  modeText(value: ToolPermission | undefined) {
    return value?.mode === 'TRUSTED_SCOPE'
      ? 'Tự động trong phạm vi đã cấp'
      : value?.allowed
        ? 'Luôn hỏi'
        : 'Đã chặn';
  }

  modeClass(value: ToolPermission | undefined) {
    return value?.mode === 'TRUSTED_SCOPE' ? 'violet' : value?.allowed ? 'info' : 'danger';
  }

  policy(code: string, mode: ActionMode) {
    if (this.busy()) return;
    const scope: Record<string, number> =
      code === 'set_system_volume' ? { minPercent: this.minimum, maxPercent: this.maximum } : {};
    if (
      mode === 'TRUSTED_SCOPE' &&
      !window.confirm(
        'Cấp quyền tự thực hiện ' +
          (this.scopeTools.find((t) => t.code === code)?.name ?? this.website) +
          ' trên thiết bị này? ' +
          (code === 'set_system_volume'
            ? `Chỉ từ ${this.minimum}% đến ${this.maximum}%.`
            : 'Bạn có thể thu hồi bất kỳ lúc nào.'),
      )
    ) {
      return;
    }
    this.busy.set(true);
    this.error.set('');
    this.tools
      .setPolicy(
        this.deviceId(),
        code,
        mode,
        mode === 'TRUSTED_SCOPE' && code === 'browser_open_url' ? this.website : undefined,
        mode === 'TRUSTED_SCOPE' && code !== 'browser_open_url' ? scope : undefined,
      )
      .pipe(
        takeUntilDestroyed(this.destroy),
        finalize(() => this.busy.set(false)),
      )
      .subscribe({
        next: (p) => this.permissionChanged(p),
        error: (e) => this.fail(e),
      });
  }

  revokeAll() {
    if (this.busy()) return;
    this.busy.set(true);
    const id = this.deviceId();
    from(this.permissions().filter((p) => p.mode === 'TRUSTED_SCOPE'))
      .pipe(
        concatMap((p) => this.tools.setPolicy(id, p.toolCode, 'ALWAYS_ASK')),
        toArray(),
        takeUntilDestroyed(this.destroy),
        finalize(() => this.busy.set(false)),
      )
      .subscribe({
        next: (items) => items.forEach((p) => this.permissionChanged(p)),
        error: (e) => this.fail(e),
      });
  }

  saveVoice() {
    if (this.voiceBusy()) return;
    if (
      this.voice.enabled &&
      !window.confirm(
        'Cho phép gửi phản hồi mới tới Alibaba Cloud TTS và phát qua loa Agent? TTS có chi phí riêng; nội dung có thể được người xung quanh nghe thấy.',
      )
    ) {
      return;
    }
    this.voiceBusy.set(true);
    this.speech
      .configure(this.deviceId(), this.voice)
      .pipe(
        takeUntilDestroyed(this.destroy),
        finalize(() => this.voiceBusy.set(false)),
      )
      .subscribe({
        next: (s) => {
          this.voice = { ...s };
          this.savedVoiceEnabled.set(s.enabled);
          this.state.updateVoiceSettings(s);
          this.notice.set('Đã lưu Voice Response.');
        },
        error: (e) => this.fail(e),
      });
  }

  testVoice() {
    this.speech
      .test(this.deviceId())
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe({
        next: () => this.notice.set('Đã gửi yêu cầu phát thử.'),
        error: (e) => this.fail(e),
      });
  }

  private fail(error: unknown) {
    this.error.set(requestError(error, 'Không cập nhật được cài đặt.'));
  }
}
