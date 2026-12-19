package net.bai.cpi18n.translate;

import cn.comicalpixel.cpi18n.translate.RemoteTranslator;
import org.bukkit.configuration.ConfigurationSection;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.SequenceNode;
import org.yaml.snakeyaml.nodes.Tag;

import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Local, opt-in UI statistics. Neither observing nor reading candidates submits translation work. */
public final class UiSamples {
    private static final int MAX_MISSING = 5000, MAX_WARM = 1000, MAX_TEXT = 96, MAX_BYTES = 4 * 1024 * 1024;
    private static final List<String> CONTEXTS = Arrays.asList("window", "inventory", "item-lore", "scoreboard");
    private static final long PENDING_TTL = TimeUnit.MINUTES.toMillis(10);
    private static final Pattern LOCALE = Pattern.compile("[a-z]{2,3}(?:_(?:[a-z]{2,4}|[0-9]{3})){0,2}");
    private static final Pattern COLOR = Pattern.compile("(?i)[§&](?:x(?:[§&][0-9a-f]){6}|[0-9a-fk-or])");
    private static final Pattern SLOT = Pattern.compile("\\{#([0-9])\\}");
    // After removing styles, only literals and canonical slots are allowed. In particular, no raw
    // numbers, paths, URL separators, dotted keys, format strings, controls or chat arrows.
    private static final Pattern LITERAL = Pattern.compile("[\\p{L} !?,:()【】·+\\-\\x01¥$€£]+[.。]?");
    private static final Pattern LETTERS = Pattern.compile("\\p{L}{2}");
    private static final Pattern IDENTIFIER = Pattern.compile("[a-z][A-Z]|[A-Z]{3}|[A-Za-z]{21}|[a-fA-F]{8}|[a-zA-Z]-[a-zA-Z]");
    private static final Pattern UNSAFE = Pattern.compile(
            "(?i)\\b(?:id|uuid|ign|username|account|login|register|password|passcode|passwd|pwd|pin|otp|totp|captcha|"
            + "token|secret|bearer|authorization|api|apikey|verification|email|phone|https?|ftp|www|url|ip|localhost|discord|"
            + "msg|pm|dm|tells?|whisper(?:s|ed|ing)?|private|message|sent you|says?|said|chat|joined|left the|killed|slain)\\b"
            + "|^(?:to|from)\\b|私聊|私信|私訊|私讯|悄悄|密语|密語|耳语|耳語|对你说|對你說|你对|你對|发给|發給|来自|來自|"
            + "密码|密碼|密钥|密鑰|秘钥|秘鑰|口令|令牌|验证码|驗證碼|账号|帳號|用户名|用戶名|邮箱|郵箱|手机|手機");
    private static final Pattern NAME = Pattern.compile(
            "(?i)(?:\\b(?:hello|hi|hey|welcome(?: back)?+|player(?: name)?+|owner|winner|target|killer)\\b|欢迎|歡迎|玩家名?|拥有者|擁有者|目标|目標)"
            + "[ ,:!]*(?:[a-z]|[\\p{IsHan}]{2,})");
    // A bare account and an unknown one-word title are indistinguishable without the player index.
    private static final Pattern WORD = Pattern.compile("[^\\p{L}]*([a-zA-Z]+)[^\\p{L}]*");
    private static final Pattern LABEL = Pattern.compile("(?i)shop|store|menu|inventory|rewards?|quests?|settings|options|"
            + "back|next|previous|close|cancel|confirm|play|start|buy|sell|price|balance|coins|level|rank|stats|leaderboard|"
            + "profile|kills|wins|losses|deaths|score|online|points|cost|time|page|lives|gold|gems|money|experience|slots|"
            + "progress|remaining|available|items?|round|total|teams?|members|streak|players?|welcome|owner|winner|click|collect|upgrade");

    public static final class Row {
        public final int id;
        public final long count;
        public final String text, locale, context;
        private final long seen;

        private Row(int id, long count, String text, String locale, String context, long seen) {
            this.id = id;
            this.count = count;
            this.text = text;
            this.locale = locale;
            this.context = context;
            this.seen = seen;
        }
    }

    private static final Comparator<Row> ORDER = Comparator.comparingLong((Row r) -> r.count).reversed()
            .thenComparingInt(r -> r.id);
    private static final Comparator<Row> COLDEST = Comparator.comparingLong((Row r) -> r.count)
            .thenComparingLong(r -> r.seen).thenComparingInt(r -> r.id);

