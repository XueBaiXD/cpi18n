package net.bai.cpi18n;

import net.bai.cpi18n.translate.UiSamples;
import net.bai.cpi18n.translate.UiSamples.Pending;
import net.bai.cpi18n.translate.UiSamples.Row;
import org.bukkit.configuration.MemoryConfiguration;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import java.util.stream.Stream;

/** Standalone source fixture. Optional first argument: scratch directory. No server or network. */
public final class SampleCases {
    private static final String MISSING = "translation.missing.", WARM = "translation.auto-prewarm.";
    private static final String FILE = "untranslated.yml", PRICE = "§bPrice: §f{#0}";
    private static final String MENU = "Daily Rewards", LORE = "Click to collect {#0} coins";
    private static final Logger QUIET = Logger.getAnonymousLogger();

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static MemoryConfiguration config(boolean collect, boolean warm) {
        MemoryConfiguration config = new MemoryConfiguration();
        config.set(MISSING + "enabled", collect);
        config.set(WARM + "enabled", warm);
        return config;
    }

    private static UiSamples open(Path folder, MemoryConfiguration config) {
        return new UiSamples(folder.toFile(), config, QUIET);
    }

    private static void observe(UiSamples samples, String text, boolean missing, int times) {
        for (int n = 0; n < times; n++) samples.observe("window", "zh_cn", text, missing);
    }

    private static Row only(List<Row> rows, String text, long count) {
        check(rows.size() == 1, "unexpected row count: " + rows.size());
        Row row = rows.get(0);
        check(row.id > 0 && text.equals(row.text) && row.count == count, "wrong row or occurrence count");
        return row;
    }

    private static void switches(Path dir) throws Exception {
        UiSamples off = open(dir, new MemoryConfiguration());
        observe(off, MENU, true, 6);
        check(off.pending("window", "zh_cn", MENU) == null, "disabled pending");
        off.complete(null, false);
        off.cancel(null);
        off.resolved("window", "zh_cn", MENU);
        check(off.refresh(row -> true) == 0, "disabled refresh");
        off.clear();
        off.save();
        check(!Files.exists(dir) && off.list().isEmpty() && off.prewarm().isEmpty(), "default wrote or collected");
        MemoryConfiguration justMissing = config(true, false), justWarm = config(false, true);
        UiSamples misses = open(dir, justMissing);
        Pending inFlight = misses.pending("window", "zh_cn", PRICE);
        misses.save();
        check(inFlight != null && !Files.exists(dir), "unconfirmed attempt created missing-only storage");
        misses.complete(inFlight, true);
        observe(misses, MENU, false, 6);
        check(misses.list().isEmpty(), "translated UI counted as a miss");
        observe(misses, MENU, true, 6);
        int id = only(misses.list(), MENU, 6).id;
        check(misses.prewarm().isEmpty() && !Files.exists(dir), "warm enabled or observe wrote to disk");
        misses.save();
        Path file = dir.resolve(FILE);
        byte[] before = Files.readAllBytes(file);
        off = open(dir, new MemoryConfiguration());
        check(off.list().isEmpty() && !off.ignore(id) && !off.remove(id), "disabled data visible");
        off.clear();
        off.save();
        check(Arrays.equals(before, Files.readAllBytes(file)), "disabled save changed file");

        UiSamples warm = open(dir, justWarm);
        observe(warm, MENU, false, 4);
        check(warm.prewarm().isEmpty(), "used missing counts or ignored default threshold");
        warm.save();
        warm = open(dir, justWarm);
        check(warm.pending("window", "zh_cn", MENU) == null, "warm-only ticket");
        warm.resolved("window", "zh_cn", MENU);
        check(warm.refresh(row -> true) == 0, "disabled misses refreshed");
        check(warm.list().isEmpty(), "prewarm enabled missing collection");
        check(only(warm.prewarm(), MENU, 5).id == id, "lost sub-threshold samples on restart");
        only(warm.prewarm(), MENU, 5);
        warm.save();
        UiSamples both = open(dir, config(true, true));
        check(only(both.list(), MENU, 6).id == id, "disabled section overwritten");
        only(both.prewarm(), MENU, 5);
        misses = open(dir, justMissing);
        observe(misses, MENU, false, 1);
        check(misses.list().isEmpty(), "collect-only hit left a miss");
        misses.save();
        both = open(dir, config(true, true));
        check(both.list().isEmpty() && only(both.prewarm(), MENU, 5).id == id, "disabled heat modified");
    }

