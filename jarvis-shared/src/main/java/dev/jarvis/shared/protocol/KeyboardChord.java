package dev.jarvis.shared.protocol;

import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Windows virtual-key notation. Syntax/encoding only; authorization is evaluated separately. */
public final class KeyboardChord {
    private KeyboardChord() {}
    private static final Map<String,Integer> NAMES=Map.ofEntries(
        Map.entry("ctrl",0x11),Map.entry("control",0x11),Map.entry("shift",0x10),Map.entry("alt",0x12),
        Map.entry("win",0x5B),Map.entry("windows",0x5B),Map.entry("meta",0x5B),Map.entry("lwin",0x5B),Map.entry("rwin",0x5C),
        Map.entry("lshift",0xA0),Map.entry("rshift",0xA1),Map.entry("lctrl",0xA2),Map.entry("rctrl",0xA3),Map.entry("lalt",0xA4),Map.entry("ralt",0xA5),
        Map.entry("enter",0x0D),Map.entry("return",0x0D),Map.entry("escape",0x1B),Map.entry("esc",0x1B),Map.entry("tab",0x09),
        Map.entry("space",0x20),Map.entry("backspace",0x08),Map.entry("delete",0x2E),Map.entry("del",0x2E),Map.entry("insert",0x2D),
        Map.entry("up",0x26),Map.entry("down",0x28),Map.entry("left",0x25),Map.entry("right",0x27),
        Map.entry("home",0x24),Map.entry("end",0x23),Map.entry("page_up",0x21),Map.entry("page_down",0x22),
        Map.entry("caps_lock",0x14),Map.entry("num_lock",0x90),Map.entry("scroll_lock",0x91),Map.entry("print_screen",0x2C),Map.entry("pause",0x13),Map.entry("apps",0x5D),
        Map.entry("add",0x6B),Map.entry("subtract",0x6D),Map.entry("multiply",0x6A),Map.entry("divide",0x6F),Map.entry("decimal",0x6E));
    private static boolean modifier(int vk){return Set.of(0x10,0x11,0x12,0x5B,0x5C,0xA0,0xA1,0xA2,0xA3,0xA4,0xA5).contains(vk);}
    public static boolean valid(String chord){try{parse(chord);return true;}catch(IllegalArgumentException invalid){return false;}}
    public static boolean isSelectAll(String chord) {
        try {
            int[] keys = parse(chord);
            return keys.length == 2 && (keys[0] == 0x11 || keys[0] == 0xA2 || keys[0] == 0xA3) && keys[1] == 0x41;
        } catch (IllegalArgumentException invalid) { return false; }
    }
    public static int[] parse(String chord){
        if(chord==null||chord.isBlank()||chord.length()>200)throw invalid();
        String[] tokens=chord.strip().toLowerCase(Locale.ROOT).split("\\+",-1);
        int[] keys=new int[tokens.length];var seen=new HashSet<Integer>();
        for(int i=0;i<tokens.length;i++){
            String token=tokens[i].strip();int vk=key(token);
            if(!seen.add(vk)||(i<tokens.length-1&&!modifier(vk)))throw invalid();
            keys[i]=vk;
        }
        return keys;
    }
    private static int key(String token){
        Integer named=NAMES.get(token);if(named!=null)return named;
        if(token.matches("[a-z0-9]"))return Character.toUpperCase(token.charAt(0));
        if(token.matches("f(?:[1-9]|1[0-9]|2[0-4])"))return 0x6F+Integer.parseInt(token.substring(1));
        if(token.matches("numpad[0-9]"))return 0x60+token.charAt(6)-'0';
        // Numeric Windows VK notation keeps the encoder open to keys without a symbolic alias.
        if(token.matches("vk_0x[0-9a-f]{2}")){int vk=Integer.parseInt(token.substring(5),16);if(vk>=1&&vk<=254)return vk;}
        throw invalid();
    }
    public static boolean extended(int vk){return (vk>=0x21&&vk<=0x2E)||vk==0x5B||vk==0x5C||vk==0x5D||vk==0x6F||vk==0x90||vk==0xA3||vk==0xA5;}
    private static IllegalArgumentException invalid(){return new IllegalArgumentException("INVALID_KEY_CHORD_SYNTAX");}

    /** Non-submitting navigation within an observed window. Used exclusively by G4. */
    public static boolean chainNavigation(String chord) {
        try {
            int[] keys=parse(chord);
            int key=keys[keys.length-1];
            if (keys.length==1) return key==9 || key>=0x21 && key<=0x28;
            if (keys.length!=2) return false;
            int mod=keys[0];
            if (key==9) return mod==0x10 || mod==0xa0 || mod==0xa1;
            return (mod==0x11 || mod==0xa2 || mod==0xa3)
                    && (key==0x23 || key==0x24 || key>=0x25 && key<=0x28);
        } catch (IllegalArgumentException invalid) { return false; }
    }
}
