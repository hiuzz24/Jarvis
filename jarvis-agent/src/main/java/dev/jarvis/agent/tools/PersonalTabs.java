package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.jna.platform.win32.Crypt32Util;
import com.sun.jna.platform.win32.WinCrypt;
import com.sun.net.httpserver.*;
import dev.jarvis.agent.voice.WindowsDesktop;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.ToolProtocol.Error;
import javax.crypto.Cipher;
import javax.crypto.spec.*;
import java.net.*;
import java.nio.file.*;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;
import static java.nio.charset.StandardCharsets.UTF_8;

/** One authenticated, pull-only extension connection per paired family. No tool submission endpoint. */
final class PersonalTabs implements AutoCloseable {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final com.fasterxml.jackson.databind.ObjectMapper JSON = AgentProtocol.mapper();
    private static final Set<String> BROWSERS = Set.of("brave","edge","chrome");
    private final Map<String,SecretKeySpec> keys;
    private final BooleanSupplier unlocked;
    private final BrowserPairing pairing;
    private final Map<String,Long> contact=new ConcurrentHashMap<>();
    List<String> connectedBrowsers(){
        long now=System.nanoTime();
        return contact.entrySet().stream().filter(e->now-e.getValue()<TimeUnit.SECONDS.toNanos(22))
                .map(Map.Entry::getKey).sorted().toList();
    }
    private final AtomicReference<Job> pending = new AtomicReference<>();
    private final ConcurrentMap<String,Long> seen = new ConcurrentHashMap<>();
    private final ConcurrentMap<String,SnapshotBinding> snapshots = new ConcurrentHashMap<>();
    private static final long SNAPSHOT_TTL_NANOS = TimeUnit.MINUTES.toNanos(3);
    private final ExecutorService workers = Executors.newFixedThreadPool(8, Thread.ofPlatform().daemon().factory());
    private HttpServer server;

    private record JobOutcome(String state, JsonNode data, Integer tabId) {}
    private record SnapshotBinding(String browser, int tabId, String documentId, long expiresAtNanos) {}

    private static final class Job {
        final String id = UUID.randomUUID().toString();
        final Map<String,String> args;
        final BooleanSupplier permit;
        final CompletableFuture<JobOutcome> result = new CompletableFuture<>();
        final AtomicInteger phase = new AtomicInteger();
        Job(Map<String,String> args, BooleanSupplier permit) {this.args=Map.copyOf(args);this.permit=permit;}
    }

    PersonalTabs() {this(loadKeys(), configuredPort(), WindowsDesktop::unlocked);}
    private static int configuredPort() {
        String raw=System.getProperty("nexa.browser.host.port",System.getenv().getOrDefault("NEXA_BROWSER_HOST_PORT","17863"));
        try { int port=Integer.parseInt(raw); if(port>=1024&&port<=65535)return port; }
        catch(NumberFormatException ignored) { }
        throw new IllegalArgumentException("INVALID_BROWSER_HOST_PORT");
    }
    PersonalTabs(Map<String,SecretKeySpec> keys, int port, BooleanSupplier unlocked) {
        this(keys,port,unlocked,new BrowserPairing());
    }
    PersonalTabs(Map<String,SecretKeySpec> keys,int port,BooleanSupplier unlocked,BrowserPairing pairing){
        this.pairing=pairing;
        this.keys=new ConcurrentHashMap<>(keys);
        this.unlocked=unlocked;

        try {
            var http = HttpServer.create(new InetSocketAddress("127.0.0.1",port),8);
            http.createContext("/v1/",this::exchange);
            http.setExecutor(workers);
            http.start();
            server=http;
        } catch (java.io.IOException unavailable) {
            System.err.println("NEXA personal tabs unavailable: loopback port in use.");
        }
    }

