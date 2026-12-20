package cn.comicalpixel.cpi18n.lang;

import cn.comicalpixel.cpi18n.Cpi18n;
import cn.comicalpixel.cpi18n.storage.MemoryStorage;
import cn.comicalpixel.cpi18n.storage.LocaleStorageIo;
import cn.comicalpixel.cpi18n.storage.Storage;
import cn.comicalpixel.cpi18n.translate.TranslationService;
import net.bai.cpi18n.FeatureManager;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 语言包加载、玩家语言状态与文本本地化入口。
 */
public final class LanguageManager {

    /** 命令消息统一前缀；语言包中使用 %prefix% 引用，后面无需额外添加空格。 */
    public static final String MESSAGE_PREFIX = "&3[&bcpi18n&3] &f";
    private static final Pattern PLACEHOLDER = Pattern.compile("%([a-zA-Z0-9_-]+)%");
    private final Cpi18n plugin;
    // PAPI and packet readers must see the same generation of messages, prefix and fallbacks.
    private volatile Packs packs = new Packs(Collections.emptyMap(), "zh_cn", "en_us",
            MESSAGE_PREFIX, Collections.emptyMap());

    private static final class Packs {
        final Map<String, LocaleDefinition> locales;
        final Set<String> messageKeys;
        final String defaultLocale, sourceLocale, messagePrefix;
        final Map<String, String> fallbackMessages;

        Packs(Map<String, LocaleDefinition> locales, String defaultLocale, String sourceLocale,
              String messagePrefix, Map<String, String> fallbackMessages) {
            this.locales = Collections.unmodifiableMap(locales);
            this.defaultLocale = defaultLocale;
            this.sourceLocale = sourceLocale;
            this.messagePrefix = messagePrefix;
            this.fallbackMessages = Collections.unmodifiableMap(fallbackMessages);
            Set<String> keys = new HashSet<>();
            for (LocaleDefinition definition : locales.values()) keys.addAll(definition.getMessages().keySet());
            messageKeys = Collections.unmodifiableSet(keys);
        }
    }

    private static final class PlayerLocale {
        final String code;
        final boolean selected; // saved/manual, rather than a provisional client setting
        PlayerLocale(String code, boolean selected) { this.code = code; this.selected = selected; }
    }
    private final Map<UUID, PlayerLocale> playerLocales = new ConcurrentHashMap<>();
    // One lock orders backend changes, submissions and session tickets, never disk/JDBC I/O.
    private final Map<UUID, Object> pendingReads = new HashMap<>();
    private final Map<UUID, Object> pendingResets = new HashMap<>();
    private final LocaleStorageIo storageIo = new LocaleStorageIo();

    private Storage storage;
    private volatile TranslationService translationService;

    public LanguageManager(Cpi18n plugin) {
        this.plugin = plugin;
    }

    public static String normalize(String code) {
        if (code == null) {
            return null;
        }
        return code.trim().toLowerCase(Locale.ROOT).replace('-', '_');
    }

    public void load() {
        preparePacks(!packs.locales.isEmpty()).run();
    }

    /** Build a reload candidate without publishing any of its settings to packet/PAPI readers. */
    public Runnable stagePacks() {
        return preparePacks(true);
    }

