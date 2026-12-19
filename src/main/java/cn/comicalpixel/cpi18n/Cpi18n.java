package cn.comicalpixel.cpi18n;

import cn.comicalpixel.cpi18n.command.LangCommand;
import cn.comicalpixel.cpi18n.gui.LanguageGui;
import cn.comicalpixel.cpi18n.lang.DictionaryFile;
import cn.comicalpixel.cpi18n.lang.LanguageManager;
import cn.comicalpixel.cpi18n.listener.PlayerListener;
import cn.comicalpixel.cpi18n.protocol.PacketTranslator;
import net.bai.cpi18n.integration.PacketBackend;
import cn.comicalpixel.cpi18n.storage.MemoryStorage;
import cn.comicalpixel.cpi18n.storage.MySqlStorage;
import cn.comicalpixel.cpi18n.storage.Storage;
import cn.comicalpixel.cpi18n.translate.DictionaryTranslator;
import cn.comicalpixel.cpi18n.translate.RemoteTranslator;
import cn.comicalpixel.cpi18n.translate.TranslationService;
import cn.comicalpixel.cpi18n.translate.PlayerNames;
import cn.comicalpixel.cpi18n.translate.Translator;
import net.bai.cpi18n.FeatureManager;
import net.bai.cpi18n.translate.UiSamples;
import net.bai.cpi18n.gui.LanguagePaginationGui;
import net.bai.cpi18n.listener.ClientLanguageListener;
import net.bai.cpi18n.papi.PlaceholderHook;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.logging.Level;

public class Cpi18n extends JavaPlugin {

    private final PlayerNames playerNames = new PlayerNames();
    public PlayerNames getPlayerNames() { return playerNames; }

    private int viewRefresh;
    private LanguageManager languageManager;
    private TranslationService translationService;
    private Storage storage;
    private LanguageGui languageGui;
    private PacketTranslator packetTranslator;
    private FeatureManager featureManager;
    private LanguagePaginationGui paginationGui;
    private PlaceholderHook placeholderHook;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        for (Player online : getServer().getOnlinePlayers()) playerNames.join(online.getName());
        saveBundledLanguages();

        languageManager = new LanguageManager(this);
        languageManager.load();
        featureManager = new FeatureManager(this, languageManager::hasLocale);

        storage = createAndInitStorage();

        playerNames.setRecentSeconds(getConfig().getInt("translation.recent-player-seconds", 600));
        Translator translator;
        RemoteTranslator remote;
        try {
            translator = createDictionary();
            remote = createRemote(translator);
        } catch (Exception problem) {
            // A malformed custom dictionary must never cause a silent switch to remote-only operation.
            getLogger().severe("词典加载失败，暂用内置离线词典。修复后执行 /cpi18n terms reload：" + problem.getMessage());
            translator = fallbackDictionary();
            remote = null;
        }
        translationService = new TranslationService(
                this,
                translator,
                remote,
                languageManager.getSourceLocale(),
                getConfig().getInt("storage.cache-size", 20000),
                getConfig().getBoolean("translation.skip-if-target-script", true));

        languageManager.attachStorage(storage);
        languageManager.attachTranslationService(translationService);

        languageGui = new LanguageGui(this);
        paginationGui = new LanguagePaginationGui(this);
        logCompatibilityStatus();

        LangCommand langCommand = new LangCommand(this, false);
        registerCommand("lang", langCommand);
        registerCommand("cpi18n", new LangCommand(this, true));

        getServer().getPluginManager().registerEvents(new PlayerListener(this), this);
        ClientLanguageListener clientLanguage = new ClientLanguageListener(this);
        clientLanguage.register();
        placeholderHook = new PlaceholderHook(this);
        placeholderHook.start();
        packetTranslator = registerPacketTranslator(null);
        prewarm();

        // /reload 场景：重新拉取在线玩家的语言设置
        for (Player player : getServer().getOnlinePlayers()) {
            loadPlayerLocaleAsync(player.getUniqueId());
            clientLanguage.probeAfterJoin(player);
        }

