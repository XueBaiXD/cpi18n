package cn.comicalpixel.cpi18n.translate;

import cn.comicalpixel.cpi18n.Cpi18n;
import net.bai.cpi18n.translate.CustomTerms;
import net.bai.cpi18n.translate.GameTemplates;
import net.bai.cpi18n.translate.RemotePolicy;
import net.bai.cpi18n.translate.ContextTerms;
import net.bai.cpi18n.translate.UiSamples;
import net.bai.cpi18n.translate.TranslationQueue;
import net.bai.cpi18n.translate.ServerProfile;
import net.bai.cpi18n.translate.ChatEcho;
import java.util.UUID;
import java.util.concurrent.atomic.LongAdder;
import java.util.LinkedHashSet;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 翻译服务：离线词典优先，远程翻译（bilibili Index-Translate）作为兜底。
 * <p>
 * 主线程只会走 {@link #translate(String, String)}，只查词典和缓存，绝不发起网络请求；
 * 网络请求放在 {@link #translateBlocking(String, String)} 中，只允许异步线程调用。
 */
public final class TranslationService {

    private static final long EXEMPT_TTL_MILLIS = 15000L;
    private static final int MAX_EXEMPT_PER_PLAYER = 256;
    private final UiSamples samples;
    private final ContextTerms contextTerms;
    private final long queueLifetime;
    private final LongAdder skipped = new LongAdder(), localNanos = new LongAdder(), timed = new LongAdder(),
            expiredJobs = new LongAdder(), queueNanos = new LongAdder(), dequeued = new LongAdder();
    private static final Set<String> SCENES = Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(
            "chat", "window", "inventory", "item-name", "item-lore", "entity", "tab", "bossbar",
            "scoreboard", "actionbar", "title", "subtitle")));
    private final String profile;
    private final Set<String> remoteScenes;
    private final String providerFingerprint;
    private final Map<String, LongAdder[]> firstLookups = new LinkedHashMap<>();
    private final List<String> protectedChatPrefixes = new java.util.ArrayList<>();
    private final Set<String> manualWarm;
    private final LongAdder promoted = new LongAdder(), cancelledViews = new LongAdder();
    private final Durations localTimes = new Durations(), waits = new Durations(), remoteTimes = new Durations();

    /** Keep a bounded, allocation-free ring on the hot path. Sorting only happens on /stats. */
    private static final class Durations {
        final long[] window = new long[256];
        int index, size;
        synchronized void add(long time) {
            window[index] = time;
            index = (index + 1) % window.length;
            if (size < window.length) size++;
        }
        long p95(TimeUnit unit) {
            long[] copy;
            synchronized (this) { copy = Arrays.copyOf(window, size); }
            if (copy.length == 0) return 0;
            Arrays.sort(copy);
            return unit.convert(copy[(95 * copy.length - 1) / 100], TimeUnit.NANOSECONDS);
        }
    }

    /** One lightweight token per open menu, never a Player or an inventory snapshot. */
    public static final class View {
        private volatile boolean closed;
        private Set<Warmup> jobs;

        private synchronized boolean add(Warmup task) {
            if (closed) return false;
            if (jobs == null) jobs = new HashSet<>();
            jobs.add(task);
            return true;
        }

        private synchronized void remove(Warmup task) {
            if (jobs != null) jobs.remove(task);
        }

        public void close() {
            Set<Warmup> abandoned;
            synchronized (this) {
                closed = true;
                abandoned = jobs;
                jobs = null;
            }
            // A completion may notify a different window. Never hold the token lock here.
            if (abandoned != null) for (Warmup job : abandoned) job.unwatch(this);
        }
    }

    private final ThreadLocal<Scope> current = new ThreadLocal<>();

    /** A packet may synchronously trigger another send. Always restore its caller's scope, even on error. */
    public final class Scope implements AutoCloseable {
        private final Scope previous;
        private final UUID viewer;
        private String context;
        private View view;
        private Scope(UUID viewer, String context) {
            this.previous = current.get();
            this.viewer = viewer;
            context(context);
            current.set(this);
        }
        public void context(String value) { context = value == null ? "" : value; }
        @Override public void close() {
            if (previous == null) current.remove(); else current.set(previous);
        }
    }

    public Scope scope(UUID viewer, String context) { return new Scope(viewer, context); }
    public Scope nested(String context) {
        Scope parent = current.get();
        Scope child = new Scope(parent == null ? null : parent.viewer, context);
        if (parent != null) child.view = parent.view;
        return child;
    }
    public Scope viewing(View view) {
        Scope child = nested(context());
        child.view = view;
        return child;
    }
    private String context() { Scope scope = current.get(); return scope == null ? "" : scope.context; }
    private String sampleContext() {
        String scene = context();
        return "item-name".equals(scene) ? "inventory" : scene;
    }
    public UiSamples samples() { return samples; }
    /** 只保留最近 64 条玩家聊天/指令，用于聊天包内的包含匹配 */
    private static final int MAX_PLAYER_TEXTS = 64;
    private final RemotePolicy remotePolicy;
    private final GameTemplates templates;
    private final long lifetime;
    private final LongAdder requests = new LongAdder(), customHits = new LongAdder(), cacheHits = new LongAdder(),
            localHits = new LongAdder(), unchanged = new LongAdder(), remoteCalls = new LongAdder(),
            failed = new LongAdder(), rejected = new LongAdder(), totalNanos = new LongAdder();

    /*
     * 以下内容属于技术标识，翻译后只会破坏原有含义，统一保持原文。
     */
    private static final Pattern URL_PATTERN =
            Pattern.compile("(?i)^(?:https?://|ftp://|www\\.)\\S+$");
    private static final Pattern EMAIL_PATTERN =
            Pattern.compile("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");
    private static final Pattern IP_PATTERN =
            Pattern.compile("^\\d{1,3}(?:\\.\\d{1,3}){3}(?::\\d{1,5})?$");
    private static final Pattern COMMAND_PATTERN =
            Pattern.compile("^/[A-Za-z0-9_.:-]+(?:\\s.*)?$");
    private static final Pattern PATH_PATTERN =
            Pattern.compile("^(?:[A-Za-z]:[\\\\/]|/|\\.{1,2}[\\\\/]).*$");
    private static final Pattern NAMESPACED_ID = Pattern.compile("^[a-z0-9_.-]+:(?![0-9]+$)[a-z0-9_./-]+$");
    private static final Pattern DOTTED_KEY = Pattern.compile("^[a-z0-9_-]+(?:\\.[a-z0-9_-]+)+$");
    private static final Pattern SNAKE_CASE = Pattern.compile("^[A-Za-z0-9]+(?:_[A-Za-z0-9]+)+$");
    private static final Pattern UPPER_CONSTANT = Pattern.compile("^(?=[A-Z0-9_]*[0-9_])[A-Z0-9_]{3,}$");
    private static final Pattern HEX_COLOR =
            Pattern.compile("^#(?:[0-9A-Fa-f]{6}|[0-9A-Fa-f]{8})$");
    private static final Pattern VERSION =
            Pattern.compile("^[vV]?\\d+(?:\\.\\d+){1,3}(?:[-+][A-Za-z0-9._-]+)?$");
    /** 译文里残留的英文单词；用于判断词典结果是否还夹着没翻的英文。 */
    private static final Pattern FORMAT = Pattern.compile("(?i)[§&][0-9a-fk-orx]");
    private static final Pattern LATIN_WORD = Pattern.compile("[A-Za-z]{3,}");
    /** 常见缩写/技术词，留在译文里不算漏翻，不值得为它们再走一次远程翻译。 */
    private static final Set<String> IGNORED_LATIN = Collections.unmodifiableSet(
            new HashSet<String>(Arrays.asList("pvp", "pve", "afk", "gg", "ez", "kd", "kdr", "tps",
                    "fps", "ping", "api", "url", "uri", "uuid", "hp", "mp", "xp", "lv", "op",
                    "npc", "ai", "ui", "ux", "sql", "cpu", "ram", "gpu", "dns", "cdn",
                    "http", "https", "www", "com", "net", "org", "yml", "json", "html", "css")));

    private final Cpi18n plugin;
    private final Translator translator;
    private final PlayerNames playerNames;
    private final Map<String, Warmup> queued = new ConcurrentHashMap<>();
    private static final CompletableFuture<Void> READY = CompletableFuture.completedFuture(null);
    private final DictionaryTranslator dictionary;
    private final RemoteTranslator remote;
    private final String sourceLocale;
    private final int cacheLimit;
    private final boolean skipTargetScript;

    private static final class Cached {
        final String value;
        final long at;
        final String fingerprint;
        Cached(String value, long at, String fingerprint) {
            this.value = value;
            this.at = at;
            this.fingerprint = fingerprint;
        }
    }
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();
    private final Set<String> cacheOrder = new LinkedHashSet<>();
    private final Map<String, CompletableFuture<String>> inFlight =
            new ConcurrentHashMap<String, CompletableFuture<String>>();

    private final Map<UUID, Map<String, Long>> exemptions = new ConcurrentHashMap<>();
    /** 最近玩家发送的聊天/指令，聊天插件用 SYSTEM 位置转发时据此跳过整条翻译。 */
    private final Deque<PlayerText> playerTexts = new ArrayDeque<PlayerText>();

    /** 后台预热远程翻译的线程池；队列满时直接丢弃，绝不阻塞游戏线程。 */
    private final ThreadPoolExecutor prefetchExecutor;

    /** 长期保留的译文缓存（不含聊天内容），下次启动直接命中，减少远程请求。 */
    private final File cacheFile;
    private final Map<String, Cached> persisted = new LinkedHashMap<>();
    private boolean diskDirty;
    // Guard pending writes with persisted; disk I/O uses the service monitor, never the packet-thread lock.
    private final Map<String, Cached> pendingWrites = new LinkedHashMap<>();
    private volatile boolean cacheReadFailed;
    private volatile boolean cacheWarning;
    private volatile boolean retired;
    private volatile long cacheEpoch;
    private BukkitTask persistTask;


    private volatile long lastWarningAt;

    public TranslationService(Cpi18n plugin, Translator translator, RemoteTranslator remote,
                              String sourceLocale, int cacheLimit, boolean skipTargetScript) {
        this(plugin, translator, remote, sourceLocale, cacheLimit, skipTargetScript, true);
    }

    public TranslationService(Cpi18n plugin, Translator translator, RemoteTranslator remote,
                              String sourceLocale, int cacheLimit, boolean skipTargetScript, boolean loadDisk) {
        this.plugin = plugin;
        this.playerNames = plugin.getPlayerNames();
        this.translator = translator;
        this.dictionary = translator instanceof DictionaryTranslator
                ? (DictionaryTranslator) translator : null;
        this.remote = remote;
        this.sourceLocale = sourceLocale;
        this.profile = ServerProfile.normalize(plugin.getConfig().getString("translation.server-profile", "general"));
        for (String prefix : plugin.getConfig().getStringList("translation.protected-chat-prefixes")) {
            String plain = ChatEcho.plain(prefix);
            if (!plain.isEmpty()) protectedChatPrefixes.add(plain);
        }
        this.manualWarm = new HashSet<>();
        for (String phrase : plugin.getConfig().getStringList("translation.remote.prewarm")) {
            if (phrase != null && !phrase.trim().isEmpty() && phrase.length() <= 300) manualWarm.add(phrase.trim());
        }
        this.cacheLimit = Math.max(1000, cacheLimit);
        this.skipTargetScript = skipTargetScript;
        this.remoteScenes = RemotePolicy.enabledScenes(plugin.getConfig());
        this.providerFingerprint = providerFingerprint(plugin.getConfig());
        for (String scene : SCENES) firstLookups.put(scene, counters());
        firstLookups.put("other", counters());
        this.cacheFile = new File(plugin.getDataFolder(), "temp.yml");
        this.remotePolicy = new RemotePolicy(plugin.getConfig().getInt("translation.remote.max-requests-per-minute", 120));
        this.templates = new GameTemplates(templateRows(plugin.getConfig()));
        this.lifetime = TimeUnit.DAYS.toMillis(Math.max(0, plugin.getConfig().getInt("storage.cache-days", 30)));
        this.samples = new UiSamples(plugin.getDataFolder(), plugin.getConfig(), plugin.getLogger());
        this.contextTerms = new ContextTerms(plugin.getConfig());
        this.queueLifetime = TimeUnit.MILLISECONDS.toNanos(Math.max(100, Math.min(60000,
                plugin.getConfig().getInt("translation.remote.max-queue-ms", 5000))));
        if (loadDisk) {
            loadCacheFile(false);
            samples.refresh(this::isSampleSolved);
        }
        int threads = Math.max(1, Math.min(16, plugin.getConfig().getInt("translation.prefetch-threads", 2)));
        this.prefetchExecutor = new ThreadPoolExecutor(threads, threads, 30L, TimeUnit.SECONDS,
                new TranslationQueue(),
                new ThreadFactory() {
                    private final AtomicInteger counter = new AtomicInteger();

                    @Override
                    public Thread newThread(Runnable runnable) {
                        Thread thread = new Thread(runnable,
                                "cpi18n-prefetch-" + counter.incrementAndGet());
                        thread.setDaemon(true);
                        return thread;
                    }
                },
                new ThreadPoolExecutor.AbortPolicy());
        // A reload candidate must never write anything before the handoff succeeds.
        if (loadDisk) startPersistence();
    }

    private void startPersistence() {
        if (persistTask != null) return;
        try {
            this.persistTask = Bukkit.getScheduler().runTaskTimerAsynchronously(plugin,
                    this::saveAll, 20L * 300L, 20L * 300L);
        } catch (Throwable ignored) {
            // 调度失败不影响翻译功能
        }
    }

    /** Bukkit replaces whole YAML lists. Upgrade stock lists only, never custom lists or []. */
    static List<Map<?, ?>> templateRows(org.bukkit.configuration.Configuration config) {
        String path = "translation.templates";
        List<Map<?, ?>> rows = config.getMapList(path);
        if (config.getDefaults() == null) return rows;
        List<Map<?, ?>> bundled = config.getDefaults().getMapList(path);
        if (rows.size() == 64 && bundled.size() > 64 && rows.equals(bundled.subList(0, 64))) return bundled;
        if (rows.size() != 9) return rows;
        String[][] legacy = {
            {"You mined {0} blocks", "你挖掘了{0}个方块", "你挖掘了{0}個方塊"},
            {"You earned {0} coins", "你获得了{0}枚金币", "你獲得了{0}枚金幣"},
            {"Your balance is {0}", "你的余额为{0}", "你的餘額為{0}"},
            {"You sold {0} items for {1}", "你出售了{0}件物品，获得{1}", "你出售了{0}件物品，獲得{1}"},
            {"You reached level {0}", "你已升至{0}级", "你已升至{0}級"},
            {"Game starts in {0} seconds", "游戏将在{0}秒后开始", "遊戲將在{0}秒後開始"},
            {"Position in queue: {0}", "排队位置：{0}", "排隊位置：{0}"},
            {"{0} joined the game", "{0}加入了游戏", "{0}加入了遊戲"},
            {"{0} left the game", "{0}离开了游戏", "{0}離開了遊戲"}
        };
        for (int i = 0; i < rows.size(); i++) {
            Map<?, ?> row = rows.get(i);
            if (row.size() != 3 || !legacy[i][0].equals(row.get("en")) || !legacy[i][1].equals(row.get("zh_cn"))
                    || !legacy[i][2].equals(row.get("zh_tw"))) return rows;
        }
        return bundled.isEmpty() ? rows : bundled;
    }

    private synchronized void saveAll() {
        if (retired) return;
        saveCacheFile();
        samples.save();
    }

    public String getSourceLocale() {
        return sourceLocale;
    }

    /**
     * 是否配置了远程翻译（用于决定聊天/标题是否需要延迟发包）。
     */
    public boolean hasRemote() {
        return remote != null;
    }

    public int getRemoteTimeoutMillis() {
        return remote == null ? 0 : remote.getTimeoutMillis();
    }

    /**
     * 主线程同步入口：只使用离线词典和缓存，未命中时保持原文。
     */
    public String translate(String text, String targetLocale) {
        return translate(text, targetLocale, true);
    }

    public String translate(String text, String targetLocale, boolean persist) {
        return translate(text, targetLocale, persist, Mode.LOCAL, null);
    }

    public String translateWithPrefetch(String text, String targetLocale) {
        return translateWithPrefetch(text, targetLocale, true);
    }

    public String translateWithPrefetch(String text, String targetLocale, boolean persist) {
        return translateWithPrefetch(text, targetLocale, persist, prefetchExecutor);
    }

    public String translateWithPrefetch(String text, String targetLocale, boolean persist, Executor executor) {
        return translateWithPrefetch(text, targetLocale, persist, executor, null);
    }

    public String translateWithPrefetch(String text, String locale, boolean persist, Executor executor,
                                        Consumer<CompletableFuture<Void>> observe) {
        return translate(text, locale, persist, Mode.PREFETCH, executor == null ? prefetchExecutor : executor, observe);
    }

    public String translateBlocking(String text, String targetLocale) {
        return translateBlocking(text, targetLocale, true);
    }

    public String translateBlocking(String text, String targetLocale, boolean persist) {
        return translate(text, targetLocale, persist, Mode.BLOCKING, null);
    }

    public String translatePreferringRemote(String text, String targetLocale) {
        return translatePreferringRemote(text, targetLocale, true);
    }

    public String translatePreferringRemote(String text, String targetLocale, boolean persist) {
        return translate(text, targetLocale, persist, Mode.BLOCKING, null);
    }

    private enum Mode { LOCAL, PREFETCH, BLOCKING }

    /** Publish a new immutable glossary view. No re-registration, cache flush or network wait. */
    public boolean applyTerm(CustomTerms.Entry term) {
        if (retired || dictionary == null || term == null) return false;
        CustomTerms.Entry applied = dictionary.applyTerm(term);
        // New requests use the masked key immediately. Invalidate matching queued/active work before
        // it can populate old keys; scan the much larger cache on a worker, not on the tick thread.
        CustomTerms delta = new CustomTerms(Collections.singletonList(applied));
        Set<String> pending = new HashSet<>(queued.keySet());
        pending.addAll(inFlight.keySet());
        invalidateUnmasked(pending, delta);
        try {
            prefetchExecutor.execute(TranslationQueue.task("prewarm", () -> {
                if (retired) return;
                Set<String> old = new HashSet<>(cache.keySet());
                synchronized (persisted) { old.addAll(persisted.keySet()); }
                invalidateUnmasked(old, delta);
                samples.refresh(this::isSampleSolved);
            }));
        } catch (java.util.concurrent.RejectedExecutionException busy) {
            // Masking still prevents use of the old entry. Disk entries are checked again on reload.
        }
        return true;
    }

    private void invalidateUnmasked(Set<String> keys, CustomTerms delta) {
        keys.removeIf(key -> {
            int split = key.indexOf('\0');
            return split < 0 || delta.find(key.substring(split + 1), keyLocale(key, split)).isEmpty();
        });
        if (!retired && !keys.isEmpty()) evict(keys);
    }

    public String translateCustomLiteral(String original, String target) {
        if (retired || original == null || original.length() > 4096 || RemoteTranslator.isSensitive(original)
                || stripFormat(original).trim().startsWith("/") || isExempt(original)) return original;
        if (dictionary != null && dictionary.containsTerm(original)) return translate(original, target, false);
        if (!hasCustomTerms() && !contextTerms.has(context(), target)) return original;
        TextProtection input = protect(original, target);
        return input.hasTerms ? input.restore(input.text, original) : original;
    }

    private boolean hasCustomTerms() {
        return dictionary != null && !dictionary.customTerms().isEmpty();
    }

    private TextProtection protect(String text, String target) {
        String scene = context();
        return TextProtection.prepare(text, playerNames, dictionary, target, contextTerms, scene);
    }

    private TextProtection prepare(String text, String target) {
        if (retired || (translator == null && remote == null) || text == null || text.isEmpty()
                || target == null || text.length() > 4096 || isExempt(text) || RemoteTranslator.isSensitive(text)) return null;
        // Inventory and scoreboard labels are often just a word. No token scan is needed here.
        boolean scoped = contextTerms.has(context(), target);
        if (scoped && playerNames.contains(stripFormat(text).trim())) return null;
        if (!scoped && dictionary != null && isEnglishWord(text)) {
            if (playerNames.contains(text) || target.startsWith("en")) return null;
            String term = dictionary.customTerms().englishWord(text, target);
            if (term != null) return TextProtection.term(term);
            if (dictionary.isProtectedText(text)) return null;
            if (dictionary.containsTerm(text)) return TextProtection.literal(text);
            // A capitalized unknown label may still be a name; use the normal identifier heuristics.
        }
        TextProtection input = null;
        if (scoped || hasCustomTerms()) {
            String plain = stripFormat(text).trim();
            if (plain.startsWith("/") || PATH_PATTERN.matcher(plain).matches()) return null;
            input = protect(text, target);
            // Look up a masked template, not an old cache entry for the unmodified sentence.
            if (input.hasTerms) return input;
        }

        if (dictionary != null && dictionary.isProtectedText(text)) return null;

        if (isTechnicalText(text)) return null;
        if (input == null) input = TextProtection.prepare(text, playerNames, dictionary);
        return needsTranslation(input.text, target) ? input : null;
    }

    /** Only use the exact local glossary for a confirmed UI title that collides with an account. */
    public String knownTitle(String text, String locale) {
        if (retired || dictionary == null || text == null || isExempt(text) || locale == null || locale.startsWith("en")
                || !isEnglishWord(text) || !playerNames.contains(text) || dictionary.isProtectedText(text)) return null;
        String scene = context();
        if (contextTerms.has(scene, locale)) {
            List<CustomTerms.Match> matches = contextTerms.find(text, scene, locale, Collections.emptyList());
            if (!matches.isEmpty()) return matches.get(0).value;
        }
        String term = dictionary.customTerms().englishWord(text, locale);
        if (term != null) return term;
        return dictionary.containsTerm(text) ? probeDictionary(text, locale) : null;
    }

    java.util.List<String> templateParts(java.util.List<String> parts, String locale) {
        if (retired || dictionary == null || parts.size() < 2 || parts.size() > 24) return null;
        int nonEmpty = 0;
        for (String part : parts) if (!part.isEmpty()) nonEmpty++;
        if (nonEmpty < 2) return null;
        String whole = String.join("", parts);
        if (whole.length() > 300 || isExempt(whole) || RemoteTranslator.isSensitive(whole)) return null;
        TextProtection input = protect(whole, locale);
        return input.splitTemplate(templates.render(input.text, locale), parts);
    }

    private static boolean isEnglishWord(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < 'A' || (c > 'Z' && c < 'a') || c > 'z') return false;
        }
        return !text.isEmpty();
    }

    private String translate(String original, String target, boolean persist, Mode mode, Executor executor) {
        return translate(original, target, persist, mode, executor, null);
    }

    private String translate(String original, String target, boolean persist, Mode mode, Executor executor,
                             Consumer<CompletableFuture<Void>> observe) {
        if (mode == Mode.BLOCKING) return resolve(original, target, persist, mode, executor, observe);
        long start = System.nanoTime();
        try { return resolve(original, target, persist, mode, executor, observe); }
        finally {
            long elapsed = System.nanoTime() - start;
            localNanos.add(elapsed);
            localTimes.add(elapsed);
            timed.increment();
        }
    }

    private String resolve(String original, String target, boolean persist, Mode mode, Executor executor,
                           Consumer<CompletableFuture<Void>> observe) {
        TextProtection input = prepare(original, target);
        requests.increment();
        if (input == null) {
            skipped.increment();
            unchanged.increment();
            return original;
        }
        if (input.hasTerms && !needsTranslation(input.text, target)) {
            customHits.increment();
            if (mode != Mode.BLOCKING) firstLookup(0);
            return input.restore(input.text, original);
        }
        String text = input.text;
        String key = cacheKey(target, text);
        String cached = cached(key);
        if (cached != null) {
            samples.observe(sampleContext(), target, text, false);
            cacheHits.increment();
            if (mode != Mode.BLOCKING) firstLookup(0);
            return input.restore(cached, original);
        }
        String local = probeDictionary(text, target);
        boolean incomplete = incomplete(text, target, local);
        boolean submit = incomplete && mode != Mode.LOCAL && remoteAvailable() && !remotePolicy.recentlyMissed(key);
        // A scoreboard can prefetch first and then ask for the provisional local value. Do not
        // publish that second lookup as a confirmed miss while the shared request is pending.
        Warmup waiting = incomplete && !submit && samples.collecting() ? queued.get(key) : null;
        if (waiting != null) trackSample(samples.pending(sampleContext(), target, text), waiting, key);
        else if (!submit) samples.observe(sampleContext(), target, text, incomplete && cached(key) == null);
        if (submit) {
            UiSamples.Pending ticket = samples.pending(sampleContext(), target, text);
            if (mode == Mode.PREFETCH) {
                Warmup job = prefetch(text, target, key, persist, executor, "prewarm".equals(context()));
                trackSample(ticket, job, key);
                if (observe != null) observe.accept(job);
            } else {
                String translated = requestRemote(text, target, key, persist, cacheEpoch, null);
                if (!translated.equals(text)) local = translated;
                samples.complete(ticket, !translated.equals(text));
            }
        } else if (!incomplete && !local.equals(text) && !local.isEmpty()) {
            remember(key, local, System.currentTimeMillis());
        }
        String result = input.restore(local, original);
        // Count non-blocking lookups, not packets. An unchanged or partially translated lookup
        // is not a first-hit even when its eventual asynchronous result succeeds.
        if (mode != Mode.BLOCKING) {
            firstLookup(original.equals(result) ? 2 : incomplete ? 1 : 0);
        }
        if (input.hasTerms) customHits.increment();
        else if (original.equals(result)) unchanged.increment();
        else localHits.increment();
        return result;
    }

    private void trackSample(UiSamples.Pending ticket, Warmup job, String key) {
        if (ticket == null) return;
        job.thenRun(() -> {
            if (job.updated || cached(key) != null) samples.complete(ticket, true);
            else if (job.attempted && !job.invalidated && !retired) samples.complete(ticket, false);
            else samples.cancel(ticket);
        });
    }

    /** Pure diagnostic: no provider request, queue submission, cache write or request counters. */
    public Map<String,String> preview(String text, String locale, String context) {
        try (Scope ignored = scope(null, context)) { return preview(text, locale); }
    }

    public Map<String,String> preview(String text, String locale) {
        Map<String,String> result = new LinkedHashMap<>();
        TextProtection input = prepare(text, locale);
        String source = "original", reason = "none", output = text;
        boolean hit = false, wouldRequest = false;
        if (input == null) {
            if (retired || (translator == null && remote == null)) reason = "disabled";
            else if (text == null || text.isEmpty() || locale == null) reason = "unknown";
            else if (isExempt(text)) reason = "exempt";
            else if (playerNames.contains(stripFormat(text).trim())) reason = "player";
            else if (RemoteTranslator.isSensitive(text) || (dictionary != null && dictionary.isProtectedText(text))) reason = "protected";
            else if (isTechnicalText(text)) reason = "technical";
            else reason = "target";
        } else {
            String prepared = input.text;
            if (input.hasTerms && !needsTranslation(prepared, locale)) {
                output = input.restore(prepared, text);
                source = "custom";
            } else {
                String key = cacheKey(locale, prepared);
                String translated = cached(key);
                hit = translated != null;
                if (!hit) translated = probeDictionary(prepared, locale);
                output = input.restore(translated, text);
                if (input.hasTerms) source = "custom";
                else if (hit) source = "cache";
                else if (!output.equals(text)) source = "dictionary";
                else reason = "unknown";
                wouldRequest = !hit && remoteAvailable() && !remotePolicy.recentlyMissed(key)
                        && requiresRemote(prepared, locale, translated);
            }
        }
        result.put("result", output);
        result.put("source", source);
        result.put("reason", reason);
        result.put("cache", Boolean.toString(hit));
        result.put("remote", Boolean.toString(wouldRequest));
        return result;
    }

    private static LongAdder[] counters() {
        return new LongAdder[]{new LongAdder(), new LongAdder(), new LongAdder()};
    }

    private void firstLookup(int outcome) {
        LongAdder[] row = firstLookups.get(context());
        (row == null ? firstLookups.get("other") : row)[outcome].increment();
    }

    /** Detached snapshots of non-blocking lookups: ready, partial, fallback. Never include skipped text. */
    public Map<String,long[]> sceneStats() {
        Map<String,long[]> snapshot = new LinkedHashMap<>();
        firstLookups.forEach((scene, row) -> snapshot.put(scene,
                new long[]{row[0].sum(), row[1].sum(), row[2].sum()}));
        return snapshot;
    }

    public Map<String,Long> stats() {
        Map<String,Long> result = new LinkedHashMap<>();
        result.put("requests", requests.sum());
        result.put("custom", customHits.sum());
        result.put("cache", cacheHits.sum());
        result.put("dictionary", localHits.sum());
        result.put("original", unchanged.sum());
        result.put("queued", (long) Math.max(0, queued.size() - inFlight.size()));
        result.put("active", (long) inFlight.size());
        result.put("remote", remoteCalls.sum());
        result.put("failed", failed.sum());
        result.put("avgMs", TimeUnit.NANOSECONDS.toMillis(totalNanos.sum() / Math.max(1L, remoteCalls.sum())));
        result.put("entries", (long) cache.size());
        result.put("cooldown", remotePolicy.cooldown());
        result.put("rejected", rejected.sum());
        result.put("protected", skipped.sum());
        result.put("missing", (long) samples.list().size());
        result.put("expired", expiredJobs.sum());
        result.put("queueMs", TimeUnit.NANOSECONDS.toMillis(queueNanos.sum() / Math.max(1L, dequeued.sum())));
        result.put("localUs", TimeUnit.NANOSECONDS.toMicros(localNanos.sum() / Math.max(1L, timed.sum())));
        result.put("p95Ms", remoteTimes.p95(TimeUnit.MILLISECONDS));
        result.put("localP95Us", localTimes.p95(TimeUnit.MICROSECONDS));
        result.put("queueP95Ms", waits.p95(TimeUnit.MILLISECONDS));
        result.put("promoted", promoted.sum());
        result.put("closedViews", cancelledViews.sum());
        long ready = 0, partial = 0, raw = 0;
        for (LongAdder[] row : firstLookups.values()) {
            ready += row[0].sum();
            partial += row[1].sum();
            raw += row[2].sum();
        }
        result.put("ready", ready);
        result.put("partial", partial);
        result.put("fallback", raw);
        result.put("readyPct", 100L * ready / Math.max(1L, ready + partial + raw));
        return result;
    }

    /** Protect names in the context of the entire line, before splitting on Chinese characters. */
    public String translateMixedLocal(String original, String target) {
        if (retired || (translator == null && remote == null) || original == null || original.isEmpty()
                || original.length() > 4096 || RemoteTranslator.isSensitive(original)
                || isExempt(original) || stripFormat(original).trim().startsWith("/")) return original;
        TextProtection input = protect(original, target);
        if (!input.hasTerms && (isTechnicalText(original) || (dictionary != null && dictionary.isProtectedText(original)))) return original;
        String text = input.text;
        String rendered = templates.render(text, target);
        if (rendered != null) return input.restore(rendered, original);
        StringBuilder out = new StringBuilder(text.length());
        int index = 0;
        while (index < text.length()) {
            int start = index;
            boolean han = isHan(text.charAt(index++));
            while (index < text.length() && isHan(text.charAt(index)) == han) index++;
            String part = text.substring(start, index);
            out.append(TextComponents.translateLegacy(part, line -> translate(line, target, false)));
        }
        return input.restore(out.toString(), original);
    }

    private static boolean isHan(char c) {
        return (c >= '\u4E00' && c <= '\u9FFF') || (c >= '\u3400' && c <= '\u4DBF');
    }

    public boolean needsRemote(String text, String target) {
        return prefersRemote(text, target);
    }

    public boolean prefersRemote(String text, String target) {
        if (!remoteAvailable()) return false;
        TextProtection input = prepare(text, target);
        if (input == null || (input.hasTerms && !needsTranslation(input.text, target))) return false;
        String key = cacheKey(target, input.text);
        return cached(key) == null && !remotePolicy.recentlyMissed(key)
                && requiresRemote(input.text, target, probeDictionary(input.text, target));
    }

    private static String sampleScene(UiSamples.Row row) {
        return "inventory".equals(row.context) ? "item-name" : row.context;
    }

    /** Never ask the provider when rechecking the missing list. */
    public boolean isSampleSolved(UiSamples.Row sample) {
        if (retired || (translator == null && remote == null)) return false;
        try (Scope ignored = scope(null, sampleScene(sample))) {
            TextProtection input = prepare(sample.text, sample.locale);
            if (input == null) return false;
            if (input.hasTerms && !needsTranslation(input.text, sample.locale)) return true;
            if (cached(cacheKey(sample.locale, input.text)) != null) return true;
            String local = probeDictionary(input.text, sample.locale);
            return !incomplete(input.text, sample.locale, local) && (!input.text.equals(local) || input.hasTerms);
        }
    }

    /** A sampled phrase keeps its original UI context even though it is queued as background work. */
    public boolean warmSample(UiSamples.Row sample) {
        if (!samples.canPrewarm(sample)) return false;
        try (Scope ignored = scope(null, sampleScene(sample))) {
            if (!remoteAvailable()) return false;
            String key = cacheKey(sample.locale, sample.text);
            if (queued.containsKey(key) || cached(key) != null || remotePolicy.recentlyMissed(key)) return false;
            TextProtection input = prepare(sample.text, sample.locale);
            if (input == null || !sample.text.equals(input.text)
                    || !requiresRemote(input.text, sample.locale, probeDictionary(input.text, sample.locale))) return false;
            return !prefetch(sample.text, sample.locale, key, true, prefetchExecutor, true).isDone();
        }
    }

    public CompletableFuture<Void> warmAsync(String original, String target, boolean persist) {
        return warmAsync(original, target, persist, prefetchExecutor);
    }

    /** Submit only missing text. Identical broadcasts share the work, including time waiting in the queue. */
    public CompletableFuture<Void> warmAsync(String original, String target, boolean persist, Executor executor) {
        if (!remoteAvailable()) return READY;
        TextProtection input = prepare(original, target);
        if (input == null || (input.hasTerms && !needsTranslation(input.text, target))) return READY;
        String text = input.text;
        String key = cacheKey(target, text);
        if ((cached(key) != null) || remotePolicy.recentlyMissed(key)) return READY;
        boolean background = "prewarm".equals(context());
        Warmup active = queued.get(key);
        if (active != null && reuse(active, background)) return active;
        String local = probeDictionary(text, target);
        if (!requiresRemote(text, target, local)) {
            if (!local.isEmpty() && !local.equals(text)) remember(key, local, System.currentTimeMillis());
            return READY;
        }
        return prefetch(text, target, key, persist, executor == null ? prefetchExecutor : executor, background);
    }

    private boolean requiresRemote(String text, String target, String local) {
        return remote != null && incomplete(text, target, local);
    }

    private boolean incomplete(String text, String target, String local) {
        if (text.length() > 300 || isLikelyProperNoun(text)) return false;
        if (target.startsWith("zh")) {
            // Intentional Latin mode names (The Bridge, Bow Spleef) are complete translations too.
            return hasLeftoverLatin(local) && (dictionary == null || !dictionary.containsTerm(text));
        }
        if (target.startsWith("en")) return TextComponents.containsHan(local);
        return local.equals(text) || TextComponents.containsHan(local) || hasLeftoverLatin(local);
    }

    private String requestRemote(String text, String target, String key, boolean persist, long epoch, Warmup owner) {
        String source = detectLanguage(text);
        return translateWithRemote(text, source == null ? "auto" : source, target, key, persist, epoch, owner);
    }

    /** 只计算词典结果，不写缓存，避免影响后续的远程判断。 */
    private String probeDictionary(String text, String targetLocale) {
        try {
            return localTranslation(text, targetLocale);
        } catch (Exception e) {
            return text;
        }
    }

    private String localTranslation(String text, String targetLocale) throws Exception {
        String template = templates.render(text, targetLocale);
        if (template != null) return template;
        if (translator == null) return text;
        String detected = detectLanguage(text);
        String source = detected == null ? sourceLocale : detected;
        String translated = dictionary == null ? translator.translate(text, source, targetLocale)
                : dictionary.translatePrepared(text, source, targetLocale);
        return translated == null || translated.trim().isEmpty() ? text : translated.trim();
    }

    /**
     * 译文里是否还残留需要翻译的英文单词。
     * 跳过颜色代码、常见缩写、受保护的专有名词和在线玩家名（玩家名永远保持原文）。
     */
    private boolean hasLeftoverLatin(String translated) {
        if (translated == null || translated.isEmpty()) {
            return false;
        }
        String value = stripFormat(translated);
        Matcher matcher = LATIN_WORD.matcher(value);
        while (matcher.find()) {
            String word = matcher.group();
            if (IGNORED_LATIN.contains(word.toLowerCase(Locale.ROOT))) {
                continue;
            }
            if (dictionary != null && dictionary.isProtectedText(word)) {
                continue;
            }
            if (playerNames.contains(word)) {
                continue;
            }
            return true;
        }
        return false;
    }

    /**
     * 后台预热远程翻译，结果写入缓存，后续同类包直接命中缓存。
     * 队列满或已再排队时静默丢弃，避免拖慢主线程。
     */
    private final class Warmup extends CompletableFuture<Void> {
        final String key, scene;
        final TranslationQueue queue;
        final long submitted = System.nanoTime();
        final TranslationQueue.Task job;
        private Set<View> viewers;
        private boolean started;
        volatile boolean background, updated, attempted, invalidated;
        volatile CompletableFuture<String> flight;

        Warmup(String text, String target, String key, boolean persist, Executor executor, boolean background) {
            this.key = key;
            this.scene = sceneFor(text);
            this.background = background;
            this.queue = executor instanceof ThreadPoolExecutor
                    && ((ThreadPoolExecutor) executor).getQueue() instanceof TranslationQueue
                    ? (TranslationQueue) ((ThreadPoolExecutor) executor).getQueue() : null;
            if (currentView() != null) viewers = new HashSet<>();
            long epoch = cacheEpoch;
            job = new TranslationQueue.Task(background ? "prewarm" : context(),
                    () -> runRequest(text, target, persist, epoch), submitted + queueLifetime,
                    () -> drop(expiredJobs), () -> drop(rejected));
        }

        // Caller holds this job's monitor. A consumer without a token keeps the request alive.
        boolean watch(View view) {
            if (view == null) detach();
            else if (viewers != null && !viewers.contains(view)) {
                if (!view.add(this)) return false;
                viewers.add(view);
            }
            return true;
        }

        private synchronized void detach() {
            if (viewers != null) for (View view : viewers) view.remove(this);
            viewers = null;
        }

        void unwatch(View view) {
            synchronized (this) {
                if (viewers == null || !viewers.remove(view) || !viewers.isEmpty()) return;
                if (!queued.remove(key, this)) return;
                invalidated = true;
            }
            cancelledViews.increment();
            invalidate();
        }

        void drop(LongAdder counter) {
            if (queued.remove(key, this)) counter.increment();
            invalidate();
        }

        void invalidate() {
            invalidated = true;
            if (queue != null) queue.remove(job);
            if (flight != null) inFlight.remove(key, flight);
            detach();
            complete(null);
        }

        void runRequest(String text, String target, boolean persist, long epoch) {
            boolean abandoned;
            synchronized (this) {
                if (started || invalidated || queued.get(key) != this) return;
                started = true;
                // close() may still be detaching other jobs from the same window.
                abandoned = viewers != null && viewers.stream().allMatch(view -> view.closed);
                if (abandoned) queued.remove(key, this);
            }
            if (abandoned) {
                cancelledViews.increment();
                invalidate();
                return;
            }
            try {
                long wait = System.nanoTime() - submitted;
                dequeued.increment();
                queueNanos.add(wait);
                waits.add(wait);
                if (wait >= queueLifetime) {
                    expiredJobs.increment();
                    return;
                }
                if (epoch == cacheEpoch && !retired) {
                    if (cached(key) != null) updated = true;
                    else if (remotePolicy.cooldown() == 0 && !remotePolicy.recentlyMissed(key)) {
                        updated = !text.equals(requestRemote(text, target, key, persist, epoch, this));
                    }
                }
            } finally {
                queued.remove(key, this);
                detach();
                complete(null);
            }
        }
    }

    public static boolean hasNewResult(CompletableFuture<Void> future) {
        return future instanceof Warmup && ((Warmup) future).updated && !((Warmup) future).invalidated;
    }

    private View currentView() {
        Scope scope = current.get();
        return scope == null ? null : scope.view;
    }

    private boolean reuse(Warmup task, boolean background) {
        synchronized (task) {
            if (task.invalidated || queued.get(task.key) != task) return false;
            if (task.started || System.nanoTime() - task.submitted < queueLifetime) {
                if (task.watch(currentView()) && !background) {
                    task.background = false;
                    if (!task.started && task.queue != null && task.queue.promote(task.job, context())) promoted.increment();
                }
                return true;
            }
            // Don't attach a new live viewer to stale work just because no sweep has run yet.
            if (!queued.remove(task.key, task)) return false;
        }
        expiredJobs.increment();
        task.invalidate();
        return false;
    }

    private Warmup prefetch(String text, String target, String key, boolean persist,
                            Executor executor, boolean background) {
        Warmup task;
        for (;;) {
            Warmup previous = queued.get(key);
            if (previous != null) {
                if (reuse(previous, background)) return previous;
                continue;
            }
            task = new Warmup(text, target, key, persist, executor, background);
            synchronized (task) {
                if (queued.putIfAbsent(key, task) != null) continue;
                if (!retired && task.watch(currentView())) break;
            }
            task.drop(cancelledViews);
            return task;
        }
        try {
            if (!task.invalidated) executor.execute(task.job);
            if (task.invalidated && task.queue != null) task.queue.remove(task.job);
        } catch (java.util.concurrent.RejectedExecutionException full) {
            task.drop(rejected);
        }
        return task;
    }

    private boolean needsTranslation(String text, String targetLocale) {
        if (text == null || text.isEmpty() || targetLocale == null) {
            return false;
        }

        // 纯数字/符号/颜色代码，或只由占位符组成的内容没有可翻译的文字
        if (!hasTranslatableLetters(text)) {
            return false;
        }


        // 按文本自身语言判断：已是目标语言时跳过，简繁不同则继续转换
        String detected = detectLanguage(text);
        if (detected != null) {
            if ("zh".equals(detected)) {
                if (skipTargetScript && targetLocale.startsWith("zh")) {
                    return false;
                }
            } else if (detected.equals(targetLocale)) {
                return false;
            }
        }
        return true;
    }

    /**
     * 去掉颜色代码和占位符后，文本里是否还剩可以翻译的字母。
     * 纯分隔线、纯数字、纯符号、只有 %player% / {0} / &lt;name&gt; 的文本都不需要翻译。
     * 这段逻辑在发包热路径上，手工扫描而不是正则，避免每个物品/行文本都创建 Matcher。
     */
    private static boolean hasTranslatableLetters(String text) {
        int index = 0;
        int length = text.length();
        while (index < length) {
            char c = text.charAt(index);
            if ((c == '\u00a7' || c == '&') && index + 1 < length
                    && isFormatCode(text.charAt(index + 1))) {
                index += 2;
                continue;
            }
            if (c == '%' || c == '{' || c == '<') {
                char close = c == '%' ? '%' : (c == '{' ? '}' : '>');
                int end = findPlaceholderEnd(text, index, close);
                if (end > index) {
                    index = end + 1;
                    continue;
                }
            }
            if (Character.isLetter(c)) {
                return true;
            }
            index++;
        }
        return false;
    }

    private static String stripFormat(String text) {
        return text.indexOf('§') < 0 && text.indexOf('&') < 0 ? text : FORMAT.matcher(text).replaceAll("");
    }

    private static boolean isFormatCode(char c) {
        return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f')
                || (c >= 'A' && c <= 'F') || c == 'k' || c == 'K'
                || c == 'l' || c == 'L' || c == 'm' || c == 'M'
                || c == 'n' || c == 'N' || c == 'o' || c == 'O'
                || c == 'r' || c == 'R';
    }

    private static int findPlaceholderEnd(String text, int start, char close) {
        int limit = Math.min(text.length() - 1, start + 32);
        for (int i = start + 1; i <= limit; i++) {
            char c = text.charAt(i);
            if (c == close) {
                return i;
            }
            if (Character.isWhitespace(c)) {
                return -1;
            }
        }
        return -1;
    }

    /**
     * 判断文本是否为技术标识：链接、邮箱、IP、文件路径、指令、
     * 命名空间 ID（minecraft:diamond_sword）、资源键（gui.button.close）、
     * 常量/蛇形命名（DIAMOND_SWORD）、颜色值、版本号。
     * 这类内容翻译后会直接破坏原意或插件功能。
     */
    private static boolean isTechnicalText(String text) {
        String value = stripFormat(text).trim();
        if (value.isEmpty()) {
            return true;
        }
        if (value.indexOf(' ') >= 0 || value.indexOf('\t') >= 0) {
            // 带空格的只会是指令，其余都是正常句子
            return value.charAt(0) == '/' && COMMAND_PATTERN.matcher(value).matches();
        }
        if (URL_PATTERN.matcher(value).matches()
                || EMAIL_PATTERN.matcher(value).matches()
                || IP_PATTERN.matcher(value).matches()
                || PATH_PATTERN.matcher(value).matches()
                || COMMAND_PATTERN.matcher(value).matches()
                || HEX_COLOR.matcher(value).matches()
                || VERSION.matcher(value).matches()) {
            return true;
        }
        return NAMESPACED_ID.matcher(value).matches()
                || DOTTED_KEY.matcher(value).matches()
                || SNAKE_CASE.matcher(value).matches()
                || UPPER_CONSTANT.matcher(value).matches();
    }

    /**
     * 单个大写开头、无空格的英文单词，多半是模式名/专有名词（Nodebuff、Classic 等），
     * 不值得冒险交给远程意译。普通句子或短语不受影响。
     */
    private static boolean isLikelyProperNoun(String text) {
        String value = stripFormat(text).trim();
        int length = value.length();
        if (length < 2 || length > 32) {
            return false;
        }
        if (!Character.isUpperCase(value.charAt(0))) {
            return false;
        }
        for (int i = 0; i < length; i++) {
            char c = value.charAt(i);
            if (c >= 128) {
                return false;
            }
            if (!Character.isLetterOrDigit(c) && c != '_' && c != '-') {
                return false;
            }
        }
        return true;
    }

    /**
     * 粗略识别文本语言：中文会区分简繁，含拉丁字母视为英文，其他返回 null。
     */
    private String detectLanguage(String text) {
        if (TextComponents.containsHan(text)) {
            if (dictionary != null) {
                String variant = dictionary.chineseVariant(text);
                if (variant != null) {
                    return variant;
                }
            }
            return "zh";
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < 128 && Character.isLetter(c)) {
                return "en_us";
            }
        }
        return null;
    }


    private String translateWithRemote(String text, String source, String targetLocale, String cacheKey, boolean persist, long epoch, Warmup owner) {
        CompletableFuture<String> future = new CompletableFuture<String>();
        CompletableFuture<String> existing;
        synchronized (persisted) {
            if (epoch != cacheEpoch || retired || (owner != null && queued.get(cacheKey) != owner)) return text;
            String ready = cached(cacheKey);
            if (ready != null) return ready;
            if (owner != null) owner.flight = future;
            existing = inFlight.putIfAbsent(cacheKey, future);
        }
        if (existing != null) {
            // 同一条文本已有请求在途，等待它的结果即可
            try {
                return existing.get(Math.max(1000, getRemoteTimeoutMillis() + 500), TimeUnit.MILLISECONDS);
            } catch (Exception e) {
                return text;
            }
        }
        long started = System.nanoTime();
        boolean acquired = false;
        try {
            if (!remotePolicy.acquire(owner != null && owner.background)) {
                rejected.increment();
                future.complete(text);
                return text;
            }
            acquired = true;
            if (owner != null) owner.attempted = true;
            String scene = owner == null ? sceneFor(text) : owner.scene;
            String translated = remote.translate(text, source, targetLocale, profile, scene);
            String fingerprint = persist && translated != null && !translated.equals(text)
                    ? entryFingerprint(cacheKey, text, targetLocale, translated) : null;

            synchronized (persisted) {
                if (retired || epoch != cacheEpoch || inFlight.get(cacheKey) != future
                        || (owner != null && queued.get(cacheKey) != owner)) {
                    future.complete(text);
                    return text;
                }
                if (translated == null || translated.trim().isEmpty() || translated.equals(text)) {
                    remotePolicy.fail(cacheKey, -1, 0);
                    failed.increment();
                    future.complete(text);
                    return text;
                }
                remotePolicy.success(cacheKey);
                Cached entry = new Cached(translated, System.currentTimeMillis(), fingerprint);
                remember(cacheKey, entry);
                if (persist) persistEntry(cacheKey, entry, true);
            }
            samples.resolved(scene, targetLocale, text);
            future.complete(translated);
            return translated;
        } catch (Exception error) {
            failed.increment();
            future.complete(text);
            synchronized (persisted) {
                if (retired || epoch != cacheEpoch || inFlight.get(cacheKey) != future
                        || (owner != null && queued.get(cacheKey) != owner)) return text;
                RemoteTranslator.HttpFailure http = error instanceof RemoteTranslator.HttpFailure
                        ? (RemoteTranslator.HttpFailure) error : null;
                int seconds = remotePolicy.fail(cacheKey, http == null ? 0 : http.status,
                        http == null ? 0 : http.retryAfterSeconds);
                String type = http == null ? error.getClass().getSimpleName() : "HTTP " + http.status;
                warn("远程翻译失败（" + type + "），该模板 " + seconds + " 秒后可重试；暂用本地结果。");
            }
            return text;
        } finally {
            if (acquired) {
                long elapsed = System.nanoTime() - started;
                totalNanos.add(elapsed);
                remoteTimes.add(elapsed);
                remoteCalls.increment();
            }
            inFlight.remove(cacheKey, future);
        }
    }

    private boolean expired(long at) {
        return lifetime > 0 && System.currentTimeMillis() - at >= lifetime;
    }

    private String cached(String key) {
        Cached item = cache.get(key);
        return item == null || expired(item.at) ? null : item.value;
    }

    private void remember(String key, String value, long at) {
        remember(key, new Cached(value, at, null));
    }

    private void remember(String key, Cached entry) {
        synchronized (cacheOrder) {
            cache.put(key, entry);
            cacheOrder.remove(key);
            cacheOrder.add(key);
            if (cacheOrder.size() > cacheLimit) {
                String oldest = cacheOrder.iterator().next();
                cacheOrder.remove(oldest);
                cache.remove(oldest);
            }
        }
    }

    private void clearMemory() {
        synchronized (cacheOrder) {
            cacheOrder.clear();
            cache.clear();
        }
    }

    // Caller holds persisted. Disk capacity must rotate too; never pin the first N rows forever.
    private void persistEntry(String key, Cached entry, boolean dirty) {
        persisted.remove(key);
        persisted.put(key, entry);
        if (dirty) pendingWrites.put(key, entry);
        if (persisted.size() > cacheLimit) {
            String oldest = persisted.keySet().iterator().next();
            persisted.remove(oldest);
            pendingWrites.remove(oldest);
            diskDirty = true;
        }
    }

    // Freeze this at construction: reloadConfig() can already have changed the old service's plugin.
    // getEndpoint() is intentionally redacted; include the configured gateway route in the digest.
    // Credentials, operational limits, prewarm lists and delivery settings are not translation inputs.
    private String providerFingerprint(org.bukkit.configuration.Configuration config) {
        if (remote == null) return null;
        return TranslationCacheFile.fingerprint("cpi18n-remote-v1", sourceLocale, Boolean.toString(skipTargetScript),
                config.getString("translation.provider", "hybrid").trim().toLowerCase(Locale.ROOT),
                remote.getEndpoint(), config.getString("translation.remote.api-base", "").trim(),
                remote.getModel(), config.getString("translation.remote.model", "").trim(),
                Integer.toString(Math.max(64, Math.min(512, config.getInt("translation.remote.max-tokens", 512)))));
    }

    // Compare the effective local result for this masked source, not a dictionary size, mtime or
    // global revision. A partial phrase changed by a module matters; an unrelated edit does not.
    private String entryFingerprint(String key, String source, String target, String value) {
        String conversion = null;
        if (dictionary != null && (target.startsWith("zh_tw") || target.startsWith("zh_hk") || target.equals("zt"))) {
            conversion = dictionary.translatePrepared(value, "zh_tw", "zh_cn") + '\0' + dictionary.toTraditional(value);
        }
        try {
            // During import a dictionary failure is not the same as a legitimate local miss.
            return TranslationCacheFile.fingerprint(providerFingerprint, key, detectLanguage(source),
                    localTranslation(source, target), conversion);
        } catch (Exception error) {
            throw new IllegalStateException("无法复核翻译缓存", error);
        }
    }

    /** 读取 plugins/cpi18n/temp.yml：非聊天译文长期保留，下次启动直接命中。 */
    private void loadCacheFile(boolean strict) {
        try {
            TranslationCacheFile.Snapshot disk = TranslationCacheFile.read(cacheFile.toPath(), cacheLimit);
            for (Map.Entry<String, String> e : disk.entries.entrySet()) {
                String key = e.getKey();
                adoptEntry(key, new Cached(e.getValue(), disk.writtenAt.get(key), disk.fingerprints.get(key)), false);
            }
            if (disk.invalid != 0) {
                cacheWarning = true;
                plugin.getLogger().warning("temp.yml 中有 " + disk.invalid + " 条无效缓存，已跳过。");
            }
        } catch (Exception error) {
            cacheReadFailed = true;
            cacheWarning = true;
            if (strict) throw new IllegalStateException("读取翻译缓存 temp.yml 失败，已保留原服务", error);
            plugin.getLogger().warning("读取翻译缓存 temp.yml 失败，已保留原文件并暂停写回: " + error.getClass().getSimpleName());
        }
    }

    public boolean hasCacheWarning() { return cacheWarning; }

    // Disk and unsaved responses go through exactly the same validation. Never relabel an old
    // response with a new fingerprint, or persist a local dictionary/template replacement as remote.
    private void adoptEntry(String key, Cached entry, boolean dirty) {
        int split = key.indexOf('\0');
        String source = key.substring(split + 1);
        long now = System.currentTimeMillis();
        if (expired(entry.at) || source.length() > 300 || RemoteTranslator.isSensitive(source)
                || RemoteTranslator.isSensitive(entry.value)) {
            diskDirty = true;
            return;
        }
        // Pre-fingerprint rows are readable for inspection, but need one fresh translation.
        // An offline service can retain verified-format rows on disk without serving them.
        if (entry.fingerprint == null) return;
        if (entry.at > now) entry = new Cached(entry.value, now, entry.fingerprint);
        if (remote == null) {
            persistEntry(key, entry, dirty);
            return;
        }
        String target = keyLocale(key, split);
        int colon = key.indexOf(':');
        String scene = colon > 0 && colon < split ? key.substring(colon + 1, split) : "";
        if (!key.equals(cacheKey(target, source, scene))
                || (hasCustomTerms() && !dictionary.customTerms().find(source, target).isEmpty())
                || (contextTerms.has(scene, target) && !contextTerms.find(source, scene, target, null).isEmpty())
                || (target.startsWith("zh") && dictionary != null && dictionary.containsTerm(source))
                || !entry.fingerprint.equals(entryFingerprint(key, source, target, entry.value))) {
            diskDirty = true;
            return;
        }
        remember(key, entry);
        persistEntry(key, entry, dirty);
    }

    /** The old timer and reload cannot write the same file concurrently. Only unsaved entries override disk. */
    public synchronized void transferCacheTo(TranslationService next) {
        if (next == this || retired || next.retired) throw new IllegalStateException("无效的翻译服务迁移");
        // The service monitor excludes the old timer. Do not stop it, retire this service or
        // consume any pending writes until all potentially failing imports have succeeded.
        synchronized (next.persisted) { next.loadCacheFile(true); }
        next.exemptions.putAll(exemptions);
        synchronized (playerTexts) {
            synchronized (next.playerTexts) { next.playerTexts.addAll(playerTexts); }
        }
        synchronized (persisted) {
            synchronized (next.persisted) {
                for (Map.Entry<String, Cached> e : pendingWrites.entrySet()) {
                    next.adoptEntry(e.getKey(), e.getValue(), true);
                }
                next.samples.refresh(next::isSampleSolved);
            }
            retired = true;
            pendingWrites.clear();
        }
        stopPersistence();
        next.startPersistence();
        next.saveCacheFile();
    }

    public synchronized boolean clearCache() {
        if (cacheFile.exists() && (!cacheFile.isFile() || !cacheFile.delete())) return false;
        List<Warmup> cancelled = new java.util.ArrayList<>();
        synchronized (persisted) {
            cacheEpoch++;
            queued.forEach((key, task) -> { if (queued.remove(key, task)) cancelled.add(task); });
            inFlight.clear();
            pendingWrites.clear();
            persisted.clear();
            diskDirty = false;
            clearMemory();
        }
        for (Warmup task : cancelled) task.invalidate();
        cacheReadFailed = false;
        cacheWarning = false;
        remotePolicy.clear();
        return true;
    }

    /** Remove one locale/template and invalidate only the corresponding pending response. */
    public synchronized boolean removeCached(String text, String locale) {
        if (retired || cacheReadFailed || text == null || locale == null || text.length() > 4096 || text.trim().isEmpty()) return false;
        TextProtection input = TextProtection.prepare(text, playerNames, dictionary, locale);
        Set<String> keys = new HashSet<>();
        Set<String> scenes = new HashSet<>(SCENES);
        scenes.add("");
        for (String scene : scenes) {
            keys.add(cacheKey(locale, text, scene));
            keys.add(cacheKey(locale, input.text, scene));
            if (contextTerms.has(scene, locale)) {
                TextProtection scoped = TextProtection.prepare(text, playerNames, dictionary, locale, contextTerms, scene);
                keys.add(cacheKey(locale, scoped.text, scene));
            }
        }
        boolean removed = evict(keys);
        if (removed) saveCacheFile();
        return removed && !diskDirty;
    }

    private boolean evict(Set<String> keys) {
        List<Warmup> cancelled = new java.util.ArrayList<>();
        boolean removed = false;
        synchronized (persisted) {
            for (String key : keys) {
                removed |= remotePolicy.forget(key);
                Warmup job = queued.remove(key);
                if (job != null) cancelled.add(job);
                removed |= inFlight.remove(key) != null;
                synchronized (cacheOrder) {
                    cacheOrder.remove(key);
                    removed |= cache.remove(key) != null;
                }
                if (persisted.remove(key) != null) {
                    pendingWrites.remove(key);
                    removed = diskDirty = true;
                }
            }
        }
        for (Warmup task : cancelled) task.invalidate();
        return removed || !cancelled.isEmpty();
    }

    private synchronized void saveCacheFile() {
        TranslationCacheFile.Snapshot snapshot = new TranslationCacheFile.Snapshot();
        Map<String, Cached> batch;
        synchronized (persisted) {
            if (retired || cacheReadFailed) return;
            if (lifetime > 0) {
                java.util.Iterator<Map.Entry<String,Cached>> rows = persisted.entrySet().iterator();
                while (rows.hasNext()) {
                    Map.Entry<String,Cached> row = rows.next();
                    if (!expired(row.getValue().at)) continue;
                    pendingWrites.remove(row.getKey());
                    rows.remove();
                    diskDirty = true;
                }
            }
            if (pendingWrites.isEmpty() && !diskDirty) return;
            persisted.forEach((key, entry) -> snapshot.put(key, entry.value, entry.at, entry.fingerprint));
            batch = new LinkedHashMap<>(pendingWrites);
            pendingWrites.clear();
            diskDirty = false;
        }
        try {
            TranslationCacheFile.write(cacheFile.toPath(), snapshot);
        } catch (Exception error) {
            synchronized (persisted) {
                diskDirty = true;
                for (Map.Entry<String, Cached> entry : batch.entrySet()) {
                    if (persisted.containsKey(entry.getKey())) pendingWrites.putIfAbsent(entry.getKey(), entry.getValue());
                }
            }
            cacheWarning = true;
            plugin.getLogger().warning("保存翻译缓存 temp.yml 失败: " + error.getMessage());
        }
    }

    private boolean remoteAvailable() {
        if (retired || remote == null || remoteScenes.isEmpty() || remotePolicy.cooldown() != 0) return false;
        View view = currentView();
        if (view != null && view.closed) return false;
        String scene = context();
        return scene.isEmpty() || "prewarm".equals(scene) || remoteScenes.contains(scene);
    }

    /** Only the intended viewer may bypass translation of an already localized line. */
    public void exemptLine(UUID viewer, String text) {
        if (viewer == null || text == null || text.isEmpty() || text.length() > 4096) return;
        String plain = stripFormat(text).trim();
        if (plain.isEmpty()) return;
        Map<String, Long> lines = exemptions.computeIfAbsent(viewer, id -> new LinkedHashMap<>());
        synchronized (lines) {
            lines.remove(plain);
            if (lines.size() >= MAX_EXEMPT_PER_PLAYER) lines.remove(lines.keySet().iterator().next());
            lines.put(plain, System.currentTimeMillis() + EXEMPT_TTL_MILLIS);
        }
    }

    /** Legacy inventory titles and items can be split into individual colored components. */
    public void exemptLegacy(UUID viewer, String text) {
        if (text == null) return;
        exemptLine(viewer, text);
        for (String part : FORMAT.split(text)) if (part.length() < text.length()) exemptLine(viewer, part);
    }

    public void forget(UUID viewer) { exemptions.remove(viewer); }

    private boolean isExempt(String text) {
        Scope scope = current.get();
        if (scope == null || scope.viewer == null || text == null) return false;
        Map<String,Long> lines = exemptions.get(scope.viewer);
        if (lines == null) return false;
        String plain = stripFormat(text).trim();
        synchronized (lines) {
            Long until = lines.get(plain);
            if (until == null) return false;
            if (until >= System.currentTimeMillis()) return true;
            lines.remove(plain);
            return false;
        }
    }

    public void exemptPlayerText(String message) {
        recordPlayerText(null, null, message);
    }

    public void exemptPlayerCommand(UUID sender, String message) {
        recordPlayerText(sender, null, message);
    }

    /**
     * 记录玩家刚发送的聊天（带发送者名字）。名字也一起记下来，
     * 这样像 "XiaoL789zx<hi" 这种很短的聊天内容也能识别为玩家消息。
     */
    public void exemptPlayerChat(String playerName, String message) {
        String name = playerName == null ? null
                : ChatColor.stripColor(ChatColor.translateAlternateColorCodes('&', playerName)).trim();
        recordPlayerText(null, name == null || name.isEmpty() ? null : name, message);
    }

    private void recordPlayerText(UUID sender, String playerName, String message) {
        if (message == null || message.isEmpty() || message.length() > 4096
                || RemoteTranslator.isSensitive(message) || ChatEcho.isPrivateMessage(message)) {
            return;
        }
        String colored = ChatColor.translateAlternateColorCodes('&', message);
        String text = ChatColor.stripColor(colored).trim();
        if (text.isEmpty()) {
            return;
        }
        long expiry = System.currentTimeMillis() + EXEMPT_TTL_MILLIS;
        synchronized (playerTexts) {
            PlayerText last = playerTexts.peekLast();
            if (last != null && last.text.equals(text) && java.util.Objects.equals(last.sender, sender)
                    && (last.playerName == null ? playerName == null
                        : last.playerName.equals(playerName))) {
                playerTexts.removeLast();
            }
            while (playerTexts.size() >= MAX_PLAYER_TEXTS) {
                playerTexts.removeFirst();
            }
            playerTexts.addLast(new PlayerText(sender, text, playerName, expiry));
        }
    }

    /**
     * 文本是否包含玩家刚发送的聊天/指令。只用于聊天这类低频发包，
     * 命中后整条消息不翻译，保证玩家自己的内容原样保留。
     */
    public boolean containsPlayerText(String text) {
        String value = ChatEcho.plain(text);
        if (value.isEmpty()) return false;
        if (ChatEcho.isPrivateMessage(value) || ChatEcho.isChannelMessage(value)) return true;
        for (String prefix : protectedChatPrefixes) {
            if (value.regionMatches(true, 0, prefix, 0, prefix.length())) return true;
        }
        long now = System.currentTimeMillis();
        PlayerText[] entries;
        synchronized (playerTexts) {
            while (!playerTexts.isEmpty() && playerTexts.peekFirst().expiry < now) playerTexts.removeFirst();
            if (playerTexts.isEmpty()) return false;
            entries = playerTexts.toArray(new PlayerText[0]);
        }
        Scope scope = current.get();
        for (PlayerText entry : entries) {
            // Bare /shop -> shop is meaningful to its sender, not evidence that a different
            // player's one-word system message came from that command. Keep full echoes safe.
            if (entry.sender != null && scope != null && scope.viewer != null && !entry.sender.equals(scope.viewer)
                    && entry.text.startsWith("/") && entry.text.length() == value.length() + 1
                    && entry.text.endsWith(value) && value.indexOf(' ') < 0) continue;
            if (entry.expiry >= now && ChatEcho.matches(value, entry.playerName, entry.text)) return true;
        }
        return false;
    }

    /** Test the complete visible line even when no prior event exists (e.g. proxy private messages). */
    public boolean isPlayerMessage(TextComponents.Message message) {
        String line = message.visibleText();
        return !line.isEmpty() && (isExempt(line) || RemoteTranslator.isSensitive(line) || containsPlayerText(line));
    }

    private static final class PlayerText {
        private final String text;
        private final String playerName;
        private final long expiry;

        private final UUID sender;
        private PlayerText(UUID sender, String text, String playerName, long expiry) {
            this.sender = sender;
            this.text = text;
            this.playerName = playerName;
            this.expiry = expiry;
        }
    }

    // Locale namespaces are distinct on disk and in flight. Unscoped legacy keys stay readable.
    private static String keyLocale(String key, int split) {
        int suffix = key.indexOf('@');
        return key.substring(0, suffix > 0 && suffix < split ? suffix : split);
    }

    private String sceneFor(String text) {
        String scene = context();
        // Explicit operator warmups are deliberately global; sampled UI warmups keep their scene.
        return SCENES.contains(scene) && !manualWarm.contains(text) ? scene : "";
    }

    private String cacheKey(String locale, String text) { return cacheKey(locale, text, sceneFor(text)); }

    private String cacheKey(String locale, String text, String scene) {
        String namespace = scene.isEmpty() && "general".equals(profile) ? locale : locale + '@' + profile + ':' + scene;
        return TranslationCacheFile.key(namespace, text);
    }

    private void warn(String message) {
        long now = System.currentTimeMillis();
        if (now - lastWarningAt < 60000L) {
            return;
        }
        lastWarningAt = now;
        plugin.getLogger().warning(message);
    }

    private void stopPersistence() {
        if (persistTask != null) {
            persistTask.cancel();
            persistTask = null;
        }
    }

    public synchronized void shutdown() {
        if (!retired) samples.save();
        synchronized (persisted) {
            saveCacheFile();
            retired = true;
        }
        discard();
    }

    /** Release a rejected reload candidate without writing temp.yml or untranslated.yml. */
    public synchronized void discard() {
        synchronized (persisted) { retired = true; }
        stopPersistence();
        prefetchExecutor.shutdownNow();
        clearMemory();
        exemptions.clear();
        synchronized (playerTexts) {
            playerTexts.clear();
        }
        queued.forEach((key, task) -> {
            if (queued.remove(key, task)) task.invalidate();
        });
        inFlight.clear();
        remotePolicy.clear();
        synchronized (persisted) {
            pendingWrites.clear();
            persisted.clear();
        }
    }
}
