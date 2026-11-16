package dev.jarvis.agent.tools;

public final class CoreAudioProbe {
    public static void main(String[] args) {
        var audio = new WindowsAudio();
        var volume = args.length == 0 ? audio.volume(null, null, null)
                : audio.volume(Integer.valueOf(args[0]), null, Boolean.parseBoolean(args[1]) ? "mute" : "unmute");
        System.out.println(volume);
    }
}
