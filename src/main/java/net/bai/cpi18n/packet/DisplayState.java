package net.bai.cpi18n.packet;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Per-connection originals only. Never retain a packet, player, component tree or other metadata. */
public final class DisplayState {
    private static final int MAX_BARS = 32, MAX_NAMES = 1024, MAX_DISPLAYS = 512, MAX_JOBS = 128;

    public enum Kind {
        TAB("tab"), BAR("bossbar"), LEGACY("entity"), OPTIONAL_JSON("entity"), OPTIONAL_COMPONENT("entity"),
        DISPLAY_JSON("entity"), DISPLAY_COMPONENT("entity");

        public final String context;
        Kind(String context) { this.context = context; }
    }

    /** Object identity is the revision, including when a server sends the same string again. */
    public static final class View {
        public final Kind kind;
        public final UUID bar;
        public final int entity, index;
        public final String source, footer;
        private String sent, sentFooter;

        private View(Kind kind, UUID bar, int entity, int index, String source, String footer) {
            this.kind = kind;
            this.bar = bar;
            this.entity = entity;
            this.index = index;
            this.source = sent = source;
            this.footer = sentFooter = footer;
        }

        public static View tab(String header, String footer) {
            return new View(Kind.TAB, null, 0, 0, header, footer);
        }

        public static View bar(UUID id, String title) {
            return new View(Kind.BAR, id, 0, 0, title, null);
        }

        public static View entity(Kind kind, int id, int index, String value) {
            return new View(kind, null, id, index, value, null);
        }

        public synchronized boolean changed(String text, String footer) {
            return !sent.equals(text) || !Objects.equals(sentFooter, footer);
        }

        public synchronized void sent(String text, String footer) {
            sent = text;
            sentFooter = footer;
        }

        private synchronized View copy() {
            View copy = new View(kind, bar, entity, index, source, footer);
            copy.sent(sent, sentFooter);
            return copy;
        }
    }

    private View tab;
    private final Map<UUID, View> bars = new LinkedHashMap<>();
    private final Map<Integer, View> names = new LinkedHashMap<>();
    // A null value means a confirmed TextDisplay with no text yet. Its own custom name is independent.
    private final Map<Integer, View> displays = new LinkedHashMap<>();
    private final Map<CompletableFuture<Void>, Set<View>> watching = new HashMap<>();
    private final Map<View, Boolean> queue = new LinkedHashMap<>();
    private boolean scheduled;
    private long revision;

    private void discard(View old) {
        if (old == null) return;
        queue.remove(old);
        for (Set<View> targets : watching.values()) targets.remove(old);
    }

    private <K> void put(Map<K, View> map, K key, View view, int limit) {
        discard(map.remove(key));
        if (map.size() >= limit) discard(map.remove(map.keySet().iterator().next()));
        map.put(key, view);
    }

    public synchronized void clearTab() { discard(tab); tab = null; }
    public synchronized void removeBar(UUID id) { discard(bars.remove(id)); }

    public synchronized void spawn(int id, boolean textDisplay) {
        discard(names.remove(id));
        discard(displays.remove(id));
        if (textDisplay) put(displays, id, null, MAX_DISPLAYS);
    }

    public synchronized boolean isDisplay(int id) { return displays.containsKey(id); }

    public synchronized void clearField(int id, int index) {
        if (index == 2) discard(names.remove(id));
        else if (displays.containsKey(id)) discard(displays.put(id, null));
    }

    public synchronized void clearEntities() {
        names.values().forEach(this::discard);
        displays.values().forEach(this::discard);
        names.clear();
        displays.clear();
    }

    /** Oversize values can still be translated inline, but cannot leave an older view refreshable. */
    public synchronized void remember(View view) {
        if (view.kind == Kind.TAB) {
            clearTab();
            if (view.source.length() <= 32768 && view.footer.length() <= 32768) tab = view;
        } else if (view.kind == Kind.BAR) {
            removeBar(view.bar);
            if (view.source.length() <= 8192) put(bars, view.bar, view, MAX_BARS);
        } else {
            clearField(view.entity, view.index);
            if (view.source.length() > 4096) return;
            if (view.index == 2) put(names, view.entity, view, MAX_NAMES);
            else if (displays.containsKey(view.entity)) displays.put(view.entity, view);
        }
    }

    private boolean live(View view) {
        if (view.kind == Kind.TAB) return tab == view;
        if (view.kind == Kind.BAR) return bars.get(view.bar) == view;
        return (view.index == 2 ? names : displays).get(view.entity) == view;
    }

    /** One callback per shared job, not per packet. Empty subscriptions stay until completion. */
    public synchronized boolean watch(View view, CompletableFuture<Void> job) {
        if (!live(view)) return false;
        Set<View> targets = watching.get(job);
        boolean first = targets == null;
        if (first) {
            if (watching.size() >= MAX_JOBS) {
                // Removed entities and superseded language revisions must not monopolize the cap.
                watching.values().removeIf(Set::isEmpty);
                if (watching.size() >= MAX_JOBS) return false;
            }
            targets = new HashSet<>();
            watching.put(job, targets);
        }
        targets.add(view);
        return first;
    }

    public synchronized boolean complete(CompletableFuture<Void> job, boolean success) {
        Set<View> targets = watching.remove(job);
        if (!success || targets == null || targets.isEmpty()) return false;
        for (View view : targets) queue.putIfAbsent(view, false);
        return schedule();
    }

    public synchronized boolean refresh() {
        revision++;
        watching.values().forEach(Set::clear);
        queue.clear();
        if (tab != null) queue.put(tab, true);
        for (View bar : bars.values()) queue.put(bar, true);
        for (View name : names.values()) queue.put(name, true);
        for (View display : displays.values()) if (display != null) queue.put(display, true);
        return schedule();
    }

    private boolean schedule() {
        if (scheduled || queue.isEmpty()) return false;
        scheduled = true;
        return true;
    }

    public static final class Work {
        public final View view;
        public final boolean prefetch;
        private final long revision;

        private Work(View view, boolean prefetch, long revision) {
            this.view = view;
            this.prefetch = prefetch;
            this.revision = revision;
        }
    }

    public synchronized List<Work> batch() {
        List<Work> result = new ArrayList<>();
        Iterator<Map.Entry<View, Boolean>> it = queue.entrySet().iterator();
        while (result.size() < 20 && it.hasNext()) {
            Map.Entry<View, Boolean> next = it.next();
            result.add(new Work(next.getKey(), next.getValue(), revision));
            it.remove();
        }
        return result;
    }

    public synchronized boolean current(Work work) { return work.revision == revision && live(work.view); }

    public synchronized boolean finish(boolean keepGoing) {
        scheduled = false;
        if (!keepGoing) queue.clear();
        return schedule();
    }

    /** Reload handoff carries neither jobs nor scheduled work. */
    public synchronized DisplayState snapshot(boolean includeTab, boolean includeBars, boolean includeNames) {
        DisplayState copy = new DisplayState();
        if (includeTab && tab != null) copy.tab = tab.copy();
        if (includeBars) bars.forEach((id, view) -> copy.bars.put(id, view.copy()));
        if (includeNames) {
            names.forEach((id, view) -> copy.names.put(id, view.copy()));
            displays.forEach((id, view) -> copy.displays.put(id, view == null ? null : view.copy()));
        }
        return copy;
    }
}
