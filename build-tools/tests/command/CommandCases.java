package net.bai.cpi18n.command;

import cn.comicalpixel.cpi18n.Cpi18n;
import cn.comicalpixel.cpi18n.lang.DictionaryFile;
import cn.comicalpixel.cpi18n.translate.PlayerNames;
import cn.comicalpixel.cpi18n.translate.TranslationService;
import net.bai.cpi18n.FeatureManager;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.plugin.Plugin;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.Reader;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;

/** API-only cases. Arguments: an empty scratch directory and src/main/resources. No server or plugin instance. */
public final class CommandCases {
    public static void main(String[] args) throws Exception {
        requests();
        panel();
        reloadAndBenchmark(Files.createDirectory(Paths.get(args[0]).resolve("candidate")));
        layers(Paths.get(args[0]));
        languages(Paths.get(args[1]));
        System.out.println("PASS term requests/layers/export, reload checks, bounded previews, scene rates, permissions and messages");
    }

    private static void requests() {
        TermCommand.Request r = parse("terms check Pit 2");
        check(r.text.equals("Pit 2") && r.page == 1, "numbered phrase");
        r = parse("terms search Pit 2 --page=3");
        check(r.text.equals("Pit 2") && r.page == 3, "explicit page");
        r = parse("terms SEARCH Blue Sky 2");
        check(r.text.equals("Blue Sky") && r.page == 2, "multi-word search");
        check(parse("terms validate 4").page == 4 && parse("terms conflicts").page == 1, "report pages");
        check(parse("terms search") == null && parse("terms check --page=1") == null
                && parse("terms conflicts 2 3") == null, "invalid arity");
        try {
            parse("terms validate x");
            throw new AssertionError("invalid page accepted");
        } catch (NumberFormatException expected) { }
        check(FeatureCommandRouter.previewOptions().containsAll(Arrays.asList("--context=tab", "--context=bossbar")), "contexts");
    }

    private static TermCommand.Request parse(String words) { return TermCommand.parseRequest(words.split(" ")); }

    private static void reloadAndBenchmark(Path dir) throws Exception {
        YamlConfiguration config = new YamlConfiguration();
        config.set("languages", Collections.singletonList("fr_fr"));
        config.set("default-locale", "fr_fr");
        config.set("source-locale", "fr_fr");
        Path pack = Files.createDirectory(dir.resolve("lang")).resolve("fr_fr.yml");
        Files.write(pack, "code: fr_fr\n".getBytes(StandardCharsets.UTF_8));
        FeatureManager[] features = new FeatureManager[1];
        PlayerNames names = new PlayerNames();
        Cpi18n plugin = (Cpi18n) Proxy.newProxyInstance(CommandCases.class.getClassLoader(), new Class<?>[]{Cpi18n.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getDataFolder": return dir.toFile();
                        case "getConfig": return config;
                        case "getFeatureManager": return features[0];
                        case "getPlayerNames": return names;
                        case "getLogger": return Logger.getAnonymousLogger();
                        case "getResource": return new ByteArrayInputStream("Shop: 商店\n".getBytes(StandardCharsets.UTF_8));
                        // Reload must not inspect old locales, the current service or a live server.
                        default: throw new AssertionError(method);
                    }
                });
        features[0] = new FeatureManager(plugin);
        for (String storage : Arrays.asList("file", "mysql", "memory")) {
            config.set("storage.type", storage);
            ConfigValidator.checkReload(plugin);
        }
        config.set("storage.type", "not-a-real-value");
        invalid(plugin, "validate.choice storage.type");
        config.set("storage.type", "file");
        config.set("translation.remote.api-base", "https://example.invalid/?token=private");
        invalid(plugin, "validate.endpoint translation.remote.api-base");
        config.set("translation.remote.api-base", null);
        Files.write(pack, "invalid: [\n".getBytes(StandardCharsets.UTF_8));
        invalid(plugin, "validate.pack languages");

