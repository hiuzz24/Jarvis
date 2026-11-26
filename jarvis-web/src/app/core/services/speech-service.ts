import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { timeout } from 'rxjs';
import { AuthService } from './auth-service';

export interface VoiceSettings { enabled: boolean; automatic: boolean; includeChat: boolean; voice: string; speed: number; volume: number; }
export interface SpeechJob { id: string; deviceId: string; turnId: string | null; phase: string; status: string; errorCode: string | null; apiCalls: number; characters: number; }
@Injectable({providedIn: 'root'})
export class SpeechService {
  private readonly http = inject(HttpClient);
  private readonly auth = inject(AuthService);
  path(device: string) { return '/api/v1/devices/' + encodeURIComponent(device) + '/speech'; }
  catalog() { return this.http.get<{configured: boolean; voices: {id: string; name: string}[]}>('/api/v1/speech/catalog').pipe(timeout(5000)); }
  settings(device: string) { return this.http.get<VoiceSettings>(this.path(device) + '/settings').pipe(timeout(5000)); }
  configure(device: string, settings: VoiceSettings) { return this.auth.mutate<VoiceSettings>('PUT', this.path(device) + '/settings', settings); }
  jobs(device: string) { return this.http.get<SpeechJob[]>(this.path(device) + '/jobs').pipe(timeout(5000)); }
  usage(device: string) { return this.http.get<{calls: number; characters: number; inputTokens: number; outputTokens: number}>(this.path(device) + '/usage').pipe(timeout(5000)); }
  test(device: string) { return this.auth.mutate<SpeechJob>('POST', this.path(device) + '/test'); }
  stop(device: string) { return this.auth.mutate<void>('POST', this.path(device) + '/stop'); }
  replay(device: string, turn: string) { return this.auth.mutate<void>('POST', this.path(device) + '/replay/' + encodeURIComponent(turn)); }
}
export function speechStatus(job: SpeechJob | undefined): string {
  if (!job) return 'Chưa có phản hồi âm thanh';
  const states: Record<string,string> = { QUEUED:'Đang chờ giọng nói', SYNTHESIZING:'Đang tạo giọng nói', SENDING:'Đang gửi âm thanh', RECEIVING:'Agent đang nhận âm thanh', SPEAKING:'Đang nói', FINISHED:'Đã phát xong', STOPPED:'Đã dừng', FAILED:'Âm thanh không khả dụng' };
  return (states[job.status] ?? job.status) + (job.errorCode ? ' · ' + speechError(job.errorCode) : '');
}
export function speechError(code: string): string {
  const errors: Record<string,string> = { TTS_CONFIG_INVALID:'Kiểm tra API Host và key TTS Singapore trên Server', TTS_AUTH:'TTS không xác thực được key', TTS_QUOTA:'Đã hết quota TTS', TTS_RATE_LIMIT_OR_QUOTA:'Đã chạm giới hạn hoặc quota TTS', TTS_LOCAL_RATE_LIMIT:'Đã chạm giới hạn JARVIS: 6 lượt/phút, 60 lượt/ngày', SPEECH_CONTENT_WITHHELD:'Không đọc nội dung có dữ liệu nhạy cảm', AGENT_OFFLINE_OR_UNSUPPORTED:'Agent ngoại tuyến hoặc cần cập nhật', AGENT_OFFLINE:'Agent ngoại tuyến', PLAYBACK_UNAVAILABLE:'Windows không mở được thiết bị phát mặc định', TTS_TIMEOUT:'Cloud TTS quá thời gian chờ' };
  return errors[code] ?? 'Không phát được âm thanh (' + code + '). Chat và công cụ vẫn giữ kết quả riêng.';
}
