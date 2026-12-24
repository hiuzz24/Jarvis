package dev.jarvis.server.tools;

import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.LargePayloadProtocol;
import dev.jarvis.shared.protocol.LargePayloadProtocol.Kind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class LargePayloadStoreTest {

    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> current;

        MutableClock(Instant start) { this.current = new AtomicReference<>(start); }
        void advanceSeconds(long seconds) { current.updateAndGet(t -> t.plusSeconds(seconds)); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return current.get(); }
    }

    @Test
    void happyPathSnapshotReportAndImageFitControlFrameAndVerifyIntegrity(@TempDir Path dir) throws Exception {
        var clock = new MutableClock(Instant.parse("2026-12-16T08:00:00Z"));
        var store = new LargePayloadStore(dir, clock);
        UUID owner = UUID.randomUUID(), device = UUID.randomUUID(), run = UUID.randomUUID();

        // Snapshot (100 KiB)
        byte[] snapBytes = ("{\"nodes\":" + "a".repeat(100_000) + "}").getBytes(StandardCharsets.UTF_8);
        String snapHash = LargePayloadProtocol.sha256Hex(snapBytes);
        var alloc = store.allocate(owner, device, run, "call_1", device + ":uia", Kind.SNAPSHOT, "application/json", snapBytes.length);
        assertTrue(LargePayloadProtocol.validRef(alloc.ref()));

        var desc = store.receive(device, owner, alloc.ref(), "application/json; charset=utf-8", snapHash,
                snapBytes.length, new ByteArrayInputStream(snapBytes), () -> false);
        assertEquals(alloc.ref(), desc.ref());
        assertEquals(snapBytes.length, desc.sizeBytes());
        assertEquals(snapHash, desc.sha256());
        // Control frame carrying Descriptor stays well under 4096 bytes
        assertTrue(AgentProtocol.mapper().writeValueAsBytes(desc).length < 512);

        var read = store.readLocal(alloc.ref(), owner, device, run, "call_1", device + ":uia");
        assertArrayEquals(snapBytes, read.bytes());

        // Image (1.5 MiB)
        byte[] imgBytes = new byte[1_500_000];
        imgBytes[0] = (byte) 0x89;
        String imgHash = LargePayloadProtocol.sha256Hex(imgBytes);
        var imgAlloc = store.allocate(owner, device, run, "call_2", device + ":vision", Kind.IMAGE, "image/png", imgBytes.length);
        var imgDesc = store.receive(device, owner, imgAlloc.ref(), "image/png", imgHash,
                imgBytes.length, new ByteArrayInputStream(imgBytes), () -> false);
        assertEquals(imgBytes.length, imgDesc.sizeBytes());
        assertArrayEquals(imgBytes, store.readLocal(imgAlloc.ref(), owner, device, run, "call_2", device + ":vision").bytes());
    }

    @Test
    void oversizeRejectedBeforeAllocationAndDuringStreaming(@TempDir Path dir) {
        var clock = new MutableClock(Instant.parse("2026-12-16T08:00:00Z"));
        var store = new LargePayloadStore(dir, clock);
        UUID owner = UUID.randomUUID(), device = UUID.randomUUID(), run = UUID.randomUUID();

        // Pre-allocation checks
        assertEquals(LargePayloadStore.ErrorCode.SIZE_LIMIT_EXCEEDED,
                assertThrows(LargePayloadStore.PayloadException.class, () ->
                        store.allocate(owner, device, run, "c1", "t", Kind.SNAPSHOT, "application/json", LargePayloadProtocol.MAX_SNAPSHOT_BYTES + 1)).code());
        assertEquals(LargePayloadStore.ErrorCode.SIZE_LIMIT_EXCEEDED,
                assertThrows(LargePayloadStore.PayloadException.class, () ->
                        store.allocate(owner, device, run, "c2", "t", Kind.IMAGE, "image/png", LargePayloadProtocol.MAX_IMAGE_BYTES + 1)).code());

        // During streaming (chunked Content-Length = -1 exceeding allocated maxBytes)
        var alloc = store.allocate(owner, device, run, "c3", "t", Kind.REPORT, "text/plain", 1024);
        byte[] tooBig = new byte[2048];
        String hash = LargePayloadProtocol.sha256Hex(tooBig);
        assertEquals(LargePayloadStore.ErrorCode.SIZE_LIMIT_EXCEEDED,
                assertThrows(LargePayloadStore.PayloadException.class, () ->
                        store.receive(device, owner, alloc.ref(), "text/plain", hash, -1, new ByteArrayInputStream(tooBig), () -> false)).code());
        assertFalse(Files.exists(dir.resolve(alloc.ref() + ".tmp")));
        assertFalse(Files.exists(dir.resolve(alloc.ref() + ".bin")));
    }

    @Test
    void hashMismatchAndDiskTamperingAreRejectedFailClosed(@TempDir Path dir) throws Exception {
        var clock = new MutableClock(Instant.parse("2026-12-16T08:00:00Z"));
        var store = new LargePayloadStore(dir, clock);
        UUID owner = UUID.randomUUID(), device = UUID.randomUUID(), run = UUID.randomUUID();

        byte[] data = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
        var alloc = store.allocate(owner, device, run, "c1", "t", Kind.SNAPSHOT, "application/json", 1024);
        String wrongHash = "0".repeat(64);
        assertEquals(LargePayloadStore.ErrorCode.HASH_MISMATCH,
                assertThrows(LargePayloadStore.PayloadException.class, () ->
                        store.receive(device, owner, alloc.ref(), "application/json", wrongHash, data.length, new ByteArrayInputStream(data), () -> false)).code());
        assertFalse(Files.exists(dir.resolve(alloc.ref() + ".tmp")));

        // Valid upload, then tamper on disk -> readLocal detects HASH_MISMATCH and deletes file
        String goodHash = LargePayloadProtocol.sha256Hex(data);
        store.receive(device, owner, alloc.ref(), "application/json", goodHash, data.length, new ByteArrayInputStream(data), () -> false);
        Files.writeString(dir.resolve(alloc.ref() + ".bin"), "{\"ok\":evil}");
        assertEquals(LargePayloadStore.ErrorCode.HASH_MISMATCH,
                assertThrows(LargePayloadStore.PayloadException.class, () ->
                        store.readLocal(alloc.ref(), owner, device, run, "c1", "t")).code());
        assertFalse(Files.exists(dir.resolve(alloc.ref() + ".bin")));
    }

    @Test
    void crossDeviceCrossScopeAndReplayAreBlocked(@TempDir Path dir) {
        var clock = new MutableClock(Instant.parse("2026-12-16T08:00:00Z"));
        var store = new LargePayloadStore(dir, clock);
        UUID ownerA = UUID.randomUUID(), ownerB = UUID.randomUUID();
        UUID deviceA = UUID.randomUUID(), deviceB = UUID.randomUUID();
        UUID runA = UUID.randomUUID(), runB = UUID.randomUUID();

        byte[] data = "report-content".getBytes(StandardCharsets.UTF_8);
        String hash = LargePayloadProtocol.sha256Hex(data);
        var alloc = store.allocate(ownerA, deviceA, runA, "c1", "targetA", Kind.REPORT, "text/plain", 1024);

        // Device B cannot upload to Device A's ref
        assertEquals(LargePayloadStore.ErrorCode.FORBIDDEN_DEVICE,
                assertThrows(LargePayloadStore.PayloadException.class, () ->
                        store.receive(deviceB, ownerA, alloc.ref(), "text/plain", hash, data.length, new ByteArrayInputStream(data), () -> false)).code());

        // Device A uploads once -> succeeds
        store.receive(deviceA, ownerA, alloc.ref(), "text/plain", hash, data.length, new ByteArrayInputStream(data), () -> false);

        // Replay upload to same ref -> ALREADY_UPLOADED
        assertEquals(LargePayloadStore.ErrorCode.ALREADY_UPLOADED,
                assertThrows(LargePayloadStore.PayloadException.class, () ->
                        store.receive(deviceA, ownerA, alloc.ref(), "text/plain", hash, data.length, new ByteArrayInputStream(data), () -> false)).code());

        // Wrong owner / device / run / call / target on read -> SCOPE_MISMATCH
        assertEquals(LargePayloadStore.ErrorCode.SCOPE_MISMATCH,
                assertThrows(LargePayloadStore.PayloadException.class, () -> store.readLocal(alloc.ref(), ownerB, deviceA, runA, "c1", "targetA")).code());
        assertEquals(LargePayloadStore.ErrorCode.SCOPE_MISMATCH,
                assertThrows(LargePayloadStore.PayloadException.class, () -> store.readLocal(alloc.ref(), ownerA, deviceB, runA, "c1", "targetA")).code());
        assertEquals(LargePayloadStore.ErrorCode.SCOPE_MISMATCH,
                assertThrows(LargePayloadStore.PayloadException.class, () -> store.readLocal(alloc.ref(), ownerA, deviceA, runB, "c1", "targetA")).code());
        assertEquals(LargePayloadStore.ErrorCode.SCOPE_MISMATCH,
                assertThrows(LargePayloadStore.PayloadException.class, () -> store.readLocal(alloc.ref(), ownerA, deviceA, runA, "c2", "targetA")).code());
        assertEquals(LargePayloadStore.ErrorCode.SCOPE_MISMATCH,
                assertThrows(LargePayloadStore.PayloadException.class, () -> store.readLocal(alloc.ref(), ownerA, deviceA, runA, "c1", "targetB")).code());
    }

    @Test
    void ttlExpiryMidStreamCancelRevocationRestartCleanupAndCloudConsent(@TempDir Path dir) throws Exception {
        var clock = new MutableClock(Instant.parse("2026-12-16T08:00:00Z"));
        var store = new LargePayloadStore(dir, clock);
        UUID owner = UUID.randomUUID(), device = UUID.randomUUID(), run = UUID.randomUUID();

        // 1) TTL expiry blocks read and sweeps files
        byte[] data = "snapshot".getBytes(StandardCharsets.UTF_8);
        String hash = LargePayloadProtocol.sha256Hex(data);
        var expAlloc = store.allocate(owner, device, run, "c1", "t", Kind.SNAPSHOT, "text/plain", 1024);
        store.receive(device, owner, expAlloc.ref(), "text/plain", hash, data.length, new ByteArrayInputStream(data), () -> false);
        assertTrue(Files.exists(dir.resolve(expAlloc.ref() + ".bin")));
        clock.advanceSeconds(61);
        assertEquals(LargePayloadStore.ErrorCode.EXPIRED,
                assertThrows(LargePayloadStore.PayloadException.class, () ->
                        store.readLocal(expAlloc.ref(), owner, device, run, "c1", "t")).code());
        assertFalse(Files.exists(dir.resolve(expAlloc.ref() + ".bin")));

        // 2) Mid-stream cancellation aborts and cleans temp file
        var cancelAlloc = store.allocate(owner, device, run, "c2", "t", Kind.SNAPSHOT, "text/plain", 32_768);
        byte[] bigChunk = new byte[20_000];
        String bigHash = LargePayloadProtocol.sha256Hex(bigChunk);
        var cancelled = new AtomicBoolean(false);
        InputStream cancellingStream = new ByteArrayInputStream(bigChunk) {
            int reads = 0;
            @Override public int read(byte[] b, int off, int len) {
                if (++reads >= 2) cancelled.set(true);
                return super.read(b, off, len);
            }
        };
        assertEquals(LargePayloadStore.ErrorCode.REVOKED,
                assertThrows(LargePayloadStore.PayloadException.class, () ->
                        store.receive(device, owner, cancelAlloc.ref(), "text/plain", bigHash, bigChunk.length, cancellingStream, cancelled::get)).code());
        assertFalse(Files.exists(dir.resolve(cancelAlloc.ref() + ".tmp")));

        // 3) Cloud Consent gate (general + explicit image consent)
        byte[] img = new byte[]{1, 2, 3, 4};
        String imgHash = LargePayloadProtocol.sha256Hex(img);
        var imgAlloc = store.allocate(owner, device, run, "c3", "t", Kind.IMAGE, "image/png", 1024);
        store.receive(device, owner, imgAlloc.ref(), "image/png", imgHash, img.length, new ByteArrayInputStream(img), () -> false);
        assertEquals(LargePayloadStore.ErrorCode.CLOUD_CONSENT_REQUIRED,
                assertThrows(LargePayloadStore.PayloadException.class, () ->
                        store.readForCloud(imgAlloc.ref(), owner, device, run, "c3", "t", false, true)).code());
        assertEquals(LargePayloadStore.ErrorCode.CLOUD_CONSENT_REQUIRED,
                assertThrows(LargePayloadStore.PayloadException.class, () ->
                        store.readForCloud(imgAlloc.ref(), owner, device, run, "c3", "t", true, false)).code());
        assertArrayEquals(img, store.readForCloud(imgAlloc.ref(), owner, device, run, "c3", "t", true, true).bytes());

        // 4) Run revocation wipes files immediately
        assertEquals(1, store.revokeForRun(run));
        assertFalse(Files.exists(dir.resolve(imgAlloc.ref() + ".bin")));
        assertEquals(LargePayloadStore.ErrorCode.NOT_FOUND,
                assertThrows(LargePayloadStore.PayloadException.class, () ->
                        store.readLocal(imgAlloc.ref(), owner, device, run, "c3", "t")).code());

        // 5) Restart cleanup wipes abandoned .tmp and .bin files
        Path abandonedTmp = Files.writeString(dir.resolve("pl_0123456789abcdef0123456789abcdef.tmp"), "partial");
        Path abandonedBin = Files.writeString(dir.resolve("pl_fedcba9876543210fedcba9876543210.bin"), "stale");
        store.cleanAbandonedOnStartup();
        assertFalse(Files.exists(abandonedTmp));
        assertFalse(Files.exists(abandonedBin));

        // 6) Opaque ref rejects paths and URLs
        assertFalse(LargePayloadProtocol.validRef("../secret"));
        assertFalse(LargePayloadProtocol.validRef("https://example.com/a"));
        assertFalse(LargePayloadProtocol.validRef("C:\\Windows\\win.ini"));
    }

    @Test
    void concurrentAllocationsNeverExceedGlobalStagingCap(@TempDir Path dir) throws Exception {
        var store = new LargePayloadStore(dir, new MutableClock(Instant.parse("2026-12-16T08:00:00Z")));
        UUID owner = UUID.randomUUID();
        UUID device = UUID.randomUUID();
        UUID run = UUID.randomUUID();

        int threads = 16;
        long eachBytes = 2L * 1024 * 1024; // 2 MiB -> cap 16 MiB allows at most 8
        var startGate = new java.util.concurrent.CountDownLatch(1);
        var doneGate = new java.util.concurrent.CountDownLatch(threads);
        var succeeded = new java.util.concurrent.atomic.AtomicInteger();
        var quotaRejected = new java.util.concurrent.atomic.AtomicInteger();
        var unexpected = new java.util.concurrent.atomic.AtomicReference<Throwable>();

        var pool = java.util.concurrent.Executors.newFixedThreadPool(threads);
        try {
            for (int i = 0; i < threads; i++) {
                final String callId = "c-" + i;
                pool.submit(() -> {
                    try {
                        startGate.await();
                        store.allocate(owner, device, run, callId, "t", Kind.IMAGE, "image/jpeg", eachBytes);
                        succeeded.incrementAndGet();
                    } catch (LargePayloadStore.PayloadException ex) {
                        if (ex.code() == LargePayloadStore.ErrorCode.STAGING_QUOTA_EXCEEDED) {
                            quotaRejected.incrementAndGet();
                        } else {
                            unexpected.compareAndSet(null, ex);
                        }
                    } catch (Throwable t) {
                        unexpected.compareAndSet(null, t);
                    } finally {
                        doneGate.countDown();
                    }
                });
            }
            startGate.countDown();
            assertTrue(doneGate.await(10, java.util.concurrent.TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
        assertNull(unexpected.get());
        assertEquals(8, succeeded.get());
        assertEquals(8, quotaRejected.get());
    }
}