    private static void privacy(Path dir) throws Exception {
        MemoryConfiguration config = config(true, true);
        config.set(WARM + "min-occurrences", 1);
        UiSamples samples = open(dir, config);
        for (String context : new String[]{null, "", "chat", "system", "title", "tab", "actionbar", "bossbar",
                "entity", "player", "item", "book", "sign", "inventory-chat", "WINDOW"}) {
            samples.observe(context, "zh_cn", MENU, true);
            check(samples.pending(context, "zh_cn", MENU) == null, "private context queued");
        }
        for (String locale : new String[]{null, "", "../en", "en\nprivate", "zh_cn\0", "fake-account"}) {
            samples.observe("window", locale, MENU, true);
            check(samples.pending("window", locale, MENU) == null, "invalid locale queued");
        }
        for (String unsafe : new String[]{null, "", "   ", "§b{#0}", "Price {#1}", "Price {#00}", "Cost {#0} {#0}",
                "Price {#0} {#2}", "Price {0}", "Price {#x}", "Price #", "Price ＃", "Balance 429", "Balance ４２９",
                "Alice", "§bSteve!", "Alice: {#0}", "{#0} Steve", "XueBaiXD", "Alex_One", "Player Alice", "Welcome Steve", "Owner: Steve",
                "Player ID: {#0}", "玩家名：Alex", "aabbccdd-eeff-aaaa-bbbb-cccccccccccc", "ID 91fbeffa",
                "Click /login secret", "§a/register hunter", "Use /spawn", "Run ／tell Alex hi", "send @Alice",
                "Visit https://example.org", "play.example.net", "play。example。net", "www.example.com", "Email a@b.co", "IP 127.0.0.1",
                "pwD: hunter", "pa§bssword is hunter", "pa\u200bssword hunter", "api-key hidden", "Bearer hidden",
                "Access token {#0}", "密碼：秘密", "验证码 {#0}", "私聊 内容", "{#0} 悄悄地对你说你好", "Steve: hello",
                "{#0}: hello", "From Alex", "To {#0} hello", "<Alex> hi", "Alice -> Bob", "[PM] hello", "Alex whispers to you",
                "minecraft:stone", "Some plugin.key", "PERMISSION_NODE", "itemKey", "%player_name%", "{player}",
                "<click:run_command>", "a\nb", "title\0body", "bad\u202evalue", "Bad\ud800title", "bad\1text",
                "This is a long sentence with too many individual words to be a short menu title",
                String.join("", Collections.nCopies(80, "标题"))}) {
            observe(samples, unsafe, true, 1);
            check(samples.pending("window", "zh_cn", unsafe) == null, "unsafe template queued");
            check(samples.list().isEmpty() && samples.prewarm().isEmpty(), "unsafe UI accepted: " + unsafe);
        }
        samples.save();
        check(!Files.exists(dir), "unsafe-only input created storage");
        samples.observe("scoreboard", "ZH-CN", PRICE, true);
        samples.observe("scoreboard", "zh_cn", PRICE, false);
        check(samples.list().isEmpty(), "cache hit retained a miss");
        samples.observe("scoreboard", "zh_cn", PRICE, true);
        Row row = only(samples.list(), PRICE, 1);
        check("zh_cn".equals(row.locale) && "scoreboard".equals(row.context), "metadata mismatch");
        check(only(samples.prewarm(), PRICE, 3).id == row.id, "two IDs for the same key");
        samples.observe("window", "zh_cn", PRICE, true);
        samples.observe("window", "zh_tw", PRICE, true);
        samples.observe("item-lore", "zh_cn", LORE, true);
        samples.observe("inventory", "en_us", "购买 {#0} 消耗 {#1} 金币", true);
        check(samples.list().size() == 5 && samples.list().get(0).id == row.id, "grouping or descending order");
        samples.save();
        UiSamples restored = open(dir, config);
        check(restored.list().size() == 5 && restored.prewarm().size() == 5, "safe rows did not round-trip");
        check(PRICE.equals(restored.prewarm().get(0).text), "lost formatting or mask");
    }

