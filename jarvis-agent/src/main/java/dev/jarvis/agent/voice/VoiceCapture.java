package dev.jarvis.agent.voice;
import dev.jarvis.shared.protocol.VoiceProtocol;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.vosk.*;
import javax.sound.sampled.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import java.util.function.*;

/** One post-activation 16kHz mono S16LE capture; no files and no cloud audio. */
public final class VoiceCapture implements AutoCloseable {
 private final Consumer<VoiceProtocol.Event> events;
 private final BooleanSupplier available;
 private final AtomicBoolean active=new AtomicBoolean();
 private final ObjectMapper json=new ObjectMapper();
 private volatile TargetDataLine line; private volatile Thread worker; private volatile boolean closed;
 private volatile UUID session;
 public VoiceCapture(Consumer<VoiceProtocol.Event> events,BooleanSupplier available){this.events=events;this.available=()->available.getAsBoolean()&&WindowsDesktop.unlocked();}
 public boolean active(){return active.get();}
 public void start(UUID id,Runnable relinquishWake){
  if(closed||!active.compareAndSet(false,true))return;
  session=id;
  worker=Thread.ofVirtual().name("nexa-asr").start(()->capture(id,relinquishWake));
 }
 private void emit(UUID id,String state,String text){events.accept(new VoiceProtocol.Event(id,state,text.length()>1000?text.substring(0,1000):text));}
 private void capture(UUID id,Runnable relinquishWake){
  try {
   Path model=Path.of(System.getProperty("jarvis.asr.model",Path.of(".local","asr-models","vosk-model-small-vn-0.4").toString()));
   if(!Files.isRegularFile(model.resolve("am/final.mdl"))){emit(id,"ERROR","ASR_UNAVAILABLE");return;}
   if(!available.getAsBoolean()){emit(id,"ERROR","VOICE_DEVICE_UNAVAILABLE");return;}
   relinquishWake.run();
   try(Model loaded=new Model(model.toString());Recognizer recognizer=new Recognizer(loaded,16000)){
    if(!active.get()||!available.getAsBoolean())return;
    var format=new AudioFormat(16000,16,1,true,false);
    TargetDataLine capture=AudioInput.line(format);line=capture;
    try {
     capture.open(format,6400); if(!active.get()||!available.getAsBoolean())return;
     capture.start();emit(id,"LISTENING","");
     byte[] pcm=new byte[3200];long end=System.nanoTime()+15_000_000_000L;int silence=0,frames=0;boolean voiced=false;String partial="";
     while(active.get()&&available.getAsBoolean()&&System.nanoTime()<end){
      if(capture.available()<pcm.length){Thread.sleep(10);continue;}
      int n=capture.read(pcm,0,pcm.length);if(n!=pcm.length)continue;
      double energy=0;for(int i=0;i<n;i+=2){short v=(short)((pcm[i]&255)|(pcm[i+1]<<8));energy+=(double)v*v;}
      boolean speech=Math.sqrt(energy/(n/2))/32768.0>0.012;voiced|=speech;silence=speech?0:silence+1;frames++;
      boolean endpoint=recognizer.acceptWaveForm(pcm,n);Arrays.fill(pcm,(byte)0);
      String next=json.readTree(recognizer.getPartialResult()).path("partial").asText();
      if(!next.equals(partial)&&frames%2==0){partial=next;emit(id,"PARTIAL",partial);}
      if(endpoint&&voiced){String text=json.readTree(recognizer.getResult()).path("text").asText().strip();if(!text.isBlank()){emit(id,"FINAL",text);return;}}
      if((voiced&&silence>=9)||(!voiced&&frames>=50))break;
     }
     if(!active.get()||!available.getAsBoolean()){emit(id,"CANCELLED","");return;}
     String text=json.readTree(recognizer.getFinalResult()).path("text").asText().strip();
     emit(id,text.isBlank()?"ERROR":"FINAL",text.isBlank()?"NO_SPEECH":text);
    }finally{capture.close();line=null;}
   }
  }catch(InterruptedException cancelled){Thread.currentThread().interrupt();emit(id,"CANCELLED","");}
   catch(LineUnavailableException|SecurityException denied){emit(id,"ERROR","MICROPHONE_UNAVAILABLE");}
   catch(Exception|LinkageError failed){emit(id,"ERROR","ASR_RECOGNITION_FAILED");}
  finally{active.set(false);}
 }
 public void cancel(UUID id){if(id!=null&&!id.equals(session))return;active.set(false);var l=line;if(l!=null)l.close();var t=worker;if(t!=null)t.interrupt();}
 @Override public void close(){closed=true;cancel(null);}
}