    /** One UI observation, not one provider request. Several observations can share a request. */
    public static final class Pending {
        private final Batch batch;
        private boolean done;

        private Pending(Batch batch) { this.batch = batch; }
    }

    private static final class Batch {
        final String key;
        final Row sample;
        long open, failures;

        Batch(String key, Row sample) {
            this.key = key;
            this.sample = sample;
        }
    }

    private enum Outcome { HIT, MISS, PENDING, CANCELLED }

    private final Object state = new Object();
    private final boolean collect, warm;
    private final int minimum;
    private final long lifetime;
    private final Path file;
    private final Logger logger;
    // Both boards share a stable command ID, but never share occurrence counts.
    private final Board misses, heat;
    private final Map<String, Batch> pending = new LinkedHashMap<>();
    private final Set<String> ignored = new LinkedHashSet<>();
    private final MessageDigest digest;
    private long nextId = 1;
    private boolean dirty, readOnly;
    private byte[] baseline;

    public UiSamples(File folder, ConfigurationSection config, Logger logger) {
        this.logger = logger;
        String missing = "translation.missing.", prewarm = "translation.auto-prewarm.";
        collect = config.getBoolean(missing + "enabled", false);
        warm = config.getBoolean(prewarm + "enabled", false);
        misses = new Board(Math.max(1, Math.min(MAX_MISSING, config.getInt(missing + "max-entries", 500))));
        lifetime = TimeUnit.DAYS.toMillis(Math.max(1, config.getInt(missing + "retention-days", 14)));
        minimum = Math.max(1, config.getInt(prewarm + "min-occurrences", 5));
        heat = new Board(Math.max(1, Math.min(MAX_WARM, config.getInt(prewarm + "max-entries", 100))));
        if (collect || warm) {
            file = new File(folder, "untranslated.yml").toPath().toAbsolutePath();
            try { digest = MessageDigest.getInstance("SHA-256"); }
            catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
            load();
        } else {
            file = null;
            digest = null;
        }
    }

    public boolean collecting() { return collect; }

    private static boolean contextAllowed(String context) {
        return CONTEXTS.contains(context);
    }

    private static String sampleContext(String context) {
        return "item-name".equals(context) ? "inventory" : context;
    }

    private static boolean safe(String text) {
        if (text == null || text.length() > MAX_TEXT || text.indexOf('\1') >= 0) return false;
        Matcher slots = SLOT.matcher(text);
        int index = 0;
        while (slots.find()) if (slots.group(1).charAt(0) - '0' != index++) return false;
        // Use a sentinel forbidden in input, so literal #, malformed slots and full-width variants fail.
        String plain = COLOR.matcher(slots.replaceAll("\1")).replaceAll("");
        plain = Normalizer.normalize(plain, Normalizer.Form.NFKC);
        if (!LITERAL.matcher(plain).matches() || !LETTERS.matcher(plain).find()) return false;
        plain = plain.replace('\1', '#').trim();
        // Reject both "name: message" and namespace:id, even with an already masked sender.
        int colon = plain.indexOf(':');
        if (colon >= 0 && (plain.startsWith("#") || colon != plain.lastIndexOf(':')
                || (colon != plain.length() - 1 && !plain.substring(colon + 1).trim().startsWith("#")))) return false;
        if (plain.startsWith("!") || plain.length() > 72 || plain.split(" +").length > 12 || IDENTIFIER.matcher(plain).find()
                || UNSAFE.matcher(plain).find() || NAME.matcher(plain).find() || RemoteTranslator.isSensitive(text)) return false;
        Matcher word = WORD.matcher(plain);
        return !word.matches() || LABEL.matcher(word.group(1)).matches();
    }

    private static String key(String context, String locale, String text) {
        return context + '\0' + locale + '\0' + text;
    }

    /** Remember an ignore decision without retaining the original display text. */
    private String fingerprint(String key) {
        // Only during construction or with state held; the digest is not shared across instances.
        return Base64.getEncoder().encodeToString(digest.digest(key.getBytes(StandardCharsets.UTF_8)));
    }

    /** Pass TextProtection.text, never its values or the restored translation. No disk access here. */
    public void observe(String context, String locale, String masked, boolean missing) {
        observe(context, locale, masked, missing ? Outcome.MISS : Outcome.HIT);
    }

    /** Use instead of observe for an unresolved request. Count heat now, never again on completion. */
    public Pending pending(String context, String locale, String masked) {
        return observe(context, locale, masked, Outcome.PENDING);
    }

