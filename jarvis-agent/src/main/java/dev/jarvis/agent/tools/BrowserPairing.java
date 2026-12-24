package dev.jarvis.agent.tools;

import com.sun.jna.platform.win32.Crypt32Util;
import com.sun.jna.platform.win32.WinCrypt;
import javax.crypto.KeyAgreement;
import javax.crypto.spec.SecretKeySpec;
import javax.swing.*;
import java.nio.file.*;
import java.security.*;
import java.security.spec.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** One pending comparison at a time. No pairing secret in HTTP, logs or clipboard. */
final class BrowserPairing {
    interface Vault { void save(String family, byte[] bytes) throws Exception; }
    record Offer(String id,String publicKey) {}
    private record Pending(String id,String family,String origin,String comparison,SecretKeySpec key,long expiry){}
    private final AtomicReference<Pending> pending=new AtomicReference<>();
    private final AtomicLong next=new AtomicLong(System.nanoTime());
    private final BiPredicate<String,String> confirm;
    private final Vault vault;
    BrowserPairing(){this(BrowserPairing::ask,BrowserPairing::persist);}
    BrowserPairing(BiPredicate<String,String> confirm,Vault vault){this.confirm=confirm;this.vault=vault;}

    synchronized Offer begin(String family,String origin,String input) throws Exception {
        long now=System.nanoTime();
        if(now<next.get() || (pending.get()!=null && now<pending.get().expiry()))throw new GeneralSecurityException();
        var client=Base64.getDecoder().decode(input);
        var generator=KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        var pair=generator.generateKeyPair();
        if(client.length!=91)throw new GeneralSecurityException();
        var agreement=KeyAgreement.getInstance("ECDH");
        agreement.init(pair.getPrivate());
        agreement.doPhase(KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(client)),true);
        var secret=agreement.generateSecret();
        try {
            String id=UUID.randomUUID().toString();
            String pub=Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
            String context="nexa1|"+family+"|"+origin+"|"+id+"|"+input+"|"+pub;
            var key=new SecretKeySpec(derive("key|"+context,secret),"AES");
            String comparison=HexFormat.of().formatHex(derive("check|"+context,secret),0,4).toUpperCase(Locale.ROOT);
            pending.set(new Pending(id,family,origin,comparison,key,now+TimeUnit.SECONDS.toNanos(55)));
            next.set(now+TimeUnit.SECONDS.toNanos(3));
            return new Offer(id,pub);
        } finally {Arrays.fill(secret,(byte)0);}
    }
    private static byte[] derive(String context,byte[] secret) throws Exception {
        var digest=MessageDigest.getInstance("SHA-256");
        digest.update(context.getBytes(UTF_8));
        return digest.digest(secret);
    }
    synchronized SecretKeySpec finish(String family,String origin,String id,BooleanSupplier unlocked) throws Exception {
        var p=pending.get();
        if(p==null || !p.id.equals(id)|| !p.family.equals(family)|| !p.origin.equals(origin))throw new GeneralSecurityException();
        pending.set(null);
        next.set(System.nanoTime()+TimeUnit.SECONDS.toNanos(10));
        if(System.nanoTime()>=p.expiry || !unlocked.getAsBoolean() || !confirm.test(family,p.comparison)
                || System.nanoTime()>=p.expiry || !unlocked.getAsBoolean())throw new GeneralSecurityException();
        var raw=p.key.getEncoded();
        try {vault.save(family,raw);} finally {Arrays.fill(raw,(byte)0);}
        return p.key;
    }
    private static boolean ask(String family,String comparison) {
        var accepted=new AtomicBoolean();
        try {
            SwingUtilities.invokeAndWait(()->{
                var options=new Object[]{"Từ chối","Trùng mã, ghép đôi"};
                var pane=new JOptionPane("NEXA · "+family+" · "+comparison+"\nChỉ ghép nếu bạn vừa yêu cầu và thấy cùng mã trong tiện ích.\nThao tác này thay kết nối cũ của trình duyệt.",JOptionPane.QUESTION_MESSAGE,
                        JOptionPane.DEFAULT_OPTION,null,options,options[0]);
                var dialog=pane.createDialog("NEXA · Ghép trình duyệt");
                dialog.setAlwaysOnTop(true);
                var timer=new javax.swing.Timer(20000,e->dialog.dispose());
                timer.setRepeats(false);
                timer.start();
                try{dialog.setVisible(true);accepted.set(options[1].equals(pane.getValue()));}
                finally{timer.stop();dialog.dispose();}
            });
        }catch(Exception unavailable){return false;}
        return accepted.get();
    }
    private static void persist(String family,byte[] raw) throws Exception {
        var dir=Path.of(System.getenv("LOCALAPPDATA"),"NEXA","personal-tabs");
        Files.createDirectories(dir);
        var dest=dir.resolve(family+".dpapi");
        if(Files.isSymbolicLink(dir)||Files.isSymbolicLink(dest))throw new java.io.IOException();
        var sealed=Crypt32Util.cryptProtectData(raw,WinCrypt.CRYPTPROTECT_UI_FORBIDDEN);
        var tmp=Files.createTempFile(dir,"pair-",".tmp");
        try{
            Files.write(tmp,sealed);
            Files.move(tmp,dest,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        }finally{Files.deleteIfExists(tmp);}
    }
}
