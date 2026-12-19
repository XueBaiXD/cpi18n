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
    private final ExecutorService[] lanes = new ExecutorService[4];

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
        }, lanes[Math.floorMod(id.hashCode(), lanes.length)]);
    }

    /** Called after swapping the backend, under the same lock as all submissions. */
    public CompletableFuture<Void> retire(Storage old) {
        if (old instanceof MemoryStorage) {
            old.close();
            return CompletableFuture.completedFuture(null);
        }
        CompletableFuture<?>[] barriers = new CompletableFuture<?>[lanes.length];
        for (int i = 0; i < lanes.length; i++) barriers[i] = CompletableFuture.runAsync(() -> {}, lanes[i]);
        return CompletableFuture.allOf(barriers).thenRun(old::close);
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