    private Pending observe(String context, String locale, String masked, Outcome outcome) {
        context = sampleContext(context);
        if ((!collect && !warm) || !contextAllowed(context) || locale == null || locale.length() > 13
                || masked == null || masked.length() > MAX_TEXT) return null;
        locale = locale.toLowerCase(Locale.ROOT).replace('-', '_');
        String key = key(context, locale, masked);
        // Only validated triples can already be present. A hit without heat needs no admission at all.
        synchronized (state) {
            if (!warm && outcome == Outcome.HIT) {
                resolve(key);
                return null;
            }
            if (misses.rows.containsKey(key) || heat.rows.containsKey(key) || pending.containsKey(key)) {
                return record(key, context, locale, masked, outcome);
            }
        }
        if (!LOCALE.matcher(locale).matches() || !safe(masked)) return null;
        synchronized (state) { return record(key, context, locale, masked, outcome); }
    }

    private Pending record(String key, String context, String locale, String text, Outcome outcome) {
        long now = System.currentTimeMillis();
        expire(now);
        Batch batch = pending.get(key);
        Row known = misses.rows.get(key);
        if (known == null) known = heat.rows.get(key);
        if (known == null && batch != null) known = batch.sample;
        if (known == null && (nextId > Integer.MAX_VALUE || !ignored.isEmpty() && ignored.contains(fingerprint(key)))) {
            return null;
        }
        int id = known == null ? (int) nextId : known.id;
        boolean admitted = warm && heat.add(key, id, context, locale, text, 1, now);
        Pending ticket = null;
        if (collect) {
            if (outcome == Outcome.HIT) {
                resolve(key);
            } else if (outcome == Outcome.PENDING) {
                if (batch == null) {
                    batch = new Batch(key, new Row(id, 0, text, locale, context, now));
                    pending.put(key, batch);
                    if (pending.size() > MAX_MISSING) pending.remove(pending.keySet().iterator().next());
                }
                batch.open++;
                ticket = new Pending(batch);
            } else if (batch != null) {
                batch.failures = plus(batch.failures, 1);
            } else {
                admitted |= misses.add(key, id, context, locale, text, 1, now);
            }
        }
        if (known == null && (admitted || ticket != null)) nextId++;
        return ticket;
    }

    /** A successful shared answer wins over every outstanding failure for the same cache key. */
    public void complete(Pending ticket, boolean success) {
        finish(ticket, success ? Outcome.HIT : Outcome.MISS);
    }

    /** Invalidation or cancellation without a translation verdict is not evidence of a miss. */
    public void cancel(Pending ticket) {
        finish(ticket, Outcome.CANCELLED);
    }

    private void finish(Pending ticket, Outcome outcome) {
        if (ticket == null) return;
        synchronized (state) {
            long now = System.currentTimeMillis();
            expire(now);
            Batch batch = ticket.batch;
            // Identity protects clear/ignore/resolution followed by another request, even with the same ID.
            if (pending.get(batch.key) != batch || ticket.done) return;
            ticket.done = true;
            if (outcome == Outcome.HIT) {
                resolve(batch.key);
                return;
            }
            if (outcome == Outcome.MISS) batch.failures = plus(batch.failures, 1);
            if (--batch.open != 0) return;
            pending.remove(batch.key);
            if (batch.failures > 0) {
                Row row = batch.sample;
                misses.add(batch.key, row.id, row.context, row.locale, row.text, batch.failures, now);
            }
        }
    }

    /** Scene-specific cache/provider hit, including prewarm. Does not increase heat. */
    public void resolved(String context, String locale, String masked) {
        context = sampleContext(context);
        if (!collect || !contextAllowed(context) || locale == null || locale.length() > 13
                || masked == null || masked.length() > MAX_TEXT) return;
        synchronized (state) {
            resolve(key(context, locale.toLowerCase(Locale.ROOT).replace('-', '_'), masked));
        }
    }

    /** Compatibility only for unscoped results. Scene-aware callers must pass the context. */
    public void resolved(String locale, String masked) {
        if (!collect || locale == null || locale.length() > 13 || masked == null || masked.length() > MAX_TEXT) return;
        locale = locale.toLowerCase(Locale.ROOT).replace('-', '_');
        synchronized (state) {
            for (String scene : CONTEXTS) resolve(key(scene, locale, masked));
        }
    }

    private void resolve(String key) {
        pending.remove(key);
        misses.remove(key);
    }

