"""Offline VieNeu + RVC 2.2 worker. Private stdin/stdout. No text/audio files."""
import sys, os, json, io, struct, socket, wave
pipe = sys.stdout.buffer
sys.stdout = sys.stderr
root = os.getcwd()
sys.path[:0] = [os.path.join(root, sub) for sub in ('compat','lib','rvcdeps','.')]
os.environ.update(HF_HOME=os.path.join(root,'hf'), HF_HUB_OFFLINE='1', HF_HUB_DISABLE_TELEMETRY='1',
                  NUMBA_CACHE_DIR=os.path.join(root,'cache'), XDG_CACHE_HOME=os.path.join(root,'cache'))
def offline(*args):
    raise OSError("offline")
socket.socket.connect = offline
import torch,numpy as np, soundfile as sf, parselmouth,soxr,onnxruntime as ort
torch.set_num_threads(4)
from infer.lib.infer_pack.models import SynthesizerTrnMs768NSFsid
q=torch.load('jp.pth',map_location='cpu',weights_only=True)

sess=ort.InferenceSession('cv.onnx',providers=['CPUExecutionProvider'])

import zipfile
z=zipfile.ZipFile('jp.zip');raw=z.read(z.namelist()[0]); counts=np.frombuffer(raw,'<u8',44,132227).astype(int)
assert counts[0]==43 and counts[1:].sum()==1687
pos=132579;bank=[]
for n in counts[1:]:
 bank.append(np.frombuffer(raw,'<f4',n*768,pos).reshape(n,768))
 pos+=3080*n
assert pos==len(raw)
bank=torch.tensor(np.concatenate(bank))
q['config'][-3]=q['weight']['emb_g.weight'].shape[0]
net=SynthesizerTrnMs768NSFsid(*q['config'],is_half=False)
del net.enc_q

net.load_state_dict(q['weight'],strict=True)
net.eval()
del q, raw, z
from vieneu import Vieneu
tts=Vieneu(mode='v3turbo')
jp=np.fromfile('reference.pcm',dtype='<i2').astype('float32')/32768
j=torch.tensor(sess.run(None,{'audio':jp[None]})[0][0])
ref='take7ref.wav'
from scipy.signal import welch,firwin2,fftconvolve
import soxr
def curve(a,sr):
 a=soxr.resample(a,sr,24000)
 freq,p=welch(a,24000,nperseg=1536)
 return np.array([10*np.log10(p[(freq>k*.76)&(freq<k*1.32)].mean()+1e-12) for k in bands])
bands=np.geomspace(160,8800,27)
goal=curve(*sf.read(ref))
def color(z,sr,g):
 diff=goal-curve(z,sr)
 diff-=np.median(diff)
 gain=np.clip(diff*g,-4,4)
 h=firwin2(2049,np.r_[0,100,bands,11500,24000],10**(np.r_[0,0,gain,0,0]/20),fs=sr)
 a=fftconvolve(z,h,mode='same')
 return a*min(.8/max(abs(a)),np.std(z)/np.std(a))
def convert(x,k):
 sr=48000
 a=np.pad(soxr.resample(x,sr,16000),(16000,16000),mode='reflect').astype('float32')
 L=len(a)//160
 pitch=parselmouth.Sound(a,16000).to_pitch_ac(time_step=.01,pitch_floor=90,pitch_ceiling=550,voicing_threshold=.5)
 f=np.interp(np.arange(L)*.01+.005,pitch.xs(),pitch.selected_array['frequency']).astype(np.float32)
 h=torch.tensor(sess.run(None,{'audio':a[None]})[0][0])
 dis,ix=torch.cdist(h,bank).topk(8,largest=False)
 w=(dis+1e-6)**-4
 near=(bank[ix]*(w/w.sum(1,keepdim=True))[:,:,None]).sum(1)

 from scipy.ndimage import gaussian_filter1d
 dist,idx=torch.cdist(h,j).topk(5,largest=False)
 match=(j[idx]*torch.softmax(-dist*2,dim=1)[:,:,None]).sum(1)
 valid=f>90
 logf=np.log2(np.maximum(f,90)/220)
 smooth=gaussian_filter1d(logf*valid,9)/np.maximum(gaussian_filter1d(valid.astype(float),9),.001)
 with torch.inference_mode():
  ratio,shift,mix,exp=.7,1,.22,[.0,-.17,.22,-.08][k]
  torch.manual_seed(42)
  ph=torch.nn.functional.interpolate(torch.lerp(h,torch.lerp(near,match,mix),ratio).T[None],size=L,mode='nearest').transpose(1,2)
  rawph=torch.nn.functional.interpolate(h.T[None],size=L,mode='nearest').transpose(1,2)
  ph[:,f<1]=torch.lerp(rawph[:,f<1],ph[:,f<1],.33)
  hz=f*2**(shift/12+exp*np.clip(smooth,-.35,.35)+[0,-.055,.03,-.02][k])
  coarse=np.clip(np.rint(1+254*(np.log1p(hz/700)-np.log1p(50/700))/(np.log1p(1100/700)-np.log1p(50/700))),1,255).astype('int64')
  out=net.infer(ph,torch.tensor([L]),torch.tensor(coarse[None]),torch.tensor(hz[None]).float(),torch.tensor([0]))[0][0,0].numpy()[48000:-48000]

  assert np.std(out)>.001
  out=out*min(.88/max(abs(out)),.08/np.std(out))
  return color(out,48000,1.)

def render(req):
    k = ('GENTLE','REPORT','PLAYFUL','SERIOUS').index(req['tone'])
    text = req['text']
    speed = float(req['speed'])
    if not 0 < len(text) <= 600 or not .5 <= speed <= 2:
        raise ValueError()
    np.random.seed(132)
    speech = tts.infer(text=text,ref_audio=ref,denoise=False,temperature=.74,max_chars=120)
    speech = color(np.asarray(speech).flatten(),48000,.45)
    # Bound attention memory. Split at a quiet frame for longer replies.
    chunks = []
    while len(speech)>48000*12:
        power=np.mean(speech[48000*9:48000*12].reshape(-1,480)**2,axis=1)
        cut=48000*9+int(power.argmin())*480
        chunks.append(convert(speech[:cut],k))
        speech=speech[cut:]
    chunks.append(convert(speech,k))
    y=soxr.resample(np.concatenate(chunks),48000,24000)
    if abs(speed-1)>.001:
        y=stretch(y,speed)
    if not np.isfinite(y).all() or not 2400<len(y)<=2160000 or np.std(y)<.0001:
        raise ValueError()
    buf=io.BytesIO()
    with wave.open(buf,'wb') as w:
        w.setparams((1,2,24000,0,'NONE','NONE'))
        w.writeframes((np.clip(y,-1,1)*32767).astype('<i2').tobytes())
    return buf.getvalue()

def stretch(y,speed):
    from parselmouth.praat import call
    snd=parselmouth.Sound(y,24000)
    obj=call(snd,'To Manipulation',.01,85,550)
    tier=call(obj,'Extract duration tier')
    call(tier,'Add point',snd.duration/2,1/speed)
    call([tier,obj],'Replace duration tier')
    return call(obj,'Get resynthesis (overlap-add)').values[0]

for line in sys.stdin.buffer:
    try:
        data=render(json.loads(line))
    except Exception:
        data=b''
    pipe.write(struct.pack('>I',len(data))+data)
    pipe.flush()