    private static void lifecycle(Path dir) throws Exception {
        MemoryConfiguration config = config(true, true);
        config.set(WARM + "min-occurrences", 1);
        UiSamples samples = open(dir, config);
        Pending first = samples.pending("window", "ZH-CN", MENU);
        Pending second = samples.pending("window", "zh_cn", MENU);
        check(first != null && second != null && samples.list().isEmpty(), "provider wait exposed as a miss");
        Row warm = only(samples.prewarm(), MENU, 2);
        int id = warm.id;
        check(!samples.canPrewarm(warm), "already pending prewarm");
        samples.save();
        UiSamples restarted = open(dir, config);
        restarted.complete(first, false);
        check(restarted.list().isEmpty(), "pending persisted or callback crossed service boundary");
        only(restarted.prewarm(), MENU, 2);
        samples.complete(first, false);
        samples.complete(first, false);
        check(samples.list().isEmpty(), "one failure resolved the whole batch");
        samples.complete(second, false);
        samples.complete(second, true);
        check(only(samples.list(), MENU, 2).id == id && samples.canPrewarm(warm), "failure lost its weight or ID");
        only(samples.prewarm(), MENU, 2);

        Pending retry = samples.pending("window", "zh_cn", MENU);
        check(samples.list().isEmpty() && !samples.ignoreMissing(id), "retry offered for manual edit");
        samples.cancel(retry);
        only(samples.list(), MENU, 2);
        retry = samples.pending("window", "zh_cn", MENU);
        Pending delayed = samples.pending("window", "zh_cn", MENU);
        samples.complete(retry, true);
        check(samples.list().isEmpty() && !samples.ignoreMissing(id), "success retained a miss or leaked a warm ID");
        Pending next = samples.pending("window", "zh_cn", MENU);
        samples.complete(delayed, false);
        check(samples.list().isEmpty(), "stale failure overwrote success");
        samples.complete(next, false);
        check(only(samples.list(), MENU, 1).id == id, "old missing count carried over after success");
        delayed = samples.pending("window", "zh_cn", MENU);
        observe(samples, MENU, false, 1);
        samples.complete(delayed, false);
        check(samples.list().isEmpty(), "stale failure overwrote a cache hit");
        only(samples.prewarm(), MENU, 8);
        samples.save();
        restarted = open(dir, config);
        check(restarted.list().isEmpty() && only(restarted.prewarm(), MENU, 8).id == id, "lost resolved state");
    }

    private static void scenes(Path dir) {
        MemoryConfiguration config = config(true, true);
        config.set(WARM + "min-occurrences", 1);
        UiSamples samples = open(dir, config);
        for (String scene : Arrays.asList("window", "inventory", "item-lore", "scoreboard")) {
            samples.observe(scene, "zh_cn", MENU, true);
        }
        samples.observe("window", "zh_tw", MENU, true);
        samples.resolved("chat", "zh_cn", MENU);
        samples.resolved("window", "zh_cn", PRICE);
        check(samples.list().size() == 5, "unrelated completion");
        Pending failed = samples.pending("window", "zh_cn", MENU);
        Pending success = samples.pending("window", "zh_cn", MENU);
        samples.complete(failed, false);
        samples.complete(success, true);
        samples.resolved("item-name", "ZH-CN", MENU);
        samples.observe("item-lore", "zh_cn", MENU, false);
        List<Row> left = samples.list();
        check(left.size() == 2 && left.get(0).context.equals("scoreboard") && left.get(1).locale.equals("zh_tw"),
                "scene/locale boundary lost");
        samples.resolved("zh_cn", MENU);
        check(only(samples.list(), MENU, 1).locale.equals("zh_tw"), "unscoped resolution crossed locales");
        check(samples.prewarm().size() == 5, "resolution dropped heat");
        Pending old = samples.pending("window", "zh_tw", MENU);
        samples.resolved("window", "zh_tw", MENU);
        samples.complete(old, false);
        check(samples.list().isEmpty(), "prewarm hit undone by a late failure");
    }

