package net.bai.cpi18n.packet;

import cn.comicalpixel.cpi18n.translate.TranslationService;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/** Only an observed open can establish a positive window ID. Item packets are not evidence of an open. */
public final class WindowState {
    public static final class Ticket {
        public final int window;
        public final String locale;
        public final TranslationService.View token = new TranslationService.View();
        private boolean pending, refreshing;

        private Ticket(int window, String locale) {
            this.window = window;
            this.locale = locale;
        }
    }

    private Ticket current = new Ticket(0, null);
    private final Map<CompletableFuture<Void>, Ticket> jobs = new HashMap<>();

    private boolean closed;

    public synchronized void close() {
        closed = true;
        current.token.close();
        jobs.clear();
    }

    public synchronized Ticket reset(int window, String locale) {
        if (closed) return current;
        current.token.close();
        current = new Ticket(window, locale);
        return current;
    }

    public synchronized void reset(int window) { reset(window, null); }
    public synchronized int window() { return current.window; }

    public synchronized Ticket refresh(String locale) {
        return reset(current.window, locale);
    }

    public synchronized Ticket items(int window, String locale) {
        if (closed || window <= 0 || current.window != window) return null;
        return locale.equals(current.locale) ? current : refresh(locale);
    }

    public synchronized boolean refreshing(Ticket ticket) { return ticket == current && ticket.refreshing; }

    public synchronized boolean watch(Ticket ticket, CompletableFuture<Void> job) {
        if (closed || current != ticket || (jobs.size() >= 128 && !jobs.containsKey(job))) return false;
        return jobs.put(job, ticket) == null;
    }

    public synchronized Ticket complete(CompletableFuture<Void> job, boolean success) {
        Ticket ticket = jobs.remove(job);
        if (!success || ticket != current || ticket.pending) return null;
        ticket.pending = true;
        return ticket;
    }

    public synchronized boolean begin(Ticket ticket, boolean remote) {
        if (closed || ticket != current || ticket.refreshing) return false;
        ticket.pending = false;
        ticket.refreshing = remote;
        return true;
    }

    public synchronized boolean current(Ticket ticket) { return !closed && current == ticket; }
    public synchronized void end(Ticket ticket) { ticket.refreshing = false; }
}
