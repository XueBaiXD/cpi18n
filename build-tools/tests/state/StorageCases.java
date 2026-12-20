package net.bai.cpi18n;

import cn.comicalpixel.cpi18n.Cpi18n;
import cn.comicalpixel.cpi18n.lang.LanguageManager;
import cn.comicalpixel.cpi18n.storage.MemoryStorage;
import cn.comicalpixel.cpi18n.storage.MySqlStorage;
import cn.comicalpixel.cpi18n.storage.Storage;
import net.bai.cpi18n.storage.FileStorage;
import org.bukkit.Server;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.scheduler.BukkitScheduler;

import java.io.IOException;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;

/** Isolated API fixture. Uses the Cpi18n interface stub and a JDBC double, never a server or socket. */
public final class StorageCases {
    private static final UUID ID = new UUID(0, 0);
    private final Queue<Runnable> ticks = new ConcurrentLinkedQueue<>();
    private final YamlConfiguration config = new YamlConfiguration();
    private FeatureManager features;
    private LanguageManager languages;

    public static void main(String[] args) throws Exception {
        Path root = Paths.get(args[0]);
        files(root);
        new StorageCases().sessions(root);
        new Jdbc().test();
        System.out.println("PASS atomic file storage, staged packs, reset ordering, locks and JDBC reuse/recovery");
    }

    private static void files(Path root) throws Exception {
        FileStorage first = new FileStorage(root.toFile());
        first.init();
        check(first.loadLocale(ID) == null, "new player");
        first.saveLocale(ID, "en_us");
        first.saveLocale(ID, "zh_tw");
        first.close();
        expect(IOException.class, () -> first.loadLocale(ID));
        FileStorage next = new FileStorage(root.toFile());
        next.init();
        expect(IllegalArgumentException.class, () -> next.saveLocale(ID, "../invalid"));
        check("zh_tw".equals(next.loadLocale(ID)), "previous record lost on restart / invalid save");
        Path folder = root.resolve("player-locales"), record = folder.resolve(ID + ".txt");
        try (java.util.stream.Stream<Path> entries = Files.list(folder)) {
            check(entries.count() == 1, "temporary file leaked");
        }
        next.deleteLocale(ID);
        next.deleteLocale(ID);
        check(next.loadLocale(ID) == null, "idempotent delete");
        Files.write(record, new byte[4096]);
        expect(IOException.class, () -> next.loadLocale(ID));
        check(Files.size(record) == 4096, "read overwrote corrupt record");
        next.deleteLocale(ID);
        Files.createDirectory(record);
        expect(IOException.class, () -> next.deleteLocale(ID));
        expect(IOException.class, () -> next.saveLocale(ID, "en_us"));
        check(Files.isDirectory(record), "non-record path replaced");
        next.close();
    }

    private void sessions(Path root) throws Exception {
        BukkitScheduler scheduler = proxy(BukkitScheduler.class, (p, m, a) -> {
            if (!"runTask".equals(m.getName())) throw new AssertionError(m);
            ticks.add((Runnable) a[1]);
            return null;
        });
        Server server = proxy(Server.class, (p, m, a) -> {
            if ("getScheduler".equals(m.getName())) return scheduler;
            if ("getPlayer".equals(m.getName())) return null;
            throw new AssertionError(m);
        });
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        Cpi18n plugin = proxy(Cpi18n.class, (p, m, a) -> {
            switch (m.getName()) {
                case "getServer": return server;
                case "isEnabled": return true;
                case "getFeatureManager": return features;
                case "getDataFolder": return root.toFile();
                case "getConfig": return config;
                case "getLogger": return logger;
                case "getResource": return null;
                case "saveResource": throw new IllegalArgumentException("no bundled fixture");
                default: throw new AssertionError(m);
            }
        });
        languages = new LanguageManager(plugin);
        features = new FeatureManager(plugin, languages::hasLocale);
        try {
            packs(Files.createDirectory(root.resolve("lang")));
            MemoryStorage memory = new MemoryStorage();
            languages.attachStorage(memory);
            languages.setPlayerLocale(ID, "en-US");
            check(features.setLanguageLock(ID, "zh_cn"), "lock setup");
            AtomicReference<Boolean> reply = new AtomicReference<>();
            languages.resetPlayerLocale(ID, reply::set);
            check(Boolean.FALSE.equals(reply.get()) && "en_us".equals(memory.loadLocale(ID)), "locked reset");
            check(features.clearLanguageLock(ID), "unlock");
            languages.resetPlayerLocale(ID, reply::set);
            check(Boolean.TRUE.equals(reply.get()) && memory.loadLocale(ID) == null, "memory reset");
            languages.applyClientLocale(ID, FeatureManager.mapClientLanguage("zh-SG"));
            check(!languages.hasSelectedLocale(ID) && "zh_cn".equals(languages.getPlayerLocale(ID)), "auto selection");

            // A legacy backend that does not implement delete must never report success.
            languages.attachStorage(new Storage() {
                public void init() { }
                public String loadLocale(UUID id) { return "en_us"; }
                public void saveLocale(UUID id, String code) { }
                public void close() { }
            });
            languages.loadStoredLocale(ID, false);
            languages.resetPlayerLocale(ID, reply::set);
            drain("en_us");
            check(Boolean.FALSE.equals(reply.get()) && languages.hasSelectedLocale(ID), "failed delete lost choice");
            races();
        } finally {
            languages.shutdownStorage();
        }
    }

