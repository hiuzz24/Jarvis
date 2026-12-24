package dev.jarvis.agent.tools;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.jupiter.api.Assertions.*;

/** Product backend test on a task-owned fixture; no user input, UIA automation fallback or cloud upload. */
@EnabledIfSystemProperty(named="nexa.dxgi.fixture",matches="true")
class DxgiCaptureWindowsTest {
    @Test void realDxgiPollsOnlyApprovedClientAndStopInvalidatesWithoutUpload() throws Exception {
        Path dir=Path.of(System.getProperty("nexa.test.evidence"));Files.createDirectories(dir.resolve("dxgi-fixture-state"));
        Path exe=Path.of("D:/jarvis/.local/nexa-phase11-continuation-20261217/fixture/NexaContinuationFixture.exe");
        assertTrue(Files.isRegularFile(exe));assertTrue(DxgiFrameSource.configured());
        Process fixture=new ProcessBuilder(exe.toString(),"--state-dir",dir.resolve("dxgi-fixture-state").toString(),"--ttl-ms","15000").start();
        var permitted=new AtomicBoolean(true);
        try(var observer=new ContinuousWindowCapture()) {
            var source=new WindowsUiaInspector.Win32WindowSource(new BrowserWindowActivator.Win32NativeWindows());
            WindowsUiaInspector.WindowCandidate candidate=null;
            for(int i=0;i<40 && candidate==null;i++) {
                candidate=source.listTopLevelWindows().stream().filter(w->w.pid()==fixture.pid() && w.visible() && !w.owned() && !w.toolWindow()).findFirst().orElse(null);
                if(candidate==null)Thread.sleep(100);
            }
            assertNotNull(candidate,"Fixture must expose one task-owned HWND; no focus/input fallback");
            var target=candidate;
            var info=new BrowserWindowActivator.WindowInfo(target.hwnd(),target.pid(),true,false,false,false,target.exePath(),target.title());
            var observed=DxgiFrameSource.observation(info);
            var key=new ObservationFrameGate.TargetKey(target.hwnd(),target.pid(),target.processStartEpochMs(),observed.client(),observed.display().dpi());
            observer.start(key,3000,permitted::get,()->{
                try{return dev.jarvis.agent.voice.WindowsDesktop.unlocked() && observed.equals(DxgiFrameSource.observation(info));}
                catch(Exception e){return false;}
            },()->new DxgiFrameSource(observed)).get(4,TimeUnit.SECONDS);
            Thread.sleep(500);
            var frame=observer.latest(key);assertNotNull(frame);assertTrue(frame.jpeg().length>100);
            assertEquals(observed.client(),frame.mapping().content());
            assertTrue(frame.width()<=1280 && frame.height()<=1280);
            Arrays.fill(frame.jpeg(),(byte)0);
            long started=System.nanoTime();permitted.set(false);observer.stop();
            double stopMs=(System.nanoTime()-started)/1_000_000d;
            assertFalse(observer.active());assertNull(observer.latest(key));
            var uia=new WindowsUiaInspector(List::of);
            var vision=new WindowsVisionCapture(List::of,uia);
            var uploads=new java.util.concurrent.atomic.AtomicInteger();
            try {
                // Only a synthetic descriptor receiver; there is no HTTP server or model in this test.
                var field=WindowsVisionCapture.class.getDeclaredField("uploader");field.setAccessible(true);
                field.set(vision,(WindowsVisionCapture.PayloadUploader)(ref,jpeg,permit)->{
                    uploads.incrementAndGet();return new dev.jarvis.shared.protocol.LargePayloadProtocol.Descriptor(ref,
                        dev.jarvis.shared.protocol.LargePayloadProtocol.Kind.IMAGE,"image/jpeg",jpeg.length,
                        dev.jarvis.shared.protocol.LargePayloadProtocol.sha256Hex(jpeg),java.time.Instant.now().plusSeconds(10).toString());
                });
                var result=vision.capture("NexaContinuationFixture","pl_0123456789abcdef0123456789abcdef",()->true,5000);
                assertEquals("CAPTURED",result.path("status").asText(),"Product vision path must use the approved leased observer");
                assertTrue(vision.localContinuousFrames()>0);assertEquals(1,uploads.get());
                vision.resetObservationState(ObservationEventBuffer.Health.READY);
                assertFalse(vision.continuousActive());assertTrue(vision.latestSession().isEmpty());
                assertEquals(1,uploads.get(),"Local frames must not trigger uploads");
            }finally{vision.close();}
            Files.writeString(dir.resolve("dxgi-real-result.txt"),"backend=DXGI; HWND=task-owned; frames="+observer.localFrames()+"; scope="+observed.client()+"; stopInvalidationMs="+stopMs+"; networkUploads=0; syntheticReceiverCalls=1; inputActions=0\n");
        }finally{permitted.set(false);fixture.destroy();if(!fixture.waitFor(3,TimeUnit.SECONDS))fixture.destroyForcibly();}
    }
}
