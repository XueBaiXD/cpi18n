package net.bai.cpi18n;

import cn.comicalpixel.cpi18n.Cpi18n;
import cn.comicalpixel.cpi18n.lang.DictionaryFile;
import cn.comicalpixel.cpi18n.translate.TranslationCacheFile;
import cn.comicalpixel.cpi18n.translate.TranslationService;
import cn.comicalpixel.cpi18n.translate.TextComponents;
import net.bai.cpi18n.translate.CustomTerms;
import net.bai.cpi18n.translate.ServerProfile;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.Tag;

import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * cpi18n 独立功能 API：语言锁定、客户端语言映射、术语/保护词文件、缓存维护及状态检查。
 * 该类不依赖旧入口类，旧类或第三方插件可直接构造并调用公开 API。
 */
public final class FeatureManager {
    private final Plugin plugin;
    private final File dataFolder;
    private final File lockFile;
    private final File protectedFile;
    private volatile Map<UUID, String> locks = Collections.emptyMap();
    private volatile Set<String> lastProtected = Collections.emptySet();

    private final java.util.function.Predicate<String> localeEnabled;

    public FeatureManager(Plugin plugin) {
        this(plugin, code -> true);
    }

    public FeatureManager(Plugin plugin, java.util.function.Predicate<String> localeEnabled) {
        this.localeEnabled = localeEnabled;
        if (plugin == null) throw new IllegalArgumentException("plugin cannot be null");
        this.plugin = plugin;
        this.dataFolder = plugin.getDataFolder();
        this.lockFile = new File(dataFolder, "language-locks.yml");
        this.protectedFile = new File(dataFolder, "dictionary/protected-words.yml");
        reloadLocks();
    }

    public Plugin getPlugin() { return plugin; }

    public String getLockedLanguage(UUID player) {
        if (player == null) return null;
        String code = locks.get(player);
        // A disabled/missing pack is not an effective lock. Retain the stored selection for later.
        return code != null && localeEnabled.test(code) ? code : null;
    }

    public Map<UUID, String> getLockedLanguages() {
        return locks;
    }

    /** Prepare both editable safety lists without changing the ones seen by live players. */
    public synchronized SafetyLists stageSafetyLists(boolean reloadLocks) throws IOException {
        YamlConfiguration lockConfig = reloadLocks ? readEditable(lockFile) : null;
        YamlConfiguration words = readEditable(protectedFile);
        if ((reloadLocks && lockConfig == null) || words == null) throw new IOException("语言锁定或保护词文件无效");
        if (reloadLocks && lockConfig.isConfigurationSection("players")) {
            ConfigurationSection section = lockConfig.getConfigurationSection("players");
            for (String key : section.getKeys(false)) {
                if (!UUID.fromString(key).toString().equalsIgnoreCase(key) || !section.isString(key)
                        || !section.getString(key).matches("[a-zA-Z0-9_-]{1,64}")) {
                    throw new IOException("语言锁定记录无效");
                }
            }
        }
        if (words.isList("words")) {
            for (Object word : words.getList("words")) {
                if (!(word instanceof String) || ((String) word).trim().isEmpty()) {
                    throw new IOException("保护词无效");
                }
            }
        }
        return new SafetyLists(reloadLocks ? lockSnapshot(lockConfig) : null, words.getStringList("words"));
    }

    public final class SafetyLists {
        private final Map<UUID, String> stagedLocks;
        public final Set<String> protectedWords;

        private SafetyLists(Map<UUID, String> stagedLocks, List<String> words) {
            this.stagedLocks = stagedLocks;
            this.protectedWords = Collections.unmodifiableSet(new LinkedHashSet<>(words));
        }

        public void apply() {
            if (stagedLocks != null) locks = stagedLocks;
            lastProtected = protectedWords;
        }
    }

    public synchronized void reloadLocks() {
        YamlConfiguration yaml = readEditable(lockFile);
        if (yaml != null) locks = lockSnapshot(yaml);
    }

