package net.bai.cpi18n;

import cn.comicalpixel.cpi18n.Cpi18n;
import cn.comicalpixel.cpi18n.storage.MemoryStorage;
import cn.comicalpixel.cpi18n.storage.Storage;
import net.bai.cpi18n.command.ConfigValidator;
import net.bai.cpi18n.storage.DeferredStorage;
import org.bukkit.configuration.file.YamlConfiguration;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;

/** Candidate validation and unpublished database lifetimes without a server or network. */
public final class ReloadCases {
    private static void write(Path file, String yaml) throws Exception {
        Files.write(file, yaml.getBytes(StandardCharsets.UTF_8));
    }

    private interface Check { void run() throws Exception; }
    private static void invalid(Check check) throws Exception {
        try { check.run(); } catch (Exception expected) { return; }
        throw new AssertionError("Unexpectedly accepted invalid configuration");
    }

    public static void main(String[] args) throws Exception {
        Path root = Paths.get(args[0]), resources = Paths.get(args[1]);
        Path config = root.resolve("config.yml"), locks = root.resolve("language-locks.yml");
        Files.copy(resources.resolve("config.yml"), config);
        Files.createDirectories(root.resolve("lang"));
        Files.createDirectories(root.resolve("dictionary"));
        for (String code : new String[]{"en_us","zh_cn","zh_tw"}) {
            String name = "lang/" + code + ".yml";
            Files.copy(resources.resolve(name), root.resolve(name));
        }
        AtomicReference<YamlConfiguration> view = new AtomicReference<>();
        AtomicReference<FeatureManager> features = new AtomicReference<>();
        Cpi18n plugin = (Cpi18n) Proxy.newProxyInstance(Cpi18n.class.getClassLoader(),
                new Class<?>[]{Cpi18n.class}, (proxy, method, params) -> {
                    switch (method.getName()) {
                        case "getConfig": return view.get();
                        case "getDataFolder": return root.toFile();
                        case "getResource":
                            Path path = resources.resolve((String) params[0]);
                            return Files.isRegularFile(path) ? Files.newInputStream(path) : null;
                        case "getFeatureManager": return features.get();
                        case "getLogger": return Logger.getLogger("ReloadCases");
                        default: throw new AssertionError(method.getName());
                    }
                });
        YamlConfiguration active = ReloadSettings.read(plugin);
        view.set(active);
        features.set(new FeatureManager(plugin));
        ConfigValidator.checkReload(plugin);
        assert active.getString("storage.type").equals("file");
        for (String yaml : new String[]{"", "storage: [", "translation: false", "translation: {remote: {enabled: 'false'}}",
                "translation: {remote: {apply-to: chat}}", "storage: {type: mysql, mysql: {port: -1}}"}) {
            write(config, yaml);
            invalid(() -> ReloadSettings.read(plugin));
        }
        write(config, "storage: {type: mysql, mysql: {host: localhost, username: test}}");
        assert ReloadSettings.read(plugin).getString("storage.type").equals("mysql");
        write(config, "storage: {type: memory}\ntranslation: {provider: dictionary}\n");
        YamlConfiguration candidate = ReloadSettings.read(plugin);
        view.set(candidate);
        ConfigValidator.checkReload(plugin);
        candidate.set("packets.enabled", "not-a-boolean");
        invalid(() -> ConfigValidator.checkReload(plugin));
        candidate.set("packets.enabled", true);
        candidate.set("translation.templates", "not-a-list");
        invalid(() -> ConfigValidator.checkReload(plugin));
        view.set(active);
        ConfigValidator.checkReload(plugin);
        write(root.resolve("lang/en_us.yml"), "broken: [");
        invalid(() -> ConfigValidator.checkReload(plugin));
        assert active.getString("storage.type").equals("file");

        FeatureManager manager = features.get();
        UUID player = UUID.randomUUID();
        write(locks, "players:\n  " + player + ": en_us\n");
        manager.stageSafetyLists(true).apply();
        write(locks, "players:\n  " + player + ": zh_tw\n");
        Path protectedWords = root.resolve("dictionary/protected-words.yml");
        write(protectedWords, "words: invalid");
        invalid(() -> manager.stageSafetyLists(true));
        assert "en_us".equals(manager.getLockedLanguage(player));
        write(protectedWords, "words: [MyServer]");
        FeatureManager.SafetyLists lists = manager.stageSafetyLists(true);
        assert lists.protectedWords.contains("MyServer");
        assert "en_us".equals(manager.getLockedLanguage(player));
        lists.apply();
        assert "zh_tw".equals(manager.getLockedLanguage(player));

        testStorage(player);
        testBatch();
        System.out.println("PASS ReloadCases");
    }

