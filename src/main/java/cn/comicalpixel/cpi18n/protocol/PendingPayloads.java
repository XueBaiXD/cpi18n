package cn.comicalpixel.cpi18n.protocol;

import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** One release ticket per successful retain (not per buffer identity). */
final class PendingPayloads {
    private final Predicate<Object> retain;
    private final Consumer<Object> release;
    private final Set<Ticket> pending = new HashSet<>();
    private boolean closed;

    PendingPayloads(Predicate<Object> retain, Consumer<Object> release) {
        this.retain = retain;
        this.release = release;
    }

    void hold(Object buffer, Consumer<Runnable> schedule) {
        Ticket ticket = new Ticket(buffer);
        synchronized (this) {
            if (closed || !retain.test(buffer)) return;
            pending.add(ticket);
        }
        boolean scheduled = false;
        try {
            schedule.accept(ticket);
            scheduled = true;
        } finally {
            if (!scheduled) ticket.run();
        }
    }

    synchronized void close() {
        closed = true;
        for (Ticket t : pending.toArray(new Ticket[0])) t.run();
    }

    private final class Ticket implements Runnable {
        private Object buffer;
        Ticket(Object buffer) { this.buffer = buffer; }
        public void run() {
            Object value;
            synchronized (PendingPayloads.this) {
                if (!pending.remove(this)) return;
                value = buffer;
                buffer = null; // a late scheduler callback must not keep the original buffer alive
            }
            release.accept(value);
        }
    }
}