    private Map<UUID, String> lockSnapshot(YamlConfiguration yaml) {
        Map<UUID, String> result = new LinkedHashMap<UUID, String>();
        ConfigurationSection section = yaml.getConfigurationSection("players");
        if (section == null) return Collections.unmodifiableMap(result);
        for (String key : section.getKeys(false)) {
            try {
                String locale = normalizeLocale(section.getString(key));
                UUID uuid = UUID.fromString(key);
                if (locale != null) result.put(uuid, locale);
            } catch (IllegalArgumentException ignored) { }
        }
        return Collections.unmodifiableMap(result);
    }

    public synchronized boolean setLanguageLock(UUID player, String locale) {
        if (player == null || normalizeLocale(locale) == null) return false;
        YamlConfiguration yaml = readEditable(lockFile);
        if (yaml == null) return false;
        yaml.set("players." + player.toString(), normalizeLocale(locale));
        return saveLocks(yaml);
    }

    public boolean isLanguageLocked(UUID player) {
        return getLockedLanguage(player) != null;
    }

    public synchronized boolean clearLanguageLock(UUID player) {
        if (player == null) return false;
        YamlConfiguration yaml = readEditable(lockFile);
        if (yaml == null) return false;
        yaml.set("players." + player.toString(), null);
        return saveLocks(yaml);
    }

    private boolean saveLocks(YamlConfiguration yaml) {
        if (!saveYaml(yaml, lockFile)) return false;
        locks = lockSnapshot(yaml);
        return true;
    }

    /** Minecraft 客户端语言到插件语言包代码的规范化映射。 */
    public static String mapClientLanguage(String clientLanguage) {
        if (clientLanguage == null || clientLanguage.trim().isEmpty()) return null;
        String value = clientLanguage.trim().toLowerCase(Locale.ROOT).replace('-', '_');
        if (value.equals("zh_cn") || value.equals("zh_sg") || value.equals("zh_hans") || value.startsWith("zh_hans_")) return "zh_cn";
        if (value.equals("zh_tw") || value.equals("zh_hk") || value.equals("zh_hant") || value.startsWith("zh_hant_")) return "zh_tw";
        if (value.equals("en_gb") || value.equals("en_au") || value.equals("en_ca")) return "en_us";
        return value;
    }

    public static String normalizeLocale(String locale) {
        if (locale == null) return null;
        String value = locale.trim().toLowerCase(Locale.ROOT).replace('-', '_');
        return value.isEmpty() ? null : value;
    }

    public Map<String, String> readTerms() {
        Map<String, String> result = new LinkedHashMap<>();
        try {
            YamlConfiguration source = loadEffectiveTerms();
            for (String key : source.getKeys(false)) {
                ConfigurationSection entry = source.getConfigurationSection(key);
                if (entry != null && entry.getString("zh_cn") != null) result.put(key, entry.getString("zh_cn"));
            }
        } catch (Exception e) {
            plugin.getLogger().warning("读取术语表失败: " + e.getMessage());
        }
        return Collections.unmodifiableMap(result);
    }

    /** Only the editable layer, in English source -> simplified Chinese order, never stock/module terms. */
    public synchronized Map<String, String> readCustomTerms() {
        try {
            ConfigurationSection entries = readOverlay(overlayFile()).getConfigurationSection("entries");
            Map<String, CustomTerms.Entry> rows = new LinkedHashMap<>();
            mergeTerms(rows, entries);
            Map<String, String> result = new LinkedHashMap<>();
            for (CustomTerms.Entry row : rows.values()) result.put(row.source, row.simplified);
            return Collections.unmodifiableMap(result);
        } catch (Exception e) {
            plugin.getLogger().warning("读取增量词典失败: " + e.getMessage());
            return Collections.emptyMap();
        }
    }

    private static final String BASE_TERMS = "dictionary/terms.yml";
    private static final List<String> MODULES = Arrays.asList(
            "prison", "bedwars", "skywars", "economy", "pvp", "enchantments");

    private String termsPath() {
        String path = plugin.getConfig().getString("translation.dictionary.file", BASE_TERMS);
        return path == null || path.trim().isEmpty() ? BASE_TERMS : path.trim().replace('\\', '/');
    }

