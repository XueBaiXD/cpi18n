package net.bai.cpi18n.translate;

import org.bukkit.configuration.ConfigurationSection;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** Shared by all packet categories. No sleeping, no retry threads, and no network calls while locked. */
public final class RemotePolicy {
    private static final long SECOND = TimeUnit.SECONDS.toNanos(1);
    private static final int MAX_MISSES = 8192;
    private final Map<String, Retry> misses = new LinkedHashMap<>();
    private final long[] starts;
    private int cursor, size, consecutive;
    private long disabledUntil = System.nanoTime();

    private static final class Retry {
        final long until;
        final int attempts;
        Retry(long until, int attempts) { this.until = until; this.attempts = attempts; }
    }

    public RemotePolicy(int perMinute) { starts = new long[Math.max(1, Math.min(3000, perMinute))]; }

    /** Mirror PacketEventsTranslator's groups, including the distinction between missing and []. */
    public static Set<String> enabledScenes(ConfigurationSection config) {
        Set<String> scenes = new HashSet<>();
        if (!config.getBoolean("packets.enabled", true)) return scenes;
        String path = "translation.remote.apply-to";
        Set<String> types = new HashSet<>();
        for (String type : config.isList(path) ? config.getStringList(path)
                : Arrays.asList("chat", "title", "window", "items")) {
            types.add(type.trim().toLowerCase(Locale.ROOT));
        }
        if (types.contains("chat") && config.getBoolean("packets.chat.enabled", true)) {
            scenes.add("chat");
            if (config.getBoolean("packets.chat.actionbar", true)) scenes.add("actionbar");
        }
        if (types.contains("title")) {
            if (config.getBoolean("packets.title", true)) scenes.add("title");
            if (config.getBoolean("packets.subtitle", true)) scenes.add("subtitle");
        }
        if ((types.contains("window") || types.contains("gui")) && config.getBoolean("packets.open-window", true)) {
            scenes.add("window");
        }
        if ((types.contains("items") || types.contains("item") || types.contains("inventory"))
                && (config.getBoolean("packets.items.window", true) || config.getBoolean("packets.items.set-slot", true)
                || config.getBoolean("packets.items.equipment", true))) {
            scenes.addAll(Arrays.asList("inventory", "item-name", "item-lore"));
        }
        if ((types.contains("entity-name") || types.contains("entity") || types.contains("holo")
                || types.contains("hologram") || types.contains("nameplate"))
                && config.getBoolean("packets.entity-name", true)) scenes.add("entity");
        if (types.contains("scoreboard") && (config.getBoolean("packets.scoreboard.objective", true)
                || config.getBoolean("packets.scoreboard.score", true)
                || config.getBoolean("packets.scoreboard.team", true))) scenes.add("scoreboard");
        for (String scene : Arrays.asList("tab", "bossbar")) {
            if (types.contains(scene) && config.getBoolean("packets." + scene, true)) scenes.add(scene);
        }
        return scenes;
    }

    public synchronized long cooldown() {
        long left = disabledUntil - System.nanoTime();
        return left <= 0 ? 0 : 1 + (left - 1) / SECOND;
    }

    public synchronized boolean recentlyMissed(String key) {
        Retry retry = misses.get(key);
        return retry != null && retry.until - System.nanoTime() > 0;
    }

    /** Sliding minute, not fixed buckets: a burst across a minute boundary cannot double the limit. */
    public boolean acquire() { return acquire(false); }

    public synchronized boolean acquire(boolean background) {
        long now = System.nanoTime();
        if (now - disabledUntil < 0) return false;
        // Prewarming may consume only the first quarter of the rolling minute. Rejection here
        // must not push the whole provider into cooldown or block a player's next request.
        int limit = Math.max(1, starts.length / 4);
        if (background && (starts.length == 1 || (size >= limit
                && now - starts[(cursor + starts.length - limit) % starts.length] < 60 * SECOND))) return false;
        if (size == starts.length && now - starts[cursor] < 60 * SECOND) {
            disabledUntil = starts[cursor] + 60 * SECOND;
            return false;
        }
        starts[cursor] = now;
        cursor = (cursor + 1) % starts.length;
        if (size < starts.length) size++;
        return true;
    }

    public synchronized void success(String key) { misses.remove(key); consecutive = 0; }
    public synchronized boolean forget(String key) { return misses.remove(key) != null; }
    public synchronized void clear() { misses.clear(); }

    /** status -1 = no useful translation, 0 = temporary I/O error. */
    public synchronized int fail(String key, int status, int retryAfterSeconds) {
        long now = System.nanoTime();
        Retry previous = misses.remove(key);
        int attempts = previous == null || now - previous.until > 300 * SECOND ? 1 : Math.min(previous.attempts + 1, 6);
        int seconds = Math.min(60, 2 << (attempts - 1));
        int pause = 0;
        if (status == 429) {
            pause = seconds = retryAfterSeconds > 0 ? Math.min(3600, retryAfterSeconds) : 30;
        } else if (status == 401 || status == 403) {
            pause = seconds = 300;
        } else if (status == -1 || (status >= 400 && status < 500 && status != 408)) {
            seconds = status == -1 ? 60 : 300;
            consecutive = 0;
        } else if (++consecutive >= 3) {
            pause = Math.min(60, 5 << Math.min(4, consecutive - 3));
        }
        if (pause > 0 && disabledUntil - now < pause * SECOND) disabledUntil = now + pause * SECOND;
        if (misses.size() >= MAX_MISSES) {
            Iterator<String> oldest = misses.keySet().iterator();
            oldest.next(); oldest.remove();
        }
        misses.put(key, new Retry(now + seconds * SECOND, attempts));
        return seconds;
    }
}
