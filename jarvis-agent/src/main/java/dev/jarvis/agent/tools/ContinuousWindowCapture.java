package dev.jarvis.agent.tools;

import java.util.Arrays;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** One bounded, permit-bound local observer. Never uploads, invokes a model or emits input. */
final class ContinuousWindowCapture implements AutoCloseable {
    interface Source extends AutoCloseable {
        WindowsVisionCapture.CapturedFrame next() throws Exception;
        void close();
    }
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1,1,0,TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(1),r->{var t=new Thread(r,"nexa-dxgi-observer");t.setDaemon(true);return t;});
    private long generation, verifiedNanos, localFrames;
    private boolean active;
    private ObservationFrameGate.TargetKey target;
    private WindowsVisionCapture.CapturedFrame latest;
    private Future<?> running;
    private String health="IDLE";

    synchronized CompletableFuture<Void> start(ObservationFrameGate.TargetKey key,int milliseconds,
            BooleanSupplier permitted, BooleanSupplier surfaceValid, Supplier<Source> factory) {
        if(milliseconds<1 || milliseconds>5000)throw new IllegalArgumentException("Observation lease must be 1..5000ms");
        stop();
        long epoch=++generation;
        active=true;target=key;health="STARTING";
        long deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(milliseconds);
        var ready=new CompletableFuture<Void>();
        worker.purge();
        try {running=worker.submit(()->observe(epoch,deadline,permitted,surfaceValid,factory,ready));}
        catch(RejectedExecutionException busy){stop();ready.completeExceptionally(busy);}
        return ready;
    }
    private void observe(long epoch,long deadline,BooleanSupplier permitted,BooleanSupplier surfaceValid,
            Supplier<Source> factory,CompletableFuture<Void> ready) {
        try {
            if(!valid(epoch,deadline,permitted,surfaceValid))throw new CancellationException();
            try(var source=factory.get()) {
                try {
                    while(valid(epoch,deadline,permitted,surfaceValid)) {
                        var frame=source.next();
                        try {
                            if(!valid(epoch,deadline,permitted,surfaceValid))break;
                            synchronized(this) {
                                if(generation!=epoch || !active)break;
                                if(frame!=null) {
                                    if(frame.jpeg()==null || frame.jpeg().length==0 || frame.jpeg().length>WindowsVisionCapture.MAX_JPEG_BYTES
                                            || frame.width()<1 || frame.height()<1 || frame.width()>1280 || frame.height()>1280)
                                        throw new IllegalStateException("CAPTURE_FRAME_INVALID");
                                    localFrames++;
                                    if(latest==null || !Arrays.equals(latest.jpeg(),frame.jpeg())) {
                                        clearLatest();latest=new WindowsVisionCapture.CapturedFrame(frame.jpeg().clone(),frame.width(),frame.height(),frame.mapping(),false,frame.changedRect());
                                    }
                                }
                                if(latest!=null){verifiedNanos=System.nanoTime();health="READY";ready.complete(null);}
                            }
                        } finally {if(frame!=null && frame.jpeg()!=null)Arrays.fill(frame.jpeg(),(byte)0);}
                        // AcquireNextFrame is event-driven; cap local work even when unrelated desktop animation is busy.
                        Thread.sleep(frame==null?250:100);
                    }
                } finally {
                    endObservation(epoch);
                }
            }
        } catch(Exception | LinkageError failed) {ready.completeExceptionally(failed);}
        finally {
            endObservation(epoch);
            ready.completeExceptionally(new CancellationException("Observation ended without a usable frame"));
        }
    }
    private synchronized void endObservation(long epoch) {
        if (generation != epoch) return;
        active = false;
        health = "STOPPED";
        clearLatest();
    }
    private boolean valid(long epoch,long deadline,BooleanSupplier permitted,BooleanSupplier surfaceValid) {
        synchronized(this){if(!active||generation!=epoch)return false;}
        if(Thread.currentThread().isInterrupted() || System.nanoTime()>=deadline || !permitted.getAsBoolean() || !surfaceValid.getAsBoolean())return false;
        // Surface inspection can block (e.g. UIA); it cannot extend a lease or resurrect a stopped generation.
        synchronized(this){return active && generation==epoch && !Thread.currentThread().isInterrupted() && System.nanoTime()<deadline && permitted.getAsBoolean();}
    }
    synchronized WindowsVisionCapture.CapturedFrame latest(ObservationFrameGate.TargetKey key) {
        if(!active || !key.equals(target) || latest==null || System.nanoTime()-verifiedNanos>TimeUnit.MILLISECONDS.toNanos(1000))return null;
        return new WindowsVisionCapture.CapturedFrame(latest.jpeg().clone(),latest.width(),latest.height(),latest.mapping(),false,latest.changedRect());
    }
    synchronized void invalidateLatest(){clearLatest();}
    synchronized void stop(){generation++;active=false;health="STOPPED";if(running!=null)running.cancel(true);clearLatest();}
    private void clearLatest(){if(latest!=null){Arrays.fill(latest.jpeg(),(byte)0);latest=null;}verifiedNanos=0;}
    synchronized boolean active(){return active;}
    synchronized long localFrames(){return localFrames;}
    synchronized String health(){return health;}
    @Override public void close(){stop();worker.shutdownNow();}
}