    private File dictionaryFile(String name) throws IOException {
        Path root = dataFolder.toPath().toAbsolutePath().normalize();
        if (name.startsWith("/") || name.contains(":") || name.endsWith("/") || Arrays.asList(name.split("/")).contains(".."))
            throw new IOException("词典路径必须位于插件数据目录内");
        Path file = root.resolve(name).normalize();
        if (file.equals(root) || !file.startsWith(root)) throw new IOException("词典路径无效");
        // Also check the nearest existing parent for symlinks/junctions before creating a new file.
        Path existing = file;
        while (!existing.equals(root) && Files.notExists(existing, LinkOption.NOFOLLOW_LINKS))
            existing = existing.getParent();
        if (!existing.equals(root) && !existing.toRealPath().startsWith(root.toRealPath()))
            throw new IOException("词典路径指向插件数据目录之外");
        return file.toFile();
    }

    private File overlayFile() throws IOException {
        return dictionaryFile(termsPath().replaceFirst("(?i)\\.ya?ml$", "") + ".custom.yml");
    }

    private static YamlConfiguration readOverlay(File file) throws IOException {
        if (Files.notExists(file.toPath())) {
            YamlConfiguration empty = DictionaryFile.empty();
            empty.createSection("entries");
            return empty;
        }
        try (Reader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
            return DictionaryFile.readOverlay(reader);
        }
    }

    private static YamlConfiguration readGlossary(File file) throws Exception {
        try (Reader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
            return DictionaryFile.readTerms(reader);
        }
    }

    private YamlConfiguration readModule(String id) throws Exception {
        String resource = "dictionary/modules/" + id + ".yml";
        File file = dictionaryFile(resource);
        Path target = file.toPath();
        if (Files.notExists(target)) {
            try (InputStream stream = plugin.getResource(resource)) {
                if (stream == null) throw new IOException("缺少内置资源 " + resource);
                Files.createDirectories(target.getParent());
                Path staged = Files.createTempFile(target.getParent(), "cpi18n-", ".tmp");
                try {
                    Files.copy(stream, staged, StandardCopyOption.REPLACE_EXISTING);
                    Files.move(staged, target); // Never replace an operator file, even on concurrent creation.
                } catch (FileAlreadyExistsException alreadyCreated) {
                    // Read the file that won the race.
                } finally {
                    Files.deleteIfExists(staged);
                }
            }
        }
        return ServerProfile.upgradeModule(plugin, id, readGlossary(file));
    }

    public boolean validModules() {
        for (String name : ServerProfile.modules(plugin.getConfig())) {
            String id = name.trim().toLowerCase(Locale.ROOT);
            if (!MODULES.contains(id)) return false;
            try {
                if (readModule(id).getKeys(false).isEmpty()) return false;
            } catch (Exception bad) {
                return false;
            }
        }
        return true;
    }

    private void mergeModules(Map<String, CustomTerms.Entry> overrides) {
        Set<String> enabled = new LinkedHashSet<>();
        for (String name : ServerProfile.modules(plugin.getConfig())) {
            String id = name.trim().toLowerCase(Locale.ROOT);
            if (!MODULES.contains(id)) {
                plugin.getLogger().warning("忽略未知词典模块: " + name);
                continue;
            }
            enabled.remove(id);
            enabled.add(id);
        }
        for (String id : enabled) {
            try {
                mergeTerms(overrides, readModule(id));
            } catch (Exception e) {
                plugin.getLogger().warning("忽略无法加载的词典模块 " + id + ": " + e.getMessage());
            }
        }
    }

    public YamlConfiguration loadEffectiveTerms() throws Exception {
        File base = dictionaryFile(termsPath());
        YamlConfiguration terms = DictionaryFile.empty();
        // The configurable path names the operator's file, not a resource to fetch from the JAR.
        try (InputStream stream = plugin.getResource(BASE_TERMS)) {
            if (stream != null) terms = DictionaryFile.readTerms(new InputStreamReader(stream, StandardCharsets.UTF_8));
        }
        // Keep the bundled rows pristine until disk edits have been compared to their original defaults.
        Map<String, ConfigurationSection> stock = indexTerms(terms);
        Map<String, CustomTerms.Entry> overrides = new LinkedHashMap<>();
        mergeModules(overrides);
        if (base.isFile()) mergeTerms(overrides, readGlossary(base), stock);
        YamlConfiguration delta = readOverlay(overlayFile());
        if (delta.getBoolean("replace-base")) {
            terms = DictionaryFile.empty();
            stock.clear();
            overrides.clear();
        }
        mergeTerms(overrides, delta.getConfigurationSection("entries"));
        for (Map.Entry<String, CustomTerms.Entry> change : overrides.entrySet()) {
            CustomTerms.Entry row = change.getValue();
            ConfigurationSection original = stock.get(change.getKey());
            String key = original == null ? row.source : original.getName();
            // The reverse index is last-wins too. Move updates out of their old stock position.
            terms.set(key, null);
            ConfigurationSection dest = terms.createSection(key);
            dest.set("en", row.english);
            dest.set("zh_cn", row.simplified);
            dest.set("zh_tw", row.traditional);
            dest.set("_custom", true); // in-memory only: priority over cache, explicit zh_tw and reverse aliases
        }
        return terms;
    }

