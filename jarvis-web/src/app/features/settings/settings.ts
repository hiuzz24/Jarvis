import { VoiceSessionService } from '../../core/services/voice-session-service';
import { CloudConsentPanel } from './cloud-consent-panel';
import { DatePipe } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  effect,
  inject,
  signal,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { concatMap, finalize, from, toArray } from 'rxjs';

import { ActionMode, ToolPermission } from '../../core/models/tool';
import { toolLabels, toolName } from '../../core/models/tool-vi';
import {
  legacyTabToSection,
  normalizeSettingsSection,
  sectionToLegacyTab,
} from '../../core/navigation/nexa-routes';
import { AuthService, requestError } from '../../core/services/auth-service';
import { DeviceFeed } from '../../core/services/device-feed';
import { SpeechService, VoiceSettings } from '../../core/services/speech-service';
import { ToolService } from '../../core/services/tool-service';
import {
  AmbientPosition,
  ColorModePreference,
  MotionPreference,
  ThemeVariant,
  WorkspaceState,
} from '../../core/services/workspace-state';
import { JarvisIcon, JarvisIconName } from '../../shared/icon';
import { NexaSilkEntityComponent } from '../../shared/silk-entity';
import { NexaSettingsRowComponent, NexaSwitchComponent } from '../../shared/ui/nexa-settings-row';
import { Devices } from '../devices/devices';
import { InstalledApplications } from '../tools/installed-applications';
import { GeminiSettings } from './gemini-settings';
import { VoiceControls } from './voice-controls';

type SettingsTabId = 'ai' | 'voice' | 'privacy' | 'devices' | 'appearance' | 'diagnostics';

