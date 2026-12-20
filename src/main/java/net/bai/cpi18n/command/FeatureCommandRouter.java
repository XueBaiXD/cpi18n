package net.bai.cpi18n.command;

import cn.comicalpixel.cpi18n.Cpi18n;
import cn.comicalpixel.cpi18n.lang.LanguageManager;
import cn.comicalpixel.cpi18n.translate.RemoteTranslator;
import cn.comicalpixel.cpi18n.translate.TranslationService;
import net.bai.cpi18n.FeatureManager;
import net.bai.cpi18n.nms.NmsAccess;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** 新增管理功能路由；旧 LangCommand 只负责兼容原命令。 */
public final class FeatureCommandRouter {
    private static final String CONTEXT_FLAG = "--context=";
    static final List<String> CONTEXTS = Arrays.asList("chat", "actionbar", "title", "subtitle", "inventory",
            "window", "item-name", "item-lore", "scoreboard", "entity", "tab", "bossbar");
    private final Cpi18n plugin;
    private final FeatureManager features;
    private final CommandMessages messages;
    private final TermCommand terms;
    private final MissingCommand missing;
    private final AdminPanel admin;
    private final LocalBenchmark benchmark;

    public FeatureCommandRouter(Cpi18n plugin) {
        this.plugin = plugin;
        this.features = plugin.getFeatureManager();
        this.messages = new CommandMessages(plugin);
        this.terms = new TermCommand(plugin, messages);
        this.missing = new MissingCommand(plugin, messages, terms);
        this.admin = new AdminPanel(plugin, messages, this::handle);
        this.benchmark = new LocalBenchmark(plugin, messages);
    }