    private static Map<String, ConfigurationSection> indexTerms(ConfigurationSection rows) {
        Map<String, ConfigurationSection> index = new LinkedHashMap<>();
        for (String key : rows.getKeys(false)) index.put(CustomTerms.normalize(key), rows.getConfigurationSection(key));
        return index;
    }

    /** A disk snapshot, not the live translator. Keep all spellings until diagnostics compare them. */
    public static final class TermLayer {
        public final String name;
        public final List<CustomTerms.Entry> rows = new ArrayList<>();
        public final Set<String> invalid = new LinkedHashSet<>();
        public final Set<String> duplicates = new LinkedHashSet<>();
        public boolean unreadable, replaceBase;

        private TermLayer(String name) { this.name = name; }

        private void collect(ConfigurationSection entries, Map<String, ConfigurationSection> stock) {
            for (String raw : entries.getKeys(false)) {
                ConfigurationSection fields = entries.getConfigurationSection(raw);
                CustomTerms.Entry row = term(entries, raw);
                if (row == null || invalidField(fields, "en") || invalidField(fields, "zh_tw")) invalid.add(raw);
                if (row != null && !stockCopy(stock.get(CustomTerms.normalize(row.source)), fields, raw, row)) rows.add(row);
            }
        }

        private static boolean invalidField(ConfigurationSection fields, String name) {
            return fields != null && fields.contains(name) && (!fields.isString(name) || !validText(fields.getString(name)));
        }

        // The legacy glossary reader intentionally drops non-rows and collapses duplicate YAML keys.
        // Inspect the original nodes only on explicit validation, without constructing tagged objects.
        private void validateFile(File file) throws IOException {
            try (Reader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
                Node root = new Yaml().compose(reader);
                if (!(root instanceof MappingNode)) return;
                Set<String> seen = new LinkedHashSet<>();
                for (NodeTuple pair : ((MappingNode) root).getValue()) {
                    Node key = pair.getKeyNode(), value = pair.getValueNode();
                    if (!(key instanceof ScalarNode) || !validText(((ScalarNode) key).getValue())) {
                        invalid.add("?");
                        continue;
                    }
                    String name = ((ScalarNode) key).getValue();
                    if (!seen.add(name)) duplicates.add(name);
                    if (!(value instanceof MappingNode)) {
                        if (!(value instanceof ScalarNode) || Tag.NULL.equals(value.getTag())) invalid.add(name);
                        continue;
                    }
                    Set<String> fields = new LinkedHashSet<>();
                    for (NodeTuple field : ((MappingNode) value).getValue()) {
                        if (!(field.getKeyNode() instanceof ScalarNode)) continue;
                        String id = ((ScalarNode) field.getKeyNode()).getValue();
                        if (!fields.add(id)) duplicates.add(name);
                        if (!("en".equals(id) || "zh_cn".equals(id) || "zh_tw".equals(id))) continue;
                        Node text = field.getValueNode();
                        if (!(text instanceof ScalarNode) || Tag.NULL.equals(text.getTag())) invalid.add(name);
                    }
                }
            }
        }
    }