    private void packs(Path folder) throws Exception {
        Path zh = folder.resolve("zh_cn.yml");
        Files.write(zh, "messages: {old: '%prefix%old'}\n".getBytes(StandardCharsets.UTF_8));
        Files.write(folder.resolve("en_us.yml"), "messages: {fresh: '%prefix%new'}\n".getBytes(StandardCharsets.UTF_8));
        config.set("languages", Arrays.asList("zh_cn", "missing"));
        config.set("messages.prefix", "A:");
        languages.load(); // Startup tolerates a missing pack.
        config.set("languages", Arrays.asList("zh_cn", "en_us"));
        config.set("default-locale", "en_us");
        config.set("source-locale", "zh_cn");
        config.set("messages.prefix", "B:");
        Runnable commit = languages.stagePacks();
        check(!languages.hasLocale("en_us") && "zh_cn".equals(languages.getDefaultLocale())
                && "en_us".equals(languages.getSourceLocale()) && "A:old".equals(languages.consoleMessage("old"))
                && "fresh".equals(languages.localize("fresh", "en_us")), "uncommitted packs visible");
        config.set("messages.prefix", "C:");
        commit.run();
        check(languages.hasLocale("en_us") && "en_us".equals(languages.getDefaultLocale())
                && "zh_cn".equals(languages.getSourceLocale())
                && "B:new".equals(languages.localize("fresh", "zh_cn")), "pack publication incomplete");
        Files.write(zh, "broken: [\n".getBytes(StandardCharsets.UTF_8));
        expect(IllegalArgumentException.class, languages::stagePacks);
        check("B:old".equals(languages.message("zh_cn", "old")), "bad reload disturbed active packs");
    }

    private void races() throws Exception {
        CountDownLatch started = new CountDownLatch(1), release = new CountDownLatch(1);
        Thread tick = Thread.currentThread();
        Storage delayed = new Storage() {
            private String code = "zh_cn";
            public void init() { }
            public String loadLocale(UUID id) { return code; }
            public void saveLocale(UUID id, String value) { code = value; }
            public void deleteLocale(UUID id) throws Exception {
                check(Thread.currentThread() != tick, "blocking delete on tick");
                started.countDown();
                check(release.await(5, TimeUnit.SECONDS), "blocked delete");
                code = null;
            }
            public void close() { }
        };
        languages.attachStorage(delayed);
        languages.loadStoredLocale(ID, false);
        AtomicReference<Boolean> reply = new AtomicReference<>();
        try {
            languages.resetPlayerLocale(ID, reply::set);
            check(started.await(5, TimeUnit.SECONDS) && languages.hasSelectedLocale(ID), "premature reset");
            languages.setPlayerLocale(ID, "en_us");
        } finally {
            release.countDown();
        }
        drain("en_us");
        check(reply.get() == null && "en_us".equals(languages.getPlayerLocale(ID)), "late reset beat new choice");
        languages.resetPlayerLocale(ID, reply::set);
        drain(null);
        check(Boolean.TRUE.equals(reply.get()) && !languages.hasSelectedLocale(ID), "async reset");
        languages.applyClientLocale(ID, "zh_cn");
        check("zh_cn".equals(languages.getPlayerLocale(ID)), "probe suppressed after reset");
        languages.setPlayerLocale(ID, "en_us");
        languages.forget(ID);
        languages.loadStoredLocale(ID, false);
        check(languages.hasSelectedLocale(ID), "relogin overtook queued save");

        reply.set(null);
        languages.resetPlayerLocale(ID, reply::set);
        languages.forget(ID);
        languages.loadStoredLocale(ID, false);
        languages.applyClientLocale(ID, "zh_cn");
        drain(null);
        check(reply.get() == null && "zh_cn".equals(languages.getPlayerLocale(ID)), "old reply touched new session");

        languages.resetPlayerLocale(ID, reply::set);
        check(languages.readSavedLocale(ID).get(5, TimeUnit.SECONDS) == null, "delete not serialized");
        MemoryStorage replacement = new MemoryStorage();
        replacement.saveLocale(ID, "en_us");
        languages.attachStorage(replacement);
        languages.loadStoredLocale(ID, false);
        drain("en_us");
        check(reply.get() == null && languages.hasSelectedLocale(ID), "old reply touched new backend");
    }