    private Runnable preparePacks(boolean strict) {
        ConfigurationSection config = plugin.getConfig();
        String configuredDefault = normalize(config.getString("default-locale", "zh_cn"));
        String configuredSource = normalize(config.getString("source-locale", "en_us"));

        List<String> codes = config.getStringList("languages");
        if (codes.isEmpty()) {
            if (strict && config.contains("languages")) throw new IllegalArgumentException("languages 不能为空");
            codes = Arrays.asList("en_us", "zh_cn", "zh_tw");
        }

        Map<String, LocaleDefinition> loaded = new LinkedHashMap<String, LocaleDefinition>();
        for (String raw : codes) {
            String code = normalize(raw);
            if (code == null || !code.matches("[a-z0-9_]{1,64}")) {
                if (strict) throw new IllegalArgumentException("无效的语言代码: " + raw);
                plugin.getLogger().warning("忽略无效的语言代码: " + raw);
                continue;
            }
            if (loaded.containsKey(code)) continue;
            LocaleDefinition definition = loadDefinition(code);
            if (definition != null) {
                loaded.put(code, definition);
            } else if (strict) {
                throw new IllegalArgumentException("语言包加载失败: " + code);
            }
        }

        String messagePrefix = config.getString("messages.prefix", MESSAGE_PREFIX);
        if ("&3[cpi18n] &b".equals(messagePrefix)) messagePrefix = MESSAGE_PREFIX;
        String defaultLocale = "zh_cn";
        if (configuredDefault != null && loaded.containsKey(configuredDefault)) {
            defaultLocale = configuredDefault;
        } else if (!loaded.isEmpty()) {
            defaultLocale = loaded.keySet().iterator().next();
            plugin.getLogger().warning("default-locale 未在 languages 中启用，已改用 " + defaultLocale);
        }

        if (loaded.isEmpty()) {
            if (strict) throw new IllegalArgumentException("没有可用的语言包");
            plugin.getLogger().severe("没有加载到任何语言文件，请检查 plugins/cpi18n/lang/");
        }
        Packs candidate = new Packs(loaded, defaultLocale, configuredSource == null ? defaultLocale : configuredSource,
                messagePrefix, bundledMessages("zh_cn"));
        return () -> packs = candidate;
    }

    private LocaleDefinition loadDefinition(String code) {
        File file = new File(plugin.getDataFolder(), "lang" + File.separator + code + ".yml");
        if (!file.isFile()) {
            try {
                plugin.saveResource("lang/" + code + ".yml", false);
            } catch (IllegalArgumentException ignored) {
                // 没有对应的内置文件
            }
        }
        if (!file.isFile()) {
            plugin.getLogger().warning("语言文件不存在: " + file.getPath());
            return null;
        }

        YamlConfiguration yaml = new YamlConfiguration();
        boolean usingBundled = false;
        try {
            String local = new String(java.nio.file.Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            // Only unmodified previous defaults get the new palette. Never rewrite operator files.
            if (stockPack(code, local)) {
                try (InputStream stream = plugin.getResource("lang/" + code + ".yml")) {
                    if (stream != null) {
                        yaml.load(new InputStreamReader(stream, StandardCharsets.UTF_8));
                        usingBundled = true;
                    }
                    else yaml.loadFromString(local);
                }
            } else yaml.loadFromString(local);
        } catch (Exception e) {
            plugin.getLogger().warning("读取语言文件失败 " + file.getName() + ": " + e.getMessage());
            return null;
        }

        if (yaml.getKeys(false).isEmpty()) {
            plugin.getLogger().warning("语言文件为空: " + file.getName());
            return null;
        }
        String displayName = yaml.getString("display-name", code);
        String description = readDescription(yaml.get("description"));
        Material icon = Material.matchMaterial(yaml.getString("icon", "BOOK"));
        if (icon == null) {
            icon = Material.BOOK;
        }

        // Upgrade old language packs in memory. Local entries always win (including empty strings).
        Map<String, String> messages = usingBundled ? new HashMap<>() : new HashMap<>(bundledMessages(code));
        readMessages(yaml, messages);
        return new LocaleDefinition(code, displayName, description, icon, messages);
    }

    private static boolean stockPack(String code, String text) throws java.security.NoSuchAlgorithmException {
        String expected, previous, stock140, stock150, stock152;
        switch (code) {
            case "en_us": stock152 = "6cbffaf42929bdafffb6552400296a22a72ae7a4ed815ea5faca4176f52db073";
                stock150 = "29a9f346b567f9144ff013b6abc94c2c1d7706a130962d3e76d4ea259357509b";
                stock140 = "a04ea8171f96d22bda793f9e345a8108191bed165bc146e27f7f0868973d673c";
                previous = "b038f76d5219a784c6b67f8177b02e83fbce3046bbb2b052e6462ee769c797b3";
                expected = "322835c19d9617fff11f3ec01cfe42546f8094d1b57fd1cde7239937d2aba0da"; break;
            case "zh_cn": stock152 = "d99f3552a8294633263b4f7ea570dc4a60066531d1dc10117acc6bae2c21ab1e";
                stock150 = "da77c44d80976900a92b0dfb0a92481a1a97d7e01ffd94fbeea2b8816b7cfe3d";
                stock140 = "dd5f6fbab5ff96bba8b7783d9002d17fd953264150769980782a9166c6239a51";
                previous = "10441c676acfd2ca8e3816d1cc370732c2a811f36885d9fffcd4a4d9de53e4bd";
                expected = "0a1c579fa1c78a8a47cd12e6eafd95abc8d3fb5ccad03ad9a9f4687450c084d7"; break;
            case "zh_tw": stock152 = "d2a9e0a34ac3728b5d969a771e374065b965dc10b6423e9b6aaa54ea51bb2c7e";
                stock150 = "0f1bfc406eb39fea41478507793a1194e9058720e284257a099807f521491c55";
                stock140 = "7474dca9b7d2ad4bf0f54ed687563624e2446ec44b48d3792288080fece7b12f";
                previous = "ebc950f610dfa3192cb22fc92f856cda14b3f08ae9212263c14a444ea654e8da";
                expected = "cd3d6e527ee9e8f00cc1b3745d1d6273be26fb8d0fafcf6ac1af3413525c5754"; break;
            default: return false;
        }
        byte[] bytes = text.replace("\r\n", "\n").trim().getBytes(StandardCharsets.UTF_8);
        byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes);
        String hash = String.format(Locale.ROOT, "%064x", new java.math.BigInteger(1, digest));
        return hash.equals(stock152) || hash.equals(expected) || hash.equals(previous)
                || hash.equals(stock140) || hash.equals(stock150);
    }

