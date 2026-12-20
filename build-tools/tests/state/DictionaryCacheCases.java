package cn.comicalpixel.cpi18n.translate;

import cn.comicalpixel.cpi18n.Cpi18n;
import cn.comicalpixel.cpi18n.lang.DictionaryFile;
import net.bai.cpi18n.FeatureManager;
import net.bai.cpi18n.translate.GameTemplates;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import java.io.Reader;
import java.io.StringReader;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.logging.Logger;

/** Run against an isolated data directory and the Bukkit API, without enabling a plugin. */
public final class DictionaryCacheCases {
    static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
    public static void main(String[] args) throws Exception {
        Path root = Paths.get(args[0]), resources = Paths.get(args[1]);
        Files.createDirectories(root);
        reloadFailure(root.resolve("failed-handoff"), resources);
        remoteScenes(root.resolve("remote-scenes"), resources);
        moduleTranslationCases(root, resources);
        prisonProfile(root.resolve("prison-profile"), resources);
        int bundledCount;
        try (Reader reader = Files.newBufferedReader(resources.resolve("dictionary/terms.yml"), StandardCharsets.UTF_8)) {
            bundledCount = DictionaryFile.readTerms(reader).getKeys(false).size();
        }
        check(bundledCount >= 1104, "bundled glossary missing legacy entries");
        Path cache = root.resolve("temp.yml");
        String[] samples = {"Hello world", "Hello world.", ".start", "A..B", "v1.8.8", "...", "yes"};
        Map<String,String> expected = new LinkedHashMap<>();
        StringBuilder legacy = new StringBuilder();
        for (String locale : Arrays.asList("zh_cn", "zh_tw")) {
            legacy.append(locale).append(":\n");
            for (String sample : samples) {
                String value = locale + "-" + sample;
                expected.put(TranslationCacheFile.key(locale, sample), value);
                legacy.append("  '").append(sample).append("': '").append(value).append("'\n");
            }
            legacy.append("  ' ': invalid\n");
        }
        Files.write(cache, legacy.toString().getBytes(StandardCharsets.UTF_8));
        TranslationCacheFile.Snapshot loaded = TranslationCacheFile.read(cache, 100);
        check(loaded.invalid == 2 && expected.equals(loaded.entries) && loaded.fingerprints.isEmpty(), "legacy literal keys");
        TranslationCacheFile.write(cache, loaded.entries);
        check(expected.equals(TranslationCacheFile.read(cache,100).entries), "second read after flush");
        String first = loaded.entries.keySet().iterator().next();
        String fingerprint = TranslationCacheFile.fingerprint("ab", "c");
        check(!fingerprint.equals(TranslationCacheFile.fingerprint("a", "bc")), "ambiguous fingerprint fields");
        loaded.fingerprints.put(first, fingerprint);
        loaded.writtenAt.put(first, 1234L);
        TranslationCacheFile.write(cache, loaded);
        TranslationCacheFile.Snapshot roundTrip = TranslationCacheFile.read(cache, 100);
        check(expected.equals(roundTrip.entries) && loaded.writtenAt.equals(roundTrip.writtenAt)
                && loaded.fingerprints.equals(roundTrip.fingerprints), "mixed timestamp/fingerprint rows");
        byte[] broken = "bad: [\n".getBytes(StandardCharsets.UTF_8);
        Files.write(cache,broken);
        try {
            TranslationCacheFile.read(cache,100);
            throw new AssertionError("corrupt cache accepted");
        } catch (org.yaml.snakeyaml.error.YAMLException expectedFailure) {
            check(Arrays.equals(broken,Files.readAllBytes(cache)), "corrupt cache overwritten");
        }
        String collapsed = "'true': {en: true, zh_cn: 在}\n'false': {en: false, zh_cn: 关闭}\npaper: {en: Paper, zh_cn: Paper}\n";
        YamlConfiguration fixed = DictionaryFile.readTerms(new StringReader(collapsed));
        for (String code : Arrays.asList("true","false","on","off","yes","no")) {
            Object en = fixed.getConfigurationSection(code).get("en");
            check(en instanceof String && code.equalsIgnoreCase((String)en), "collapsed " + code);
        }
        check("是".equals(fixed.getConfigurationSection("true").get("zh_cn")), "merged true");
        check("否".equals(fixed.getConfigurationSection("false").get("zh_cn")), "merged false");
        check("纸".equals(fixed.getConfigurationSection("paper").get("zh_cn")), "overwritten paper");
        String edited = collapsed.replace("在", "自定").replace("关闭","本地");
        fixed = DictionaryFile.readTerms(new StringReader(edited));
        check("自定".equals(fixed.getConfigurationSection("true").get("zh_cn")) &&
                "本地".equals(fixed.getConfigurationSection("false").get("zh_cn")), "user values");

        Path base = root.resolve("dictionary/terms.yml");
        Files.createDirectories(base.getParent());
        // An unquoted 1.3.5 dictionary on top of the current bundled glossary.
        byte[] old = ("# group comment\ntrue: {en: True, zh_cn: 是}\nyes: {en: Yes, zh_cn: 自定}\n" +
                "on: {en: On, zh_cn: 开启}\non: {en: On, zh_cn: 在}\npaper: {en: Paper, zh_cn: 纸}\n" +
                "paper: {en: Paper, zh_cn: Paper}\n" +
                "debuff: {en: Debuff, zh_cn: Debuff}\nkills: {en: Kills, zh_cn: 累计击杀}\n").getBytes(StandardCharsets.UTF_8);
        Files.write(base, old);
        YamlConfiguration config = new YamlConfiguration();
        Cpi18n plugin = plugin(root, resources, config);
        FeatureManager fm = new FeatureManager(plugin);
        java.util.UUID user = java.util.UUID.randomUUID();
        check(fm.setLanguageLock(user, "zh_tw"), "write lock");
        FeatureManager filtered = new FeatureManager(plugin, code -> !code.equals("zh_tw"));
        check(!filtered.isLanguageLocked(user), "disabled language blocked manual selection");
        check("zh_tw".equals(new FeatureManager(plugin).getLockedLanguage(user)), "stored lock lost");
        Path lockFile = root.resolve("language-locks.yml");
        Files.write(lockFile, broken);
        fm.reloadLocks();
        check(fm.isLanguageLocked(user) && !fm.clearLanguageLock(user), "invalid lock file silently replaced");
        check(Arrays.equals(broken, Files.readAllBytes(lockFile)), "lock file was overwritten");
        check(fm.writeProtectedWords(Arrays.asList("NoDebuff")), "write protected names");
        Path protectedFile = root.resolve("dictionary/protected-words.yml");
        Files.write(protectedFile, broken);
        check(fm.readProtectedWords().contains("NoDebuff") && !fm.writeProtectedWords(Arrays.asList("New")), "bad protection file not retained");
        check(Arrays.equals(broken, Files.readAllBytes(protectedFile)), "protection file was overwritten");
        Map<String,String> terms = fm.readTerms();
        check(terms.size() == bundledCount && "自定".equals(terms.get("yes")) &&
                "开启".equals(terms.get("on")) && "纸".equals(terms.get("paper")), "effective legacy dictionary");
        check("减益效果".equals(terms.get("debuff")) && "累计击杀".equals(terms.get("kills")), "selective 1.3.6 migration");
        check(fm.addTerm("A..B", "术语") && fm.addTerm("on", "已启用"), "write additive glossary");
        check(Arrays.equals(old, Files.readAllBytes(base)), "main glossary comments changed");
        Path delta = base.resolveSibling("terms.custom.yml");
        byte[] previous = Files.readAllBytes(delta);
        check(!fm.addTerm(" ","bad") && Arrays.equals(previous,Files.readAllBytes(delta)), "invalid edit touched disk");
        fm = new FeatureManager(plugin);
        check(fm.readTerms().size() == bundledCount + 1 && "术语".equals(fm.readTerms().get("A..B")), "reloaded dotted term");
        DictionaryTranslator dict = new DictionaryTranslator(fm.loadEffectiveTerms(), DictionaryFile.empty());
        check("已启用".equals(dict.translate("On","en_us","zh_cn")), "custom translation priority");
        check(fm.addTerm("ON", "已开") && fm.addTerm("天坑二区", "Pit 2"), "write reverse and duplicate terms");
        fm = new FeatureManager(plugin);
        check(fm.readTerms().size() == bundledCount + 2, "case-insensitive update added a duplicate");
        dict = new DictionaryTranslator(fm.loadEffectiveTerms(), DictionaryFile.empty());
        check("已开".equals(dict.translate("On","en_us","zh_cn")), "reloaded case override");
        check("累计击杀".equals(dict.translate("Kills","en_us","zh_cn")), "reloaded base override");
        check("Pit 2".equals(dict.translate("天坑二区","zh_cn","en_us")), "reloaded reverse term");
        check("天坑二区".equals(dict.translate("Pit 2","en_us","zh_cn")), "reloaded numbered term");
        Files.write(delta, ("entries:\n  Shop: 交易所\n  Pit: {en: The Pit, zh_cn: 天坑, zh_tw: 天坑戰場}\n").getBytes(StandardCharsets.UTF_8));
        dict = new DictionaryTranslator(fm.loadEffectiveTerms(), DictionaryFile.empty());
        check("交易所".equals(dict.translate("Shop","en_us","zh_cn")), "scalar override");
        check("天坑戰場".equals(dict.translate("Pit","en_us","zh_tw")), "traditional override");
        check("天坑戰場".equals(dict.translate("天坑","zh_cn","zh_tw")), "manual traditional alias");
        check("The Pit".equals(dict.translate("天坑戰場","zh_tw","en_us")), "reverse traditional alias");
        net.bai.cpi18n.translate.CustomTerms.Entry saved = fm.saveTerm("PIT", "天坑大战");
        check(saved != null && "The Pit".equals(saved.english) && "天坑戰場".equals(saved.traditional), "manual fields lost");
        dict.applyTerm(saved);
        check("天坑大战".equals(dict.translate("pit", "en_us", "zh_cn")), "live update on top of a disk term");
        check(!"The Pit".equals(dict.translate("天坑", "zh_cn", "en_us")), "stale reverse term");
        check(fm.writeTerms(Collections.singletonMap("on", "替换")) &&
                fm.readTerms().equals(Collections.singletonMap("on","替换")), "replace semantics");
        check(Arrays.equals(old, Files.readAllBytes(base)), "replace touched main dictionary");
        check(fm.removeTerm("ON") && fm.readCustomTerms().isEmpty() && fm.readTerms().isEmpty(), "last row / replace-base");
        customCases(fm, delta);
        check(Arrays.equals(old, Files.readAllBytes(base)), "custom edits touched the base");
        moduleCases(root.resolve("modules-test"), resources, bundledCount);
        System.out.println("PASS cache punctuation / YAML migration / custom edits / optional dictionary layers");
    }