    /** Recheck masked templates against local state only. Never run caller code with the packet lock held. */
    public int refresh(Predicate<Row> solved) {
        if (!collect) return 0;
        Map<String, Row> snapshot;
        synchronized (state) {
            expire(System.currentTimeMillis());
            snapshot = new LinkedHashMap<>(misses.rows);
            pending.forEach((key, batch) -> snapshot.put(key, batch.sample));
        }
        int removed = 0;
        for (Map.Entry<String, Row> entry : snapshot.entrySet()) {
            if (!solved.test(entry.getValue())) continue;
            String key = entry.getKey();
            synchronized (state) {
                Batch batch = pending.get(key);
                Row current = batch == null ? misses.rows.get(key) : batch.sample;
                if (current != entry.getValue()) continue;
                resolve(key);
                removed++;
            }
        }
        return removed;
    }

    private static long plus(long count, long amount) {
        return count > Long.MAX_VALUE - amount ? Long.MAX_VALUE : count + amount;
    }

    // A bounded, memory-only frequency window. An evicted label keeps its weight, not its text.
    private static final class Score {
        final long count, seen;
        Score(long count, long seen) { this.count = count; this.seen = seen; }
    }

    private final class Board {
        final int limit;
        final Map<String, Row> rows = new LinkedHashMap<>(); // oldest observation first
        final TreeSet<Row> ranked = new TreeSet<>(COLDEST);
        final Map<String, Score> contenders = new LinkedHashMap<>();

        Board(int limit) { this.limit = limit; }

        boolean add(String key, int id, String context, String locale, String text, long amount, long now) {
            Row old = rows.remove(key);
            long count = amount;
            if (old != null) {
                ranked.remove(old);
                count = plus(old.count, amount);
            } else if (rows.size() >= limit || !contenders.isEmpty()) {
                String hash = fingerprint(key);
                Score previous = contenders.remove(hash);
                if (previous != null && previous.seen > now - lifetime) count = plus(previous.count, amount);
                if (rows.size() >= limit) {
                    Row cold = ranked.first();
                    // Rotate singletons, but do not churn established rows on every tie.
                    if (count < cold.count || count == cold.count && count > 1) {
                        remember(hash, count, now);
                        return false;
                    }
                    String evicted = key(cold.context, cold.locale, cold.text);
                    ranked.remove(cold);
                    rows.remove(evicted);
                    remember(fingerprint(evicted), cold.count, cold.seen);
                }
            }
            Row row = new Row(id, count, text, locale, context, now);
            rows.put(key, row);
            ranked.add(row);
            dirty = true;
            return true;
        }

        void remember(String hash, long count, long seen) {
            contenders.put(hash, new Score(count, seen));
            if (contenders.size() > Math.max(16, limit)) contenders.remove(contenders.keySet().iterator().next());
        }

        void remove(String key) {
            Row old = rows.remove(key);
            if (old != null) {
                ranked.remove(old);
                dirty = true;
            } else if (!contenders.isEmpty()) {
                contenders.remove(fingerprint(key));
            }
        }

        void expire(long cutoff) {
            while (!rows.isEmpty() && rows.values().iterator().next().seen <= cutoff) {
                remove(rows.keySet().iterator().next());
            }
        }

        void restore(boolean enabled) {
            ranked.addAll(rows.values());
            expire(System.currentTimeMillis() - lifetime);
            // A disabled section survives saves by the other feature, even under a smaller limit.
            while (enabled && rows.size() > limit) {
                Row cold = ranked.first();
                remove(key(cold.context, cold.locale, cold.text));
            }
        }

        void clear() {
            dirty |= !rows.isEmpty();
            rows.clear();
            ranked.clear();
            contenders.clear();
        }
    }

    private void expire(long now) {
        misses.expire(now - lifetime);
        heat.expire(now - lifetime);
        // Bound by the first request, not the last: a lost callback must not hide a busy label forever.
        while (!pending.isEmpty() && pending.values().iterator().next().sample.seen <= now - PENDING_TTL) {
            pending.remove(pending.keySet().iterator().next());
        }
    }

    public List<Row> list() {
        if (!collect) return Collections.emptyList();
        List<Row> rows = new ArrayList<>();
        synchronized (state) {
            expire(System.currentTimeMillis());
            // A retry hides (but does not destroy) the previously confirmed miss until it finishes.
            misses.rows.forEach((key, row) -> { if (!pending.containsKey(key)) rows.add(row); });
        }
        rows.sort(ORDER);
        return rows;
    }

