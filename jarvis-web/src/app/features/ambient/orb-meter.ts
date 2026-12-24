/** Optional visual meter only. The Windows Agent remains the sole provider of
 * voice commands. Never record, upload, replay or send this local signal. */
export class OrbMeter {
  private context?: AudioContext;
  private stream?: MediaStream;
  private analyser?: AnalyserNode;
  private readonly samples = new Float32Array(512);
  private cancelled = false;

  async start(): Promise<void> {
    if (!navigator.mediaDevices?.getUserMedia || !window.AudioContext || this.cancelled) return;
    try {
      const stream = await navigator.mediaDevices.getUserMedia({ audio: true, video: false });
      if (this.cancelled || document.hidden) { stream.getTracks().forEach(t => t.stop()); return; }
      this.stream = stream;
      const context = this.context = new AudioContext();
      const analyser = this.analyser = context.createAnalyser();
      analyser.fftSize = this.samples.length;
      context.createMediaStreamSource(stream).connect(analyser);
      for (const track of stream.getTracks()) track.addEventListener('ended', () => this.stop(), {once:true});
      if (context.state === 'suspended') await context.resume();
    } catch {
      // Denied or unavailable: the existing selected-device amplitude is independent.
      this.stop();
    }
  }

  level(): number | null {
    if (!this.analyser || this.context?.state !== 'running') return null;
    this.analyser.getFloatTimeDomainData(this.samples);
    let sum = 0;
    for (const n of this.samples) sum += n * n;
    return Math.min(1, Math.sqrt(sum / this.samples.length) * 6);
  }

  stop(): void {
    this.cancelled = true;
    this.analyser?.disconnect();
    this.analyser = undefined;
    this.stream?.getTracks().forEach(track => track.stop());
    this.stream = undefined;
    void this.context?.close().catch(() => {});
    this.context = undefined;
  }
}
