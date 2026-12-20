package cn.comicalpixel.cpi18n.storage;

import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** Fixed FIFO lanes shared across storage reloads. No per-player queues to keep after logout. */
public final class LocaleStorageIo {
    static final int LANE_COUNT = 4;
    private final ExecutorService[] lanes = new ExecutorService[LANE_COUNT];

    static int lane(UUID id) {
        return Math.floorMod(id.hashCode(), LANE_COUNT);
    }

    public LocaleStorageIo() {
        for (int i = 0; i < lanes.length; i++) {
            final String name = "cpi18n-storage-" + i;
            lanes[i] = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, name);
                t.setDaemon(true);
                return t;
            });
        }
    }

    public <T> CompletableFuture<T> submit(UUID id, Callable<T> action) {
        return CompletableFuture.supplyAsync(() -> {
            try { return action.call(); }
            catch (Exception e) { throw new CompletionException(e); }
        }, lanes[lane(id)]);
    }

    /** Called after swapping the backend, under the same lock as all submissions. */
    public CompletableFuture<Void> retire(Storage old) {
        if (old instanceof MemoryStorage) {
            old.close();
            return CompletableFuture.completedFuture(null);
        }
        CompletableFuture<?>[] barriers = new CompletableFuture<?>[lanes.length - 1];
        for (int i = 1; i < lanes.length; i++) barriers[i - 1] = CompletableFuture.runAsync(() -> {}, lanes[i]);
        // Queue close now, before shutdown. A plain thenRun could close JDBC on the caller's tick.
        return CompletableFuture.runAsync(() -> {
            CompletableFuture.allOf(barriers).join();
            old.close();
        }, lanes[0]);
    }

    public boolean shutdown() {
        for (ExecutorService lane : lanes) lane.shutdown();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        try {
            for (ExecutorService lane : lanes) {
                if (!lane.awaitTermination(Math.max(0L, deadline - System.nanoTime()), TimeUnit.NANOSECONDS)) return false;
            }
            return true;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
