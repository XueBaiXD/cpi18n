package net.bai.cpi18n.translate;

import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/** Bounded non-blocking admission. A queued warmup can be promoted without submitting a second job. */
public final class TranslationQueue extends PriorityBlockingQueue<Runnable> {
    private static final long serialVersionUID = 1L;
    private static final AtomicLong SEQUENCE = new AtomicLong();
    private final AtomicLong nextSweep = new AtomicLong(System.nanoTime());

    @Override public boolean offer(Runnable job) {
        Task task = (Task) job;
        long now = System.nanoTime(), sweep = nextSweep.get();
        if (now - sweep >= 0 && nextSweep.compareAndSet(sweep, now + TimeUnit.MILLISECONDS.toNanos(100))) {
            discardExpired(now);
        }
        Task displaced = null;
        synchronized (this) {
            int priority = task.priority;
            // Always reserve space for live text. When saturated, displace only cancellable,
            // strictly lower-priority jobs, never an unrelated maintenance callback.
            int limit = priority == 3 ? 128 : priority == 2 ? 448 : priority == 1 ? 496 : 512;
            if (size() >= limit) {
                if (priority >= 2) return false;
                for (Runnable entry : this) {
                    Task candidate = (Task) entry;
                    if (candidate.reject != null && candidate.priority > priority
                            && (displaced == null || candidate.compareTo(displaced) > 0)) displaced = candidate;
                }
                if (displaced == null || !remove(displaced)) return false;
            }
            super.offer(task);
        }
        if (displaced != null) displaced.reject.run();
        return true;
    }

    // Never invoke callbacks while holding the queue monitor. A worker can win the remove race.
    public void discardExpired(long now) {
        for (Runnable entry : this) {
            Task task = (Task) entry;
            if (task.discard != null && now - task.deadline >= 0 && remove(task)) task.discard.run();
        }
    }

    /** Only mutate the sort key while the task is out of the heap. */
    public synchronized boolean promote(Task task, String context) {
        int priority = priority(context);
        if (priority >= task.priority) return false;
        // offer() takes this same monitor. Also preserve promotions racing first admission.
        boolean waiting = remove(task);
        task.priority = priority;
        if (waiting) super.offer(task);
        return waiting;
    }

    private static int priority(String context) {
        switch (context) {
            case "chat": case "window": return 0;
            case "title": case "subtitle": case "actionbar": case "scoreboard": case "item-name":
            case "tab": case "bossbar": return 1;
            case "prewarm": return 3;
            default: return 2;
        }
    }

    public static Task task(String context, Runnable job) {
        return new Task(context, job, 0, null);
    }

    public static final class Task implements Runnable, Comparable<Task> {
        private volatile int priority;
        private final long order = SEQUENCE.getAndIncrement();
        private final long deadline;
        private final Runnable job, discard, reject;
        public Task(String context, Runnable job, long deadline, Runnable discard) {
            this(context, job, deadline, discard, null);
        }
        public Task(String context, Runnable job, long deadline, Runnable discard, Runnable reject) {
            this.priority = priority(context);
            this.job = job;
            this.deadline = deadline;
            this.discard = discard;
            this.reject = reject;
        }
        @Override public int compareTo(Task other) {
            return priority != other.priority ? Integer.compare(priority, other.priority) : Long.compare(order, other.order);
        }
        @Override public void run() { job.run(); }
    }
}