    private Map<String, String> bundledMessages(String code) {
        try (InputStream stream = plugin.getResource("lang/" + code + ".yml")) {
            if (stream == null) return Collections.emptyMap();
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.load(new InputStreamReader(stream, StandardCharsets.UTF_8));
            Map<String, String> messages = new HashMap<>();
            readMessages(yaml, messages);
            return messages;
        } catch (Exception e) {
            plugin.getLogger().warning("读取内置消息失败 (" + code + "): " + e.getMessage());
            return Collections.emptyMap();
        }
    }

    private static void readMessages(YamlConfiguration yaml, Map<String, String> messages) {
        ConfigurationSection section = yaml.getConfigurationSection("messages");
        if (section != null) {
            for (String key : section.getKeys(true)) {
                if (section.isString(key)) {
                    messages.put(key, section.getString(key));
                }
            }
        }
    }

    private static String readDescription(Object raw) {
        if (raw == null) {
            return "";
        }
        if (raw instanceof String) {
            return (String) raw;
        }
        if (raw instanceof List) {
            StringBuilder description = new StringBuilder();
            for (Object line : (List<?>) raw) {
                if (description.length() > 0) {
                    description.append('\n');
                }
                description.append(line == null ? "" : String.valueOf(line));
            }
            return description.toString();
        }
        return String.valueOf(raw);
    }

    public void attachStorage(Storage storage) {
        synchronized (pendingReads) {
            if (this.storage == storage) return;
            pendingReads.clear();
            pendingResets.clear();
            Storage old = this.storage;
            this.storage = storage;
            if (old != null) storageIo.retire(old).exceptionally(error -> {
                plugin.getLogger().warning("关闭旧存储失败: " + storageError(error));
                return null;
            });
        }
    }

    public void shutdownStorage() {
        attachStorage(null);
        if (!storageIo.shutdown()) plugin.getLogger().warning("等待语言存储超时；尚未完成的任务将在后台继续。");
    }

    // Driver exception messages can contain connection properties or account details.
    private static String storageError(Throwable error) {
        while ((error instanceof java.util.concurrent.CompletionException
                || error instanceof java.util.concurrent.ExecutionException) && error.getCause() != null) {
            error = error.getCause();
        }
        return error.getClass().getSimpleName();
    }

    /** An actual storage query, not a session lookup. A null result means no saved preference. */
    public CompletableFuture<String> readSavedLocale(UUID id) {
        synchronized (pendingReads) {
            final Storage source = storage;
            if (source == null) {
                CompletableFuture<String> unavailable = new CompletableFuture<>();
                unavailable.completeExceptionally(new IllegalStateException("语言存储不可用"));
                return unavailable;
            }
            if (source instanceof MemoryStorage) {
                return CompletableFuture.completedFuture(((MemoryStorage) source).loadLocale(id));
            }
            return storageIo.submit(id, () -> source.loadLocale(id));
        }
    }