@Component({
  selector: 'jarvis-settings',
  imports: [
    DatePipe,
    Devices,
    FormsModule,
    GeminiSettings,
    InstalledApplications,
    JarvisIcon,
    NexaSettingsRowComponent,
    NexaSilkEntityComponent,
    NexaSwitchComponent,
    RouterLink,
    VoiceControls,
    CloudConsentPanel,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="settings-backdrop" lang="vi">
      <div class="settings-window nx-glass" role="region" aria-label="Cài đặt NEXA">
        <header class="win-head">
          <span class="win-title">Cài đặt NEXA</span>
          <a routerLink="/" class="nx-icon-btn" aria-label="Đóng Cài đặt" title="Quay lại Workspace">
            <jarvis-icon name="x" [size]="16" />
          </a>
        </header>

        <div class="win-body">
          <!-- Left 240px Navigation Column -->
          <nav class="win-nav" aria-label="Danh mục cài đặt">
            @for (tab of categories; track tab.id) {
              <button
                type="button"
                class="nav-item"
                [class.active]="activeTab() === tab.id"
                (click)="selectTab(tab.id)">
                <jarvis-icon [name]="tab.icon" [size]="15" />
                <span>{{ tab.label }}</span>
              </button>
            }
          </nav>

          <!-- Right Scrollable Content Pane -->
          <main class="win-content">
            @if (notice()) {
              <p class="banner ok" role="status">{{ notice() }}</p>
            }
            @if (error()) {
              <p class="banner err" role="alert">{{ error() }}</p>
            }

            <!-- 1. AI VÀ MÔ HÌNH -->
            @if (activeTab() === 'ai') {
              <section class="panel-group" aria-labelledby="tab-ai-h">
                <header class="panel-intro">
                  <h2 id="tab-ai-h">AI và mô hình</h2>
                  <p>Cấu hình Google Gemini, Alibaba Qwen và chính sách dự phòng thực tế trên Server.</p>
                </header>

                <nexa-cloud-consent-panel />
                <jarvis-gemini-settings />

                <div class="sub-block">
                  <h3 class="sub-heading">Alibaba Qwen &amp; Danh mục mô hình Backend</h3>
                  @for (p of qwenAndMockProviders(); track p.model) {
                    <nexa-settings-row
                      [title]="p.model"
                      [description]="p.id === 'mock' ? 'Mô hình phát triển nội bộ' : 'Alibaba Cloud Qwen'"
                      [badge]="p.available ? 'Khả dụng' : 'Chưa khả dụng'"
                      [badgeTone]="p.available ? 'success' : 'warning'">
                      @if (p.model === state.defaultModel()) {
                        <span class="j-badge info">Mặc định</span>
                      }
                    </nexa-settings-row>
                  } @empty {
                    <p class="muted-note">Đang tải danh sách nhà cung cấp từ backend…</p>
                  }
                </div>
              </section>
            }

            <!-- 2. GIỌNG NÓI -->
            @if (activeTab() === 'voice') {
              <section class="panel-group" aria-labelledby="tab-voice-h">
                <header class="panel-intro">
                  <h2 id="tab-voice-h">Giọng nói</h2>
                  <p>Wake word cục bộ, micro đầu vào và cấu hình phản hồi giọng nói (TTS) trên Windows Agent.</p>
                </header>

                <nexa-settings-row
                  title="Always Listening (Wake Word &quot;Nexa&quot;)"
                  description="Dùng mô hình offline sherpa-onnx trên Windows Agent; chỉ bật khi Owner chủ động đồng ý. Thực thi đồng bộ qua Agent Tray."
                  [badge]="state.alwaysListeningOptIn() ? 'Đã cho phép opt-in' : 'Đang tắt'"
                  [badgeTone]="state.alwaysListeningOptIn() ? 'info' : ''">
                  <nexa-switch
                    ariaLabel="Cho phép Always Listening"
                    [checked]="voiceSession.enabled()"
                    (checkedChange)="voiceSession.configure($event,voiceSession.background())" />
                </nexa-settings-row>

                <nexa-settings-row
                  title="Nhận dạng tiếng Việt offline (Vosk)"
                  description="Agent cần model vosk-model-small-vn-0.4. Chỉ nhận dạng sau kích hoạt; transcript lỗi được báo rõ, không thay bằng RMS."
                  badge="Chưa khả dụng"
                  badgeTone="warning">
                </nexa-settings-row>

                <label>Chạy nền khi đóng Workspace <input type="checkbox" [checked]="voiceSession.background()" (change)="voiceSession.configure(voiceSession.enabled(),$any($event.target).checked)" /></label>
                <p role="status">{{voiceSession.notice()}}</p>
                @if (deviceId()) {
                  <form class="voice-form" (submit)="$event.preventDefault(); saveVoice()">
                    <nexa-settings-row
                      title="Bật Voice Response (Qwen TTS)"
                      [description]="configured() ? 'Đọc phản hồi bằng giọng tiếng Việt qua loa Windows Agent.' : 'Server chưa cấu hình API Host/key TTS hợp lệ.'"
                      [badge]="savedVoiceEnabled() ? 'Đang bật' : 'Đang tắt'"
                      [badgeTone]="savedVoiceEnabled() ? 'success' : ''">
                      <input type="checkbox" name="enabled" aria-label="Bật Voice Response" [(ngModel)]="voice.enabled" />
                    </nexa-settings-row>

                    <nexa-settings-row
                      title="Tự động phát sau mỗi phản hồi mới"
                      description="Không tự phát lại lịch sử cũ khi khởi động lại hoặc kết nối lại SSE.">
                      <input type="checkbox" name="automatic" aria-label="Tự động phát" [(ngModel)]="voice.automatic" />
                    </nexa-settings-row>

                    <div class="voice-selects">
                      <label class="field">
                        <span>Nội dung đọc</span>
                        <select class="nx-select" name="content" [(ngModel)]="voice.includeChat">
                          <option [ngValue]="false">Chỉ kết quả công cụ</option>
                          <option [ngValue]="true">Công cụ và hội thoại AI</option>
                        </select>
                      </label>

                      <label class="field">
                        <span>Giọng đọc từ backend</span>
                        <select class="nx-select" name="voice" [(ngModel)]="voice.voice">
                          @for (v of voices(); track v.id) {
                            <option [value]="v.id">{{ v.name }}</option>
                          } @empty {
                            <option value="longanhuan_v3.1">Chưa nạp danh sách giọng TTS</option>
                          }
                        </select>
                      </label>

                      <label class="field">
                        <span>Tốc độ (0.5 – 2.0)</span>
                        <input class="nx-input" name="speed" type="number" min="0.5" max="2" step="0.1" [(ngModel)]="voice.speed" />
                      </label>

                      <label class="field">
                        <span>Âm lượng (%)</span>
                        <input class="nx-input" name="volume" type="number" min="0" max="100" [(ngModel)]="voice.volume" />
                      </label>
                    </div>

                    <div class="row-actions">
                      <button class="nx-btn sm" type="submit" [disabled]="voiceBusy()">
                        {{ voiceBusy() ? 'Đang lưu…' : 'Lưu Voice Response' }}
                      </button>
                      <button
                        class="nx-btn secondary sm"
                        type="button"
                        [disabled]="!savedVoiceEnabled() || voiceBusy() || !online()"
                        (click)="testVoice()">
                        Phát thử giọng đã lưu
                      </button>
                    </div>
                  </form>

                  <jarvis-voice-controls [device]="deviceId()" />

                  <p class="muted-note">
                    Hôm nay: <strong>{{ usage().calls }}</strong> lượt TTS · {{ usage().characters }} ký tự (giới hạn 6 lượt/phút, 60 lượt/ngày).
                  </p>
                } @else {
                  <div class="empty-callout">
                    <span>Hãy ghép nối ít nhất một Windows Agent để cấu hình và phát giọng nói.</span>
                    <button type="button" class="nx-btn secondary sm" (click)="activeTab.set('devices')">
                      Đi tới Thiết bị
                    </button>
                  </div>
                }
              </section>
            }

            <!-- 3. QUYỀN RIÊNG TƯ VÀ BẢO MẬT -->
            @if (activeTab() === 'privacy') {
              <section class="panel-group" aria-labelledby="tab-privacy-h">
                <header class="panel-intro">
                  <h2 id="tab-privacy-h">Quyền riêng tư và bảo mật</h2>
                  <p>Tách bạch đồng thuận Cloud AI theo từng nhà cung cấp với chính sách thực thi công cụ Windows.</p>
                </header>

                <div class="sub-block">
                  <h3 class="sub-heading">Đồng thuận gửi dữ liệu Cloud AI</h3>
                  <nexa-settings-row
                    title="Google Gemini API"
                    description="Backend yêu cầu xác nhận rõ ràng cho từng lượt gửi nội dung và ngữ cảnh tới Google (chưa có Persistent Always Allow phía server)."
                    badge="Hỏi mỗi lần"
                    badgeTone="info">
                    <select class="nx-select mini-sel" aria-label="Chính sách Cloud Consent Gemini" disabled>
                      <option selected>Hỏi mỗi lần (Bắt buộc bởi Backend)</option>
                      <option>Luôn cho phép (Chưa hỗ trợ Server)</option>
                      <option>Không cho phép (Tắt Gemini ở AI)</option>
                    </select>
                  </nexa-settings-row>

                  <nexa-settings-row
                    title="Alibaba Qwen API"
                    description="Tách biệt hoàn toàn với Gemini; mọi lượt dùng Qwen Cloud đều yêu cầu cloudConsent hợp lệ."
                    badge="Hỏi mỗi lần"
                    badgeTone="info">
                    <select class="nx-select mini-sel" aria-label="Chính sách Cloud Consent Qwen" disabled>
                      <option selected>Hỏi mỗi lần (Bắt buộc bởi Backend)</option>
                      <option>Luôn cho phép (Chưa hỗ trợ Server)</option>
                      <option>Không cho phép</option>
                    </select>
                  </nexa-settings-row>
                </div>

                @if (deviceId()) {
                  <div class="sub-block">
                    <div class="sec-inline-head">
                      <h3 class="sub-heading">Phạm vi tự động hóa Windows ({{ trustedCount() }} quyền tin cậy)</h3>
                      <button
                        class="nx-btn danger sm"
                        type="button"
                        [disabled]="busy() || !trustedCount()"
                        (click)="revokeAll()">
                        Thu hồi mọi quyền tin cậy
                      </button>
                    </div>
                    <p class="muted-note">
                      Thao tác rủi ro cao hoặc ngoài phạm vi luôn yêu cầu xác nhận trực tiếp từ Owner; không tự cấp Allow All.
                    </p>

                    <nexa-settings-row
                      title="Tự động cho phép thao tác AI đề xuất"
                      description="Khi bật cho thiết bị này, AI tự chạy không cần hộp thoại với: thông tin hệ thống, âm lượng, mở ứng dụng đã xác minh danh tính, thao tác trình duyệt/YouTube và đọc trang trên YouTube, Google Search (/search), GitHub, Facebook (trừ trang đăng nhập/tài khoản/thanh toán). Mọi thao tác tệp/thư mục và đọc trang ngoài danh sách trên vẫn luôn hỏi xác nhận. Rủi ro: AI hiểu sai có thể tự mở trang, mở ứng dụng hoặc đổi âm lượng; lịch sử thực thi vẫn ghi lại đầy đủ."
                      [badge]="aiAutoApprove() ? 'Đang bật' : 'Đang tắt'"
                      [badgeTone]="aiAutoApprove() ? 'violet' : 'info'">
                      <label class="nx-switch">
                        <input
                          type="checkbox"
                          [checked]="aiAutoApprove()"
                          [disabled]="aiAutoBusy()"
                          aria-label="Tự động cho phép thao tác AI đề xuất"
                          (change)="toggleAiAutoApprove($event)" />
                        <span class="nx-switch-track" aria-hidden="true"></span>
                      </label>
                    </nexa-settings-row>

                    @for (item of scopeTools; track item.code) {
                      <nexa-settings-row
                        [title]="item.name"
                        [description]="item.code === 'set_system_volume' ? 'Mức tuyệt đối trong khoảng ' + minimum + '% – ' + maximum + '%' : 'Áp dụng cho thiết bị ' + (state.selectedDevice()?.name ?? '')"
                        [badge]="modeText(permission(item.code))"
                        [badgeTone]="modeClass(permission(item.code))">
                        <div class="policy-btns">
                          <button type="button" class="nx-btn secondary sm" [disabled]="busy()" (click)="policy(item.code, 'ALWAYS_ASK')">
                            Luôn hỏi
                          </button>
                          <button type="button" class="nx-btn secondary sm" [disabled]="busy()" (click)="policy(item.code, 'TRUSTED_SCOPE')">
                            Tin cậy
                          </button>
                          <button type="button" class="nx-btn danger sm" [disabled]="busy()" (click)="policy(item.code, 'BLOCKED')">
                            Chặn
                          </button>
                        </div>
                      </nexa-settings-row>
                    }

                    <div class="volume-range">
                      <label class="field">
                        <span>Âm lượng tin cậy tối thiểu (%)</span>
                        <input class="nx-input" type="number" min="0" max="100" [(ngModel)]="minimum" />
                      </label>
                      <label class="field">
                        <span>Âm lượng tin cậy tối đa (%)</span>
                        <input class="nx-input" type="number" min="0" max="100" [(ngModel)]="maximum" />
                      </label>
                    </div>

                    <nexa-settings-row
                      title="Website tin cậy cho công cụ mở URL chung"
                      [description]="'Chỉ mở tự động đúng URL đã duyệt trên Agent'"
                      [badge]="modeText(permission('browser_open_url'))"
                      [badgeTone]="modeClass(permission('browser_open_url'))">
                      <select class="nx-select mini-sel" aria-label="Chọn website tin cậy" [(ngModel)]="website">
                        @for (u of permission('browser_open_url')?.trustedOptions ?? []; track u) {
                          <option [value]="u">{{ u }}</option>
                        }
                      </select>
                      <button
                        type="button"
                        class="nx-btn sm"
                        [disabled]="busy() || !website"
                        (click)="policy('browser_open_url', 'TRUSTED_SCOPE')">
                        Cấp quyền
                      </button>
                      <button
                        type="button"
                        class="nx-btn secondary sm"
                        [disabled]="busy()"
                        (click)="policy('browser_open_url', 'ALWAYS_ASK')">
                        Luôn hỏi
                      </button>
                    </nexa-settings-row>

                    <nexa-settings-row
                      title="Quyền trình duyệt chỉ định"
                      [description]="namedBrowserScope()"
                      [badge]="modeText(permission('browser_open_in'))">
                      <button type="button" class="nx-btn secondary sm" [disabled]="busy()" (click)="policy('browser_open_in','ALWAYS_ASK')">Luôn hỏi</button>
                      <button type="button" class="nx-btn danger sm" [disabled]="busy()" (click)="policy('browser_open_in','BLOCKED')">Chặn</button>
                    </nexa-settings-row>

                    <jarvis-installed-applications
                      [device]="deviceId()"
                      [online]="online()"
                      [permission]="permission('open_application')"
                      (changed)="permissionChanged($event)"
                      (request)="notice.set('Đã gửi yêu cầu mở ứng dụng.')" />
                  </div>
                }

                <div class="session-footer">
                  <div>
                    <strong>Phiên đăng nhập chủ nhân</strong>
                    <p class="muted-note">{{ state.owner()?.username ?? 'Owner' }} · Phiên CSRF &amp; Cookie HttpOnly</p>
                  </div>
                  <button type="button" class="nx-btn danger sm" (click)="logout()">Đăng xuất</button>
                </div>
              </section>
            }

            <!-- 4. THIẾT BỊ -->
            @if (activeTab() === 'devices') {
              <section class="panel-group" aria-labelledby="tab-devices-h">
                <header class="panel-intro">
                  <div class="sec-inline-head">
                    <div>
                      <h2 id="tab-devices-h">Thiết bị</h2>
                      <p>Danh sách Windows Agent đã ghép nối từ backend và trạng thái kết nối thực tế.</p>
                    </div>
                  </div>
                </header>

                @for (dev of devices(); track dev.id) {
                  <nexa-settings-row
                    [title]="dev.name"
                    [description]="'Nền tảng: ' + (dev.platform ?? 'Windows') + ' · Phiên bản: ' + (dev.version ?? '—') + ' · Heartbeat: ' + ((dev.lastHeartbeatAt | date:'dd/MM HH:mm:ss') ?? 'Chưa có')"
                    [badge]="feed.connected() ? dev.status : 'OFFLINE'"
                    [badgeTone]="feed.connected() && dev.status === 'ONLINE' ? 'success' : 'warning'">
                    <button
                      type="button"
                      class="nx-btn secondary sm"
                      [disabled]="dev.id === deviceId()"
                      (click)="state.selectDevice(dev.id)">
                      {{ dev.id === deviceId() ? 'Đang chọn' : 'Chọn làm mặc định' }}
                    </button>
                  </nexa-settings-row>
                } @empty {
                  <div class="empty-callout">
                    <span>Chưa có Windows Agent nào được ghép nối.</span>
                  </div>
                }

                <jarvis-devices />
              </section>
            }

            <!-- 5. GIAO DIỆN -->
            @if (activeTab() === 'appearance') {
              <section class="panel-group" aria-labelledby="tab-appearance-h">
                <header class="panel-intro">
                  <h2 id="tab-appearance-h">Giao diện</h2>
                  <p>Tùy biến bảng màu, chế độ sáng/tối, chuyển động của Silk Entity và vị trí cửa sổ Ambient nổi.</p>
                </header>

                <nexa-settings-row
                  title="Chế độ màu sắc"
                  description="Chuyển đổi giữa nền tối, nền sáng dịu hoặc đồng bộ theo Windows."
                  [badge]="state.resolvedColorMode() === 'light' ? 'Sáng' : 'Tối'">
                  <select
                    class="nx-select mini-sel"
                    aria-label="Chế độ màu sắc"
                    [value]="state.colorModePreference()"
                    (change)="setColorMode($any($event.target).value)">
                    <option value="dark">Tối</option>
                    <option value="light">Sáng</option>
                    <option value="system">Theo hệ thống</option>
                  </select>
                </nexa-settings-row>

                <div class="theme-grid">
                  @for (t of themes; track t.id) {
                    <button
                      type="button"
                      class="theme-card nx-glass-subtle"
                      [class.selected]="state.themeVariant() === t.id"
                      (click)="state.setThemeVariant(t.id)">
                      <span class="theme-title">{{ t.label }}</span>
                      <span class="theme-sub">{{ t.sub }}</span>
                    </button>
                  }
                </div>

                <nexa-settings-row
                  title="Giảm chuyển động (Reduced Motion)"
                  description="Tối giản sóng thở Silk Entity và chuyển đổi nhanh theo cài đặt Windows hoặc lựa chọn thủ công."
                  [badge]="state.reducedMotion() ? 'Đang bật' : 'Tiêu chuẩn'">
                  <select
                    class="nx-select mini-sel"
                    aria-label="Chế độ chuyển động"
                    [value]="state.motionPreference()"
                    (change)="state.setSphereQuality($any($event.target).value)">
                    <option value="auto">Tự động theo hệ thống</option>
                    <option value="high">Chuyển động đầy đủ</option>
                    <option value="reduced">Giảm chuyển động</option>
                  </select>
                </nexa-settings-row>

                <nexa-settings-row
                  title="Vị trí cửa sổ Ambient"
                  description="Vị trí neo mặc định của cửa sổ trợ lý giọng nói trên màn hình Windows."
                  [badge]="state.ambientPosition()">
                  <select
                    class="nx-select mini-sel"
                    aria-label="Vị trí cửa sổ Ambient"
                    [value]="state.ambientPosition()"
                    (change)="state.setAmbientPosition($any($event.target).value)">
                    <option value="bottom-center">Giữa dưới (Bottom Center)</option>
                    <option value="bottom-right">Góc dưới phải (Bottom Right)</option>
                    <option value="free-float">Lơ lửng tự do (Free Float)</option>
                  </select>
                </nexa-settings-row>

                <div class="silk-preview">
                  <nexa-silk-entity
                    size="md"
                    [state]="state.aiState()"
                    [reduced]="state.reducedMotion()" />
                  <div>
                    <strong>Xem trước Silk Entity</strong>
                    <p class="muted-note">{{ state.aiStateInfo().label }} · Đã lưu bền vững qua khởi động lại</p>
                  </div>
                </div>
              </section>
            }

            <!-- 6. CHẨN ĐOÁN -->
            @if (activeTab() === 'diagnostics') {
              <section class="panel-group" aria-labelledby="tab-diag-h">
                <header class="panel-intro">
                  <div class="sec-inline-head">
                    <div>
                      <h2 id="tab-diag-h">Chẩn đoán</h2>
                      <p>Telemetry hệ thống, trạng thái Agent, Build Parity và lịch sử thực thi gần nhất.</p>
                    </div>
                    <button type="button" class="nx-btn secondary sm" (click)="state.loadBuildMeta()">
                      Làm mới Manifest
                    </button>
                  </div>
                </header>

                <nexa-settings-row
                  title="NEXA Core Server &amp; Event Stream"
                  [description]="'Môi trường: ' + (state.isDesktopShell() ? 'Tauri Desktop WebView2 (127.0.0.1:8080)' : 'Trình duyệt Web')"
                  [badge]="feed.connected() ? 'SSE Đã kết nối' : 'Đang kết nối lại'"
                  [badgeTone]="feed.connected() ? 'success' : 'warning'">
                </nexa-settings-row>

                <nexa-settings-row
                  title="Windows Native Agent"
                  [description]="state.selectedDevice()?.name ?? 'Chưa chọn hoặc chưa ghép nối Agent'"
                  [badge]="online() ? 'ONLINE' : 'OFFLINE'"
                  [badgeTone]="online() ? 'success' : 'warning'">
                </nexa-settings-row>

                <nexa-settings-row
                  title="Build &amp; Asset Parity"
                  [description]="'Build ID: ' + (state.buildMeta()?.buildId ?? 'ng serve / dev') + ' · Main: ' + (state.buildMeta()?.mainJs ?? 'local')"
                  [badge]="state.buildMeta()?.brand ?? 'NEXA'"
                  badgeTone="info">
                </nexa-settings-row>

                <nexa-settings-row
                  title="Model thực tế &amp; Fallback"
                  [description]="'Mặc định: ' + state.defaultModel() + ' · Lần chạy cuối: ' + (state.latestTurn()?.actualModel ?? 'Chưa có')"
                  [badge]="state.geminiConfigured() ? 'Gemini Sẵn sàng' : 'Gemini Chưa cấu hình'">
                </nexa-settings-row>

                <div class="sub-block">
                  <h3 class="sub-heading">Lịch sử yêu cầu công cụ gần đây ({{ feed.toolHistory().length }})</h3>
                  @for (req of feed.toolHistory().slice(0, 6); track req.id) {
                    <nexa-settings-row
                      [title]="name(req)"
                      [description]="(req.createdAt | date:'dd/MM HH:mm:ss') + ' · ' + req.deviceName"
                      [badge]="labels[req.status]"
                      [badgeTone]="req.status === 'SUCCEEDED' ? 'success' : req.status === 'FAILED' || req.status === 'DENIED' ? 'danger' : 'info'">
                    </nexa-settings-row>
                  } @empty {
                    <p class="muted-note">Chưa có yêu cầu công cụ nào trong phiên.</p>
                  }
                </div>
              </section>
            }
          </main>
        </div>
      </div>
    </div>
  `,
  styles: `
    :host {
      display: flex;
      flex: 1;
      min-height: 0;
      width: 100%;
    }

    .settings-backdrop {
      flex: 1;
      min-height: 0;
      display: flex;
      align-items: center;
      justify-content: center;
      padding: 1rem;
      overflow: hidden;
    }

    .settings-window {
      width: min(960px, 100%);
      height: min(720px, calc(100dvh - 88px));
      border-radius: 1.5rem;
      border: 1px solid var(--nx-border);
      background: var(--nx-glass);
      box-shadow: var(--nx-shadow-window);
      display: flex;
      flex-direction: column;
      overflow: hidden;
    }

    .win-head {
      height: 48px;
      padding: 0 1.25rem;
      flex-shrink: 0;
      display: flex;
      align-items: center;
      justify-content: space-between;
      border-bottom: 1px solid var(--nx-border-faint);
      background: rgba(14, 16, 23, 0.72);
    }

    .win-title {
      font-family: var(--nx-font-display);
      font-size: 0.78rem;
      font-weight: 600;
      letter-spacing: 0.04em;
      color: var(--nx-text);
    }

    .win-body {
      flex: 1;
      min-height: 0;
      display: flex;
    }

    .win-nav {
      width: 240px;
      flex-shrink: 0;
      padding: 0.75rem;
      border-right: 1px solid var(--nx-border-faint);
      background: rgba(10, 12, 18, 0.56);
      display: grid;
      align-content: start;
      gap: 0.25rem;
      overflow-y: auto;
    }

    .nav-item {
      width: 100%;
      padding: 0.58rem 0.8rem;
      border-radius: 0.75rem;
      border: 0;
      background: transparent;
      color: var(--nx-text-secondary);
      font-family: var(--nx-font-sans);
      font-size: 0.78rem;
      font-weight: 520;
      display: flex;
      align-items: center;
      gap: 0.65rem;
      text-align: left;
      cursor: pointer;
      transition: background 140ms ease, color 140ms ease;
    }

    .nav-item:hover {
      background: rgba(255, 255, 255, 0.055);
      color: var(--nx-text);
    }

    .nav-item.active {
      background: rgba(255, 255, 255, 0.1);
      color: var(--nx-text);
    }

    .win-content {
      flex: 1;
      min-width: 0;
      overflow-y: auto;
      padding: 1.5rem 1.75rem;
      display: grid;
      align-content: start;
      gap: 1rem;
    }

    @media (max-width: 780px) {
      .win-body {
        flex-direction: column;
      }
      .win-nav {
        width: 100%;
        border-right: 0;
        border-bottom: 1px solid var(--nx-border-faint);
        display: flex;
        flex-wrap: nowrap;
        overflow-x: auto;
        padding: 0.55rem 0.75rem;
      }
      .nav-item {
        width: auto;
        white-space: nowrap;
      }
    }

    .panel-group {
      display: grid;
      gap: 0.9rem;
    }

    .panel-intro h2 {
      margin: 0;
      font-family: var(--nx-font-display);
      font-size: 0.95rem;
      font-weight: 600;
      color: var(--nx-text);
    }

    .panel-intro p {
      margin: 0.2rem 0 0;
      font-size: 0.76rem;
      color: var(--nx-text-muted);
    }

    .sub-block {
      display: grid;
      gap: 0.45rem;
      margin-top: 0.55rem;
    }

    .sub-heading {
      margin: 0.35rem 0 0.1rem;
      font-family: var(--nx-font-display);
      font-size: 0.7rem;
      font-weight: 600;
      letter-spacing: 0.06em;
      text-transform: uppercase;
      color: var(--nx-text-muted);
    }

    .sec-inline-head {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 0.75rem;
      flex-wrap: wrap;
    }

    .mini-sel {
      min-width: 205px;
      padding: 0.38rem 0.65rem;
      font-size: 0.76rem;
    }

    .voice-form {
      display: grid;
      gap: 0.45rem;
    }

    .voice-selects,
    .volume-range {
      padding: 0.85rem 0.1rem;
      border-bottom: 1px solid var(--nx-border-faint);
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(175px, 1fr));
      gap: 0.75rem;
    }

    .field {
      display: grid;
      gap: 0.3rem;
    }

    .field span {
      font-size: 0.72rem;
      color: var(--nx-text-secondary);
    }

    .row-actions,
    .policy-btns {
      display: flex;
      flex-wrap: wrap;
      gap: 0.45rem;
    }

    .theme-grid {
      display: grid;
      grid-template-columns: repeat(3, minmax(0, 1fr));
      gap: 0.65rem;
    }

    @media (max-width: 600px) {
      .theme-grid {
        grid-template-columns: 1fr;
      }
    }

    .theme-card {
      padding: 0.85rem 0.75rem;
      border-radius: 0.875rem;
      border: 1px solid var(--nx-border);
      display: grid;
      gap: 0.2rem;
      text-align: center;
      cursor: pointer;
      transition: border-color 150ms ease, background 150ms ease;
    }

    .theme-card.selected {
      border-color: var(--nx-lavender);
      background: color-mix(in srgb, var(--nx-lavender) 14%, transparent);
    }

    .theme-title {
      font-size: 0.8rem;
      font-weight: 560;
      color: var(--nx-text);
    }

    .theme-sub {
      font-size: 0.69rem;
      color: var(--nx-text-muted);
    }

    .silk-preview {
      padding: 0.85rem 0.1rem;
      border-bottom: 1px solid var(--nx-border-faint);
      display: flex;
      align-items: center;
      gap: 0.85rem;
    }

    .empty-callout,
    .session-footer {
      padding: 0.85rem 0.1rem;
      border-top: 1px solid var(--nx-border-faint);
      display: flex;
      align-items: center;
      justify-content: space-between;
      flex-wrap: wrap;
      gap: 0.75rem;
      font-size: 0.78rem;
      color: var(--nx-text-secondary);
    }

    .muted-note {
      margin: 0;
      font-size: 0.74rem;
      color: var(--nx-text-muted);
    }

    .banner {
      margin: 0;
      padding: 0.58rem 0.85rem;
      border-radius: 0.75rem;
      font-size: 0.76rem;
    }

    .banner.ok {
      background: var(--nx-success-soft);
      color: var(--nx-success);
    }

    .banner.err {
      background: var(--nx-danger-soft);
      color: #fecaca;
    }
  `,
})
export class Settings {
  private readonly auth = inject(AuthService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  readonly feed = inject(DeviceFeed);
  readonly voiceSession=inject(VoiceSessionService);
  readonly state = inject(WorkspaceState);
  private readonly tools = inject(ToolService);
  private readonly speech = inject(SpeechService);
  private readonly destroy = inject(DestroyRef);

  readonly activeTab = signal<SettingsTabId>('ai');
  readonly categories: { id: SettingsTabId; label: string; icon: JarvisIconName }[] = [
    { id: 'ai', label: 'AI và mô hình', icon: 'sparkles' },
    { id: 'voice', label: 'Giọng nói', icon: 'mic' },
    { id: 'privacy', label: 'Quyền riêng tư và bảo mật', icon: 'shield-check' },
    { id: 'devices', label: 'Thiết bị', icon: 'devices' },
    { id: 'appearance', label: 'Giao diện', icon: 'sliders' },
    { id: 'diagnostics', label: 'Chẩn đoán', icon: 'cpu' },
  ];

  readonly themes: { id: ThemeVariant; label: string; sub: string }[] = [
    { id: 'ethereal', label: 'Ethereal Minimal', sub: 'Mặc định' },
    { id: 'humanized', label: 'Humanized', sub: 'Tông ấm' },
    { id: 'monochrome', label: 'Monochrome', sub: 'Đơn sắc' },
  ];

  readonly devices = this.state.devices;
  readonly deviceId = this.state.selectedDeviceId;
  readonly online = this.state.deviceOnline;
  readonly qwenAndMockProviders = computed(() =>
    this.state.providers().filter((p) => p.id !== 'gemini'),
  );

  readonly permissions = signal<ToolPermission[]>([]);
  readonly trustedCount = computed(
    () => this.permissions().filter((p) => p.mode === 'TRUSTED_SCOPE').length,
  );
  readonly busy = signal(false);
  readonly aiAutoApprove = signal(false);
  readonly aiAutoBusy = signal(false);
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

  private readonly permissionRevision = computed(
    () => this.state.selectedDevice()?.permissionRevision,
  );

  constructor() {
    this.route.paramMap.pipe(takeUntilDestroyed()).subscribe((params) => {
      const section = normalizeSettingsSection(params.get('section'));
      this.activeTab.set(sectionToLegacyTab(section));
    });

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
      if (!id) {
        this.aiAutoApprove.set(false);
        return;
      }
      this.permissionRevision();
      this.aiAutoApprove.set(false);
      const sub = this.tools.permissions(id).subscribe({
        next: (p) => {
          this.permissions.set(p);
          this.website =
            p.find((item) => item.toolCode === 'browser_open_url')?.trustedUrl ??
            p.find((item) => item.toolCode === 'browser_open_url')?.trustedOptions?.[0] ??
            '';
          const volume = p.find((item) => item.toolCode === 'set_system_volume')?.trustedScope;
          const min = volume?.['minPercent'];
          this.minimum = typeof min === 'number' ? min : 0;
          const max = volume?.['maxPercent'];
          this.maximum = typeof max === 'number' ? max : 60;
        },
        error: (e) => this.fail(e),
      });
      const autoSub = this.tools.aiAutoApprove(id).subscribe({
        next: (s) => this.aiAutoApprove.set(s.enabled),
        error: (e) => this.fail(e),
      });
      const vSub = this.speech.settings(id).subscribe({
        next: (s) => {
          this.voice = { ...s };
          this.savedVoiceEnabled.set(s.enabled);
        },
        error: (e) => this.fail(e),
      });
      cleanup(() => {
        sub.unsubscribe();
        autoSub.unsubscribe();
        vSub.unsubscribe();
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

  selectTab(tab: SettingsTabId): void {
    this.activeTab.set(tab);
    void this.router.navigate(['/settings', legacyTabToSection(tab)]);
  }

  setColorMode(raw: string): void {
    if (raw === 'dark' || raw === 'light' || raw === 'system') {
      this.state.setColorMode(raw as ColorModePreference);
    }
  }

  permission(code: string) {
    return this.permissions().find((p) => p.toolCode === code);
  }

  permissionChanged(value: ToolPermission): void {
    this.permissions.update((items) =>
      items.map((p) => (p.toolCode === value.toolCode ? value : p)),
    );
  }

  namedBrowserScope(): string {
    const scope = this.permission('browser_open_in')?.trustedScope;
    if (!scope) return 'Cấp quyền theo phạm vi trong hộp thoại duyệt thao tác.';
    if (scope['siteScope'] === 'youtube') {
      return String(scope['browser']) + ' · YouTube (trang chủ, tìm kiếm, video chọn từ kết quả đã xác minh)';
    }
    const site = scope['searchSite'];
    return String(scope['browser']) + ' · ' + (site ? 'Tìm kiếm trên ' + site : String(scope['url']));
  }

  modeText(value: ToolPermission | undefined): string {
    return value?.mode === 'TRUSTED_SCOPE'
      ? 'Tin cậy theo phạm vi'
      : value?.allowed
        ? 'Luôn hỏi'
        : 'Chặn';
  }

  modeClass(value: ToolPermission | undefined): string {
    return value?.mode === 'TRUSTED_SCOPE' ? 'violet' : value?.allowed ? 'info' : 'danger';
  }

  policy(code: string, mode: ActionMode): void {
    if (this.busy()) return;
    const scope: Record<string, number> =
      code === 'set_system_volume' ? { minPercent: this.minimum, maxPercent: this.maximum } : {};
    if (
      mode === 'TRUSTED_SCOPE' &&
      !window.confirm(
        'Cấp quyền tự thực hiện ' +
          (this.scopeTools.find((t) => t.code === code)?.name ?? this.website) +
          ' trên thiết bị này?',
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

  revokeAll(): void {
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

  toggleAiAutoApprove(event: Event): void {
    const input = event.target as HTMLInputElement;
    const next = input.checked;
    const id = this.deviceId();
    if (this.aiAutoBusy() || !id) {
      input.checked = this.aiAutoApprove();
      return;
    }
    if (
      next &&
      !window.confirm(
        'Bật "Tự động cho phép thao tác AI đề xuất" cho thiết bị này?\n\n' +
          '• Tự chạy: thông tin hệ thống, âm lượng, mở ứng dụng đã xác minh danh tính, thao tác trình duyệt/YouTube, và đọc trang trên YouTube / Google Search (/search) / GitHub / Facebook.\n' +
          '• Luôn hỏi: mọi thao tác tệp/thư mục và đọc trang ngoài danh sách trên.\n' +
          '• Rủi ro: nếu AI hiểu sai ý định, thiết bị có thể tự mở trang, mở ứng dụng hoặc đổi âm lượng; mọi thao tác vẫn được ghi vào lịch sử và bạn có thể tắt lại bất kỳ lúc nào.',
      )
    ) {
      input.checked = false;
      return;
    }
    this.aiAutoBusy.set(true);
    this.error.set('');
    this.notice.set('');
    this.tools
      .setAiAutoApprove(id, next)
      .pipe(
        takeUntilDestroyed(this.destroy),
        finalize(() => this.aiAutoBusy.set(false)),
      )
      .subscribe({
        next: (state) => {
          this.aiAutoApprove.set(state.enabled);
          input.checked = state.enabled;
          this.notice.set(
            state.enabled
              ? 'Đã bật "Tự động cho phép thao tác AI đề xuất" cho thiết bị.'
              : 'Đã tắt "Tự động cho phép thao tác AI đề xuất". Mọi bước AI sẽ mở hộp thoại duyệt.',
          );
        },
        error: (e) => {
          input.checked = this.aiAutoApprove();
          this.fail(e);
        },
      });
  }

  saveVoice(): void {
    if (this.voiceBusy()) return;
    if (
      this.voice.enabled &&
      !window.confirm(
        'Cho phép gửi phản hồi mới tới Alibaba Cloud TTS và phát qua loa Windows Agent?',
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
          this.notice.set('Đã lưu cấu hình Voice Response.');
        },
        error: (e) => this.fail(e),
      });
  }

  testVoice(): void {
    this.speech
      .test(this.deviceId())
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe({
        next: () => this.notice.set('Đã gửi yêu cầu phát thử giọng nói.'),
        error: (e) => this.fail(e),
      });
  }

  logout(): void {
    this.auth
      .logout()
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe({
        next: () => {
          this.state.clearSession();
          this.feed.disconnect();
          void this.router.navigate(['/login']);
        },
        error: (e) => this.fail(e),
      });
  }

  private fail(error: unknown): void {
    this.error.set(requestError(error, 'Không cập nhật được cài đặt.'));
  }
}