    private static Map<String,SecretKeySpec> loadKeys() {
        Map<String,SecretKeySpec> keys = new HashMap<>();
        String base=System.getenv("LOCALAPPDATA");
        if (base==null || !System.getProperty("os.name").startsWith("Windows")) return keys;
        for (var family:BROWSERS) {
            var file=Path.of(base,"NEXA","personal-tabs",family+".dpapi");
            if (!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)) continue;
            try {
                if(Files.size(file)>4096) continue;
                var bytes=Crypt32Util.cryptUnprotectData(Files.readAllBytes(file),WinCrypt.CRYPTPROTECT_UI_FORBIDDEN);
                try { if(bytes.length==32) keys.put(family,new SecretKeySpec(bytes,"AES")); }
                finally {Arrays.fill(bytes,(byte)0);}
            } catch (RuntimeException | java.io.IOException invalid) {
                System.err.println("NEXA personal tabs: pairing unavailable for "+family);
            }
        }
        return keys;
    }

    int port(){return server==null ? -1 : server.getAddress().getPort();}

    JsonNode execute(Map<String,String> args, BooleanSupplier permit) throws Exception {
        JobOutcome outcome = runJob(args, permit);
        String state = outcome.state();
        return switch(state){
            case "sent","local","verified" -> JSON.createObjectNode().put("browser",args.get("browser"))
                    .put("action",args.get("action")).put("state",state);
            case "missing" -> throw new ToolFailure(Error.TAB_NOT_FOUND);
            case "ambiguous" -> throw new ToolFailure(Error.TAB_LIMIT);
            case "denied" -> throw new ToolFailure(Error.ACCESS_DENIED);
            case "changed" -> throw new ToolFailure(Error.TARGET_CLOSED);
            default -> throw new ToolFailure(Error.CONTENT_NOT_READY);
        };
    }

    JsonNode executePrimitive(String toolCode, Map<String,String> args, BooleanSupplier permit) throws Exception {
        WindowsTools.check(permit);
        String browser = args.get("browser");
        if (browser == null || server == null || !keys.containsKey(browser)) throw new ToolFailure(Error.BROWSER_UNAVAILABLE);
        if (!unlocked.getAsBoolean()) throw new ToolFailure(Error.ACCESS_DENIED);
        pruneSnapshots();
        var wire = new LinkedHashMap<>(args);
        wire.put("_tool", toolCode);
        if ("browser_click".equals(toolCode) || "browser_type".equals(toolCode) || "browser_media".equals(toolCode)) {
            String snapshotId = args.get("snapshot_id");
            SnapshotBinding binding = snapshotId == null ? null : snapshots.get(snapshotId);
            if (binding == null || !binding.browser().equals(browser) || System.nanoTime() > binding.expiresAtNanos()) {
                if (snapshotId != null) snapshots.remove(snapshotId);
                throw new ToolFailure(Error.TARGET_CLOSED);
            }
            wire.put("_tabId", String.valueOf(binding.tabId()));
            wire.put("_documentId", binding.documentId());
        }
        JobOutcome outcome = runJob(wire, permit);
        String state = outcome.state();
        if ("changed".equals(state)) {
            String snapshotId = args.get("snapshot_id");
            if (snapshotId != null) snapshots.remove(snapshotId);
            throw new ToolFailure(Error.TARGET_CLOSED);
        }
        if ("missing".equals(state)) throw new ToolFailure(Error.TAB_NOT_FOUND);
        if ("ambiguous".equals(state)) throw new ToolFailure(Error.TAB_LIMIT);
        if ("denied".equals(state)) throw new ToolFailure(Error.ACCESS_DENIED);
        if (("verified".equals(state) || "private".equals(state) || "waiting_user".equals(state))
                && outcome.data() != null && outcome.data().isObject()) {
            JsonNode data = outcome.data();
            if (!ToolCatalog.validOutput(toolCode, data)) throw new ToolFailure(Error.CONTENT_NOT_READY);
            if ("browser_snapshot".equals(toolCode)) {
                String status = data.path("status").asText();
                if (("OK".equals(status) || "VERIFIED".equals(status)) && outcome.tabId() != null) {
                    if (snapshots.size() >= 64) {
                        snapshots.entrySet().removeIf(e -> e.getValue().browser().equals(browser));
                    }
                    snapshots.put(data.path("snapshotId").asText(),
                            new SnapshotBinding(browser, outcome.tabId(), data.path("documentId").asText(),
                                    System.nanoTime() + SNAPSHOT_TTL_NANOS));
                }
            } else if ("browser_click".equals(toolCode) && data.path("navigated").asBoolean()) {
                snapshots.remove(args.get("snapshot_id"));
            }
            return data;
        }
        throw new ToolFailure(Error.CONTENT_NOT_READY);
    }

    private void pruneSnapshots() {
        long now = System.nanoTime();
        snapshots.entrySet().removeIf(e -> now > e.getValue().expiresAtNanos());
    }

    private JobOutcome runJob(Map<String,String> args, BooleanSupplier permit) throws Exception {
        WindowsTools.check(permit);
        if(server==null || !keys.containsKey(args.get("browser"))) throw new ToolFailure(Error.BROWSER_UNAVAILABLE);
        if(!unlocked.getAsBoolean()) throw new ToolFailure(Error.ACCESS_DENIED);
        var job = new Job(args,permit);
        if(!pending.compareAndSet(null,job)) throw new ToolFailure(Error.CONTENT_NOT_READY);
        try {
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);
            while(System.nanoTime()<deadline) {
                WindowsTools.check(permit);
                if(!unlocked.getAsBoolean()) throw new ToolFailure(Error.ACCESS_DENIED);
                JobOutcome outcome=job.result.getNow(null);
                if(outcome==null){Thread.sleep(60);continue;}
                return outcome;
            }
            throw new ToolFailure(job.phase.get()==0 ? Error.BROWSER_UNAVAILABLE : Error.DEADLINE_EXCEEDED);
        } finally {pending.compareAndSet(job,null);}
    }

    // AES-GCM authenticates both directions. Bind every reply to a fresh encrypted request nonce.
    static byte[] crypt(int mode, SecretKeySpec key, String context, byte[] input) throws Exception {
        var cipher=Cipher.getInstance("AES/GCM/NoPadding");
        byte[] iv=new byte[12];
        boolean encrypt=mode==Cipher.ENCRYPT_MODE;
        if(encrypt) RANDOM.nextBytes(iv); else System.arraycopy(input,0,iv,0,12);
        cipher.init(mode,key,new GCMParameterSpec(128,iv));
        cipher.updateAAD(context.getBytes(UTF_8));
        if(!encrypt) return cipher.doFinal(input,12,input.length-12);
        return java.nio.ByteBuffer.allocate(input.length+28).put(iv).put(cipher.doFinal(input)).array();
    }

    private void exchange(HttpExchange x) {
        try(x) {
            try {
                String path=x.getRequestURI().getPath();
                boolean setup=path.startsWith("/v1/pair/");
                String family=path.substring(setup?9:4);
                String origin=x.getRequestHeaders().getFirst("Origin");
                var key=keys.get(family);
                if(!"POST".equals(x.getRequestMethod()) || !BROWSERS.contains(family) || (!setup && key==null) || origin==null
                        || !origin.matches("chrome-extension://[a-p]{32}")
                        || !("127.0.0.1:"+port()).equals(x.getRequestHeaders().getFirst("Host"))) {
                    x.sendResponseHeaders(403,-1);return;
                }
                int maxPacket = setup ? 2048 : 4608;
                var packet=x.getRequestBody().readNBytes(maxPacket + 1);
                if(packet.length>maxPacket || packet.length<28){x.sendResponseHeaders(400,-1);return;}
                if(setup){
                    if(!unlocked.getAsBoolean())throw new SecurityException();
                    var message=JSON.readTree(packet);
                    byte[] reply;
                    if(message.has("publicKey")){
                        reply=JSON.writeValueAsBytes(pairing.begin(family,origin,message.path("publicKey").asText()));
                    }else{
                        var fresh=pairing.finish(family,origin,message.path("id").asText(),unlocked);
                        keys.put(family,fresh);
                        contact.remove(family);
                        var job=pending.get();
                        if(job!=null && family.equals(job.args.get("browser")))job.result.complete(new JobOutcome("denied",null,null));
                        reply="{}".getBytes(UTF_8);
                    }
                    x.getResponseHeaders().set("Cache-Control","no-store");
                    x.sendResponseHeaders(200,reply.length);
                    x.getResponseBody().write(reply);
                    return;
                }
                var request=JSON.readTree(crypt(Cipher.DECRYPT_MODE,key,"request:"+family,packet));
                long now=System.currentTimeMillis();
                long time=request.path("time").asLong();
                String nonce=request.path("nonce").asText();
                seen.entrySet().removeIf(e->e.getValue()<now);
                if(!nonce.matches("[a-f0-9-]{36}") || time<now-30000 || time>now+30000 || seen.size()>512
                        || seen.putIfAbsent(nonce,now+61000)!=null){x.sendResponseHeaders(403,-1);return;}
                if("poll".equals(request.path("kind").asText()) && keys.get(family)==key)contact.put(family,System.nanoTime());
                if("disconnect".equals(request.path("kind").asText()) && keys.get(family)==key)contact.remove(family);
                var response=dispatch(family,request,key);
                byte[] data=crypt(Cipher.ENCRYPT_MODE,key,"reply:"+family+":"+nonce,JSON.writeValueAsBytes(response));
                x.getResponseHeaders().set("Cache-Control","no-store");
                x.sendResponseHeaders(200,data.length);
                x.getResponseBody().write(data);
            } catch (Exception rejected) {x.sendResponseHeaders(403,-1);}
        } catch(java.io.IOException disconnected) {
            // No retry: a disconnected browser may have executed the command already.
        }
    }

    private JsonNode dispatch(String family,JsonNode msg, SecretKeySpec key) throws InterruptedException {
        var reply=JSON.createObjectNode();
        String kind=msg.path("kind").asText();
        boolean poll="poll".equals(kind);
        for(int i=0;i<(poll?120:1);i++){
            if(keys.get(family)!=key || (poll && !contact.containsKey(family)))return reply;
            var job=pending.get();
            if(job!=null && family.equals(job.args.get("browser")) && job.permit.getAsBoolean() && unlocked.getAsBoolean()) {
                if(poll && job.phase.compareAndSet(0,1)){
                    reply.put("id",job.id).set("args",JSON.valueToTree(job.args));
                    return reply;
                }
                if(job.id.equals(msg.path("id").asText())){
                    if("ready".equals(kind) && job.phase.compareAndSet(1,2))
                        return reply.put("until",System.currentTimeMillis()+1200);
                    if("result".equals(kind) && job.phase.compareAndSet(2,3))
                        job.result.complete(new JobOutcome(msg.path("state").asText(), msg.get("data"),
                                msg.path("tabId").isInt() ? msg.path("tabId").asInt() : null));
                }
            }
            if(poll) Thread.sleep(100);
        }
        return reply;
    }

    @Override public void close(){
        var job=pending.getAndSet(null);
        if(job!=null) job.result.complete(new JobOutcome("denied",null,null));
        snapshots.clear();
        if(server!=null) server.stop(0);
        workers.shutdownNow();
    }
}
