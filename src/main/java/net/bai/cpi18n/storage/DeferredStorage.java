package net.bai.cpi18n.storage;

import cn.comicalpixel.cpi18n.storage.Storage;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/**
 * Start a backend without occupying the server tick. LocaleStorageIo serializes a player's
 * first read, write and reset even while the database is starting. Do not swap a temporary
 * memory store out from under players who selected a language during startup.
 */
public final class DeferredStorage implements Storage {
    private final CompletableFuture<Storage> ready;
    private final Executor worker;
    private final java.util.concurrent.atomic.AtomicBoolean released = new java.util.concurrent.atomic.AtomicBoolean();

    public DeferredStorage(Storage target, Storage fallback, Executor worker, Consumer<Throwable> failure) {
        this.worker = worker;
        ready = CompletableFuture.supplyAsync(() -> {
            try {
                target.init();
                return target;
            } catch (Exception | LinkageError problem) {
                target.close();
                failure.accept(problem);
                if (fallback == null) throw new CompletionException(problem);
                return fallback;
            }
        }, worker);
    }

    /** Only the startup path has a fallback. A failed reload never replaces a working store. */
    public void whenReady(Consumer<Boolean> callback) {
        ready.whenComplete((value, error) -> callback.accept(error == null));
    }

    public Storage current() {
        return ready.isCompletedExceptionally() ? this : ready.getNow(this);
    }

    @Override public void init() { /* Already submitted once. */ }
    @Override public String loadLocale(UUID id) throws Exception { return ready.get().loadLocale(id); }
    @Override public void saveLocale(UUID id, String locale) throws Exception { ready.get().saveLocale(id, locale); }
    @Override public void deleteLocale(UUID id) throws Exception { ready.get().deleteLocale(id); }

    /** Used only for an unpublished reload candidate, including a cancelled scheduler callback. */
    public void abandon() {
        // Queue the barrier now, while the executor is still accepting work. It runs after init.
        try {
            worker.execute(this::close);
        } catch (java.util.concurrent.RejectedExecutionException stopped) {
            close();
        }
    }

    @Override public void close() {
        if (released.compareAndSet(false, true)) ready.thenAccept(Storage::close);
    }
}