    /** Never call readModule here: a diagnostic must not extract a missing file or reload the dictionary. */
    public List<TermLayer> inspectTermLayers(boolean validateFiles) {
        List<TermLayer> layers = new ArrayList<>();
        TermLayer bundled = new TermLayer("stock");
        layers.add(bundled);
        Map<String, ConfigurationSection> stock = Collections.emptyMap();
        try {
            YamlConfiguration defaults = inspectResource(BASE_TERMS);
            stock = indexTerms(defaults);
            bundled.collect(defaults, Collections.emptyMap());
        } catch (Exception problem) {
            bundled.unreadable = true;
        }
        for (String id : ServerProfile.modules(plugin.getConfig())) {
            TermLayer module = new TermLayer("module:" + id);
            layers.add(module);
            if (!MODULES.contains(id)) {
                module.unreadable = true;
                continue;
            }
            try {
                String path = "dictionary/modules/" + id + ".yml";
                File file = dictionaryFile(path);
                YamlConfiguration entries = Files.notExists(file.toPath()) ? inspectResource(path)
                        : ServerProfile.upgradeModule(plugin, id, readGlossary(file));
                if (validateFiles && file.isFile()) module.validateFile(file);
                module.collect(entries, Collections.emptyMap());
                if (entries.getKeys(false).isEmpty()) module.unreadable = true;
            } catch (Exception problem) {
                module.unreadable = true;
            }
        }
        TermLayer disk = new TermLayer("disk");
        layers.add(disk);
        try {
            File base = dictionaryFile(termsPath());
            if (!Files.notExists(base.toPath())) {
                if (validateFiles) disk.validateFile(base);
                disk.collect(readGlossary(base), stock);
            }
        } catch (Exception problem) {
            disk.unreadable = true;
        }
        TermLayer custom = new TermLayer("custom");
        layers.add(custom);
        try {
            YamlConfiguration delta = readOverlay(overlayFile());
            custom.replaceBase = delta.getBoolean("replace-base");
            custom.collect(delta.getConfigurationSection("entries"), Collections.emptyMap());
        } catch (Exception problem) {
            custom.unreadable = true;
        }
        return layers;
    }

    private YamlConfiguration inspectResource(String path) throws Exception {
        try (InputStream stream = plugin.getResource(path)) {
            if (stream == null) throw new IOException("Missing dictionary resource");
            return DictionaryFile.readTerms(new InputStreamReader(stream, StandardCharsets.UTF_8));
        }
    }

    private static boolean stockCopy(ConfigurationSection original, ConfigurationSection disk,
                                     String raw, CustomTerms.Entry row) {
        if (original == null || row.traditional != null) return false;
        boolean sameEnglish = disk == null || !disk.contains("en") || row.english.equals(original.getString("en", raw));
        return sameEnglish && (row.simplified.equals(original.getString("zh_cn"))
                || row.simplified.equals(original.getString("previous-zh_cn")));
    }

    private static void mergeTerms(Map<String, CustomTerms.Entry> overrides, ConfigurationSection rows) {
        mergeTerms(overrides, rows, Collections.emptyMap());
    }

    /** Only the main disk file has a stock baseline; modules and the overlay are explicit overrides. */
    private static void mergeTerms(Map<String, CustomTerms.Entry> overrides, ConfigurationSection rows,
                                   Map<String, ConfigurationSection> stock) {
        for (String raw : rows.getKeys(false)) {
            CustomTerms.Entry row = term(rows, raw);
            if (row == null) continue;
            String normalized = CustomTerms.normalize(row.source);
            if (!stock.isEmpty() && stockCopy(stock.get(normalized), rows.getConfigurationSection(raw), raw, row)) continue;
            CustomTerms.Entry old = overrides.remove(normalized);
            if (old != null) row = new CustomTerms.Entry(old.source, row.english, row.simplified, row.traditional);
            overrides.put(normalized, row);
        }
    }

    private static CustomTerms.Entry term(ConfigurationSection rows, String raw) {
        ConfigurationSection row = rows.getConfigurationSection(raw);
        if (row != null && !row.isString("zh_cn")) return null;
        String value = row == null ? rows.getString(raw) : row.getString("zh_cn");
        return term(raw, value, row);
    }