    public boolean handle(CommandSender sender, String[] args) {
        if (args.length == 0 || "help".equalsIgnoreCase(args[0])) return false;
        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "admin": return admin.handle(sender, args);
            case "benchmark": return benchmark.handle(sender, args);
            case "terms": return terms.handle(sender, args);
            case "missing": return missing.handle(sender, args);
            case "cache": return cache(sender, args);
            case "lock": return lock(sender, args);
            case "protect": return protect(sender, args);
            case "test":
            case "trace":
                if (!messages.require(sender, "cpi18n." + sub)) return true;
                return localText(sender, args, sub);
            case "languages":
            case "dependency":
            case "doctor":
            case "debug":
            case "validate":
            case "stats":
                if (!messages.require(sender, "cpi18n." + sub)) return true;
                if (args.length != 1) {
                    messages.send(sender, "help.entries." + sub);
                    return true;
                }
                if ("languages".equals(sub)) return languages(sender);
                if ("dependency".equals(sub)) return dependency(sender);
                if ("doctor".equals(sub)) return doctor(sender);
                if ("debug".equals(sub)) return debug(sender);
                if ("stats".equals(sub)) return stats(sender);
                new ConfigValidator(plugin, messages, sender).validate();
                return true;
            default: return false;
        }
    }

    public List<String> completeTerms(CommandSender sender, String[] args) {
        return terms.complete(sender, args);
    }

    public List<String> completeMissing(CommandSender sender, String[] args) {
        return missing.complete(sender, args);
    }

    public static List<String> previewOptions() {
        List<String> options = new ArrayList<>();
        for (String context : CONTEXTS) options.add(CONTEXT_FLAG + context);
        return options;
    }

    private boolean languages(CommandSender sender) {
        messages.send(sender, "languages.title");
        for (FeatureManager.LanguageState state : features.getLanguageStates(plugin.getConfig().getStringList("languages"))) {
            if (state.getCode() == null) {
                messages.send(sender, "languages.invalid-code");
            } else {
                messages.send(sender, state.isValid() ? "languages.available" : "languages.invalid",
                        "code", state.getCode(), "name", state.getDisplayName());
            }
        }
        return true;
    }

    private boolean dependency(CommandSender sender) {
        // The startup check creates a missing data directory. Do not do that in an inspection.
        FeatureManager.CompatibilityStatus status = plugin.getDataFolder().isDirectory()
                ? features.checkStartupCompatibility() : null;
        String java = status == null ? System.getProperty("java.specification.version", "unknown") : status.getJavaVersion();
        messages.send(sender, "dependency.summary", "java", java,
                "compatible", messages.text(sender, status != null && status.isCompatible() ? "status.yes" : "status.no"));
        messages.send(sender, "dependency.hooks", "packets", enabled(sender, plugin.getPacketTranslator() != null),
                "papi", messages.text(sender, plugin.isPlaceholderRegistered() ? "dependency.registered" : "dependency.unregistered"));
        for (FeatureManager.DependencyStatus dependency : features.getDependencyStatuses()) {
            String version = dependency.getVersion();
            messages.send(sender, "dependency.plugin", "name", dependency.getName(),
                    "version", version == null ? messages.text(sender, "dependency.not-installed") : version,
                    "status", messages.text(sender, dependency.isEnabled() ? "dependency.running" : "dependency.stopped"));
        }
        return true;
    }

    private boolean doctor(CommandSender sender) {
        messages.send(sender, "doctor.title");
        dependency(sender);
        // Probe an existing player only. A console with no online players cannot infer NMS support.
        Player probe = sender instanceof Player ? (Player) sender : null;
        if (probe == null) {
            for (Player online : plugin.getServer().getOnlinePlayers()) {
                probe = online;
                break;
            }
        }
        if (probe == null) {
            messages.send(sender, "doctor.no-player");
        } else {
            messages.send(sender, "doctor.nms",
                    "handle", messages.text(sender, NmsAccess.getHandle(probe) != null ? "status.yes" : "status.no"),
                    "locale", messages.text(sender, NmsAccess.clientLanguage(probe) != null ? "status.yes" : "status.no"));
        }
        new ConfigValidator(plugin, messages, sender).validate();
        TranslationService service = plugin.getTranslationService();
        if (service == null) {
            messages.send(sender, "service-unavailable");
            return true;
        }
        messages.send(sender, "doctor.translation", "enabled", enabled(sender, plugin.getConfig().getBoolean("translation.enabled", true)),
                "remote", enabled(sender, service.hasRemote()));
        String locale = plugin.getLanguageManager().getDefaultLocale();
        try {
            Map<String, String> sample = service.preview(locale.startsWith("en") ? "商店" : "Shop", locale, "window");
            // Show only classifications, never a translated custom term, endpoint, player name or raw error.
            messages.sendLocal(sender, "doctor.sample", "locale", locale,
                    "source", messages.text(sender, "preview.source." + sample.get("source")),
                    "reason", messages.text(sender, "preview.reason." + sample.get("reason")));
        } catch (RuntimeException failure) {
            messages.send(sender, "doctor.failed");
        }
        return true;
    }

    private String enabled(CommandSender sender, boolean enabled) {
        return messages.text(sender, enabled ? "status.enabled" : "status.disabled");
    }

    private boolean cache(CommandSender sender, String[] args) {
        if (!messages.require(sender, "cpi18n.cache")) return true;
        if (args.length == 1) {
            FeatureManager.CacheStats stats = features.getCacheStats();
            messages.send(sender, "cache.summary", "file", messages.text(sender, stats.isPresent() ? "cache.present" : "cache.missing"),
                    "entries", stats.getEntries() < 0 ? messages.text(sender, "cache.unreadable") : String.valueOf(stats.getEntries()),
                    "bytes", String.valueOf(stats.getBytes()));
            return true;
        }
        if (!"clear".equalsIgnoreCase(args[1]) && !"remove".equalsIgnoreCase(args[1])) {
            messages.send(sender, "help.entries.cache");
            return true;
        }
        if (!messages.require(sender, "cpi18n.cache.clear")) return true;
        if ("remove".equalsIgnoreCase(args[1])) return localText(sender, args, "cache-remove");
        if (args.length != 2) {
            messages.send(sender, "help.entries.cache-clear");
            return true;
        }
        messages.send(sender, features.clearCache() ? "cache.cleared" : "cache.clear-failed");
        return true;
    }

    /** Never pass a diagnostic or cache key to the normal translation / prefetch path. */
    private boolean localText(CommandSender sender, String[] args, String action) {
        boolean remove = "cache-remove".equals(action);
        String context = "";
        List<String> input = new ArrayList<>();
        for (int i = remove ? 2 : 1; i < args.length; i++) {
            String argument = args[i];
            // Ordinary words like "chat" or "title" and all cache keys remain literal text.
            if (!remove && (argument.regionMatches(true, 0, CONTEXT_FLAG, 0, CONTEXT_FLAG.length())
                    || "--context".equalsIgnoreCase(argument))) {
                String value = argument.substring(argument.indexOf('=') + 1).toLowerCase(Locale.ROOT).replace('_', '-');
                if (!context.isEmpty() || !CONTEXTS.contains(value)) {
                    messages.send(sender, "preview.invalid-context", "contexts", String.join(", ", CONTEXTS));
                    return true;
                }
                context = value;
            } else input.add(argument);
        }
        if (input.size() < 2) {
            messages.send(sender, "help.entries." + action);
            return true;
        }
        String locale = LanguageManager.normalize(input.get(0));
        String text = String.join(" ", input.subList(1, input.size()));
        if (text.length() > 4096 || text.matches("(?U)\\s*") || text.chars().anyMatch(Character::isISOControl)) {
            messages.send(sender, "invalid-text");
            return true;
        }
        text = text.trim();
        LanguageManager languages = plugin.getLanguageManager();
        if (locale == null || locale.isEmpty() || !languages.hasLocale(locale)) {
            messages.send(sender, "invalid-locale", "locales", languages.describeLocales());
            return true;
        }
        TranslationService service = plugin.getTranslationService();
        if (service == null) {
            messages.send(sender, "service-unavailable");
            return true;
        }
        if (remove) {
            messages.send(sender, service.removeCached(text, locale) ? "cache.removed" : "cache.not-found", "locale", locale);
            return true;
        }
        Map<String, String> preview = service.preview(text, locale, context);
        String result = preview.get("result");
        // Reuse the local credential detector; even an unchanged result must not echo a secret.
        if (RemoteTranslator.isSensitive(text) || RemoteTranslator.isSensitive(result)) {
            result = messages.text(sender, "preview.redacted");
        }
        messages.sendLocal(sender, context.isEmpty() ? "preview.result" : "preview.context-result",
                "locale", locale, "context", context, "result", result);
        if ("trace".equals(action)) {
            messages.sendLocal(sender, "preview.details",
                    "source", messages.text(sender, "preview.source." + preview.get("source")),
                    "reason", messages.text(sender, "preview.reason." + preview.get("reason")),
                    "cache", messages.text(sender, Boolean.parseBoolean(preview.get("cache")) ? "status.yes" : "status.no"),
                    "remote", messages.text(sender, Boolean.parseBoolean(preview.get("remote")) ? "status.yes" : "status.no"));
        }
        return true;
    }

    private boolean stats(CommandSender sender) {
        TranslationService service = plugin.getTranslationService();
        if (service == null) {
            messages.send(sender, "service-unavailable");
            return true;
        }
        Map<String, Long> stats = service.stats();
        String[] values = new String[stats.size() * 2];
        int i = 0;
        for (Map.Entry<String, Long> entry : stats.entrySet()) {
            values[i++] = entry.getKey();
            values[i++] = String.valueOf(entry.getValue());
        }
        messages.sendLocal(sender, "stats", values);
        // Keep the extra counters visible when a server overrides the original stats message.
        messages.sendLocal(sender, "stats-extra", values);
        messages.sendLocal(sender, "stats-timing", values);
        for (String line : messages.sceneLines(sender, service.sceneStats())) messages.sendFormatted(sender, line);
        return true;
    }

    private boolean lock(CommandSender sender, String[] args) {
        if (!messages.require(sender, "cpi18n.lock")) return true;
        if (args.length < 2 || args.length > 3 || args[1].trim().isEmpty()) {
            messages.send(sender, "lock.usage");
            return true;
        }
        Player player = Bukkit.getPlayerExact(args[1]);
        if (player == null) {
            messages.send(sender, "lock.offline");
            return true;
        }
        if (args.length == 2) {
            String language = features.getLockedLanguage(player.getUniqueId());
            if (language == null) messages.send(sender, "lock.none", "player", player.getName());
            else messages.send(sender, "lock.current", "player", player.getName(), "locale", language);
            return true;
        }
        if (!messages.require(sender, "cpi18n.lock.edit")) return true;
        if ("clear".equalsIgnoreCase(args[2])) {
            boolean cleared = features.clearLanguageLock(player.getUniqueId());
            if (cleared && plugin.getPacketTranslator() != null) plugin.getPacketTranslator().refreshPlayer(player);
            messages.send(sender, cleared ? "lock.cleared" : "lock.clear-failed", "player", player.getName());
            return true;
        }
        String locale = LanguageManager.normalize(args[2]);
        if (!plugin.getLanguageManager().hasLocale(locale)) {
            messages.send(sender, "invalid", "input", args[2]);
            return true;
        }
        boolean saved = features.setLanguageLock(player.getUniqueId(), locale);
        if (saved && plugin.getPacketTranslator() != null) plugin.getPacketTranslator().refreshPlayer(player);
        messages.send(sender, saved ? "lock.saved" : "lock.save-failed", "player", player.getName(), "locale", locale);
        return true;
    }

    private boolean protect(CommandSender sender, String[] args) {
        if (!messages.require(sender, "cpi18n.protect")) return true;
        if (args.length == 1 || args.length == 2 && "list".equalsIgnoreCase(args[1])) {
            messages.send(sender, "protect.count", "count", String.valueOf(features.readProtectedWords().size()));
            return true;
        }
        boolean add = "add".equalsIgnoreCase(args[1]);
        if (!add && !"remove".equalsIgnoreCase(args[1])) {
            messages.send(sender, "protect.usage");
            return true;
        }
        if (args.length != 3 || args[2].trim().isEmpty()) {
            messages.send(sender, "protect.edit-usage", "action", add ? "add" : "remove");
            return true;
        }
        if (!sender.hasPermission("cpi18n.protect.edit")) {
            messages.send(sender, "protect.denied");
            return true;
        }
        Set<String> words = new LinkedHashSet<>(features.readProtectedWords());
        words.removeIf(word -> word.equalsIgnoreCase(args[2]));
        if (add) words.add(args[2]);
        messages.send(sender, features.writeProtectedWords(words) ? "protect.saved" : "protect.save-failed");
        return true;
    }

    private boolean debug(CommandSender sender) {
        messages.send(sender, "debug", "debug", enabled(sender, plugin.isDebugEnabled()),
                "remote", enabled(sender, plugin.getTranslationService() != null && plugin.getTranslationService().hasRemote()));
        return true;
    }
}
