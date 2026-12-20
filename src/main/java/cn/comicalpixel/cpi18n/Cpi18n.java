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
import net.bai.cpi18n.ReloadSettings;
import net.bai.cpi18n.command.ConfigValidator;
import net.bai.cpi18n.storage.DeferredStorage;
import net.bai.cpi18n.storage.FileStorage;
import net.bai.cpi18n.translate.UiSamples;
import net.bai.cpi18n.translate.PrewarmBatch;
import net.bai.cpi18n.translate.RemotePolicy;
import org.bukkit.scheduler.BukkitTask;
import net.bai.cpi18n.gui.LanguagePaginationGui;
import net.bai.cpi18n.listener.ClientLanguageListener;
import net.bai.cpi18n.papi.PlaceholderHook;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.configuration.file.FileConfiguration;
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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public class Cpi18n extends JavaPlugin {

    private final PlayerNames playerNames = new PlayerNames();
    public PlayerNames getPlayerNames() { return playerNames; }

    private int viewRefresh;
    private BukkitTask warming;
    private LanguageManager languageManager;
    private volatile TranslationService translationService;
    private volatile Storage storage;
    private volatile FileConfiguration activeConfig;
    // A candidate is visible only to its builders, not to network callbacks or async logins.
    private final ThreadLocal<FileConfiguration> buildingConfig = new ThreadLocal<>();
    private final ThreadLocal<TranslationService> buildingService = new ThreadLocal<>();
    private ExecutorService storageWorker;
    private volatile DeferredStorage opening;
    private volatile boolean reloading;

    @Override public FileConfiguration getConfig() {
        FileConfiguration candidate = buildingConfig.get();
        if (candidate != null) return candidate;
        FileConfiguration current = activeConfig;
        return current == null ? super.getConfig() : current;
    }

    @Override public void reloadConfig() {
        super.reloadConfig();
        activeConfig = super.getConfig();
    }

    private LanguageGui languageGui;
    private PacketTranslator packetTranslator;
    private FeatureManager featureManager;
    private LanguagePaginationGui paginationGui;
    private PlaceholderHook placeholderHook;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        try {
            activeConfig = ReloadSettings.read(this);
        } catch (Exception badConfig) {
            // Never turn an invalid offline configuration into a remote-enabled installation.
            YamlConfiguration safe = new YamlConfiguration();
            safe.set("translation.provider", "dictionary");
            safe.set("storage.type", "memory");
            activeConfig = safe;
            getLogger().severe("config.yml 读取失败，已停用联网翻译和持久化；请修复并执行 /cpi18n reload。");
        }
        storageWorker = Executors.newSingleThreadExecutor(task -> {
            Thread thread = new Thread(task, "cpi18n-storage-open");
            thread.setDaemon(true);
            return thread;
        });
        for (Player online : getServer().getOnlinePlayers()) playerNames.join(online.getName());
        saveBundledLanguages();

        languageManager = new LanguageManager(this);
        languageManager.load();
        featureManager = new FeatureManager(this, languageManager::hasLocale);

        try {
            storage = createStorage(getConfig(), true);
        } catch (Exception | LinkageError unavailable) {
            getLogger().severe("存储初始化失败，暂时使用内存存储。请检查 storage 配置和目录权限。");
            storage = new MemoryStorage();
        }

        playerNames.setRecentSeconds(getConfig().getInt("translation.recent-player-seconds", 600));
        Translator translator;
        RemoteTranslator remote;
        try {
            translator = createDictionary(featureManager.readProtectedWords());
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
        cancelWarmup();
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
        DeferredStorage pending = opening;
        opening = null;
        if (pending != null) pending.abandon();
        if (languageManager != null) languageManager.shutdownStorage();
        if (storageWorker != null) storageWorker.shutdown();
        reloading = false;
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

    private Storage createStorage(FileConfiguration config, boolean startup) throws Exception {
        String type = config.getString("storage.type", "file").trim().toLowerCase(Locale.ROOT);
        switch (type) {
            case "memory":
                return storage instanceof MemoryStorage ? storage : new MemoryStorage();
            case "file":
                FileStorage file = new FileStorage(getDataFolder());
                file.init();
                return file;
            case "mysql":
                ConfigurationSection mysql = config.getConfigurationSection("storage.mysql");
                if (mysql == null) throw new IllegalArgumentException("storage.mysql");
                return new DeferredStorage(new MySqlStorage(mysql), startup ? new MemoryStorage() : null, storageWorker,
                        error -> getLogger().severe("MySQL 初始化失败（" + error.getClass().getSimpleName() + "），"
                                + (startup ? "暂用内存存储。" : "已保留原有存储。")));
            default:
                throw new IllegalArgumentException("storage.type");
        }
    }

    private DictionaryTranslator createDictionary(java.util.Set<String> extraProtected) throws Exception {
        if (!getConfig().getBoolean("translation.enabled", true)) return null;
        YamlConfiguration terms = loadDictionary("file", "dictionary/terms.yml");
        YamlConfiguration conversions = loadDictionary("zh-tw-map", "dictionary/zh_tw.yml");
        List<String> protectedWords = new java.util.ArrayList<>(getConfig().getStringList("translation.protected-words"));
        protectedWords.addAll(extraProtected);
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
        String providerCredential = getConfig().getString("translation.remote.api-key", "");
        int timeout = getConfig().getInt("translation.remote.timeout-ms", 8000);
        int maxTokens = getConfig().getInt("translation.remote.max-tokens", 512);
        DictionaryTranslator converter = dictionary instanceof DictionaryTranslator
                ? (DictionaryTranslator) dictionary : null;
        if (converter == null) {
            getLogger().warning("离线词典不可用，远程翻译的繁体转换将不起作用。");
        }
        RemoteTranslator remote = new RemoteTranslator(
                apiBase, model, providerCredential, timeout, maxTokens, converter);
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

    /** Validate local settings before attempting a connection or creating a table in a new database. */
    private FileConfiguration validatedSettings() throws Exception {
        FileConfiguration config = ReloadSettings.read(this);
        buildingConfig.set(config);
        try {
            saveBundledLanguages();
            ConfigValidator.checkReload(this);
            return config;
        } finally {
            buildingConfig.remove();
        }
    }

    /** Synchronous compatibility API. Never start a JDBC connection on the Bukkit thread. */
    public boolean reload() {
        if (reloading) return false;
        reloading = true;
        try {
            FileConfiguration config = validatedSettings();
            if ("mysql".equalsIgnoreCase(config.getString("storage.type", "").trim())) {
                ConfigurationSection old = getConfig().getConfigurationSection("storage.mysql");
                if (!(getStorage() instanceof MySqlStorage) || old == null
                        || !old.getValues(false).equals(config.getConfigurationSection("storage.mysql").getValues(false))) {
                    getLogger().warning("切换或重新连接 MySQL 请使用 /cpi18n reload 或 reloadAsync。");
                    return false;
                }
                return install(config, storage, true);
            }
            return install(config, createStorage(config, false), true);
        } catch (Exception | LinkageError problem) {
            return reloadFailed(problem);
        } finally {
            reloading = false;
        }
    }

    /** Called by /cpi18n reload. A storage failure is not a successful fallback to memory. */
    public void reloadAsync(Consumer<Boolean> done) {
        if (reloading) {
            done.accept(false);
            return;
        }
        reloading = true;
        FileConfiguration config;
        Storage candidate;
        try {
            config = validatedSettings();
            candidate = createStorage(config, false);
        } catch (Exception | LinkageError problem) {
            reloading = false;
            done.accept(reloadFailed(problem));
            return;
        }
        if (!(candidate instanceof DeferredStorage)) {
            finishReload(config, candidate, done);
            return;
        }
        DeferredStorage pending = (DeferredStorage) candidate;
        opening = pending;
        pending.whenReady(ok -> {
            if (opening != pending) return;
            // onDisable owns the pending backend until this callback claims it.
            try {
                getServer().getScheduler().runTask(this, () -> {
                    if (opening != pending) return;
                    opening = null;
                    if (ok) finishReload(config, pending, done);
                    else {
                        reloading = false;
                        done.accept(false);
                    }
                });
            } catch (RuntimeException stopped) {
                if (opening == pending) {
                    opening = null;
                    pending.abandon();
                    reloading = false;
                    reloadFailed(stopped);
                }
            }
        });
    }

    private void finishReload(FileConfiguration config, Storage candidate, Consumer<Boolean> done) {
        boolean success;
        try {
            success = install(config, candidate, true);
        } finally {
            reloading = false;
        }
        done.accept(success);
    }

    public boolean reloadDictionary() {
        if (reloading) return false;
        return install(getConfig(), storage, false);
    }

    /** Only permit a known-safe field name in diagnostics, never log YAML fragments or JDBC URLs. */
    private boolean reloadFailed(Throwable problem) {
        String detail = problem.getMessage();
        if (detail == null || !detail.matches("validate[.][a-z-]+( [a-z0-9._-]+)?|(?:storage|translation|packets|gui|messages)(?:[.][a-z0-9_-]+)*|PacketEvents")) detail = problem.getClass().getSimpleName();
        getLogger().warning("重载失败，保留当前配置（" + detail + "）。请检查配置和词典文件。");
        return false;
    }

    private boolean install(FileConfiguration candidate, Storage backend, boolean full) {
        PacketTranslator oldPackets = packetTranslator;
        TranslationService old = translationService;
        PacketTranslator packets = null;
        TranslationService next = null;
        boolean committed = false;
        buildingConfig.set(candidate);
        try {
            if (!full && !featureManager.validModules()) {
                throw new IllegalArgumentException("translation.dictionary.modules");
            }
            Runnable publishPacks = full ? languageManager.stagePacks() : null;
            FeatureManager.SafetyLists lists = featureManager.stageSafetyLists(full);
            Translator dictionary = createDictionary(lists.protectedWords);
            RemoteTranslator remote = createRemote(dictionary);
            String source = full ? LanguageManager.normalize(candidate.getString("source-locale", "en_us"))
                    : languageManager.getSourceLocale();
            old.samples().save();
            next = new TranslationService(this, dictionary, remote, source,
                    candidate.getInt("storage.cache-size", 20000),
                    candidate.getBoolean("translation.skip-if-target-script", true), false);
            buildingService.set(next);
            packets = registerPacketTranslator(oldPackets == null ? null : oldPackets.snapshotViews());
            if (oldPackets != null && packets == null && candidate.getBoolean("packets.enabled", true)) {
                throw new IllegalStateException("PacketEvents");
            }
            // Cache import is the final fallible step. Until it succeeds the old listener remains active.
            old.transferCacheTo(next);
            activeConfig = candidate;
            if (publishPacks != null) publishPacks.run();
            lists.apply();
            playerNames.setRecentSeconds(candidate.getInt("translation.recent-player-seconds", 600));
            languageManager.attachTranslationService(next);
            translationService = next;
            packetTranslator = packets;
            committed = true;
        } catch (Exception | LinkageError problem) {
            return reloadFailed(problem);
        } finally {
            buildingService.remove();
            buildingConfig.remove();
            if (!committed) {
                if (packets != null) packets.shutdown();
                if (next != null) next.discard();
                if (backend != storage) {
                    if (backend instanceof DeferredStorage) ((DeferredStorage) backend).abandon();
                    else backend.close();
                }
            }
        }
        if (oldPackets != null) oldPackets.shutdown();
        old.discard();
        if (full) {
            storage = backend;
            languageManager.attachStorage(backend);
            for (Player player : getServer().getOnlinePlayers()) loadPlayerLocaleAsync(player.getUniqueId());
        }
        refreshTranslatedViews();
        prewarm();
        return true;
    }

    private void cancelWarmup() {
        if (warming != null) warming.cancel();
        warming = null;
    }

    /** Scheduled only when packets and at least one remote scene are enabled. Never replay chat. */
    private void prewarm() {
        cancelWarmup();
        TranslationService service = translationService;
        if (packetTranslator == null || !service.hasRemote()) return;
        java.util.Set<String> scenes = RemotePolicy.enabledScenes(getConfig());
        int limit = getConfig().getInt("translation.remote.max-requests-per-minute", 120);
        if (scenes.isEmpty() || limit < 4) return;
        boolean auto = getConfig().getBoolean("translation.auto-prewarm.enabled", false)
                && (scenes.contains("window") || scenes.contains("inventory") || scenes.contains("scoreboard"));
        List<String> phrases = getConfig().getStringList("translation.remote.prewarm");
        if (!auto && phrases.isEmpty()) return;
        List<String> locales = new java.util.ArrayList<>();
        languageManager.getLocales().forEach(locale -> locales.add(locale.getCode()));
        warming = getServer().getScheduler().runTaskLater(this, new Runnable() {
            private PrewarmBatch<UiSamples.Row> batch;
            private boolean first = true;

            @Override public void run() {
                if (translationService != service) return;
                if (batch == null) {
                    batch = new PrewarmBatch<>(first ? phrases : java.util.Collections.emptyList(), locales,
                            auto ? service.samples().prewarm() : java.util.Collections.emptyList(), limit);
                    first = false;
                }
                try (TranslationService.Scope ignored = service.scope(null, "prewarm")) {
                    batch.tick((text, code) -> !service.warmAsync(text, code, true).isDone(),
                            row -> scenes.contains(row.context) && languageManager.hasLocale(row.locale)
                                    && service.warmSample(row));
                }
                if (!batch.hasMore()) batch = null;
                if (batch != null || auto) {
                    warming = getServer().getScheduler().runTaskLater(Cpi18n.this, this, batch == null ? 6000L : 1L);
                } else warming = null;
            }
        }, 20L);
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
        TranslationService candidate = buildingService.get();
        return candidate == null ? translationService : candidate;
    }

    public Storage getStorage() {
        Storage current = storage;
        return current instanceof DeferredStorage ? ((DeferredStorage) current).current() : current;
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
