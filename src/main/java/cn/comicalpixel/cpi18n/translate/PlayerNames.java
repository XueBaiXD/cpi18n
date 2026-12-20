package cn.comicalpixel.cpi18n.translate;

import net.bai.cpi18n.translate.ChatEcho;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Packet and worker threads never query Bukkit. Offline protection expires even on a quiet server. */
public final class PlayerNames {
    // Do not register a rank, an entire chat prefix or arbitrary words from a decorated display name.
    private static final String RANK = "(?:\\[[^\\]\\r\\n]{1,32}\\]|【[^】\\r\\n]{1,32}】|"
            + "<[^<>\\r\\n]{1,24}>|\\([^()\\r\\n]{1,24}\\)|《[^》\\r\\n]{1,24}》)";
    private static final Pattern DISPLAY = Pattern.compile(
            "(?:" + RANK + "\\h*(?:[»┃|›]\\h*)?){0,4}[~～]?([.*]?[\\p{L}\\p{N}_][\\p{L}\\p{N}_-]{0,15})"
            + "(?:\\h*" + RANK + "){0,2}");
    private final Set<String> online = ConcurrentHashMap.newKeySet();
    private final Map<String, String> nicknames = new ConcurrentHashMap<>();
    private final Map<String, Integer> aliasCounts = new ConcurrentHashMap<>();
    private final Map<String, Long> recent = new ConcurrentHashMap<>();
    private final Map<String, Long> history = new LinkedHashMap<>();
    private volatile long ttl = TimeUnit.MINUTES.toNanos(10);

    public synchronized void setRecentSeconds(int seconds) {
        ttl = TimeUnit.SECONDS.toNanos(Math.max(0, Math.min(86400, seconds)));
        if (ttl == 0) {
            recent.clear();
            history.clear();
        }
    }

    public void join(String name) {
        if (name != null && !name.isEmpty()) online.add(name.toLowerCase(Locale.ROOT));
    }

    /** Only accept a display name observed on the main thread, never the requested argument of /nick. */
    public synchronized void updateDisplayName(String name, String displayName) {
        if (name == null) return;
        String key = name.toLowerCase(Locale.ROOT);
        if (!online.contains(key)) return;
        Matcher match = DISPLAY.matcher(ChatEcho.plain(displayName));
        String alias = match.matches() ? match.group(1).toLowerCase(Locale.ROOT) : null;
        if (key.equals(alias)) alias = null;
        String old = nicknames.get(key);
        if (old == null ? alias == null : old.equals(alias)) return;
        if (alias == null) nicknames.remove(key);
        else {
            aliasCounts.merge(alias, 1, Integer::sum);
            nicknames.put(key, alias);
        }
        if (old != null) releaseAlias(old);
    }

    public String nickname(String name) {
        return name == null ? null : nicknames.get(name.toLowerCase(Locale.ROOT));
    }

    private void releaseAlias(String alias) {
        remember(alias);
        aliasCounts.computeIfPresent(alias, (key, count) -> count == 1 ? null : count - 1);
    }

    public synchronized void quit(String name) {
        if (name == null) return;
        String key = name.toLowerCase(Locale.ROOT);
        String alias = nicknames.remove(key);
        if (alias != null) releaseAlias(alias);
        remember(key);
        online.remove(key);
    }

    private void remember(String key) {
        if (ttl == 0) return;
        long now = System.nanoTime();
        history.remove(key);
        history.put(key, now);
        recent.put(key, now);
        if (history.size() > 1024) {
            String oldest = history.keySet().iterator().next();
            history.remove(oldest);
            recent.remove(oldest);
        }
    }

    public boolean contains(String name) {
        if (name == null || name.isEmpty() || name.length() > 17) return false;
        String key = name.toLowerCase(Locale.ROOT);
        if (online.contains(key) || aliasCounts.containsKey(key)) return true;
        Long at = recent.get(key);
        if (at == null) return false;
        if (System.nanoTime() - at < ttl) return true;
        recent.remove(key, at);
        return false;
    }
}
