package dev.jarvis.agent.voice;
import javax.sound.sampled.*;
/** Wake detector and ASR always resolve the same explicitly selected Windows input. */
final class AudioInput {
 private AudioInput(){}
 static TargetDataLine line(AudioFormat format)throws LineUnavailableException{
  String selected=System.getProperty("jarvis.microphone.name","");
  if(selected.isBlank())return AudioSystem.getTargetDataLine(format);
  for(var info:AudioSystem.getMixerInfo())if(info.getName().equals(selected)){
   var mixer=AudioSystem.getMixer(info);var line=new DataLine.Info(TargetDataLine.class,format);
   if(mixer.isLineSupported(line))return (TargetDataLine)mixer.getLine(line);
  }
  throw new LineUnavailableException("Configured microphone unavailable");
 }
}