    private static void testBatch() {
        java.util.List<String> attempts = new java.util.ArrayList<>();
        net.bai.cpi18n.translate.PrewarmBatch<String> batch = new net.bai.cpi18n.translate.PrewarmBatch<>(
                java.util.Arrays.asList("a", "b"), java.util.Arrays.asList("1", "2"),
                java.util.Arrays.asList("u", "v", "w"), 12);
        batch.tick((phrase, locale) -> { attempts.add(phrase + locale); return false; }, attempts::add);
        assert attempts.equals(java.util.Arrays.asList("a1", "u", "a2", "v"));
        assert batch.hasMore();
        batch.tick((phrase, locale) -> attempts.add(phrase + locale), attempts::add);
        assert attempts.size() == 5 && attempts.get(4).equals("b1") && !batch.hasMore();
    }

    private static void testStorage(UUID player) throws Exception {
        ExecutorService worker = Executors.newSingleThreadExecutor();
        CountDownLatch gate = new CountDownLatch(1);
        AtomicInteger closed = new AtomicInteger(), failures = new AtomicInteger();
        Storage target = new Storage() {
            private String saved;
            public void init() throws Exception {
                if (!gate.await(5, TimeUnit.SECONDS)) throw new IllegalStateException();
            }
            public String loadLocale(UUID id) { return saved; }
            public void saveLocale(UUID id, String locale) { saved = locale; }
            public void close() { closed.incrementAndGet(); }
        };
        try {
            DeferredStorage first = new DeferredStorage(target, null, worker, e -> failures.incrementAndGet());
            assert first.current() == first;
            CompletableFuture<Void> save = CompletableFuture.runAsync(() -> {
                try { first.saveLocale(player, "en_us"); } catch (Exception e) { throw new AssertionError(e); }
            });
            gate.countDown();
            save.get(5, TimeUnit.SECONDS);
            assert first.current() == target && "en_us".equals(first.loadLocale(player));
            first.abandon();
            first.abandon();
            worker.submit(() -> {}).get(5, TimeUnit.SECONDS);
            assert closed.get() == 1 && failures.get() == 0;

            Storage broken = new Storage() {
                public void init() { throw new IllegalStateException(); }
                public String loadLocale(UUID id) { throw new AssertionError(); }
                public void saveLocale(UUID id, String locale) { throw new AssertionError(); }
                public void close() { closed.incrementAndGet(); }
            };
            MemoryStorage fallback = new MemoryStorage();
            DeferredStorage startup = new DeferredStorage(broken, fallback, worker, e -> failures.incrementAndGet());
            startup.saveLocale(player, "zh_cn");
            assert startup.current() == fallback;
            DeferredStorage reload = new DeferredStorage(broken, null, worker, e -> failures.incrementAndGet());
            CompletableFuture<Boolean> outcome = new CompletableFuture<>();
            reload.whenReady(outcome::complete);
            assert !outcome.get(5, TimeUnit.SECONDS);
            invalid(() -> reload.saveLocale(player, "en_us"));
            assert "zh_cn".equals(startup.loadLocale(player));
            assert failures.get() == 2 && closed.get() == 3;
            startup.close();
        } finally {
            gate.countDown();
            worker.shutdownNow();
        }
    }
}