    /** Read-only, non-consuming snapshot. The caller chooses when and how to warm it. */
    public List<Row> prewarm() {
        if (!warm) return Collections.emptyList();
        List<Row> rows = new ArrayList<>();
        synchronized (state) {
            expire(System.currentTimeMillis());
            for (Row row : heat.ranked.descendingSet()) {
                if (row.count < minimum) break;
                rows.add(row);
            }
        }
        rows.sort(ORDER);
        return rows;
    }

    /** Revalidate a delayed prewarm snapshot after ignore, clear, expiry or eviction. */
    public boolean canPrewarm(Row sample) {
        if (!warm || sample == null) return false;
        synchronized (state) {
            expire(System.currentTimeMillis());
            String key = key(sample.context, sample.locale, sample.text);
            Row current = heat.rows.get(key);
            return current != null && current.id == sample.id && current.count >= minimum && !pending.containsKey(key);
        }
    }

    public boolean ignore(int id) { return forget(id, true, false); }
    public boolean ignoreMissing(int id) { return forget(id, true, true); }
    public boolean remove(int id) { return forget(id, false, false); }

    private boolean forget(int id, boolean remember, boolean missingOnly) {
        if (id <= 0 || (!collect && !warm)) return false;
        synchronized (state) {
            expire(System.currentTimeMillis());
            String key = collect ? find(misses.rows, id) : null;
            if (missingOnly && (key == null || pending.containsKey(key))) return false;
            if (key == null && warm) key = find(heat.rows, id);
            if (key == null) return false;
            resolve(key);
            heat.remove(key);
            if (remember) {
                ignored.add(fingerprint(key));
                if (ignored.size() > MAX_MISSING) ignored.remove(ignored.iterator().next());
            }
            dirty = true;
            return true;
        }
    }

    private static String find(Map<String, Row> rows, int id) {
        for (Map.Entry<String, Row> entry : rows.entrySet()) if (entry.getValue().id == id) return entry.getKey();
        return null;
    }

    /** Reset enabled observations, not explicit ignore decisions or the ID sequence. */
    public void clear() {
        synchronized (state) {
            pending.clear();
            if (collect) misses.clear();
            if (warm) heat.clear();
        }
    }

