/** A single explicit opt-in covers the current utterance and two follow-ups. */
export class Dialogue {
  private remaining = 2;
  private deadline: number;
  private quietSince = 0;
  private target = '';
  private observed = false;
  constructor(now: number) { this.deadline = now + 90000; }

  submitted(id: string) {
    this.target = id;
    this.observed = false;
    this.quietSince = 0;
  }

  tick(now: number, safe: boolean, latest: string, status: string, busy: boolean) {
    if (!safe || now >= this.deadline) return 'end';
    if (!this.target) return 'wait';
    if (this.target !== latest) return this.observed ? 'end' : 'wait';
    this.observed = true;
    if (status === 'FAILED' || status === 'CANCELLED') return 'end';
    if (busy || status !== 'SUCCEEDED') {
      this.quietSince = 0;
      return 'wait';
    }
    if (!this.quietSince) this.quietSince = now;
    if (now - this.quietSince < 1800) return 'wait';
    this.target = '';
    return --this.remaining === 0 ? 'last' : 'listen';
  }
}