    private void drain(String expected) throws Exception {
        String actual = languages.readSavedLocale(ID).get(5, TimeUnit.SECONDS);
        check(java.util.Objects.equals(expected, actual), "unexpected persisted language: " + actual);
        for (Runnable task; (task = ticks.poll()) != null; ) task.run();
    }

    private static final class Jdbc {
        int opened, closed;
        boolean invalid;
        String failure, saved;

        void test() throws Exception {
            Driver fake = proxy(Driver.class, (p, m, a) -> {
                switch (m.getName()) {
                    case "acceptsURL": return ((String) a[0]).startsWith("jdbc:mysql://fixture.invalid:");
                    case "connect": return connection();
                    default: throw new AssertionError(m);
                }
            });
            DriverManager.registerDriver(fake);
            YamlConfiguration config = new YamlConfiguration();
            config.set("host", "fixture.invalid");
            MySqlStorage mysql = new MySqlStorage(config);
            try {
                check(DriverManager.getDriver("jdbc:mysql://fixture.invalid:3306/minecraft") == fake, "non-test driver");
                mysql.init();
                mysql.saveLocale(ID, "zh_cn");
                check("zh_cn".equals(mysql.loadLocale(ID)) && opened == 1, "connection not reused");
                invalid = true;
                mysql.saveLocale(ID, "en_us");
                check(opened == 2 && closed == 1, "invalid connection reused");
                failure = "08S01";
                mysql.deleteLocale(ID);
                check(mysql.loadLocale(ID) == null && opened == 3 && closed == 2, "broken socket not replaced");
                failure = "42000";
                expect(SQLException.class, () -> mysql.saveLocale(ID, "zh_tw"));
                check(opened == 3 && closed == 3 && saved == null, "retried permanent SQL error");
                mysql.loadLocale(ID);
                mysql.close();
                expect(SQLException.class, () -> mysql.loadLocale(ID));
                check(opened == 4 && closed == opened, "closed storage reopened or leaked a connection");
            } finally {
                mysql.close();
                DriverManager.deregisterDriver(fake);
            }
        }

        private Connection connection() {
            opened++;
            invalid = false;
            return proxy(Connection.class, (p, m, a) -> {
                switch (m.getName()) {
                    case "isClosed": return false;
                    case "isValid": return !invalid;
                    case "close": closed++; return null;
                    case "createStatement": return proxy(Statement.class, (s, op, params) -> {
                        if ("executeUpdate".equals(op.getName())) return 0;
                        if ("close".equals(op.getName())) return null;
                        throw new AssertionError(op);
                    });
                    case "prepareStatement":
                        if (failure != null) {
                            String state = failure;
                            failure = null;
                            throw new SQLException("fixture", state);
                        }
                        return statement((String) a[0]);
                    default: throw new AssertionError(m);
                }
            });
        }

        private PreparedStatement statement(String sql) {
            String[] values = new String[3];
            return proxy(PreparedStatement.class, (p, m, a) -> {
                switch (m.getName()) {
                    case "setString": values[(Integer) a[0]] = (String) a[1]; return null;
                    case "executeUpdate":
                        check(ID.toString().equals(values[1]) && sql.contains("?"), "unbound UUID");
                        if (sql.startsWith("DELETE FROM")) saved = null;
                        else if (sql.startsWith("INSERT INTO")) saved = values[2];
                        else throw new AssertionError(sql);
                        return 1;
                    case "executeQuery": return proxy(ResultSet.class, (r, op, args) -> {
                        switch (op.getName()) {
                            case "next": return saved != null;
                            case "getString": return saved;
                            case "close": return null;
                            default: throw new AssertionError(op);
                        }
                    });
                    case "close": return null;
                    default: throw new AssertionError(m);
                }
            });
        }
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(StorageCases.class.getClassLoader(), new Class<?>[]{type},
                (p, m, a) -> {
                    if ("toString".equals(m.getName())) return type.getName();
                    if ("hashCode".equals(m.getName())) return System.identityHashCode(p);
                    if ("equals".equals(m.getName())) return p == a[0];
                    return handler.invoke(p, m, a);
                }));
    }

    private interface Action { void run() throws Exception; }

    private static void expect(Class<? extends Exception> type, Action action) throws Exception {
        try { action.run(); }
        catch (Exception failure) {
            if (type.isInstance(failure)) return;
            throw failure;
        }
        throw new AssertionError("expected " + type.getName());
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