    private static CustomTerms.Entry term(String raw, String value, ConfigurationSection row) {
        if (!validText(raw) || !validText(value)) return null;
        // A command can be entered in either direction; older files can also have the columns reversed.
        boolean reverse = TextComponents.containsHan(raw) && !TextComponents.containsHan(value);
        String key = (reverse ? value : raw).trim().replaceAll("\\s+", " ");
        String zh = (reverse ? raw : value).trim();
        String en = row == null || reverse || !row.isString("en") ? key : row.getString("en");
        String tw = row == null || !row.isString("zh_tw") ? null : row.getString("zh_tw");
        return new CustomTerms.Entry(key, validText(en) ? en.trim() : key, zh, validText(tw) ? tw.trim() : null);
    }

    private static void copyLeaves(ConfigurationSection from, ConfigurationSection to) {
        if (from == null) return;
        for (String key : from.getKeys(true)) {
            if (!from.isConfigurationSection(key)) to.set(key, from.get(key));
        }
    }

    public synchronized boolean writeTerms(Map<String, String> terms) {
        if (terms == null) return false;
        try {
            File file = overlayFile();
            YamlConfiguration yaml = readOverlay(file);
            YamlConfiguration previous = loadEffectiveTerms();
            Map<String, ConfigurationSection> available = indexTerms(previous);
            Map<String, CustomTerms.Entry> replacements = new LinkedHashMap<>();
            ConfigurationSection entries = yaml.createSection("entries");
            yaml.set("replace-base", true);
            for (Map.Entry<String, String> entry : terms.entrySet()) {
                CustomTerms.Entry input = term(entry.getKey(), entry.getValue(), null);
                if (input == null) return false;
                replacements.put(CustomTerms.normalize(input.source), input);
            }
            for (Map.Entry<String, CustomTerms.Entry> replacement : replacements.entrySet()) {
                putTerm(entries, replacement.getValue(), available.get(replacement.getKey()));
            }
            return saveYaml(yaml, file);
        } catch (Exception e) {
            plugin.getLogger().warning("更新术语表失败: " + e.getMessage());
            return false;
        }
    }

    public boolean addTerm(String source, String target) {
        return saveTerm(source, target) != null;
    }

    private static boolean validText(String text) {
        return text != null && !text.trim().isEmpty() && text.indexOf('\u001f') < 0 && text.indexOf('\0') < 0;
    }

    private static CustomTerms.Entry putTerm(ConfigurationSection entries, CustomTerms.Entry input,
                                              ConfigurationSection previous) {
        ConfigurationSection row = entries.createSection(input.source);
        copyLeaves(previous, row);
        row.set("_custom", null);
        row.set("previous-zh_cn", null);
        row.set("zh_cn", input.simplified);
        return term(entries, input.source);
    }

    /** Return the exact saved row, including manual reverse and traditional overrides, for live publication. */
    public synchronized CustomTerms.Entry saveTerm(String source, String target) {
        CustomTerms.Entry input = term(source, target, null);
        if (input == null) return null;
        try {
            File file = overlayFile();
            YamlConfiguration yaml = readOverlay(file);
            ConfigurationSection entries = yaml.getConfigurationSection("entries");
            String normalized = CustomTerms.normalize(input.source);
            ConfigurationSection previous = null;
            for (String raw : new ArrayList<>(entries.getKeys(false))) {
                CustomTerms.Entry current = term(entries, raw);
                if (!CustomTerms.normalize(current.source).equals(normalized)) continue;
                previous = entries.getConfigurationSection(raw);
                // Do not carry the old Chinese source over as the English output of a reversed row.
                if (previous != null && previous.contains("en")) previous.set("en", current.english);
                entries.set(raw, null);
            }
            CustomTerms.Entry saved = putTerm(entries, input, previous);
            return saveYaml(yaml, file) ? saved : null;
        } catch (Exception e) {
            plugin.getLogger().warning("更新术语表失败: " + e.getMessage());
            return null;
        }
    }

