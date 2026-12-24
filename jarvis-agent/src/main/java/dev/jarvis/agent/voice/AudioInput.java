package dev.jarvis.agent.voice;
import javax.sound.sampled.*;
/** Wake detector and ASR always resolve the same explicitly selected Windows input. */
final class AudioInput {
 private AudioInput(){}
 private static volatile String sessionInput;
 static String selected(){
  var input=sessionInput;
  return input==null?System.getProperty("jarvis.microphone.name",""):input;
 }
 static void select(String name){sessionInput=name;}
 static java.util.List<String> inputs(){
  var target=new DataLine.Info(TargetDataLine.class,new AudioFormat(16000,16,1,true,false));
  return java.util.Arrays.stream(AudioSystem.getMixerInfo())
    .filter(info->AudioSystem.getMixer(info).isLineSupported(target))
    .map(Mixer.Info::getName).distinct().toList();
 }
 private static volatile int db=-81;
 static int level(){return db;}
 static void clearLevel(){db=-81;}
 static void level(double rms){db=(int)Math.round(20*Math.log10(Math.clamp(rms,.0001,1)));}
 static TargetDataLine line(AudioFormat format)throws LineUnavailableException{
  String selected=selected();
  if(selected.isBlank())return AudioSystem.getTargetDataLine(format);
  for(var info:AudioSystem.getMixerInfo())if(info.getName().equals(selected)){
   var mixer=AudioSystem.getMixer(info);var line=new DataLine.Info(TargetDataLine.class,format);
   if(mixer.isLineSupported(line))return (TargetDataLine)mixer.getLine(line);
  }
  throw new LineUnavailableException("Configured microphone unavailable");
 }
}