    private static void refresh(Path dir) throws Exception {
        MemoryConfiguration config = config(true, true);
        config.set(WARM + "min-occurrences", 1);
        UiSamples samples = open(dir, config);
        observe(samples, MENU, true, 2);
        samples.observe("inventory", "zh_tw", MENU, true);
        Pending pending = samples.pending("scoreboard", "zh_cn", MENU);
        observe(samples, LORE, true, 1);
        check(samples.refresh(row -> row.text.equals(MENU)) == 3, "manual term did not cover all solved rows");
        samples.complete(pending, false);
        Row lore = only(samples.list(), LORE, 1);
        check(samples.prewarm().size() == 4, "manual term destroyed heat");

        // A slow dictionary probe must neither block packets nor delete a newer miss for the same ID.
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> refresh = workers.submit(() -> samples.refresh(row -> {
                entered.countDown();
                try { check(release.await(10, TimeUnit.SECONDS), "refresh held the observer lock"); }
                catch (InterruptedException e) { throw new AssertionError(e); }
                return true;
            }));
            check(entered.await(5, TimeUnit.SECONDS), "refresh skipped current misses");
            workers.submit(() -> {
                observe(samples, LORE, false, 1);
                observe(samples, LORE, true, 1);
            }).get(5, TimeUnit.SECONDS);
            release.countDown();
            check(refresh.get(5, TimeUnit.SECONDS) == 0 && only(samples.list(), LORE, 1).id == lore.id,
                    "refresh used a stale snapshot");
        } finally {
            release.countDown();
            workers.shutdownNow();
        }
        pending = samples.pending("window", "zh_cn", LORE);
        samples.clear();
        samples.complete(pending, false);
        check(!samples.canPrewarm(lore) && samples.list().isEmpty() && samples.prewarm().isEmpty(), "clear resurrected");
    }

    private static void commands(Path dir) throws Exception {
        MemoryConfiguration config = config(true, true);
        config.set(WARM + "min-occurrences", 1);
        UiSamples samples = open(dir, config);
        observe(samples, MENU, true, 1);
        Row first = only(samples.list(), MENU, 1);
        observe(samples, MENU, true, 1);
        check(first.count == 1 && samples.remove(first.id) && !samples.remove(first.id), "snapshot or remove");
        observe(samples, MENU, true, 1);
        Row second = only(samples.list(), MENU, 1);
        check(second.id != first.id && !samples.ignore(first.id), "stale ID affected replacement");
        check(samples.canPrewarm(second) && samples.ignoreMissing(second.id) && !samples.canPrewarm(second), "ignore");
        check(samples.pending("window", "zh_cn", MENU) == null, "ignored ticket");
        observe(samples, MENU, true, 4);
        check(samples.list().isEmpty() && samples.prewarm().isEmpty(), "ignored text recaptured");
        samples.save();
        check(!new String(Files.readAllBytes(dir.resolve(FILE)), StandardCharsets.UTF_8).contains(MENU), "ignored text retained");
        samples = open(dir, config);
        observe(samples, MENU, true, 4);
        samples.observe("inventory", "zh_cn", MENU, true);
        check("inventory".equals(only(samples.list(), MENU, 1).context), "ignore scope or persistence");
        samples.clear();
        samples.save();
        samples = open(dir, config);
        observe(samples, MENU, true, 2);
        check(samples.list().isEmpty() && samples.prewarm().isEmpty(), "clear lost ignore decisions or left rows");
    }

    private static void limits(Path dir) throws Exception {
        MemoryConfiguration config = config(true, true);
        config.set(MISSING + "max-entries", 2);
        config.set(WARM + "min-occurrences", 2);
        config.set(WARM + "max-entries", 1);
        UiSamples samples = open(dir, config);
        observe(samples, MENU, true, 3);
        observe(samples, LORE, true, 1);
        observe(samples, PRICE, true, 1);
        check(samples.list().size() == 2 && MENU.equals(samples.list().get(0).text)
                && PRICE.equals(samples.list().get(1).text), "singleton displaced the hottest miss");
        only(samples.prewarm(), MENU, 3);
        observe(samples, PRICE, false, 3);
        only(samples.prewarm(), PRICE, 4);
        only(samples.list(), MENU, 3);
        samples.save();
        Path file = dir.resolve(FILE);
        long old = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(2);
        String yaml = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        String aged = yaml.replaceAll("last-seen:\\s*[0-9]+", "last-seen: " + old);
        check(!aged.equals(yaml), "missing timestamp fixture");
        Files.write(file, aged.getBytes(StandardCharsets.UTF_8));
        only(open(dir, config).prewarm(), PRICE, 4);
        config.set(MISSING + "retention-days", 1);
        samples = open(dir, config);
        check(samples.list().isEmpty() && samples.prewarm().isEmpty(), "expired data restored");
        samples.save();
        check(open(dir, config(true, true)).list().isEmpty(), "expired rows retained on disk");
    }

    private static void weights(Path dir) {
        MemoryConfiguration config = config(true, true);
        config.set(MISSING + "max-entries", 1);
        config.set(WARM + "max-entries", 1);
        config.set(WARM + "min-occurrences", 1);
        UiSamples samples = open(dir, config);
        observe(samples, MENU, true, 4);
        Row old = only(samples.prewarm(), MENU, 4);
        observe(samples, PRICE, true, 4);
        only(samples.list(), MENU, 4);
        only(samples.prewarm(), MENU, 4);
        observe(samples, PRICE, true, 1);
        only(samples.list(), PRICE, 5);
        only(samples.prewarm(), PRICE, 5);
        check(!samples.canPrewarm(old), "evicted snapshot stayed eligible");
        observe(samples, MENU, true, 2);
        only(samples.list(), MENU, 6);
        only(samples.prewarm(), MENU, 6);
        samples.resolved("window", "zh_cn", PRICE);
        observe(samples, PRICE, true, 2);
        only(samples.list(), MENU, 6);
        only(samples.prewarm(), PRICE, 7);
        samples.resolved("window", "zh_cn", MENU);
        observe(samples, PRICE, true, 1);
        only(samples.list(), PRICE, 3);
        only(samples.prewarm(), PRICE, 8);
    }

    private static void legacy(Path dir) throws Exception {
        Files.createDirectories(dir);
        String row = "- id: 17\n  count: %s\n  last-seen: " + System.currentTimeMillis()
                + "\n  context: window\n  locale: zh_cn\n  text: Daily Rewards\n";
        String yaml = "version: 1\nnext-id: 31\nignored: []\nmissing:\n" + String.format(row, 4)
                + "prewarm:\n" + String.format(row, Long.MAX_VALUE);
        Files.write(dir.resolve(FILE), yaml.getBytes(StandardCharsets.UTF_8));
        MemoryConfiguration config = config(true, true);
        UiSamples samples = open(dir, config);
        check(only(samples.list(), MENU, 4).id == 17, "v1 missing ID");
        observe(samples, MENU, false, 1);
        check(samples.list().isEmpty() && only(samples.prewarm(), MENU, Long.MAX_VALUE).id == 17, "v1 overflow");
        observe(samples, PRICE, true, 1);
        samples.save();
        samples = open(dir, config);
        check(only(samples.list(), PRICE, 1).id == 31, "v1 next ID or cleanup not persisted");
        only(samples.prewarm(), MENU, Long.MAX_VALUE);
    }

    private static void damage(Path dir) throws Exception {
        MemoryConfiguration config = config(true, true);
        config.set(WARM + "min-occurrences", 1);
        UiSamples samples = open(dir, config);
        observe(samples, MENU, true, 1);
        samples.save();
        Path file = dir.resolve(FILE);
        String valid = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        for (String damaged : new String[]{"", "not: [valid", "{}", "version: 1\nversion: 1\n", "!!java.util.Date {}",
                valid.replaceFirst(MENU, "Password hunter"), valid.replaceFirst("window", "chat"),
                valid.replaceFirst("count: 1", "count: -2"), valid.replaceFirst("version: 1", "version: 9")}) {
            byte[] original = damaged.getBytes(StandardCharsets.UTF_8);
            Files.write(file, original);
            samples = open(dir, config);
            check(samples.list().isEmpty() && samples.prewarm().isEmpty(), "partially loaded damaged data");
            observe(samples, LORE, true, 2);
            samples.save();
            check(Arrays.equals(original, Files.readAllBytes(file)), "damaged file overwritten");
        }
        Files.write(file, valid.getBytes(StandardCharsets.UTF_8));
        samples = open(dir, config);
        observe(samples, LORE, true, 1);
        byte[] edited = "operator: edits".getBytes(StandardCharsets.UTF_8);
        Files.write(file, edited);
        samples.save();
        check(Arrays.equals(edited, Files.readAllBytes(file)), "external changes overwritten");
        try (Stream<Path> files = Files.list(dir)) { check(files.count() == 1, "temporary file leaked"); }
    }

    // Stall a failed filesystem operation's warning until another thread has observed a packet.
    // A save synchronized on the hot-path lock would time out here.
    private static void retry(Path dir) throws Exception {
        CountDownLatch warning = new CountDownLatch(1), release = new CountDownLatch(1);
        Logger blocked = new Logger("fixture", null) {
            @Override public void warning(String message) {
                warning.countDown();
                try {
                    check(release.await(10, TimeUnit.SECONDS), "save retained the observer lock");
                } catch (InterruptedException e) { throw new AssertionError(e); }
            }
        };
        MemoryConfiguration config = config(true, false);
        UiSamples samples = new UiSamples(dir.toFile(), config, blocked);
        observe(samples, MENU, true, 1);
        Files.createFile(dir); // A regular file prevents creating the data directory.
        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            Future<?> save = workers.submit(samples::save);
            check(warning.await(5, TimeUnit.SECONDS), "failed save not reported");
            workers.submit(() -> observe(samples, MENU, true, 1)).get(5, TimeUnit.SECONDS);
            release.countDown();
            save.get(5, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            workers.shutdownNow();
        }
        Files.delete(dir);
        samples.save();
        only(open(dir, config).list(), MENU, 2);
    }

    private static void concurrent(Path dir) throws Exception {
        MemoryConfiguration config = config(true, true);
        UiSamples samples = open(dir, config);
        ExecutorService workers = Executors.newFixedThreadPool(4);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<?>[] writes = new Future<?>[4];
            for (int i = 0; i < writes.length; i++) {
                writes[i] = workers.submit(() -> {
                    start.await();
                    for (int n = 0; n < 250; n++) {
                        Pending ticket = samples.pending("window", "zh_cn", PRICE);
                        if (n % 2 == 0) samples.complete(ticket, false);
                        else samples.cancel(ticket);
                        samples.complete(ticket, false);
                        if (n % 100 == 0) samples.save();
                    }
                    return null;
                });
            }
            start.countDown();
            for (Future<?> write : writes) write.get(20, TimeUnit.SECONDS);
        } finally {
            workers.shutdownNow();
        }
        samples.save();
        UiSamples restored = open(dir, config);
        only(restored.list(), PRICE, 500);
        only(restored.prewarm(), PRICE, 1000);
    }

    public static void main(String[] args) throws Exception {
        QUIET.setUseParentHandlers(false);
        Path root = args.length == 0 ? Files.createTempDirectory("cpi18n-samples-")
                : Files.createTempDirectory(Paths.get(args[0]), "samples-");
        switches(root.resolve("switches"));
        privacy(root.resolve("privacy"));
        lifecycle(root.resolve("lifecycle"));
        scenes(root.resolve("scenes"));
        refresh(root.resolve("refresh"));
        commands(root.resolve("commands"));
        limits(root.resolve("limits"));
        weights(root.resolve("weights"));
        legacy(root.resolve("legacy"));
        damage(root.resolve("damage"));
        retry(root.resolve("retry"));
        concurrent(root.resolve("concurrent"));
        System.out.println("PASS UI samples / scoped lifecycle / privacy / switches / ranking / persistence / concurrency");
    }
}