    // No YAML construction of Java objects. Reject unknown shapes, conflicting IDs, unsafe or
    // partial documents as a unit; a later periodic save must not overwrite a damaged file.
    private void load() {
        try {
            baseline = readFile();
            if (baseline == null) return;
            String yaml = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(baseline)).toString();
            Map<String, Node> root = fields(new Yaml().compose(new StringReader(yaml)), 5);
            if (number(root, "version") != 1) throw new IOException();
            nextId = number(root, "next-id");
            if (nextId > Integer.MAX_VALUE + 1L) throw new IOException();
            for (Node node : sequence(root.get("ignored"), MAX_MISSING)) {
                String hash = string(node);
                if (hash.length() != 44 || Base64.getDecoder().decode(hash).length != 32 || !ignored.add(hash))
                    throw new IOException();
            }
            Map<Integer, String> ids = new HashMap<>();
            readRows(root.get("missing"), misses.rows, MAX_MISSING, ids);
            readRows(root.get("prewarm"), heat.rows, MAX_WARM, ids);
            misses.restore(collect);
            heat.restore(warm);
        } catch (IOException | RuntimeException | StackOverflowError invalid) {
            // Older server YAML parsers have no nesting depth limit.
            misses.clear();
            heat.clear();
            ignored.clear();
            baseline = null;
            nextId = 1;
            readOnly = true;
            warn("untranslated.yml 无法安全读取，本次仅在内存中统计，不覆盖原文件。请检查文件后重载。");
        }
    }

    private void readRows(Node list, Map<String, Row> rows, int limit, Map<Integer, String> ids) throws IOException {
        long now = System.currentTimeMillis();
        List<Row> ordered = new ArrayList<>();
        for (Node node : sequence(list, limit)) {
            Map<String, Node> fields = fields(node, 6);
            int id = Math.toIntExact(number(fields, "id"));
            long count = number(fields, "count"), seen = number(fields, "last-seen");
            String context = string(fields.get("context")), locale = string(fields.get("locale"));
            String text = string(fields.get("text"));
            if (id >= nextId || seen > now + 300000L || !contextAllowed(context)
                    || !LOCALE.matcher(locale).matches() || !safe(text)) throw new IOException();
            String key = key(context, locale, text);
            String oldKey = ids.put(id, key);
            Row other = misses.rows.get(key);
            if ((oldKey != null && !key.equals(oldKey)) || (other != null && other.id != id)
                    || (!ignored.isEmpty() && ignored.contains(fingerprint(key)))) throw new IOException();
            ordered.add(new Row(id, count, text, locale, context, Math.min(now, seen)));
        }
        ordered.sort(Comparator.comparingLong(r -> r.seen));
        for (Row row : ordered) {
            if (rows.put(key(row.context, row.locale, row.text), row) != null) throw new IOException();
        }
    }

    private static Map<String, Node> fields(Node node, int count) throws IOException {
        if (!(node instanceof MappingNode) || !Tag.MAP.equals(node.getTag())) throw new IOException();
        List<NodeTuple> tuples = ((MappingNode) node).getValue();
        if (tuples.size() != count) throw new IOException();
        Map<String, Node> result = new HashMap<>();
        for (NodeTuple tuple : tuples) {
            if (result.put(string(tuple.getKeyNode()), tuple.getValueNode()) != null) throw new IOException();
        }
        return result;
    }

    private static List<Node> sequence(Node node, int limit) throws IOException {
        if (!(node instanceof SequenceNode) || !Tag.SEQ.equals(node.getTag())) throw new IOException();
        List<Node> rows = ((SequenceNode) node).getValue();
        if (rows.size() > limit) throw new IOException();
        return rows;
    }

    private static long number(Map<String, Node> fields, String name) throws IOException {
        Node node = fields.get(name);
        if (!(node instanceof ScalarNode) || !Tag.INT.equals(node.getTag())) throw new IOException();
        long result = Long.parseLong(((ScalarNode) node).getValue());
        if (result <= 0) throw new IOException();
        return result;
    }

    private static String string(Node node) throws IOException {
        if (!(node instanceof ScalarNode) || !Tag.STR.equals(node.getTag())) throw new IOException();
        return ((ScalarNode) node).getValue();
    }

    private byte[] readFile() throws IOException {
        if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) return null;
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw new IOException();
        long size = Files.size(file);
        if (size <= 0 || size > MAX_BYTES) throw new IOException();
        byte[] data = new byte[(int) size];
        try (DataInputStream input = new DataInputStream(Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS))) {
            input.readFully(data);
            if (input.read() != -1) throw new IOException();
        }
        return data;
    }

    private static List<Map<String, Object>> encode(List<Row> rows) {
        List<Map<String, Object>> encoded = new ArrayList<>(rows.size());
        for (Row row : rows) {
            Map<String, Object> fields = new LinkedHashMap<>();
            fields.put("id", row.id);
            fields.put("count", row.count);
            fields.put("last-seen", row.seen);
            fields.put("context", row.context);
            fields.put("locale", row.locale);
            fields.put("text", row.text);
            encoded.add(fields);
        }
        return encoded;
    }

    /** Serialize writers, not observers. A change during I/O leaves dirty set for the next save. */
    public synchronized void save() {
        if ((!collect && !warm) || readOnly) return;
        Map<String, Object> doc = new LinkedHashMap<>();
        List<Row> missingRows, warmRows;
        synchronized (state) {
            expire(System.currentTimeMillis());
            if (!dirty) return;
            doc.put("version", 1);
            doc.put("next-id", nextId);
            doc.put("ignored", new ArrayList<>(ignored));
            // Keep v1: only confirmed history, never in-flight attempts, callbacks or contenders.
            missingRows = new ArrayList<>(misses.rows.values());
            warmRows = new ArrayList<>(heat.rows.values());
            dirty = false;
        }
        try {
            doc.put("missing", encode(missingRows));
            doc.put("prewarm", encode(warmRows));
            byte[] data = new Yaml().dump(doc).getBytes(StandardCharsets.UTF_8);
            if (data.length > MAX_BYTES) throw new IOException();
            Files.createDirectories(file.getParent());
            Path tmp = Files.createTempFile(file.getParent(), "cpi18n-samples-", ".tmp");
            try {
                Files.write(tmp, data);
                if (!Arrays.equals(baseline, readFile())) {
                    readOnly = true;
                    warn("untranslated.yml 已在外部更改，暂停写入以保护原文件，请检查后重载。");
                    return;
                }
                Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                baseline = data;
            } finally {
                Files.deleteIfExists(tmp);
            }
        } catch (IOException | RuntimeException failure) {
            synchronized (state) { dirty = true; }
            warn("无法原子保存 untranslated.yml，已保留原文件，将在下次保存时重试。");
        }
    }

    private void warn(String message) {
        if (logger != null) logger.warning(message);
    }
}