        check(LocalBenchmark.iterations(new String[]{"benchmark"}) == 64, "default preview count");
        check(LocalBenchmark.iterations(new String[]{"benchmark", "256"}) == 256, "maximum preview count");
        for (String bad : Arrays.asList("0", "-1", "257", "99999999999", "1.5", "input")) {
            check(LocalBenchmark.iterations(new String[]{"benchmark", bad}) == 0, "unbounded count " + bad);
        }
        check(LocalBenchmark.iterations(new String[]{"benchmark", "1", "text"}) == 0, "arbitrary preview input");
        AtomicLong clock = new AtomicLong();
        LocalBenchmark.Result limited = LocalBenchmark.measure((text, locale, context) -> {
            clock.addAndGet(125_000_000);
            return Collections.singletonMap("result", text);
        }, "zh_cn", 256, clock::get);
        check(limited.count == 2 && limited.averageUs == 125000 && limited.p95Us == 125000, "preview time budget");
        TranslationService service = new TranslationService(plugin, (text, source, target) -> "样本",
                null, "en_us", 1000, true, false);
        try {
            Map<String, Long> before = service.stats();
            LocalBenchmark.Result result = LocalBenchmark.measure(service::preview, "zh_cn", 12, () -> 0L);
            check(result != null && result.count == 12 && result.changed > 0, "local preview samples");
            check(before.equals(service.stats()), "preview polluted counters or cache");
            for (long[] row : service.sceneStats().values()) {
                check(Arrays.equals(new long[3], row), "preview polluted first-view counters");
            }
        } finally {
            service.discard();
        }
    }

    private static void invalid(Cpi18n plugin, String message) {
        try {
            ConfigValidator.checkReload(plugin);
            throw new AssertionError("invalid reload accepted");
        } catch (IllegalArgumentException expected) {
            check(message.equals(expected.getMessage()) && expected.getCause() == null, "unsafe reload diagnostic");
        }
    }

    private static void panel() {
        check(CommandMessages.readyPercent(new long[]{3, 1, 2}) == 50, "partial/fallback denominator");
        check(CommandMessages.readyPercent(new long[]{0, 0, 1}) == 0, "fallback only");
        check(CommandMessages.readyPercent(new long[3]) < 0, "no data is not a zero hit rate");
        check(CommandMessages.readyPercent(new long[]{Long.MAX_VALUE, Long.MAX_VALUE, 0}) == 50, "rate overflow");
        Set<String> permissions = new HashSet<>();
        CommandSender sender = (CommandSender) Proxy.newProxyInstance(CommandCases.class.getClassLoader(),
                new Class<?>[]{CommandSender.class}, (proxy, method, args) -> {
                    if (method.getName().equals("hasPermission")) return permissions.contains(args[0]);
                    throw new AssertionError(method);
                });
        permissions.add(TermCommand.EXPORT);
        check(TermCommand.actions(sender).isEmpty(), "export without terms view");
        permissions.add("cpi18n.terms");
        check(TermCommand.actions(sender).contains("export") && !TermCommand.actions(sender).contains("add"), "export permission");
        permissions.remove(TermCommand.EXPORT);
        permissions.add(TermCommand.EDIT);
        check(!TermCommand.actions(sender).contains("export"), "edit is not export");
        permissions.remove(TermCommand.EDIT);
        check(AdminPanel.Action.visible(sender).isEmpty(), "missing panel permission");
        permissions.add("cpi18n.admin");
        List<AdminPanel.Action> allowed = AdminPanel.Action.visible(sender);
        check(allowed.size() == 3 && allowed.stream().allMatch(a -> a.permission.equals("cpi18n.terms")), "term reader");
        permissions.remove("cpi18n.terms");
        check(AdminPanel.Action.visible(sender).isEmpty(), "admin must not grant other permissions");
        for (AdminPanel.Action action : AdminPanel.Action.values()) {
            check(action.command.matches("stats|missing top|terms (list|conflicts|validate)|languages|dependency|doctor|cache|protect list|debug"),
                    "unexpected panel action: " + action.command);
            permissions.add(action.permission);
        }
        allowed = AdminPanel.Action.visible(sender);
        Set<AdminPanel.Action> seen = new HashSet<>();
        UUID viewer = UUID.randomUUID();
        for (int i = 0; i < 2; i++) {
            AdminPanel.Page page = new AdminPanel.Page(viewer, i, allowed);
            check(page.index == i && page.pages == 2, "panel pagination");
            for (ClickType click : ClickType.values()) {
                check(page.accepts(viewer, click, InventoryAction.PICKUP_ALL) == (click == ClickType.LEFT), "click " + click);
            }
            check(!page.accepts(UUID.randomUUID(), ClickType.LEFT, InventoryAction.PICKUP_ALL), "another viewer");
            check(!page.accepts(viewer, ClickType.LEFT, InventoryAction.SWAP_WITH_CURSOR), "cursor swap");
            page.pending = true;
            check(!page.accepts(viewer, ClickType.LEFT, InventoryAction.PICKUP_ALL), "duplicate pending click");
            for (int slot = -1; slot < 64; slot++) {
                if (page.at(slot) != null) check(slot >= 10 && slot <= 16 && seen.add(page.at(slot)), "unsafe slot");
            }
        }
        check(seen.size() == allowed.size(), "lost action");
        permissions.clear();
        check(new AdminPanel.Page(viewer, 1, AdminPanel.Action.visible(sender)).index == 0, "permissions changed on next page");
    }

    private static void layers(Path dir) throws Exception {
        Path root = Files.createDirectory(dir.resolve("dictionary"));
        Path base = root.resolve("terms.yml"), delta = root.resolve("terms.custom.yml");
        String bundled = "shop: {en: Shop, zh_cn: 商店, previous-zh_cn: 旧商店}\non: 开启\n";
        String disk = "shop: 旧商店\n'blue  SKY': 蓝天\nBad: {en: Bad}\nList: []\nDup: 一\nDup: 二\n";
        String overlay = "entries:\n  'Blue sky': {en: Daytime sky, zh_cn: 晴天, zh_tw: 晴空}\n"
                + "  天坑二区: Pit 2\n  Rain: 晴空\n  A.B: 点号\n  Key: 旧值\n  KEY: 新值\n  'Count {0}': 数量\n";
        Files.write(base, disk.getBytes(StandardCharsets.UTF_8));
        Files.write(delta, overlay.getBytes(StandardCharsets.UTF_8));
        YamlConfiguration config = new YamlConfiguration();
        config.set("translation.dictionary.modules", Arrays.asList("pvp", "../bad"));
        config.set("translation.context-terms.tab.zh_cn.Shop.text", "商铺");
        config.set("translation.context-terms.tab.zh_cn.Shop.priority", 4);
        config.set("translation.context-terms.tab.zh_cn.SHOP", "低优先级");
        config.set("translation.context-terms.bossbar.zh_cn.Shop.translate", false);
        Plugin plugin = (Plugin) Proxy.newProxyInstance(CommandCases.class.getClassLoader(), new Class<?>[]{Plugin.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getDataFolder": return dir.toFile();
                        case "getConfig": return config;
                        case "getResource":
                            String path = (String) args[0];
                            check(path.equals("dictionary/terms.yml") || path.equals("dictionary/modules/pvp.yml"), "unknown resource");
                            return new ByteArrayInputStream((path.endsWith("pvp.yml") ? "Shop: 战斗商店\n" : bundled).getBytes(StandardCharsets.UTF_8));
                        default: throw new AssertionError(method);
                    }
                });
        FeatureManager fm = new FeatureManager(plugin);
        TermDiagnostics d = new TermDiagnostics(fm.inspectTermLayers(true), config);
        check(d.issues.stream().anyMatch(i -> i.key.equals("Dup") && i.type.equals("duplicate")), "collapsed YAML key");
        check(d.issues.stream().anyMatch(i -> i.key.equals("List") && i.type.equals("invalid")), "skipped YAML row");
        check(d.matches("ShOp", true).size() == 3 && d.contextCount() == 2, "global and two context rules");
        check(d.matches("战斗商店", true).get(0).layer.equals("module:pvp"), "stock copy shadowed a module");
        check(d.matches("商铺", true).get(0).priority == 4 && d.matches("低优先级", true).isEmpty(), "rule priority");
        check(d.matches("Shop", true).stream().anyMatch(row -> row.value == null), "protected rule");
        check(d.matches("blue    sky", true).get(0).value.equals("晴天") && d.matches("蓝天", true).isEmpty(), "override");
        check(d.check("蓝天").get(0) instanceof TermDiagnostics.Conflict, "check must explain a shadowed result");
        check(d.matches("daytime SKY", true).size() == 1 && d.matches("晴空", true).size() == 2, "explicit aliases");
        check(d.matches("Pit", true).isEmpty() && d.matches("pit", false).get(0).value.equals("天坑二区"), "reverse source");
        check(d.matches("a.b", true).size() == 1 && d.matches("on", true).size() == 1, "literal keys");
        check(d.conflicts.stream().anyMatch(c -> "晴空".equals(c.reverse) && c.winner.source.equals("Rain")), "alias conflict");
        for (String type : Arrays.asList("invalid", "duplicate", "slots", "unreadable")) {
            check(d.issues.stream().anyMatch(i -> type.equals(i.type)), "missing issue " + type);
        }
        check(!Files.exists(root.resolve("modules")) && Arrays.equals(Files.readAllBytes(base), disk.getBytes(StandardCharsets.UTF_8))
                && Arrays.equals(Files.readAllBytes(delta), overlay.getBytes(StandardCharsets.UTF_8)), "diagnostics wrote files");
        exports(dir, fm, delta);
        config.set("translation.dictionary.modules", null);
        Files.write(delta, "replace-base: true\nentries: {Shop: 新店}\n".getBytes(StandardCharsets.UTF_8));
        d = new TermDiagnostics(fm.inspectTermLayers(false), null);
        check(d.replaced && d.globalCount() == 1 && d.conflicts.isEmpty(), "replace-base retained lower layers");
        Files.write(delta, "entries: {a: 一, a: 二}\n".getBytes(StandardCharsets.UTF_8));
        d = new TermDiagnostics(fm.inspectTermLayers(true), null);
        check(d.issues.stream().anyMatch(i -> i.type.equals("unreadable") && i.layer.equals("custom")), "bad overlay hidden");
        rejectExport(dir, fm);
    }

    private static void exports(Path dir, FeatureManager fm, Path delta) throws Exception {
        Files.write(delta, "entries: {}\n".getBytes(StandardCharsets.UTF_8));
        check(TermExport.save(dir, fm.inspectTermLayers(false), 1) == null && !Files.exists(dir.resolve("exports")),
                "empty custom dictionary exported defaults");
        byte[] overlay = ("entries:\n  A.B: {zh_cn: 示例, en: Sample, zh_tw: 範例, extra: private}\n"
                + "  'on': 开启\n").getBytes(StandardCharsets.UTF_8);
        Files.write(delta, overlay);
        Path folder = Files.createDirectory(dir.resolve("exports"));
        Path existing = folder.resolve("terms-custom-42.yml");
        Files.write(existing, new byte[]{42});
        TermExport result = TermExport.save(dir, fm.inspectTermLayers(false), 42);
        check(result.count == 2 && Arrays.equals(Files.readAllBytes(existing), new byte[]{42})
                && Arrays.equals(Files.readAllBytes(delta), overlay), "export clobbered existing data");
        try (Reader reader = Files.newBufferedReader(folder.resolve(result.file), StandardCharsets.UTF_8)) {
            ConfigurationSection entries = DictionaryFile.readOverlay(reader).getConfigurationSection("entries");
            check(entries.getKeys(false).equals(new HashSet<>(Arrays.asList("A.B", "on"))), "export leaked other layers");
            ConfigurationSection row = entries.getConfigurationSection("A.B");
            check("Sample".equals(row.getString("en")) && "範例".equals(row.getString("zh_tw"))
                    && "示例".equals(row.getString("zh_cn")) && !row.contains("extra"), "export alias/metadata");
        }
        Path blocked = Files.createDirectory(dir.resolve("blocked"));
        Files.write(blocked.resolve("exports"), new byte[]{5});
        rejectExport(blocked, fm);
        Files.write(delta, "entries: {Shop: 'password=<example>'}\n".getBytes(StandardCharsets.UTF_8));
        rejectExport(dir, fm);
        Files.write(delta, "entries: {Shop: 商店, SHOP: 店铺}\n".getBytes(StandardCharsets.UTF_8));
        rejectExport(dir, fm);
    }

    private static void rejectExport(Path dir, FeatureManager fm) throws Exception {
        try {
            TermExport.save(dir, fm.inspectTermLayers(false), 42);
            throw new AssertionError("unsafe export accepted");
        } catch (IOException expected) { }
    }

    private static void languages(Path resources) throws Exception {
        Set<String> keys = null;
        for (String code : Arrays.asList("zh_cn", "zh_tw", "en_us")) {
            YamlConfiguration yaml = new YamlConfiguration();
            try (Reader reader = Files.newBufferedReader(resources.resolve("lang/" + code + ".yml"), StandardCharsets.UTF_8)) {
                yaml.load(reader);
            }
            ConfigurationSection messages = yaml.getConfigurationSection("messages.command");
            Set<String> current = new HashSet<>();
            for (String key : messages.getKeys(true)) {
                if (messages.isString(key)) current.add(key);
            }
            check(keys == null || keys.equals(current), "translation key mismatch: " + code);
            keys = current;
            for (AdminPanel.Action action : AdminPanel.Action.values()) {
                check(messages.isString("admin." + action.command.replace(' ', '-')), "missing panel label: " + action);
            }
            check(messages.isString("help.entries.admin") && messages.getString("help.entries.terms").contains("conflicts"), "help");
            for (String key : Arrays.asList("reset", "reset-failed", "help.entries.reset", "help.entries.doctor",
                    "help.entries.benchmark", "help.entries.terms-export", "terms.exported", "terms.export-failed",
                    "benchmark.result", "doctor.sample", "scenes.header", "scenes.row", "scenes.empty", "scenes.other")) {
                check(messages.isString(key), "missing " + key + " in " + code);
            }
            for (String scene : FeatureCommandRouter.CONTEXTS) check(messages.isString("scenes." + scene), scene);
        }
        YamlConfiguration descriptor = new YamlConfiguration();
        try (Reader reader = Files.newBufferedReader(resources.resolve("plugin.yml"), StandardCharsets.UTF_8)) {
            descriptor.load(reader);
        }
        for (String permission : Arrays.asList("doctor", "benchmark", "terms.export")) {
            check("op".equals(descriptor.getString("permissions.cpi18n." + permission + ".default")), "permission " + permission);
        }
    }

    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
}