        getLogger().info("cpi18n 已启用 | 默认语言: " + languageManager.getDefaultLocale()
                + " | 原文语言: " + languageManager.getSourceLocale()
                + " | 翻译源: " + describeTranslator(translator, remote));
        getLogger().info("cpi18n | 原作者: SmallGodGold | 魔改 By XueBaiXD @ YanYuTingTeam");
    }

    @Override
    public void onDisable() {
        if (placeholderHook != null) {
            placeholderHook.close();
            placeholderHook = null;
        }
        if (packetTranslator != null) {
            packetTranslator.shutdown();
            packetTranslator = null;
        }
        if (translationService != null) {
            translationService.shutdown();
        }
        if (languageManager != null) languageManager.shutdownStorage();
    }

    private void saveBundledLanguages() {
        List<String> languages = getConfig().getStringList("languages");
        if (languages.isEmpty()) {
            languages = Arrays.asList("en_us", "zh_cn", "zh_tw");
        }
        for (String raw : languages) {
            String code = LanguageManager.normalize(raw);
            if (code == null || !code.matches("[a-z0-9_-]+")) {
                continue;
            }
            String path = "lang/" + code + ".yml";
            File file = new File(getDataFolder(), path);
            if (file.isFile()) {
                continue;
            }
            try {
                saveResource(path, false);
            } catch (IllegalArgumentException e) {
                getLogger().warning("缺少内置语言文件: " + path);
            }
        }
    }

    private void registerCommand(String name, LangCommand executor) {
        PluginCommand command = getCommand(name);
        if (command == null) {
            getLogger().warning("plugin.yml 未注册命令: " + name);
            return;
        }
        command.setExecutor(executor);
        command.setTabCompleter(executor);
    }

    private Storage createStorage() {
        String type = getConfig().getString("storage.type", "mysql");
        if ("mysql".equalsIgnoreCase(type)) {
            ConfigurationSection section = getConfig().getConfigurationSection("storage.mysql");
            if (section == null) {
                getLogger().warning("缺少 storage.mysql 配置，使用内存存储。");
                return memoryStorage();
            }
            try {
                return new MySqlStorage(section);
            } catch (Exception e) {
                getLogger().severe("MySQL 配置无效，使用内存存储: " + e.getMessage());
            }
        }
        return memoryStorage();
    }

    private Storage memoryStorage() {
        return storage instanceof MemoryStorage ? storage : new MemoryStorage();
    }

    private DictionaryTranslator createDictionary() throws Exception {
        if (!getConfig().getBoolean("translation.enabled", true)) return null;
        YamlConfiguration terms = loadDictionary("file", "dictionary/terms.yml");
        YamlConfiguration conversions = loadDictionary("zh-tw-map", "dictionary/zh_tw.yml");
        List<String> protectedWords = new java.util.ArrayList<>(getConfig().getStringList("translation.protected-words"));
        protectedWords.addAll(featureManager.readProtectedWords());
        DictionaryTranslator translator = new DictionaryTranslator(terms, conversions, protectedWords);
        if (translator.size() == 0) throw new IllegalArgumentException("词典为空或没有有效词条");
        getLogger().info("离线词典已加载: " + translator.size() + " 条");
        return translator;
    }

    private DictionaryTranslator fallbackDictionary() {
        try (InputStream in = getResource("dictionary/terms.yml")) {
            if (in == null) return null;
            return new DictionaryTranslator(DictionaryFile.readTerms(new InputStreamReader(in, StandardCharsets.UTF_8)),
                    loadResourceDictionary("dictionary/zh_tw.yml"), getConfig().getStringList("translation.protected-words"));
        } catch (Exception ex) {
            getLogger().severe("内置词典不可用，已停止翻译：" + ex.getMessage());
            return null;
        }
    }

    /**
     * provider=hybrid（默认）时启用远程翻译；provider=dictionary 时只用离线词典。
     * translation.remote.apply-to 控制预热范围；网络请求只在后台线程执行。
     */
    private RemoteTranslator createRemote(Translator dictionary) {
        if (!getConfig().getBoolean("translation.enabled", true)) {
            return null;
        }
        String provider = getConfig().getString("translation.provider", "hybrid");
        provider = provider == null ? "hybrid" : provider.trim().toLowerCase(Locale.ROOT);
        if ("dictionary".equals(provider) || "offline".equals(provider)) {
            getLogger().info("远程翻译未启用（translation.provider=" + provider + "）");
            return null;
        }
        if ("hybrid".equals(provider) || "remote".equals(provider)
                || "index".equals(provider) || "index-translate".equals(provider)) {
            // 已知的 provider，继续
        } else {
            getLogger().warning("未知的 translation.provider=" + provider + "，仅使用离线词典");
            return null;
        }
        if (!getConfig().getBoolean("translation.remote.enabled", true)) {
            getLogger().info("远程翻译未启用（translation.remote.enabled=false）");
            return null;
        }
        String apiBase = getConfig().getString("translation.remote.api-base",
                "https://index-translate.bilibili.com/v1");
        String model = getConfig().getString("translation.remote.model", "Index-Translate-35B-A3B");
        String apiKey = getConfig().getString("translation.remote.api-key", "");
        int timeout = getConfig().getInt("translation.remote.timeout-ms", 8000);
        int maxTokens = getConfig().getInt("translation.remote.max-tokens", 512);
        DictionaryTranslator converter = dictionary instanceof DictionaryTranslator
                ? (DictionaryTranslator) dictionary : null;
        if (converter == null) {
            getLogger().warning("离线词典不可用，远程翻译的繁体转换将不起作用。");
        }
        RemoteTranslator remote = new RemoteTranslator(
                apiBase, model, apiKey, timeout, maxTokens, converter);
        getLogger().info("远程翻译已启用"
                + " | 模型: " + remote.getModel()
                + " | 超时 " + remote.getTimeoutMillis() + "ms（后台请求，聊天按等待预算发送一次）");
        return remote;
    }

    /**
     * 合并内置词典与玩家词典：内置提供最新词条，玩家文件中的同名键优先（可自行修改）。
     */
    private YamlConfiguration loadDictionary(String configKey, String defaultPath) throws Exception {
        String path = getConfig().getString("translation.dictionary." + configKey, defaultPath);
        if (path == null || path.trim().isEmpty()) {
            path = defaultPath;
        }
        path = path.replace('\\', '/');
        File file = new File(getDataFolder(), path);
        if (!file.getCanonicalFile().toPath().startsWith(getDataFolder().getCanonicalFile().toPath())) {
            throw new IllegalArgumentException("词典文件必须位于插件数据目录内");
        }
        if (!file.isFile()) {
            try {
                saveResource(path, false);
            } catch (IllegalArgumentException e) {
                getLogger().warning("缺少内置词典资源: " + path);
            }
        }
        if ("file".equals(configKey)) return featureManager.loadEffectiveTerms();
        YamlConfiguration merged = DictionaryFile.empty();
        try {
            copyLeaves(loadResourceDictionary(path), merged);
        } catch (Exception e) {
            getLogger().warning("内置词典 " + path + " 解析失败: " + e.getMessage());
        }
        YamlConfiguration disk = loadFileDictionary(file);
        // These exact old defaults changed meaning. Keep operator variants and custom conversion files intact.
        if (disk != null && "dictionary/zh_tw.yml".equals(path)) {
            if ("訊息".equals(disk.getString("信息")) && merged.contains("信息")) disk.set("信息", null);
            if ("登出".equals(disk.getString("注销")) && merged.contains("注销")) disk.set("注销", null);
        }
        copyLeaves(disk, merged);
        if (merged.getKeys(false).isEmpty()) throw new IllegalArgumentException("简繁转换表为空或不存在");
        return merged;
    }

    private YamlConfiguration loadResourceDictionary(String path) throws Exception {
        InputStream stream = getResource(path);
        if (stream == null) {
            return null;
        }
        try {
            return DictionaryFile.read(
                    new InputStreamReader(stream, StandardCharsets.UTF_8));
        } finally {
            stream.close();
        }
    }

    private YamlConfiguration loadFileDictionary(File file) throws Exception {
        if (file == null || !file.isFile()) {
            return null;
        }
        try (InputStreamReader reader = new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8)) {
            return DictionaryFile.read(reader);
        }
    }

    private static void copyLeaves(ConfigurationSection from, ConfigurationSection to) {
        if (from == null) {
            return;
        }
        for (String key : from.getKeys(true)) {
            if (!from.isConfigurationSection(key)) {
                to.set(key, from.get(key));
            }
        }
    }

    private static String describeTranslator(Translator dictionary, RemoteTranslator remote) {
        if (dictionary != null && remote != null) {
            return "离线词典 + 远程翻译(" + remote.getModel() + ")";
        }
        if (remote != null) {
            return "远程翻译(" + remote.getModel() + ")";
        }
        if (dictionary != null) {
            return "离线词典";
        }
        return "关闭";
    }

    /**
     * 重载 config.yml、语言文件、词典与远程翻译配置（/i18n reload）。
     * 先构建新组件，全部成功后再替换旧组件，避免重载失败把插件留在半初始化状态。
     */
    public boolean reload() {
        try {
            // Bukkit's reloadConfig alone can silently replace malformed YAML with defaults.
            try (InputStreamReader config = new InputStreamReader(new FileInputStream(
                    new File(getDataFolder(), "config.yml")), StandardCharsets.UTF_8)) {
                new YamlConfiguration().load(config);
            }
            reloadConfig();
            Translator dictionary = createDictionary();
            RemoteTranslator remote = createRemote(dictionary);
            saveBundledLanguages();
            languageManager.load();
            featureManager.reloadLocks();
            Storage newStorage = createAndInitStorage();
            storage = newStorage;
            languageManager.attachStorage(newStorage);
            replaceTranslation(dictionary, remote);
            for (Player player : getServer().getOnlinePlayers()) loadPlayerLocaleAsync(player.getUniqueId());
            getLogger().info("配置已重载 | 默认语言: " + languageManager.getDefaultLocale()
                    + " | 原文语言: " + languageManager.getSourceLocale()
                    + " | 翻译源: " + describeTranslator(dictionary, remote));
            return true;
        } catch (Exception | LinkageError error) {
            getLogger().log(Level.SEVERE, "配置重载失败", error);
            return false;
        }
    }

    /** Reload operator files without touching storage, language preferences or their pending reads. */
    public boolean reloadDictionary() {
        try {
            Translator dictionary = createDictionary();
            replaceTranslation(dictionary, createRemote(dictionary));
            return true;
        } catch (Exception | LinkageError error) {
            getLogger().warning("词典重载失败，请检查词典与配置：" + error.getMessage());
            return false;
        }
    }

    private void replaceTranslation(Translator dictionary, RemoteTranslator remote) {
        PacketBackend.Views views = packetTranslator == null ? null : packetTranslator.snapshotViews();
        if (translationService != null) translationService.samples().save();
        TranslationService next = new TranslationService(this, dictionary, remote, languageManager.getSourceLocale(),
                getConfig().getInt("storage.cache-size", 20000),
                getConfig().getBoolean("translation.skip-if-target-script", true), translationService == null);
        if (packetTranslator != null) {
            packetTranslator.shutdown();
            packetTranslator = null;
        }
        if (translationService != null) {
            translationService.transferCacheTo(next);
            translationService.shutdown();
        }
        playerNames.setRecentSeconds(getConfig().getInt("translation.recent-player-seconds", 600));
        translationService = next;
        languageManager.attachTranslationService(next);
        packetTranslator = registerPacketTranslator(views);
        refreshTranslatedViews();
        prewarm();
    }

    /** Schedule only operator phrases and opt-in, sanitized UI samples. Never replay chat history. */
    private void prewarm() {
        if (packetTranslator == null || !translationService.hasRemote() || !getConfig().getBoolean("packets.enabled", true)) return;
        List<String> types = new java.util.ArrayList<>();
        for (String type : getConfig().getStringList("translation.remote.apply-to")) types.add(type.trim().toLowerCase(Locale.ROOT));
        if (types.isEmpty()) return;
        TranslationService service = translationService;
        List<String> phrases = getConfig().getStringList("translation.remote.prewarm");
        List<UiSamples.Row> rows = service.samples().prewarm();
        if (phrases.isEmpty() && rows.isEmpty()) return;
        getServer().getScheduler().runTaskLater(this, () -> {
            if (translationService != service) return;
            try (TranslationService.Scope ignored = service.scope(null, "prewarm")) {
                int budget = 64;
                for (String phrase : phrases) {
                    if (phrase == null || phrase.length() > 300 || phrase.trim().isEmpty()) continue;
                    for (cn.comicalpixel.cpi18n.lang.LocaleDefinition locale : languageManager.getLocales()) {
                        if (budget-- <= 0) return;
                        service.warmAsync(phrase.trim(), locale.getCode(), true);
                    }
                }
                // Reserve most of the rolling provider budget for current viewers.
                budget = Math.min(budget, getConfig().getInt("translation.remote.max-requests-per-minute", 120) / 4);
                for (UiSamples.Row row : rows) {
                    if (budget <= 0) break;
                    if (!languageManager.hasLocale(row.locale) || !mayWarm(row.context, types)) continue;
                    if (service.warmSample(row)) budget--;
                }
            }
        }, 20L);
    }

    private boolean mayWarm(String context, List<String> types) {
        switch (context) {
            case "window": return (types.contains("window") || types.contains("gui")) && getConfig().getBoolean("packets.open-window", true);
            case "inventory": case "item-lore":
                return (types.contains("items") || types.contains("item") || types.contains("inventory"))
                        && (getConfig().getBoolean("packets.items.window", true) || getConfig().getBoolean("packets.items.set-slot", true)
                        || getConfig().getBoolean("packets.items.equipment", true));
            case "scoreboard": return types.contains("scoreboard") && (getConfig().getBoolean("packets.scoreboard.objective", true)
                    || getConfig().getBoolean("packets.scoreboard.score", true) || getConfig().getBoolean("packets.scoreboard.team", true));
            default: return false;
        }
    }

    private Storage createAndInitStorage() {
        Storage created = createStorage();
        try {
            created.init();
        } catch (Exception e) {
            getLogger().severe("存储初始化失败，已回退到内存存储: " + e.getMessage());
            created = memoryStorage();
            try {
                created.init();
            } catch (Exception ignored) {
                // 内存存储不会失败
            }
        }
        return created;
    }

    /** Coalesce repeated term edits and spread inventory/scoreboard updates across ticks. */
    public void refreshTranslatedViews() {
        if (packetTranslator == null) return;
        int revision = ++viewRefresh;
        getServer().getScheduler().runTask(this, new Runnable() {
            private List<Player> viewers;
            private int next;
            @Override public void run() {
                if (revision != viewRefresh || packetTranslator == null) return;
                if (viewers == null) viewers = new java.util.ArrayList<>(getServer().getOnlinePlayers());
                int until = Math.min(next + 5, viewers.size());
                while (next < until) {
                    Player player = viewers.get(next++);
                    if (player.isOnline()) packetTranslator.refreshPlayer(player);
                }
                if (next < viewers.size()) getServer().getScheduler().runTask(Cpi18n.this, this);
            }
        });
    }

    public boolean isPlaceholderRegistered() {
        return placeholderHook != null && placeholderHook.isRegistered();
    }

    private PacketTranslator registerPacketTranslator(PacketBackend.Views views) {
        PacketTranslator translator = new PacketTranslator(this);
        translator.register(views);
        return translator.isActive() ? translator : null;
    }

    /**
     * 在 AsyncPlayerPreLoginEvent 里预加载语言，避免刚进服的一批数据包仍按默认语言翻译。
     */
    public void loadPlayerLocaleBlocking(final UUID uuid) {
        languageManager.loadStoredLocale(uuid, false);
    }

    public void loadPlayerLocaleAsync(final UUID uuid) {
        languageManager.loadStoredLocale(uuid, true);
    }

    private void logCompatibilityStatus() {
        FeatureManager.CompatibilityStatus status = featureManager.checkStartupCompatibility();
        if (!status.isCompatible()) {
            getLogger().warning("兼容性检查未通过: Java=" + status.getJavaVersion()
                    + ", dataFolder=" + status.isDataFolderReady());
        }
    }

    public FeatureManager getFeatureManager() {
        return featureManager;
    }

    public LanguagePaginationGui getPaginationGui() {
        return paginationGui;
    }

    public LanguageManager getLanguageManager() {
        return languageManager;
    }

    public TranslationService getTranslationService() {
        return translationService;
    }

    public Storage getStorage() {
        return storage;
    }

    public LanguageGui getLanguageGui() {
        return languageGui;
    }

    public PacketTranslator getPacketTranslator() {
        return packetTranslator;
    }

    public boolean isDebugEnabled() {
        return getConfig().getBoolean("debug", false);
    }
}