    public void loadStoredLocale(UUID id, boolean asynchronous) {
        final Object ticket = new Object();
        final CompletableFuture<String> read;
        synchronized (pendingReads) {
            if (storage == null) return;
            pendingReads.put(id, ticket);
            read = readSavedLocale(id);
        }
        CompletableFuture<Void> applied = read.handle((code, error) -> {
            if (error != null) plugin.getLogger().warning("读取玩家语言失败 (" + id + "): " + storageError(error));
            boolean changed = false;
            synchronized (pendingReads) {
                if (pendingReads.remove(id, ticket) && error == null) {
                    String before = getPlayerLocale(id);
                    if (code != null) applyLoadedLocale(id, code);
                    else playerLocales.computeIfPresent(id, (key, choice) -> choice.selected ? null : choice);
                    changed = !before.equals(getPlayerLocale(id));
                }
            }
            if (asynchronous && changed && plugin.isEnabled()) {
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    Player player = plugin.getServer().getPlayer(id);
                    if (player != null && player.isOnline() && plugin.getPacketTranslator() != null) {
                        plugin.getPacketTranslator().refreshPlayer(player);
                    }
                });
            }
            return null;
        });
        if (!asynchronous) applied.join(); // blocking pre-login, never a Bukkit tick task
    }

    public void attachTranslationService(TranslationService translationService) {
        this.translationService = translationService;
    }

    public String getDefaultLocale() {
        return packs.defaultLocale;
    }

    public String getSourceLocale() {
        return packs.sourceLocale;
    }

    public boolean hasLocale(String code) {
        return packs.locales.containsKey(normalize(code));
    }

    public LocaleDefinition getLocale(String code) {
        return packs.locales.get(normalize(code));
    }

    public Collection<LocaleDefinition> getLocales() {
        return packs.locales.values();
    }

    public String getPlayerLocale(UUID uuid) {
        Packs current = packs;
        FeatureManager features = plugin.getFeatureManager();
        String locked = features == null ? null : features.getLockedLanguage(uuid);
        if (locked != null && current.locales.containsKey(locked)) return locked;
        PlayerLocale choice = playerLocales.get(uuid);
        if (choice != null && current.locales.containsKey(choice.code)) {
            return choice.code;
        }
        return current.defaultLocale;
    }

    /** A stored or explicitly selected locale must take precedence over client autodetection. */
    public boolean hasSelectedLocale(UUID uuid) {
        PlayerLocale choice = uuid == null ? null : playerLocales.get(uuid);
        return choice != null && choice.selected && packs.locales.containsKey(choice.code);
    }

    /** A concurrent storage load or manual selection always wins over the delayed client probe. */
    public void applyClientLocale(UUID uuid, String code) {
        String normalized = normalize(code);
        Map<String, LocaleDefinition> locales = packs.locales;
        if (uuid == null || normalized == null || !locales.containsKey(normalized)) return;
        playerLocales.compute(uuid, (id, current) ->
                current != null && ((current.selected && locales.containsKey(current.code)) || normalized.equals(current.code))
                        ? current : new PlayerLocale(normalized, false));
    }

    public void applyLoadedLocale(UUID uuid, String code) {
        String normalized = normalize(code);
        if (normalized != null && packs.locales.containsKey(normalized)) {
            playerLocales.put(uuid, new PlayerLocale(normalized, true));
        }
    }

    public void forget(UUID uuid) {
        synchronized (pendingReads) {
            pendingReads.remove(uuid);
            pendingResets.remove(uuid);
            playerLocales.remove(uuid);
        }
    }

    public void setPlayerLocale(final UUID uuid, String code) {
        final String normalized = normalize(code);
        if (normalized == null || !packs.locales.containsKey(normalized)) {
            return;
        }
        final PlayerLocale previous;
        synchronized (pendingReads) {
            pendingReads.remove(uuid);
            pendingResets.remove(uuid);
            previous = playerLocales.put(uuid, new PlayerLocale(normalized, true));
            final Storage destination = storage;
            if (destination instanceof MemoryStorage) {
                ((MemoryStorage) destination).saveLocale(uuid, normalized);
            } else if (destination != null) {
                storageIo.submit(uuid, () -> {
                    destination.saveLocale(uuid, normalized);
                    return null;
                }).exceptionally(error -> {
                    plugin.getLogger().warning("保存玩家语言失败 (" + uuid + "): " + storageError(error));
                    return null;
                });
            }
        }

        // 语言变化后立即按新语言重发计分板/名牌/物品等仍在显示的内容，无需重新进服
        if (previous == null || !previous.code.equals(normalized)) {
            Player player = plugin.getServer().getPlayer(uuid);
            if (player != null && plugin.getPacketTranslator() != null) {
                plugin.getPacketTranslator().refreshPlayer(player);
            }
        }

    }

    /**
     * Main-thread request and completion. Keep the manual choice until deletion succeeds.
     * A later selection, disconnect or storage swap invalidates the reply, not the queued delete.
     */
    public void resetPlayerLocale(UUID id, Consumer<Boolean> completion) {
        FeatureManager features = plugin.getFeatureManager();
        Object ticket = new Object();
        CompletableFuture<Boolean> deletion;
        boolean immediate;
        synchronized (pendingReads) {
            Storage destination = storage;
            immediate = destination instanceof MemoryStorage;
            if (destination == null || pendingResets.containsKey(id)
                    || features != null && features.isLanguageLocked(id)) {
                deletion = null;
            } else {
                pendingResets.put(id, ticket);
                if (immediate) {
                    ((MemoryStorage) destination).deleteLocale(id);
                    deletion = CompletableFuture.completedFuture(true);
                } else {
                    deletion = storageIo.submit(id, () -> {
                        if (features != null && features.isLanguageLocked(id)) return false;
                        destination.deleteLocale(id);
                        return true;
                    });
                }
            }
        }
        if (deletion == null) {
            completion.accept(false);
            return;
        }
        deletion.whenComplete((deleted, error) -> {
            if (error != null) plugin.getLogger().warning("重置玩家语言失败 (" + id + "): " + storageError(error));
            Runnable finish = () -> {
                boolean success = Boolean.TRUE.equals(deleted);
                synchronized (pendingReads) {
                    if (!pendingResets.remove(id, ticket)) return;
                    if (success) {
                        pendingReads.remove(id);
                        playerLocales.remove(id);
                    }
                }
                completion.accept(success);
            };
            if (immediate) finish.run();
            else if (plugin.isEnabled()) {
                try { plugin.getServer().getScheduler().runTask(plugin, finish); }
                catch (org.bukkit.plugin.IllegalPluginAccessException stopping) { /* disabled during delete */ }
            }
        });
    }

    /**
     * 取指定语言的消息（带默认语言回退），返回值已转换颜色代码。
     */
    public String message(String locale, String key) {
        return message(packs, locale, key);
    }

    private static String message(Packs current, String locale, String key) {
        LocaleDefinition definition = current.locales.get(normalize(locale));
        String value = definition == null ? null : definition.message(key);
        LocaleDefinition fallback = current.locales.get(current.defaultLocale);
        if (value == null && fallback != null) {
            value = fallback.message(key);
        }
        if (value == null) value = current.fallbackMessages.get(key);
        if (value == null) {
            return key;
        }
        value = value.replace("%prefix%", current.messagePrefix);
        return ChatColor.translateAlternateColorCodes('&', value);
    }

    public String message(String locale, String key, String... placeholders) {
        String template = message(locale, key);
        if (placeholders == null || placeholders.length < 2) return template;
        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuffer result = new StringBuffer();
        while (matcher.find()) {
            for (int i = 0; i + 1 < placeholders.length; i += 2) {
                if (matcher.group(1).equals(placeholders[i])) {
                    String value = placeholders[i + 1];
                    matcher.appendReplacement(result, Matcher.quoteReplacement(value == null ? "" : value));
                    break;
                }
            }
        }
        return matcher.appendTail(result).toString();
    }

    public String consoleMessage(String key) {
        Packs current = packs;
        return ChatColor.stripColor(message(current, current.defaultLocale, key));
    }

    public void send(Player player, String key, String... placeholders) {
        String message = message(getPlayerLocale(player.getUniqueId()), key, placeholders);
        if (translationService != null) {
            // 该消息已经是玩家语言，避免被发包翻译再次处理
            for (String line : message.split("\n")) translationService.exemptLine(player.getUniqueId(), line);
        }
        player.sendMessage(message);
    }

    /**
     * 发包翻译的核心入口：优先使用语言包中的键，其次交给翻译服务。
     */
    public String localize(String text, String targetLocale) {
        return localize(text, targetLocale, false, false, true);
    }

    /** @param persist 是否写入长期译文缓存（聊天内容传 false） */
    public String localize(String text, String targetLocale, boolean persist) {
        return localize(text, targetLocale, false, false, persist);
    }

    /**
     * 主线程专用（带后台预热）：立即返回词典/缓存结果，
     * 词典译不出的文本交给后台线程池异步翻译并缓存，不阻塞当前 tick。
     */
    public String localizeWithPrefetch(String text, String targetLocale) {
        return localize(text, targetLocale, false, true, true);
    }

    public String localizeWithPrefetch(String text, String targetLocale, boolean persist) {
        return localize(text, targetLocale, false, true, persist);
    }

    /**
     * 异步线程专用：允许调用远程翻译（会阻塞当前线程）。
     */
    public String localizeBlocking(String text, String targetLocale) {
        return localize(text, targetLocale, true, false, true);
    }

    public String localizeBlocking(String text, String targetLocale, boolean persist) {
        return localize(text, targetLocale, true, false, persist);
    }

    /**
     * 异步线程专用：语言包/词典优先，词典结果仍夹着英文时改用远程翻译。
     * 会阻塞网络请求，只允许在异步线程调用。
     */
    public String localizeRemoteFirst(String text, String targetLocale) {
        return localizeRemoteFirst(text, targetLocale, true);
    }

    public String localizeRemoteFirst(String text, String targetLocale, boolean persist) {
        return localizeBlocking(text, targetLocale, persist);
    }

    /** Keep chat prefetch independent from bulk inventory traffic, while resolving language keys first. */
    public String localizeChat(String text, String locale, java.util.concurrent.Executor executor) {
        return localize(text, locale, false, executor != null, false, executor);
    }

    private String localize(String text, String targetLocale, boolean blocking, boolean prefetch, boolean persist) {
        return localize(text, targetLocale, blocking, prefetch, persist, null);
    }

    private String localize(String text, String targetLocale, boolean blocking, boolean prefetch, boolean persist,
                            java.util.concurrent.Executor executor) {
        return localize(text, targetLocale, blocking, prefetch, persist, executor, null);
    }

    public String localizeItem(String text, String locale, java.util.function.Consumer<CompletableFuture<Void>> observe) {
        return localize(text, locale, false, true, true, null, observe);
    }

    private String localize(String text, String targetLocale, boolean blocking, boolean prefetch, boolean persist,
                            java.util.concurrent.Executor executor, java.util.function.Consumer<CompletableFuture<Void>> observe) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        Packs current = packs;
        String locale = normalize(targetLocale);
        if (locale == null || !current.locales.containsKey(locale)) {
            locale = current.defaultLocale;
        }
        if (text.startsWith("i18n:")) {
            String key = text.substring(5);
            if (current.messageKeys.contains(key)) {
                return message(current, locale, key);
            }
        }
        if (current.messageKeys.contains(text)) {
            return message(current, locale, text);
        }
        if (translationService == null) {
            return text;
        }

        if (blocking) {
            return translationService.translateBlocking(text, locale, persist);
        }
        return prefetch
                ? translationService.translateWithPrefetch(text, locale, persist, executor, observe)
                : translationService.translate(text, locale, persist);
    }

    /**
     * 用于命令提示中的可用语言列表。
     */
    public String describeLocales() {
        List<String> parts = new ArrayList<String>();
        for (LocaleDefinition definition : packs.locales.values()) {
            parts.add("§b" + definition.getCode() + " §8(§f" + definition.getDisplayName() + "§8)");
        }
        return join(parts, " §8· ");
    }

    private static String join(List<String> parts, String separator) {
        StringBuilder builder = new StringBuilder();
        for (String part : parts) {
            if (builder.length() > 0) {
                builder.append(separator);
            }
            builder.append(part);
        }
        return builder.toString();
    }
}
