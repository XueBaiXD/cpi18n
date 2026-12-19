package cn.comicalpixel.cpi18n.protocol;

import cn.comicalpixel.cpi18n.storage.LocaleStorageIo;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** Standalone fixtures; no Bukkit, Netty, database or server required. */
public final class PayloadAndStorageCases {
    public static void main(String[] args) throws Exception {
        AtomicInteger refs = new AtomicInteger();
        List<Runnable> timers = new ArrayList<>();
        Object buffer = new Object();
        PendingPayloads pending = new PendingPayloads(b -> { refs.incrementAndGet(); return true; },
                b -> refs.decrementAndGet());
        pending.hold(buffer, timers::add);
        pending.hold(buffer, timers::add);
        timers.get(0).run();
        check(refs.get() == 1);
        try {
            pending.hold(buffer, r -> { throw new IllegalStateException(); });
            throw new AssertionError("schedule should have failed");
        } catch (IllegalStateException expected) { check(refs.get() == 1); }
        pending.close();
        timers.forEach(Runnable::run);
        pending.hold(buffer, r -> { throw new AssertionError("closed"); });
        check(refs.get() == 0);

        LocaleStorageIo io = new LocaleStorageIo();
        UUID id = new UUID(0, 1);
        AtomicReference<String> saved = new AtomicReference<>();
        CountDownLatch started = new CountDownLatch(1), release = new CountDownLatch(1);
        try {
            CompletableFuture<Void> a = io.submit(id, () -> {
                started.countDown();
                check(release.await(5, TimeUnit.SECONDS));
                saved.set("first");
                return null;
            });
            check(started.await(5, TimeUnit.SECONDS));
            CompletableFuture<Void> b = io.submit(id, () -> { saved.set("last"); return null; });
            CompletableFuture<String> offline = io.submit(id, saved::get);
            check(!b.isDone() && !offline.isDone());
            release.countDown();
            check("last".equals(offline.get(5, TimeUnit.SECONDS)));
            a.join();
            b.join();
        } finally {
            release.countDown();
            check(io.shutdown());
        }
    }
    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
}