    /** Remove a single logical delta term. Never edit a module or create a tombstone in the base. */
    public synchronized boolean removeTerm(String source) {
        if (!validText(source)) return false;
        try {
            File file = overlayFile();
            YamlConfiguration yaml = readOverlay(file);
            ConfigurationSection entries = yaml.getConfigurationSection("entries");
            String wanted = CustomTerms.normalize(source);
            Map<String, CustomTerms.Entry> rows = new LinkedHashMap<>();
            mergeTerms(rows, entries);
            if (!rows.containsKey(wanted)) {
                // Accept the original Chinese input of a reverse add only if it identifies one term.
                if (!TextComponents.containsHan(source)) return false;
                String match = null;
                for (Map.Entry<String, CustomTerms.Entry> item : rows.entrySet()) {
                    CustomTerms.Entry row = item.getValue();
                    if (!wanted.equals(CustomTerms.normalize(row.simplified))
                            && (row.traditional == null || !wanted.equals(CustomTerms.normalize(row.traditional)))) continue;
                    if (match != null) return false;
                    match = item.getKey();
                }
                if (match == null) return false;
                wanted = match;
            }
            // Remove all spelling variants together, or an earlier definition could reappear on reload.
            for (String raw : new ArrayList<>(entries.getKeys(false))) {
                if (wanted.equals(CustomTerms.normalize(term(entries, raw).source))) entries.set(raw, null);
            }
            return saveYaml(yaml, file);
        } catch (Exception e) {
            plugin.getLogger().warning("删除增量词条失败: " + e.getMessage());
            return false;
        }
    }


    public synchronized Set<String> readProtectedWords() {
        YamlConfiguration yaml = readEditable(protectedFile);
        if (yaml != null) lastProtected = Collections.unmodifiableSet(new LinkedHashSet<>(yaml.getStringList("words")));
        return lastProtected;
    }
    public synchronized boolean writeProtectedWords(Collection<String> words) {
        YamlConfiguration yaml = readEditable(protectedFile);
        if (yaml == null) return false;
        List<String> values = new ArrayList<String>();
        if (words != null) for (String word : words) if (word != null && !word.trim().isEmpty()) values.add(word.trim());
        yaml.set("words", values);
        if (!saveYaml(yaml, protectedFile)) return false;
        lastProtected = Collections.unmodifiableSet(new LinkedHashSet<>(values));
        return true;
    }

    /** 返回 temp.yml 的条目数、字节数和文件状态；不会触碰翻译服务内部状态。 */
    public CacheStats getCacheStats() {
        File cache = new File(dataFolder, "temp.yml");
        int entries;
        try {
            entries = TranslationCacheFile.read(cache.toPath(), Integer.MAX_VALUE).entries.size();
        } catch (Exception e) {
            plugin.getLogger().warning("读取缓存统计失败: " + e.getMessage());
            entries = -1;
        }
        return new CacheStats(cache.isFile(), entries, cache.isFile() ? cache.length() : 0L);
    }

    public boolean clearCache() {
        if (plugin instanceof Cpi18n) {
            TranslationService service = ((Cpi18n) plugin).getTranslationService();
            if (service != null) return service.clearCache();
        }
        File cache = new File(dataFolder, "temp.yml");
        if (!cache.isFile()) return true;
        return cache.delete();
    }

    public CompatibilityStatus checkStartupCompatibility() {
        String java = System.getProperty("java.specification.version", "unknown");
        // The plugin targets Java 8 bytecode; newer servers choose their own required JDK.
        boolean javaSupported;
        try {
            String feature = java.startsWith("1.") ? java.substring(2) : java;
            javaSupported = Integer.parseInt(feature.split("[.+-]", 2)[0]) >= 8;
        } catch (NumberFormatException ex) {
            javaSupported = false;
        }
        boolean folderReady = dataFolder.isDirectory() || dataFolder.mkdirs();
        return new CompatibilityStatus(java, javaSupported, folderReady, plugin.getDescription().getVersion());
    }

    public List<DependencyStatus> getDependencyStatuses() {
        List<DependencyStatus> result = new ArrayList<DependencyStatus>();
        PluginManager manager = plugin.getServer().getPluginManager();
        for (String name : Arrays.asList("packetevents", "PlaceholderAPI")) {
            Plugin dependency = manager.getPlugin(name);
            if (dependency == null) {
                for (Plugin candidate : manager.getPlugins()) {
                    if (name.equalsIgnoreCase(candidate.getName())) { dependency = candidate; break; }
                }
            }
            result.add(new DependencyStatus(name, dependency != null, dependency != null && dependency.isEnabled(),
                    dependency == null ? null : dependency.getDescription().getVersion()));
        }
        return Collections.unmodifiableList(result);
    }