    private static void reloadFailure(Path root, Path resources) throws Exception {
        Files.createDirectories(root);
        Path cache = root.resolve("temp.yml");
        Cpi18n plugin = plugin(root, resources, new YamlConfiguration());
        Translator local = (text, from, to) -> "旧服务正常";
        TranslationService old = new TranslationService(plugin, local, null, "en_us", 1000, true);
        TranslationService candidate = new TranslationService(plugin, local, null, "en_us", 1000, true, false);
        boolean[] cancelled = {false};
        Class<?> type = org.bukkit.scheduler.BukkitTask.class;
        java.lang.reflect.Field timer = TranslationService.class.getDeclaredField("persistTask");
        timer.setAccessible(true);
        timer.set(old, Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (p,m,a) -> {
            if (!"cancel".equals(m.getName())) throw new AssertionError(m.getName());
            cancelled[0] = true;
            return null;
        }));
        byte[] broken = "zh_cn: [".getBytes(StandardCharsets.UTF_8);
        Files.write(cache, broken);
        try {
            try {
                old.transferCacheTo(candidate);
                throw new AssertionError("invalid cache committed a reload");
            } catch (IllegalStateException expected) {
                check(!cancelled[0] && "旧服务正常".equals(old.translate("unexplored mountains", "zh_cn")),
                        "failed import retired the old service or cancelled its timer");
            } finally {
                candidate.discard();
            }
            check(Arrays.equals(broken, Files.readAllBytes(cache)), "candidate rewrote broken cache");
            Files.write(cache, new byte[0]);
            TranslationService next = new TranslationService(plugin, local, null, "en_us", 1000, true, false);
            try {
                old.transferCacheTo(next);
                check(cancelled[0] && "旧服务正常".equals(next.translate("unexplored mountains", "zh_cn")),
                        "retry did not commit the handoff");
            } finally { next.shutdown(); }
        } finally { old.shutdown(); }
    }

    private static void remoteScenes(Path root, Path resources) throws Exception {
        Files.createDirectories(root);
        YamlConfiguration config = new YamlConfiguration();
        Cpi18n plugin = plugin(root, resources, config);
        RemoteTranslator remote = new RemoteTranslator("fixture://unused", "fixture", "", 1500, 128, null);
        String path = "translation.remote.apply-to", text = "unexplored mountains", locale = "zh_cn";
        for (int mode = 0; mode < 3; mode++) {
            if (mode == 1) config.set(path, Arrays.asList(" GUI ", "item", "Holo", "scoreboard", "tab", "bossbar"));
            if (mode == 2) config.set(path, Collections.emptyList());
            TranslationService service = new TranslationService(plugin, null, remote, "en_us", 1000, true, false);
            try {
                for (String scene : Arrays.asList("chat", "actionbar", "title", "subtitle"))
                    check(Boolean.toString(mode == 0).equals(service.preview(text, locale, scene).get("remote")), scene);
                for (String scene : Arrays.asList("window", "inventory", "item-name", "item-lore"))
                    check(Boolean.toString(mode != 2).equals(service.preview(text, locale, scene).get("remote")), scene);
                for (String scene : Arrays.asList("scoreboard", "entity", "tab", "bossbar"))
                    check(Boolean.toString(mode == 1).equals(service.preview(text, locale, scene).get("remote")), scene);
                check(service.stats().get("requests") == 0 && service.stats().get("remote") == 0, "trace side effects");
                if (mode == 2) {
                    check("false".equals(service.preview(text, locale).get("remote")), "empty list enabled remote");
                    try (TranslationService.Scope ignored = service.scope(null, "item-lore")) {
                        check(service.warmAsync(text, locale, true, job -> { throw new AssertionError("disabled scene queued"); })
                                .isDone(), "trace disagrees with queue admission");
                    }
                }
            } finally { service.discard(); }
        }
    }

    static Cpi18n plugin(Path root, Path resources, YamlConfiguration config) {
        PlayerNames players = new PlayerNames();
        return (Cpi18n) Proxy.newProxyInstance(Cpi18n.class.getClassLoader(), new Class<?>[]{Cpi18n.class}, (p,m,a)-> {
            switch (m.getName()) {
                case "getConfig": return config;
                case "getPlayerNames": return players;
                case "isDebugEnabled": return false;
                case "getDataFolder": return root.toFile();
                case "getResource":
                    String name = (String) a[0];
                    check(name.matches("dictionary/(terms|modules/(prison|bedwars|skywars|economy|pvp|enchantments))\\.yml"),
                            "unexpected resource path: " + name);
                    return Files.newInputStream(resources.resolve(name)); // src/main/resources is not on the test classpath
                case "getLogger": return Logger.getLogger("dictionary-test");
                default: throw new AssertionError("unexpected API " + m.getName());
            }
        });
    }

    private static void customCases(FeatureManager fm, Path delta) throws Exception {
        String manual = "entries:\n  on: 启用\n  off: 停用\n  yes: {en: Yes, zh_cn: 确认, zh_tw: 確認}\n" +
                "  no: 否决\n  true: 正确\n  false: 错误\n  Switch: on\n  'A..B': 点号\n" +
                "  '  Blue   Sky ': 旧译\n  'BLUE SKY': 蓝天\n  天坑二区: 'Pit  2'\n";
        Files.write(delta, manual.getBytes(StandardCharsets.UTF_8));
        Map<String,String> custom = fm.readCustomTerms();
        check(custom.size() == 10 && !custom.containsKey("kills") && "天坑二区".equals(custom.get("Pit 2")),
                "custom-only snapshot / reversed scalar / normalized variants");
        check("启用".equals(custom.get("on")) && "确认".equals(custom.get("yes")) && "正确".equals(custom.get("true"))
                && "停用".equals(custom.get("off")) && "否决".equals(custom.get("no")) && "错误".equals(custom.get("false"))
                && "on".equals(custom.get("Switch")), "YAML 1.1 spellings collapsed");
        DictionaryTranslator dict = new DictionaryTranslator(fm.loadEffectiveTerms(), DictionaryFile.empty());
        check("Yes".equals(dict.translate("確認", "zh_tw", "en_us")), "manual boolean English value");
        check("蓝天".equals(dict.translate("Blue Sky", "en_us", "zh_cn")), "last normalized spelling");
        check(!fm.removeTerm(null) && !fm.removeTerm("  ") && !fm.removeTerm("kills") && !fm.removeTerm("a.b")
                && Arrays.equals(manual.getBytes(StandardCharsets.UTF_8), Files.readAllBytes(delta)), "miss rewrote overlay");
        check(fm.removeTerm("  bLuE\t sKy ") && !fm.removeTerm("blue sky"), "remove all spellings of one term");
        check(fm.removeTerm("a..b") && fm.removeTerm("pit  2") && fm.readCustomTerms().size() == 7, "literal / reverse deletion");
        check(fm.addTerm("天坑三区", "  Pit   3 ") && "天坑三区".equals(fm.readCustomTerms().get("Pit 3"))
                && fm.removeTerm("天坑三区"), "delete by original reverse source");
        check(fm.addTerm("  A..B   Plaza ", "广场") && fm.addTerm("a..b plaza", "新广场")
                && fm.readCustomTerms().size() == 8 && "新广场".equals(fm.readCustomTerms().get("a..b plaza")),
                "normalized save on top of handwritten rows");
        check(fm.addTerm("Another", "新广场") && !fm.removeTerm("新广场"), "ambiguous reverse deletion");
        check("确认".equals(fm.readCustomTerms().get("yes")) && "启用".equals(fm.readCustomTerms().get("on"))
                && "on".equals(fm.readCustomTerms().get("Switch")), "boolean spellings lost on rewrite");
        dict = new DictionaryTranslator(fm.loadEffectiveTerms(), DictionaryFile.empty());
        check("確認".equals(dict.translate("Yes", "en_us", "zh_tw")), "traditional alias lost on rewrite");
        check(!new String(Files.readAllBytes(delta), StandardCharsets.UTF_8).contains("_custom"), "private flag on disk");

        for (String bad : Arrays.asList("entries: [", "wrong: {}", "entries: []", "entries: {on: null}",
                "entries: {on: 开, broken: {en: Bad}}", "entries: {on: 开, broken: [x]}",
                "entries: {on: 开, on: 重复}", "entries: {on: 开}\nreplace-base: maybe")) {
            byte[] original = bad.getBytes(StandardCharsets.UTF_8);
            Files.write(delta, original);
            check(fm.readCustomTerms().isEmpty() && !fm.removeTerm("on") && !fm.addTerm("new", "新")
                    && !fm.writeTerms(Collections.singletonMap("new", "新")) && Arrays.equals(original, Files.readAllBytes(delta)),
                    "invalid overlay accepted or overwritten: " + bad);
        }
    }

    private static void moduleTranslationCases(Path root, Path resources) throws Exception {
        List<Path> files = new ArrayList<>();
        try (DirectoryStream<Path> modules = Files.newDirectoryStream(resources.resolve("dictionary/modules"), "*.yml")) {
            for (Path file : modules) if (Files.isRegularFile(file)) files.add(file);
        }
        check(!files.isEmpty(), "no dictionary module resources found");
        Collections.sort(files);
        YamlConfiguration conversions;
        try (Reader reader = Files.newBufferedReader(resources.resolve("dictionary/zh_tw.yml"), StandardCharsets.UTF_8)) {
            conversions = DictionaryFile.read(reader);
        }

        List<String> failures = new ArrayList<>();
        int rows = 0;
        for (Path file : files) {
            String name = file.getFileName().toString();
            String id = name.substring(0, name.length() - ".yml".length());
            // Read expectations directly from the resource, never from the merged glossary under test.
            YamlConfiguration expected;
            try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                expected = DictionaryFile.read(reader);
            }
            check(!expected.getKeys(false).isEmpty(), "empty module: " + name);

            // One fresh data folder and service per module: no sibling overrides, edits or cached translations.
            Path data = Files.createTempDirectory(root, "module-" + id + "-");
            YamlConfiguration config = new YamlConfiguration();
            config.set("translation.dictionary.modules", Collections.singletonList(id));
            Cpi18n plugin = plugin(data, resources, config);
            DictionaryTranslator dict = new DictionaryTranslator(new FeatureManager(plugin).loadEffectiveTerms(), conversions);
            TranslationService service = new TranslationService(plugin, dict, null, "en_us", 1000, true);
            try {
                for (String key : expected.getKeys(false)) {
                    ConfigurationSection row = expected.getConfigurationSection(key);
                    check(row != null && row.isString("en") && !row.getString("en").trim().isEmpty(), name + ": missing en for " + key);
                    rows++;
                    // Alias keys such as "rankup" must work as well as their English label "Rank Up".
                    Set<String> inputs = new LinkedHashSet<>(Arrays.asList(key, row.getString("en")));
                    for (String locale : Arrays.asList("zh_cn", "zh_tw")) {
                        String want = row.getString(locale);
                        check(row.isString(locale) && !want.trim().isEmpty(), name + ": missing " + locale + " for " + key);
                        for (String input : inputs) {
                            String actual = service.translate(input, locale, false);
                            if (!want.equals(actual)) failures.add(name + " [" + key + "] '" + input + "' -> " + locale
                                    + ": expected '" + want + "', got '" + actual + "'");
                        }
                    }
                }
            } finally {
                service.shutdown();
            }
        }
        check(failures.isEmpty(), "module translation mismatches (" + failures.size() + "):\n" + String.join("\n", failures));
        System.out.println("PASS TranslationService en_us -> zh_cn / zh_tw: " + files.size() + " modules, " + rows + " rows");
    }

    private static void prisonProfile(Path root, Path resources) throws Exception {
        Files.createDirectories(root);
        YamlConfiguration config = new YamlConfiguration();
        try (Reader reader = Files.newBufferedReader(resources.resolve("config.yml"), StandardCharsets.UTF_8)) {
            config.load(reader);
        }
        config.set("translation.server-profile", "prison");
        FeatureManager fm = new FeatureManager(plugin(root, resources, config));
        DictionaryTranslator local = new DictionaryTranslator(fm.loadEffectiveTerms(), DictionaryFile.empty());
        check("出售全部矿物".equals(local.translate("Sell All", "en_us", "zh_cn")), "profile lost specialist priority");
        config.set("translation.dictionary.modules", Collections.singletonList("economy"));
        check("全部出售".equals(fm.readTerms().get("sell all")), "explicit module did not override preset");
        try (Reader reader = Files.newBufferedReader(root.resolve("dictionary/modules/prison.yml"), StandardCharsets.UTF_8)) {
            DictionaryTranslator raw = new DictionaryTranslator(DictionaryFile.readTerms(reader), DictionaryFile.empty());
            check("雷射".equals(raw.translate("Laser", "en_us", "zh_tw"))
                    && "Laser".equals(raw.translate("雷射", "zh_cn", "en_us")), "standalone regional alias");
        }
        GameTemplates templates = new GameTemplates(config.getMapList("translation.templates"));
        PlayerNames players = new PlayerNames();
        for (String[] row : new String[][]{
                {"Mine A resets in 2m 5s!", "矿区A将在2分5秒后重置!"},
                {"You have successfully ranked up to B!", "你已晋级至B!"},
                {"You need $2.5M more to rank-up", "你还差$2.5M才能晋级"},
                {"[AutoSell] You sold 123 blocks for $4,500", "[自动出售] 你出售了123个方块，获得$4,500"},
                {"Your backpack is full!", "你的矿物背包已满!"},
                {"You upgraded Token Finder to level 5 for 1,500 tokens", "你花费1,500代币将代币搜寻升至5级"}
        }) {
            TextProtection input = TextProtection.prepare(row[0], players, local, "zh_cn");
            String translated = input.restore(templates.render(input.text, "zh_cn"), row[0]);
            check(row[1].equals(translated), row[0] + " -> " + input.text + " -> " + translated);
        }
    }

    private static void moduleCases(Path root, Path resources, int bundledCount) throws Exception {
        Path base = root.resolve("dictionary/terms.yml");
        Path modules = base.resolveSibling("modules"), delta = base.resolveSibling("terms.custom.yml");
        Files.createDirectories(base.getParent());
        byte[] bundled = Files.readAllBytes(resources.resolve("dictionary/terms.yml"));
        Files.write(base, bundled);
        YamlConfiguration config = new YamlConfiguration();
        FeatureManager fm = new FeatureManager(plugin(root, resources, config));
        String setting = "translation.dictionary.modules";
        check(fm.readTerms().size() == bundledCount && !Files.exists(modules), "modules must be opt-in");
        check(!fm.removeTerm("rank") && !Files.exists(delta), "stock deletion created a file");
        config.set(setting, Arrays.asList("../escape", "..\\outside", "C:/pvp", "missing", "pvp.yml", " PRISON "));
        check(fm.readCustomTerms().isEmpty() && !Files.exists(modules), "browsing delta loaded modules");
        YamlConfiguration merged = fm.loadEffectiveTerms();
        check("转生".equals(merged.getConfigurationSection("prestige").getString("zh_cn"))
                && merged.getConfigurationSection("rank").getBoolean("_custom")
                && !merged.getConfigurationSection("welcome").getBoolean("_custom"), "stock masked prison or was marked custom");
        check(!Files.exists(modules.resolve("pvp.yml")) && !Files.exists(base.resolveSibling("escape.yml"))
                && !Files.exists(base.resolveSibling("outside.yml")), "unsafe or disabled module extracted");
        check(Arrays.equals(bundled, Files.readAllBytes(base)), "stock rewritten on extraction");

        List<String> all = Arrays.asList("prison", "bedwars", "skywars", "economy", "pvp", "enchantments");
        config.set(setting, all);
        merged = fm.loadEffectiveTerms();
        for (String id : all) {
            Path file = modules.resolve(id + ".yml");
            check(Arrays.equals(Files.readAllBytes(resources.resolve("dictionary/modules/" + id + ".yml")),
                    Files.readAllBytes(file)), "resource not released: " + id);
        }
        DictionaryTranslator dict = new DictionaryTranslator(merged, DictionaryFile.empty());
        check("起床战争".equals(dict.translate("BedWars", "en_us", "zh_cn")), "bedwars module");
        check("灵魂之井".equals(dict.translate("Soul Well", "en_us", "zh_cn")), "skywars module");
        check("拍賣場".equals(dict.translate("Auction House", "en_us", "zh_tw")), "economy manual traditional");
        check("战斗标记".equals(dict.translate("Combat Tag", "en_us", "zh_cn")), "pvp module");
        check("修補".equals(dict.translate("经验修补", "zh_cn", "zh_tw"))
                && "Mending".equals(dict.translate("修補", "zh_tw", "en_us")), "enchantment aliases");
        check("全部出售".equals(dict.translate("Sell All", "en_us", "zh_cn"))
                && "装备编辑器".equals(dict.translate("Kit Editor", "en_us", "zh_cn")), "module order");
        config.set(setting, Arrays.asList("economy", "prison"));
        check("出售全部矿物".equals(fm.readTerms().get("sell all")), "reversed order / unchanged main file");

        Path prison = modules.resolve("prison.yml");
        byte[] edited = ("# operator file\nrank: {en: Mine Rank, zh_cn: 矿阶, zh_tw: 礦階}\n" +
                "prestige: 转生\nMine.Pass: 矿区通行证\n").getBytes(StandardCharsets.UTF_8);
        Files.write(prison, edited);
        Files.write(base, "rank: {en: Rank, zh_cn: 称号}\nprestige: 威望\n".getBytes(StandardCharsets.UTF_8));
        dict = new DictionaryTranslator(fm.loadEffectiveTerms(), DictionaryFile.empty());
        check("矿阶".equals(dict.translate("Rank", "en_us", "zh_cn")) && "转生".equals(dict.translate("Prestige", "en_us", "zh_cn")),
                "previous-zh_cn or stock scalar masked module");
        check("Mine Rank".equals(dict.translate("礦階", "zh_tw", "en_us")), "operator module en/zh_tw");
        byte[] mainEdit = "rank: {en: Server Rank, zh_cn: 服主等级, zh_tw: 服主階級}\n".getBytes(StandardCharsets.UTF_8);
        Files.write(base, mainEdit);
        check("服主等级".equals(fm.readTerms().get("rank")) && fm.readCustomTerms().isEmpty(), "disk edit priority");
        check(fm.addTerm("RANK", "指令等级") && fm.addTerm("Hello", "转生") && fm.readCustomTerms().size() == 2, "delta snapshot");
        dict = new DictionaryTranslator(fm.loadEffectiveTerms(), DictionaryFile.empty());
        check("指令等级".equals(dict.translate("Rank", "en_us", "zh_cn")) && "Hello".equals(dict.translate("转生", "zh_cn", "en_us")),
                "delta must win in both directions, regardless of stock key order");
        check(fm.removeTerm("rank") && fm.removeTerm("hello") && !fm.removeTerm("Mine.Pass"), "delta-only removal");
        dict = new DictionaryTranslator(fm.loadEffectiveTerms(), DictionaryFile.empty());
        check("服主階級".equals(dict.translate("Rank", "en_us", "zh_tw")) && "prestige".equals(dict.translate("转生", "zh_cn", "en_us")),
                "delete did not expose previous layers");
        Files.write(modules.resolve("economy.yml"), "broken: [".getBytes(StandardCharsets.UTF_8));
        check("矿区通行证".equals(fm.readTerms().get("Mine.Pass")), "bad optional module disabled good ones");
        config.set(setting, Collections.emptyList());
        Map<String,String> disabled = fm.readTerms();
        check(!disabled.containsKey("Mine.Pass") && "威望".equals(disabled.get("prestige")), "disabled module still active");
        check(Arrays.equals(mainEdit, Files.readAllBytes(base)) && Arrays.equals(edited, Files.readAllBytes(prison)),
                "a released operator file was overwritten");
        config.set("translation.dictionary.file", "custom/local.yaml");
        config.set(setting, Collections.singletonList("prison"));
        Path local = root.resolve("custom/local.yaml");
        Files.createDirectories(local.getParent());
        Files.write(local, bundled);
        check("矿阶".equals(fm.readTerms().get("rank")) && fm.addTerm("Mine.Pass", "临时通行证")
                && Files.isRegularFile(local.resolveSibling("local.custom.yml")) && Arrays.equals(bundled, Files.readAllBytes(local)),
                "custom main path changed bundled baseline or overlay location");
        config.set("translation.dictionary.file", "../escape.yml");
        check(!fm.addTerm("bad", "错误") && !Files.exists(root.resolveSibling("escape.custom.yml")), "overlay path escape");
    }
}
