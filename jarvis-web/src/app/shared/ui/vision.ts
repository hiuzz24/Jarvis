import { AfterViewInit, ChangeDetectionStrategy, Component, ElementRef, OnDestroy, effect, inject, input, output, signal, viewChild } from '@angular/core';
import { comparePreview, stableRegion, gridRegion, type Region, type Difference } from './vision-difference';
import { WindowAssistComponent } from './window-assist';
import { WorkspaceState } from '../../core/services/workspace-state';
import { ToolService } from '../../core/services/tool-service';
import { counterSession } from './vision-counter';
import { VisionQuestion } from './vision-question';
import { Subscription } from 'rxjs';
import { AuthService } from '../../core/services/auth-service';

@Component({
  selector: 'nexa-vision',
  imports: [WindowAssistComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <dialog #box aria-labelledby="vision-title" (cancel)="$event.preventDefault(); close()"
      (paste)="paste($event)">
      <header><h2 id="vision-title">Hỏi về màn hình</h2>
        <button type="button" class="nx-btn secondary sm" (click)="close()">Đóng</button></header>
      <p>Chọn một cửa sổ hoặc tab. Ảnh chỉ gửi đến DeepSeek khi bạn duyệt.</p>
      @if (sharing()) {
        <div class="watch" role="status">
          <strong>● Đang chia sẻ · {{remaining()}} giây</strong>
          <button type="button" class="nx-btn secondary sm" (click)="endShare()">Dừng chia sẻ</button>
        </div>
        <div class="actions">
          <button type="button" class="nx-btn secondary sm" [disabled]="working()" (click)="snapshot()">Chụp lại</button>
          <button type="button" class="nx-btn primary sm" [disabled]="working() || !canSpeak()" (click)="ask(true)">Chụp mới và nói</button>
          <button type="button" class="nx-btn secondary sm" [disabled]="working() || !canSpeak() || remaining()<31" (click)="ask(false,true)">Chờ một lần gọi Nexa</button>
        </div>
        <small>Chờ tối đa 30 giây nếu Always Listening đã bật. Khi nghe gọi, NEXA chụp lại nguồn đang chia sẻ. Ảnh mới thay cả vùng che cũ.</small>
      } @else if (watching()) {
        <div class="watch" role="status">
          <strong>● Đang theo dõi · {{remaining()}} giây</strong>
          <button type="button" class="nx-btn secondary sm" (click)="stopWatch()">Dừng theo dõi</button>
        </div>
      } @else {
        <button type="button" class="nx-btn secondary sm" [disabled]="working()" (click)="capture(false,true)">Giữ nguồn 2 phút</button>
        <button type="button" class="nx-btn secondary sm" [disabled]="working()" (click)="capture(true)">Tự chụp khi có thay đổi</button>
        <p><small>Chọn nguồn rồi làm lại thao tác cần kiểm tra. NEXA tự cắt vùng thay đổi ổn định đầu tiên và dừng sau một ảnh hoặc 60 giây. Không thu âm.</small></p>
      }
      <div class="actions">
        <button type="button" class="nx-btn secondary sm" [disabled]="working() || sharing()" (click)="capture()">Chụp cửa sổ</button>
        <input #file type="file" accept="image/jpeg,image/png,image/webp" hidden
          (change)="load(file.files?.item(0)); file.value=''">
        <button type="button" class="nx-btn secondary sm" [disabled]="working() || sharing()" (click)="file.click()">Chọn ảnh</button>
        @if (ready()) {
          <button type="button" class="nx-btn secondary sm" [disabled]="working()" (click)="clear()">Bỏ ảnh</button>
        }
      </div>
      <div class="stage" [hidden]="!ready()">
        <div class="picture">
        <canvas #preview aria-label="Ảnh xem trước. Kéo để che vùng riêng tư."
          (pointerdown)="begin($event)" (pointermove)="drag($event)" (pointerup)="cover($event)" (pointercancel)="cancelDrag()"></canvas>
        @if (difference(); as diff) {
          <div class="grid delta" aria-hidden="true">
            @for (cell of cells; track $index) {
              <span [class.marked]="diff.zones.includes($index)"></span>
            }
          </div>
        }
        @if (grid()) {
          <div class="grid" aria-label="Chọn vùng cần hỏi">
            @for (cell of cells; track $index) {
              <button type="button" [disabled]="working()" [attr.aria-label]="'Vùng '+cell"
                [attr.aria-pressed]="zone()===$index" (click)="selectZone($index)">{{$index+1}}</button>
            }
          </div>
        }
        </div>
        @if (selection(); as rect) {
          <div class="outline" aria-hidden="true" [style.left.px]="rect.left" [style.top.px]="rect.top"
            [style.width.px]="rect.width" [style.height.px]="rect.height"></div>
        }
      </div>
      @if (ready()) {
        <div class="actions">
          <button type="button" class="nx-btn secondary sm" [disabled]="working() || !!start || grid()"
            [attr.aria-pressed]="crop()" (click)="crop.set(!crop()); changed()">{{crop() ? 'Hủy cắt' : 'Cắt ảnh'}}</button>
          <button type="button" class="nx-btn secondary sm" [disabled]="working() || !!start || crop()"
            [attr.aria-pressed]="grid()" (click)="toggleGrid()">{{grid() ? 'Bỏ lưới' : 'Chỉ vùng cần hỏi'}}</button>
          @if (grid()) {
            <small>Chọn một ô rồi cắt. Kiểm tra ảnh còn lại trước khi đồng ý gửi.</small>
            <button type="button" class="nx-btn secondary sm" [disabled]="working() || zone()===null"
              (click)="cropCell()">Cắt ô đã chọn</button>
          } @else {
          <small>{{crop() ? 'Kéo để chỉ giữ vùng cần hỏi.' : 'Kéo để che thông tin riêng tư. Kiểm tra kỹ trước khi gửi.'}}</small>
          }
        </div>
        <div class="actions">
          <input #comparison type="file" accept="image/jpeg,image/png,image/webp" hidden
            (change)="compare(comparison.files?.item(0)); comparison.value=''">
          <button type="button" class="nx-btn secondary sm" [disabled]="working() || crop() || !!start"
            (click)="comparison.click()">So sánh với ảnh khác</button>
          @if (difference()?.bounds; as region) {
            <button type="button" class="nx-btn secondary sm" [disabled]="working() || !!start"
              (click)="keep(region)">Cắt vùng thay đổi</button>
          }
          @if (difference()) {
            <button type="button" class="nx-btn secondary sm" (click)="changed()">Bỏ so sánh</button>
          }
        </div>
        @if (difference(); as diff) {
          <small role="status">{{differenceText(diff)}} Ảnh thứ hai chỉ dùng tại máy. Chỉ ảnh xem trước ban đầu có thể được gửi.</small>
        }
        <div class="actions">
          <button type="button" class="nx-btn secondary sm" [disabled]="working()" (click)="preset('text')">Đọc chữ</button>
          <button type="button" class="nx-btn secondary sm" [disabled]="working()" (click)="preset('controls')">Tìm nút và menu</button>
          <button type="button" class="nx-btn secondary sm" [disabled]="working()" (click)="preset('video')">Tìm nút video và tập tiếp</button>
          <button type="button" class="nx-btn secondary sm" [disabled]="working()" (click)="preset('error')">Phân tích lỗi</button>
        </div>
        <div class="actions">
          @if (mic.active()) {
            <button type="button" class="nx-btn secondary sm" (click)="cancelMic()">{{mic.waiting()?'Hủy chờ':'Dừng mic'}}</button>
          } @else {
            <button type="button" class="nx-btn secondary sm" [disabled]="working() || !canSpeak()" (click)="ask(false)">Nói câu hỏi về ảnh</button>
          }
          <small>Mic {{state.selectedDevice()?.name || 'Agent chưa kết nối'}} · Groq nhận dạng âm thanh khi đã cấp quyền. Chỉ điền câu hỏi, không chạy lệnh.</small>
        </div>
        <label for="vision-question">Bạn muốn NEXA giải thích gì?</label>
        <textarea id="vision-question" rows="2" maxlength="800" [disabled]="working()" [value]="question()"
          (input)="question.set($any($event.target).value); changed()"></textarea>
        <label class="consent"><input type="checkbox" [disabled]="working() || grid() || crop()" [checked]="agreed()"
          (change)="agreed.set($any($event.target).checked)">Tôi đồng ý gửi ảnh xem trước và câu hỏi này đến DeepSeek một lần.</label>
        <button type="button" class="nx-btn primary" [disabled]="working() || !agreed() || !question().trim() || !!start || crop() || grid() || question().trim().length>800"
          (click)="send()">Gửi ảnh và câu hỏi</button>
      }
      @if (state.selectedDevice()?.capabilities?.includes('vision_counter')) {
        <details>
          <summary>Kiểm tra điều khiển cửa sổ NEXA</summary>
          <p>Mở bộ đếm thử, duyệt rồi chọn “Giữ nguồn 2 phút” và chia sẻ đúng cửa sổ bộ đếm. Lần duyệt tiếp theo chỉ tăng từ 0 lên 1. Đóng bộ đếm để hủy.</p>
          <button class="nx-btn secondary sm" type="button" [disabled]="working() || !canSpeak()" (click)="counter()">
            {{sharing() ? 'Kiểm tra cửa sổ và yêu cầu +1' : 'Yêu cầu mở bộ đếm'}}
          </button>
        </details>
      }
      <p role="status">{{ info() }}</p>
      @if (answer()) { <article aria-live="polite">{{ answer() }}</article> }
      <small>Ảnh chỉ dùng để giải thích và không được lưu vào lịch sử chat.</small>
      @if (!ready() && !working()) {
        <nexa-window-assist [initialBrowser]="initialBrowser()" (submitted)="close()" />
      }
    </dialog>
  `,
  styles: `
    dialog { width:min(620px,94vw); max-height:90dvh; box-sizing:border-box; padding:20px;
      border-radius:var(--nx-radius-lg); background:var(--nx-input-bg); color:var(--nx-text-strong);
      border:1px solid var(--nx-border); overflow:auto; font:15px/1.5 var(--nx-font-sans); }
    dialog::backdrop {background:rgb(0 0 0 / .62)}
    .watch {display:flex;align-items:center;justify-content:space-between;gap:8px;flex-wrap:wrap;
      padding:10px;border:1px solid currentColor;border-radius:10px;margin-bottom:10px}
    header,.actions {display:flex;align-items:center;gap:8px;flex-wrap:wrap}
    header {justify-content:space-between} h2,p {margin:0 0 10px} h2 {font-size:20px}
    .picture {position:relative;display:inline-block;vertical-align:top;max-width:100%}
    .grid {position:absolute;inset:0;display:grid;grid-template-columns:repeat(3,1fr);grid-template-rows:repeat(3,1fr)}
    .delta {pointer-events:none}
    .delta .marked {box-shadow:inset 0 0 0 3px orange;background:rgb(255 168 0 / .14)}
    .grid button {border:1px solid white;background:rgb(0 0 0 / .16);color:white;font-weight:700;text-shadow:0 1px 3px black;cursor:pointer;padding:0;min-height:0;overflow:hidden}
    .grid button[aria-pressed=true] {box-shadow:inset 0 0 0 3px var(--nx-text-strong);background:rgb(0 0 0 / .48)}
    .outline {position:absolute;pointer-events:none;box-sizing:border-box;border:2px dashed white;box-shadow:0 0 0 1px black}
    .stage {position:relative;margin-top:12px;text-align:center;background:rgb(0 0 0 / .2)}
    canvas {display:block;max-height:32dvh;max-width:100%;margin:auto;cursor:crosshair;touch-action:none}
    label,small {display:block;margin:10px 0} small {color:var(--nx-muted)}
    textarea {width:100%;resize:vertical;box-sizing:border-box;padding:8px;border-radius:8px;
      border:1px solid var(--nx-border);background:var(--nx-input-bg);color:inherit;font:inherit}
    input {margin:0 8px 0 0} article {white-space:pre-wrap;overflow-wrap:anywhere;user-select:text}
    [role=status]:not(:empty){margin-top:10px}
  `
})
export class VisionComponent implements AfterViewInit, OnDestroy {
  readonly state=inject(WorkspaceState);
  private counterRequest?:Subscription;
  private readonly counterTools=inject(ToolService);
  counter(){
    const device=this.state.selectedDevice();
    if(!this.inScope()||this.disposed||this.working()||!this.canSpeak()||!device?.capabilities?.includes('vision_counter'))return;
    const args:Record<string,string>={action:'open'};
    if(this.sharing()){
      const v=this.source;
      const track=this.stream?.getVideoTracks()[0];
      if(!v||track?.getSettings().displaySurface!=='window'||!this.verifySource()||v.readyState<2||
          Math.abs(v.videoWidth/v.videoHeight-1.6)>0.01||performance.now()>=this.deadline){
        this.info.set('Cần chia sẻ đúng cửa sổ bộ đếm NEXA.');return;
      }
      const c=document.createElement('canvas');c.width=480;c.height=300;
      const ctx=c.getContext('2d');
      if(!ctx)return;
      ctx.drawImage(v,0,0,480,300);
      const session=counterSession(ctx.getImageData(0,0,480,300).data);
      c.width=c.height=1;
      if(!session||!this.verifySource()){this.info.set('Chưa nhận diện được bộ đếm thử.');return;}
      args['action']='increment';args['session']=session;
    }
    this.working.set(true);
    this.counterRequest=this.counterTools.request(device.id,'vision_counter',args,crypto.randomUUID()).subscribe({
      next:()=>{this.working.set(false);this.close();},
      error:()=>{this.working.set(false);this.info.set('Không gửi được yêu cầu. Kiểm tra quyền bộ đếm và thiết bị.');}
    });
  }
  readonly mic=new VisionQuestion();
  readonly sharing=signal(false);
  private source?:HTMLVideoElement;
  private validSource?:()=>boolean;
  private captureGeneration=0;

  private verifySource(){
    if(this.validSource?.())return true;
    this.endShare();
    this.stop();
    this.clear();
    this.info.set('Nguồn chia sẻ đã thay đổi hoặc hết hiệu lực. Hãy chọn lại cửa sổ hoặc tab.');
    return false;
  }
  private deadline=0;
  private clock?:number;
  private readonly scope=[this.state.owner()?.id,this.state.selectedDeviceId(),this.state.activeConversationId()];
  constructor(){
    effect(()=>{
      if(!this.inScope() && !this.disposed)this.close();
    });
  }
  private inScope(){
    return this.scope[0]===this.state.owner()?.id && this.scope[1]===this.state.selectedDeviceId()
      && this.scope[2]===this.state.activeConversationId();
  }
  canSpeak(){
    return this.state.deviceOnline() && !this.state.listeningActive() && !this.state.pendingApprovalRaw()
      && !this.grid() && !this.crop() && !this.start;
  }
  cancelMic(){
    if(!this.mic.active())return;
    this.mic.stop();this.working.set(false);this.info.set('Đã dừng mic.');
  }
  ask(fresh:boolean,wake=false){
    if(wake&&(!this.sharing()||this.remaining()<31))return;
    if(!this.inScope()||this.working()||!this.canSpeak()||document.hidden)return;
    if(fresh&&!this.snapshot())return;
    if(!this.ready())return;
    this.changed();this.working.set(true);
    this.mic.start(this.state.selectedDeviceId(),text=>{
      this.working.set(false);
      if(this.disposed||!this.inScope())return;
      this.question.set(text);this.changed();
      this.info.set('Đã nhận câu hỏi. Kiểm tra ảnh và lời nói trước khi gửi.');
    },message=>{this.info.set(message);if(!this.mic.active())this.working.set(false);},
      wake?()=>this.inScope() && !this.disposed && this.sharing() && this.snapshot():undefined);
  }
  private readonly leave=()=>{this.captureGeneration++;this.cancelMic();this.endShare();this.stop();};
  endShare(){
    if(!this.sharing())return;
    this.cancelMic();
    clearInterval(this.clock);
    this.stop();
    if(this.source)this.source.srcObject=null;
    this.source=undefined;
    this.sharing.set(false);this.agreed.set(false);
    if(!this.working())this.info.set('Đã dừng chia sẻ. Ảnh xem trước vẫn ở trên máy.');
  }
  snapshot(){
    const video=this.source,track=this.stream?.getVideoTracks()[0];
    if(!this.verifySource()||!this.inScope()||!video||track?.readyState!=='live'||track.muted||performance.now()>=this.deadline||
       video.readyState<2||!video.videoWidth||!video.videoHeight){this.endShare();return false;}
    this.clear();
    this.draw(video,video.videoWidth,video.videoHeight);
    return true;
  }
  private readonly auth=inject(AuthService);
  private readonly box=viewChild.required<ElementRef<HTMLDialogElement>>('box');
  private readonly preview=viewChild.required<ElementRef<HTMLCanvasElement>>('preview');
  readonly initialBrowser=input<string|null>(null);
  readonly initialPreset=input<'video'|'controls'|null>(null);
  ngOnInit(){
    const preset=this.initialPreset();
    if(preset)this.preset(preset);
  }
  readonly dismissed=output<void>();
  readonly question=signal('Ảnh này hiển thị gì? Nếu có lỗi, hãy giải thích nguyên nhân và cách xử lý.');
  readonly agreed=signal(false);
  readonly selection=signal<{left:number;top:number;width:number;height:number}|null>(null);
  readonly grid=signal(false);
  readonly zone=signal<number|null>(null);
  readonly cells=['trên trái','trên giữa','trên phải','giữa trái','chính giữa','giữa phải','dưới trái','dưới giữa','dưới phải'];
  toggleGrid(){this.grid.update(v=>!v);this.zone.set(null);this.changed();}
  selectZone(index:number){this.zone.set(index);this.changed();}
  cropCell(){
    const index=this.zone(),c=this.preview().nativeElement;
    if(this.grid() && index!==null)this.keep(gridRegion(c.width,c.height,index));
  }
  keep({x,y,width,height}:Region){
    if(!this.ready()||this.working()||this.start)return;
    const c=this.preview().nativeElement,ctx=c.getContext('2d')!;
    this.agreed.set(false);
    if(width<16||height<16){this.info.set('Vùng cắt quá nhỏ. Hãy kéo lại hoặc chọn vùng lớn hơn.');return;}
    const pixels=ctx.getImageData(x,y,width,height);
    c.width=width;c.height=height;
    ctx.putImageData(pixels,0,0);
    this.grid.set(false);this.zone.set(null);this.crop.set(false);this.changed();
    this.info.set('Đã cắt ảnh tại máy còn '+width+' × '+height+' px. Kiểm tra lại trước khi gửi.');
  }
  readonly crop=signal(false);
  readonly ready=signal(false);
  readonly working=signal(false);
  readonly answer=signal('');
  readonly info=signal('');
  start: {x:number;y:number;pointer:number}|null=null;
  private stream?: MediaStream;
  private pending?: Subscription;
  private disposed=false;

  ngAfterViewInit(){this.box().nativeElement.showModal();window.addEventListener('pagehide',this.leave);}
  ngOnDestroy(){
    this.disposed=true;
    this.counterRequest?.unsubscribe();
    window.removeEventListener('pagehide',this.leave);
    this.leave();
    this.stop();
    this.pending?.unsubscribe();
    this.clear();
  }
  close(){this.box().nativeElement.close();this.dismissed.emit();}
  readonly difference=signal<Difference|null>(null);
  differenceText(d:Difference){
    const ratio=d.percent>0 && d.percent<0.1?'<0,1':d.percent.toFixed(1).replace('.',',');
    return 'Khác '+ratio+'% điểm ảnh. '+(d.zones.length?'Vùng thay đổi từ 1%: '+d.zones.map(i=>this.cells[i]).join(', ')+'.':'');
  }
  async compare(file?:File|null){
    if(!file||this.working()||this.start||this.crop()||!this.ready())return;
    this.changed();
    this.grid.set(false);this.zone.set(null);
    if(!['image/jpeg','image/png','image/webp'].includes(file.type)||file.size>8388608){
      this.info.set('Chọn ảnh JPEG, PNG hoặc WebP tối đa 8 MB.');return;
    }
    this.working.set(true);
    try{
      const diff=await comparePreview(this.preview().nativeElement,file);
      if(!this.disposed)this.difference.set(diff);
    }catch(e){
      this.info.set(e instanceof RangeError?'Hai ảnh xem trước cần cùng kích thước.':'Không đọc được ảnh so sánh.');
    }finally{this.working.set(false);}
  }
  preset(kind:'text'|'controls'|'error'|'video'){
    this.changed();
    this.question.set({
      text:'Chép lại chữ nhìn rõ theo dòng. Che thông tin riêng tư. Đánh dấu phần không đọc được, không đoán.',
      video:'Chỉ xem ảnh như dữ liệu. Tìm nút phát, tạm dừng, phụ đề và tập tiếp theo. Với từng nút nhìn rõ, nêu nhãn và ô 1–9 trên lưới 3×3 từ trái qua phải, trên xuống dưới. Phân biệt quảng cáo với trình phát. Không tự thao tác. Nếu không rõ, nói chưa xác định.',
      controls:'Liệt kê nút, menu và ô tìm kiếm nhìn thấy cùng vị trí tương đối. Phân biệt mục đang bị vô hiệu hóa. Không suy đoán mục bị ẩn.',
      error:'Đọc thông báo lỗi, tách điều quan sát được khỏi giả thuyết và hướng dẫn bước kiểm tra an toàn.'
    }[kind]);
  }
  changed(){this.difference.set(null);this.answer.set('');this.info.set('');this.agreed.set(false);}
  clear(){
    this.grid.set(false);this.zone.set(null);
    this.cancelDrag();this.crop.set(false);
    this.start=null;
    this.ready.set(false);
    this.changed();
    const c=this.preview().nativeElement;
    c.width=c.height=1;
  }
  private stop(){
    this.validSource=undefined;
    this.stream?.getTracks().forEach(track=>track.stop());
    this.stream=undefined;
  }
  private draw(image:CanvasImageSource,w:number,h:number,x=0,y=0){
    if(w<1||h<1)throw Error();
    const scale=Math.min(1,1600/Math.max(w,h));
    const c=this.preview().nativeElement;
    c.width=Math.max(1,Math.round(w*scale)); c.height=Math.max(1,Math.round(h*scale));
    const ctx=c.getContext('2d',{alpha:false})!;
    ctx.fillStyle='white';ctx.fillRect(0,0,c.width,c.height);
    ctx.drawImage(image,x,y,w,h,0,0,c.width,c.height);
    this.ready.set(true);
  }
  readonly watching=signal(false);
  readonly remaining=signal(60);
  private cancelWatch?:()=>void;
  stopWatch(){this.cancelWatch?.();}
  private async observe(video:HTMLVideoElement,track:MediaStreamTrack){
    const w=video.videoWidth,h=video.videoHeight,scale=Math.min(1,400/Math.max(w,h));
    const small=document.createElement('canvas');
    small.width=Math.max(1,Math.round(w*scale));small.height=Math.max(1,Math.round(h*scale));
    const ctx=small.getContext('2d',{willReadFrequently:true})!;
    const sample=()=>{
      ctx.drawImage(video,0,0,small.width,small.height);
      return ctx.getImageData(0,0,small.width,small.height);
    };
    const base=sample();
    let previous=base;
    const deadline=performance.now()+60000;
    this.remaining.set(60);this.watching.set(true);
    this.info.set('Đang chờ thay đổi ổn định trong cửa sổ hoặc tab bạn chọn.');
    let timer:number|undefined;
    const cancel=()=>this.stop();
    this.cancelWatch=cancel;
    const limit=window.setTimeout(cancel,60000);
    window.addEventListener('pagehide',cancel);
    try{
      while(!this.disposed && track.readyState==='live' && !track.muted){
        await new Promise<void>(resolve=>{timer=window.setTimeout(resolve,400);});
        const left=deadline-performance.now();
        this.remaining.set(Math.max(0,Math.ceil(left/1000)));
        if(left<=0){this.info.set('Hết thời gian chờ thay đổi. Chưa gửi ảnh.');return;}
        if(this.disposed || track.readyState!=='live' || track.muted || !this.verifySource())break;
        if(video.videoWidth!==w || video.videoHeight!==h){
          this.info.set('Kích thước nguồn đã đổi. Hãy chọn lại cửa sổ.');return;
        }
        const frame=sample(),area=stableRegion(base,previous,frame,w,h);
        previous=frame;
        if(!area)continue;
        this.draw(video,area.width,area.height,area.x,area.y);
        this.info.set('Đã tự chụp và dừng chia sẻ. Kiểm tra vùng ảnh và che thông tin riêng tư trước khi gửi.');
        return;
      }
      this.info.set('Đã dừng theo dõi. Chưa gửi ảnh.');
    }finally{
      clearTimeout(limit);clearTimeout(timer);window.removeEventListener('pagehide',cancel);
      this.cancelWatch=undefined;this.watching.set(false);small.width=small.height=1;
    }
  }
  async capture(auto=false,keep=false){
    if(this.working()||this.sharing()||this.disposed||!this.inScope())return;
    const generation=++this.captureGeneration;
    this.clear();
    this.working.set(true);
    let timer:number|undefined;
    try{
      const stream=await navigator.mediaDevices.getDisplayMedia({
        video:true,audio:false,surfaceSwitching:'exclude',selfBrowserSurface:'exclude'
      } as DisplayMediaStreamOptions);
      this.stream=stream;
      if(this.disposed||generation!==this.captureGeneration||!this.inScope())return;
      const track=stream.getVideoTracks()[0];
      const surface=track?.getSettings().displaySurface;
      if(stream.getTracks().length!==1||!['window','browser'].includes(surface??'')){
        this.info.set('Hãy chọn một cửa sổ hoặc tab. NEXA không nhận toàn bộ màn hình.');return;
      }
      const video=document.createElement('video');
      video.muted=true;video.srcObject=stream;
      await Promise.race([video.play(),new Promise<never>((_,reject)=>{timer=window.setTimeout(()=>reject(Error()),4000);})]);
      clearTimeout(timer);
      if(!this.disposed && track.readyState==='live'){
        const width=video.videoWidth,height=video.videoHeight;
        // Browser capture exposes a track, never a verified native window handle.
        this.validSource=()=>generation===this.captureGeneration && this.inScope() &&
          this.stream===stream && stream.getTracks().length===1 && stream.getVideoTracks()[0]===track &&
          track.readyState==='live' && track.enabled && !track.muted && track.getSettings().displaySurface===surface &&
          video.videoWidth===width && video.videoHeight===height && width>0 && height>0 &&
          (!this.sharing()||performance.now()<this.deadline);
        if(!this.verifySource())return;
        if(keep){
          this.source=video;
          this.deadline=performance.now()+120000;
          this.remaining.set(120);this.sharing.set(true);
          track.onended=track.onmute=()=>{
            if(this.source===video){this.endShare();this.clear();}
          };
          this.clock=window.setInterval(()=>{
            const left=Math.ceil((this.deadline-performance.now())/1000);
            if(this.verifySource())this.remaining.set(left);
          },500);
          this.snapshot();
        }else if(auto)await this.observe(video,track);
        else this.draw(video,video.videoWidth,video.videoHeight);
      }
    }catch{this.info.set('Chưa chụp được cửa sổ. Bạn có thể dùng Win + Shift + S rồi dán ảnh vào đây.');}
    finally{clearTimeout(timer);if(!this.sharing())this.stop();this.working.set(false);}
  }
  paste(event:ClipboardEvent){
    const file=event.clipboardData?.files.item(0);
    if(file){event.preventDefault();void this.load(file);}
  }
  async load(file?:File|null){
    if(!file||this.working()||this.sharing())return;
    this.clear();
    if(!['image/jpeg','image/png','image/webp'].includes(file.type)||file.size>8388608){
      this.info.set('Chọn ảnh JPEG, PNG hoặc WebP tối đa 8 MB.');return;
    }
    this.working.set(true);
    try{
      const image=await createImageBitmap(file);
      try{if(!this.disposed)this.draw(image,image.width,image.height);}
      finally{image.close();}
    }catch{this.info.set('Không đọc được ảnh.');}
    finally{this.working.set(false);}
  }
  private point(e:PointerEvent){
    const c=this.preview().nativeElement,rect=c.getBoundingClientRect();
    return {x:(e.clientX-rect.left)*c.width/rect.width,y:(e.clientY-rect.top)*c.height/rect.height,pointer:e.pointerId};
  }
  begin(e:PointerEvent){
    if(this.working()||!e.isPrimary||e.button!==0)return;
    this.changed();this.start=this.point(e);
    this.preview().nativeElement.setPointerCapture(e.pointerId);
  }
  cancelDrag(){this.start=null;this.selection.set(null);}
  drag(e:PointerEvent){
    const a=this.start;
    if(!a || a.pointer!==e.pointerId)return;
    const c=this.preview().nativeElement,b=this.point(e);
    const x=Math.min(c.width,Math.max(0,b.x)),y=Math.min(c.height,Math.max(0,b.y));
    const sx=c.clientWidth/c.width,sy=c.clientHeight/c.height;
    this.selection.set({left:c.parentElement!.offsetLeft+c.offsetLeft+Math.min(a.x,x)*sx,top:c.parentElement!.offsetTop+c.offsetTop+Math.min(a.y,y)*sy,
      width:Math.abs(a.x-x)*sx,height:Math.abs(a.y-y)*sy});
  }
  cover(e:PointerEvent){
    const a=this.start;
    if(!a||a.pointer!==e.pointerId||this.working())return;
    const b=this.point(e);
    this.cancelDrag();
    const ctx=this.preview().nativeElement.getContext('2d')!;
    if(this.crop()){
      const c=ctx.canvas;
      const x=Math.max(0,Math.ceil(Math.min(a.x,b.x))), y=Math.max(0,Math.ceil(Math.min(a.y,b.y)));
      const w=Math.min(c.width,Math.floor(Math.max(a.x,b.x)))-x;
      const h=Math.min(c.height,Math.floor(Math.max(a.y,b.y)))-y;
      this.keep({x,y,width:w,height:h});return;
    }
    ctx.fillStyle='black';
    ctx.fillRect(Math.floor(Math.min(a.x,b.x))-2,Math.floor(Math.min(a.y,b.y))-2,
      Math.ceil(Math.abs(a.x-b.x))+5,Math.ceil(Math.abs(a.y-b.y))+5);
    this.changed();
  }
  send(){
    if(!this.inScope()||this.disposed||!this.ready()||!this.agreed()||this.working()||this.crop()||this.start||!this.question().trim())return;
    if (this.grid() || this.question().trim().length>800)return;
    if(this.sharing()&&!this.verifySource())return;
    const jpeg=this.preview().nativeElement.toDataURL('image/jpeg',0.86).split(',')[1];
    this.changed();
    if(!jpeg || jpeg.length>1398100){this.info.set('Ảnh quá lớn. Hãy chọn vùng nhỏ hơn.');return;}
    this.working.set(true);this.info.set('Đang phân tích ảnh…');
    this.pending=this.auth.mutate<{answer:string}>('POST','/api/v1/ai/vision',
      {question:this.question().trim(),jpeg,shareImage:true},{},65000).subscribe({
      next:r=>{this.working.set(false);this.info.set('');this.answer.set(r.answer);},
      error:e=>{
        this.working.set(false);
        const messages:Record<string,string>={
          CLOUD_CONSENT_DENIED:'Quyền gửi Cloud đang bị chặn. Kiểm tra Cài đặt → AI.',
          CLOUD_CONSENT_REVOKED:'Quyền gửi Cloud đã thay đổi.',
          SENSITIVE_CONTENT:'Nội dung có thể chứa thông tin bí mật. Hãy kiểm tra và che lại.',
          PROVIDER_AUTH:'DeepSeek từ chối xác thực.',PROVIDER_QUOTA:'DeepSeek đã hết hạn mức.',
          PROVIDER_UNAVAILABLE:'Chưa kết nối được DeepSeek.',CLOUD_RATE_LIMIT:'Đã đạt giới hạn lượt gọi.',
          CLOUD_TOKEN_BUDGET:'Đã đạt giới hạn token.',PROVIDER_RATE_LIMIT:'DeepSeek đang giới hạn lượt gọi.'
        };
        this.info.set(messages[e.error?.code]??'Chưa nhận được kết quả. NEXA sẽ không tự gửi lại ảnh.');
      }
    });
  }
}
