package net.bai.cpi18n.packet;

import cn.comicalpixel.cpi18n.translate.TranslationService;

import java.util.BitSet;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/** Only an observed open can establish a positive window ID. Item packets are not evidence of an open. */
public final class WindowState {
    private static final int MAX_JOBS = 128;

    public static final class Ticket {
        public final int window;
        public final String locale;
        public final TranslationService.View token = new TranslationService.View();
        private final BitSet dirty = new BitSet();
        private boolean pending, refreshing;

        private Ticket(int window, String locale) {
            this.window = window;
            this.locale = locale;
        }
    }

    private Ticket current = new Ticket(0, null);
    // A shared translation may still be displayed in another slot after a SET_SLOT. Empty
    // subscriptions only remember an installed callback (including across a same-ID reopen).
    private final Map<CompletableFuture<Void>, BitSet> jobs = new HashMap<>();

    private boolean closed;

    public synchronized void close() {
        closed = true;
        current.token.close();
        jobs.clear();
    }

    public synchronized Ticket reset(int window, String locale) {
        if (closed) return current;
        current.token.close();
        jobs.values().forEach(BitSet::clear);
        current = new Ticket(window, locale);
        return current;
    }

    public synchronized void reset(int window) { reset(window, null); }
    public synchronized int window() { return current.window; }

    public synchronized void closeWindow(int window) {
        if (window == current.window) reset(0);
    }

    public synchronized Ticket refresh(String locale) {
        return reset(current.window, locale);
    }

    public synchronized Ticket items(int window, String locale) {
        if (closed || window <= 0 || current.window != window) return null;
        return locale.equals(current.locale) ? current : refresh(locale);
    }

    public synchronized boolean refreshing(Ticket ticket) { return ticket == current && ticket.refreshing; }

    /** Invalidate before translating, even for a newly empty slot. -1 is a full content packet. */
    public synchronized void replace(Ticket ticket, int slot) {
        if (!current(ticket)) return;
        if (slot == -1) {
            jobs.values().forEach(BitSet::clear);
            ticket.dirty.clear();
        } else if (slot >= 0 && slot <= Short.MAX_VALUE) {
            for (BitSet slots : jobs.values()) slots.clear(slot);
            ticket.dirty.clear(slot);
        }
    }

    public synchronized boolean watch(Ticket ticket, CompletableFuture<Void> job) {
        return watch(ticket, job, 0);
    }

    public synchronized boolean watch(Ticket ticket, CompletableFuture<Void> job, int slot) {
        if (!current(ticket) || ticket.refreshing || slot < 0 || slot > Short.MAX_VALUE) return false;
        BitSet slots = jobs.get(job);
        if (slots != null) {
            slots.set(slot);
            return false;
        }
        if (jobs.size() >= MAX_JOBS) {
            jobs.values().removeIf(BitSet::isEmpty);
            if (jobs.size() >= MAX_JOBS) return false;
        }
        slots = new BitSet();
        slots.set(slot);
        jobs.put(job, slots);
        return true;
    }

    public synchronized Ticket complete(CompletableFuture<Void> job, boolean success) {
        BitSet slots = jobs.remove(job);
        if (!success || closed || slots == null || slots.isEmpty()) return null;
        current.dirty.or(slots);
        if (current.pending) return null;
        current.pending = true;
        return current;
    }

    public synchronized long delayTicks() {
        for (BitSet slots : jobs.values()) if (!slots.isEmpty()) return 2L;
        return 1L;
    }

    public synchronized boolean begin(Ticket ticket, boolean remote) {
        if (!current(ticket) || ticket.refreshing) return false;
        ticket.pending = false;
        if (remote && ticket.dirty.isEmpty()) return false;
        ticket.dirty.clear();
        ticket.refreshing = remote;
        return true;
    }

    public synchronized boolean current(Ticket ticket) { return !closed && current == ticket; }
    public synchronized void end(Ticket ticket) { ticket.refreshing = false; }
}
