package dev.jarvis.agent.tools;
import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;

class ContinuousWindowCaptureTest {
    private final ObservationFrameGate.TargetKey key=new ObservationFrameGate.TargetKey(1,2,3,new WindowLayout.Bounds(0,0,4,4),96);
    @Test void stopIsImmediateAndLateFrameIsZeroizedRatherThanPublished() throws Exception {
        var entered=new CountDownLatch(1);var exit=new CountDownLatch(1);var closed=new CountDownLatch(1);byte[] bytes={1,2,3};
        try(var observer=new ContinuousWindowCapture()) {
            observer.start(key,5000,()->true,()->true,()->new ContinuousWindowCapture.Source(){
                public WindowsVisionCapture.CapturedFrame next(){entered.countDown();while(true){try{exit.await();break;}catch(InterruptedException ignored){}}return new WindowsVisionCapture.CapturedFrame(bytes,4,4);}
                public void close(){closed.countDown();}
            });
            assertTrue(entered.await(1,TimeUnit.SECONDS));
            long start=System.nanoTime();observer.stop();assertTrue(System.nanoTime()-start<TimeUnit.MILLISECONDS.toNanos(100));
            assertFalse(observer.active());assertNull(observer.latest(key));
            exit.countDown();assertTrue(closed.await(1,TimeUnit.SECONDS));
            assertArrayEquals(new byte[3],bytes);assertNull(observer.latest(key));
        }finally{exit.countDown();}
    }
    @Test void revokedPermitOrPrivateSurfaceStopsObservationAndClearsCachedPixels() throws Exception {
        var permit=new AtomicBoolean(true);var safe=new AtomicBoolean(true);var captures=new AtomicInteger();var close=new CountDownLatch(1);
        try(var observer=new ContinuousWindowCapture()) {
            observer.start(key,3000,permit::get,safe::get,()->new ContinuousWindowCapture.Source(){
                public WindowsVisionCapture.CapturedFrame next(){captures.incrementAndGet();return new WindowsVisionCapture.CapturedFrame(new byte[]{1,2,3},4,4);}
                public void close(){close.countDown();}
            }).get(1,TimeUnit.SECONDS);
            var sample=observer.latest(key);assertNotNull(sample);Arrays.fill(sample.jpeg(),(byte)0);
            assertNotNull(observer.latest(key),"Reader owns a copy, not the cache");
            safe.set(false);assertTrue(close.await(1,TimeUnit.SECONDS));assertFalse(observer.active());assertNull(observer.latest(key));
            assertTrue(captures.get()<=3,"No busy loop");
            permit.set(false);
            var opened=new AtomicBoolean();var next=observer.start(key,5000,permit::get,()->true,()->{opened.set(true);throw new AssertionError();});
            assertThrows(CancellationException.class,()->next.get(1,TimeUnit.SECONDS));assertFalse(opened.get());
        }
    }
    @Test void oldBindingAndInvalidLeaseNeverProvideAFrame() throws Exception {
        try(var observer=new ContinuousWindowCapture()) {
            assertThrows(IllegalArgumentException.class,()->observer.start(key,5001,()->true,()->true,()->null));
            observer.start(key,1000,()->true,()->true,()->new ContinuousWindowCapture.Source(){
                public WindowsVisionCapture.CapturedFrame next(){return new WindowsVisionCapture.CapturedFrame(new byte[]{4},4,4);}
                public void close(){}
            }).get(1,TimeUnit.SECONDS);
            assertNull(observer.latest(new ObservationFrameGate.TargetKey(1,2,4,key.clientBounds(),96)));
        }
    }

    @Test void slowSurfaceValidationCannotExtendExpiredLeaseOrOpenNativeSource() throws Exception {
        var opened=new AtomicBoolean();
        try(var observer=new ContinuousWindowCapture()) {
            var ready=observer.start(key,50,()->true,()->{
                try{Thread.sleep(100);}catch(InterruptedException e){Thread.currentThread().interrupt();}return true;
            },()->{opened.set(true);throw new AssertionError("Native source opened after lease expiry");});
            assertThrows(CancellationException.class,()->ready.get(1,TimeUnit.SECONDS));
            assertFalse(opened.get());assertNull(observer.latest(key));
        }
    }
}