    public LanguageState getLanguageState(String locale) {
        String code = normalizeLocale(locale);
        if (code == null) {
            return new LanguageState(null, false, false, null);
        }
        File file = new File(dataFolder, "lang" + File.separator + code + ".yml");
        boolean valid = file.isFile();
        String display = code;
        if (valid) display = loadYaml(file).getString("display-name", code);
        return new LanguageState(code, valid, file.isFile(), display);
    }

    public List<LanguageState> getLanguageStates(Collection<String> locales) {
        List<LanguageState> result = new ArrayList<LanguageState>();
        if (locales != null) for (String locale : locales) result.add(getLanguageState(locale));
        return Collections.unmodifiableList(result);
    }

    // Bukkit's loadConfiguration can return an empty configuration after a parse error. Never save it over the source.
    private YamlConfiguration readEditable(File file) {
        YamlConfiguration yaml = new YamlConfiguration();
        if (Files.notExists(file.toPath())) return yaml;
        try (Reader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
            yaml.load(reader);
            if (file.equals(lockFile) && yaml.contains("players") && !yaml.isConfigurationSection("players")) {
                throw new IOException("players 必须是玩家与语言的映射");
            }
            if (file.equals(protectedFile) && yaml.contains("words") && !yaml.isList("words")) {
                throw new IOException("words 必须是列表");
            }
            return yaml;
        } catch (Exception error) {
            plugin.getLogger().warning("读取 " + file.getName() + " 失败，保留原文件和上次有效配置：" + error.getClass().getSimpleName());
            return null;
        }
    }

    private YamlConfiguration loadYaml(File file) {
        return file.isFile() ? YamlConfiguration.loadConfiguration(file) : new YamlConfiguration();
    }
    private boolean saveYaml(YamlConfiguration yaml, File file) {
        try {
            File parent = file.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs()) return false;
            Path target = file.toPath().toAbsolutePath();
            Path staged = Files.createTempFile(target.getParent(), "cpi18n-", ".tmp");
            try {
                yaml.save(staged.toFile());
                try {
                    Files.move(staged, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException unsupported) {
                    Files.move(staged, target, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(staged);
            }
            return true;
        } catch (IOException e) { plugin.getLogger().warning("保存 cpi18n 功能配置失败: " + e.getMessage()); return false; }
    }

    public static final class CacheStats {
        private final boolean present; private final int entries; private final long bytes;
        public CacheStats(boolean present, int entries, long bytes) { this.present = present; this.entries = entries; this.bytes = bytes; }
        public boolean isPresent() { return present; } public int getEntries() { return entries; } public long getBytes() { return bytes; }
    }
    public static final class CompatibilityStatus {
        private final String javaVersion, pluginVersion; private final boolean javaSupported, dataFolderReady;
        public CompatibilityStatus(String javaVersion, boolean javaSupported, boolean dataFolderReady, String pluginVersion) { this.javaVersion=javaVersion; this.javaSupported=javaSupported; this.dataFolderReady=dataFolderReady; this.pluginVersion=pluginVersion; }
        public String getJavaVersion(){return javaVersion;} public String getPluginVersion(){return pluginVersion;} public boolean isJavaSupported(){return javaSupported;} public boolean isDataFolderReady(){return dataFolderReady;} public boolean isCompatible(){return javaSupported && dataFolderReady;}
    }
    public static final class DependencyStatus {
        private final String name, version; private final boolean present, enabled;
        public DependencyStatus(String name, boolean present, boolean enabled, String version){this.name=name;this.present=present;this.enabled=enabled;this.version=version;}
        public String getName(){return name;} public String getVersion(){return version;} public boolean isPresent(){return present;} public boolean isEnabled(){return enabled;}
    }
    public static final class LanguageState {
        private final String code, displayName; private final boolean valid, filePresent;
        public LanguageState(String code, boolean valid, boolean filePresent, String displayName){this.code=code;this.valid=valid;this.filePresent=filePresent;this.displayName=displayName;}
        public String getCode(){return code;} public String getDisplayName(){return displayName;} public boolean isValid(){return valid;} public boolean isFilePresent(){return filePresent;}
    }
}
