package net.bai.cpi18n.command;

import cn.comicalpixel.cpi18n.Cpi18n;
import cn.comicalpixel.cpi18n.lang.LanguageManager;
import cn.comicalpixel.cpi18n.translate.RemoteTranslator;
import cn.comicalpixel.cpi18n.translate.TranslationService;
import net.bai.cpi18n.FeatureManager.TermLayer;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.Reader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** One local validation pass. Never echo configuration values, parser errors or credentials. */
public final class ConfigValidator {
    // Match GameTemplates: single digits or case-sensitive names, never internal {#n} markers.
    private static final Pattern SLOT = Pattern.compile("\\{([0-9]|[a-zA-Z][a-zA-Z0-9_]{0,31})\\}");
    private final Cpi18n plugin;
    private final ConfigurationSection config;
    private final CommandMessages messages;
    private final CommandSender sender;
    private boolean valid = true;

    ConfigValidator(Cpi18n plugin, CommandMessages messages, CommandSender sender) {
        this.plugin = plugin;
        this.config = plugin.getConfig();
        this.messages = messages;
        this.sender = sender;
    }

    /** Validate the candidate on the calling thread, independently of the currently running service. */
    public static void checkReload(Cpi18n plugin) {
        new ConfigValidator(plugin, null, null).validate();
    }

    void validate() {
        languages();
        range("gui.rows", 1, 6);
        choice("storage.type", "file", "mysql", "memory");
        range("storage.cache-size", 1000, Integer.MAX_VALUE);
        range("storage.cache-days", 0, Integer.MAX_VALUE);
        for (String path : Arrays.asList("translation.missing", "translation.auto-prewarm", "translation.overlay-expiration")) {
            if (config.contains(path) && !config.isConfigurationSection(path)) error("section", "path", path);
        }
        for (String path : Arrays.asList("translation.enabled", "translation.remote.enabled", "translation.missing.enabled",
                "translation.auto-prewarm.enabled", "packets.enabled", "packets.items.refresh-after-translation",
                "packets.items.multiline-lore", "packets.scoreboard.auto-short", "packets.tab", "packets.bossbar", "packets.entity-name",
                "packets.chat.enabled", "packets.chat.actionbar", "packets.title", "packets.subtitle", "packets.open-window",
                "packets.items.window", "packets.items.set-slot", "packets.items.equipment", "packets.scoreboard.objective",
                "packets.scoreboard.team", "packets.scoreboard.score", "translation.skip-if-target-script",
                "compat.validate-window-click", "compat.retain-custom-payload", "debug", "gui.filler")) {
            if (config.contains(path) && !config.isBoolean(path)) error("boolean", "path", path);
        }
        choice("translation.server-profile", "general", "prison", "bedwars", "skywars", "survival", "custom");
        choice("packets.scoreboard.layout", "full", "balanced", "compact", "original");
        choice("translation.provider", "dictionary", "offline", "hybrid", "remote", "index", "index-translate");
        range("translation.prefetch-threads", 1, 16);
        range("translation.recent-player-seconds", 0, 86400);
        range("translation.missing.max-entries", 1, 5000);
        range("translation.missing.retention-days", 1, Integer.MAX_VALUE);
        range("translation.auto-prewarm.min-occurrences", 1, Integer.MAX_VALUE);
        range("translation.auto-prewarm.max-entries", 1, 1000);
        range("packets.items.lore-width", 0, 160);
        for (String type : Arrays.asList("title", "subtitle", "actionbar")) {
            range("translation.overlay-expiration." + type + "-ms", 0, 10000);
        }
        range("translation.remote.max-queue-ms", 100, 60000);
        range("translation.remote.max-requests-per-minute", 1, 3000);
        range("translation.remote.timeout-ms", 1000, Integer.MAX_VALUE);
        range("translation.remote.max-tokens", 64, Integer.MAX_VALUE);
        range("translation.remote.chat-wait-ms", 0, 2000);
        choice("translation.remote.chat-delivery", "immediate", "ordered");
        stringList("translation.remote.apply-to", "chat", "title", "window", "gui", "items", "item", "inventory",
                "entity-name", "entity", "holo", "hologram", "nameplate", "scoreboard", "tab", "bossbar");
        stringList("translation.remote.prewarm");
        stringList("translation.protected-chat-prefixes");
        stringList("translation.dictionary.modules", "prison", "bedwars", "skywars", "economy", "pvp", "enchantments");
        String endpoint = "translation.remote.api-base";
        if (config.contains(endpoint) && !httpEndpoint(config.getString(endpoint))) error("endpoint", "path", endpoint);
        if (!validShortTerms()) error("short-terms", "path", "packets.scoreboard.short-terms");
        if (!validTemplates()) error("templates", "path", "translation.templates");
        if (!validContextTerms()) error("context-terms", "path", "translation.context-terms");
        dictionary();
        if (messages == null) return;
        TranslationService service = plugin.getTranslationService();
        if (service != null && service.hasCacheWarning()) error("cache");
        messages.send(sender, valid ? "validate.passed" : "validate.failed");
    }

    private void dictionary() {
        // loadEffectiveTerms/validModules can extract missing modules. A check must not change the disk.
        List<TermLayer> layers;
        try {
            layers = plugin.getFeatureManager().inspectTermLayers(false);
        } catch (RuntimeException invalidDictionary) {
            error("dictionary", "path", "translation.dictionary");
            return;
        }
        boolean populated = false;
        for (TermLayer layer : layers) {
            if (layer.unreadable || !layer.invalid.isEmpty()) {
                error("dictionary", "path", "translation.dictionary");
                return;
            }
            if (layer.replaceBase) populated = false;
            populated |= !layer.rows.isEmpty();
        }
        if (!populated) error("empty-dictionary", "path", "translation.dictionary");
    }

    private void languages() {
        Object configured = config.get("languages");
        List<?> codes = configured instanceof List ? (List<?>) configured : null;
        if (codes == null || codes.isEmpty()) {
            error("languages", "path", "languages");
            return;
        }
        Set<String> enabled = new HashSet<>();
        for (int i = 0; i < codes.size(); i++) {
            Object raw = codes.get(i);
            String code = raw instanceof String ? LanguageManager.normalize((String) raw) : "";
            if (!code.matches("[a-z0-9]+(?:_[a-z0-9]+)*") || !enabled.add(code)) {
                error("language-entry", "path", "languages", "number", String.valueOf(i + 1));
                continue;
            }
            // A pack can have been edited or removed since the last successful reload.
            File file = new File(plugin.getDataFolder(), "lang/" + code + ".yml");
            boolean validPack;
            try (Reader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
                YamlConfiguration pack = new YamlConfiguration();
                pack.load(reader);
                validPack = !pack.getKeys(false).isEmpty();
            } catch (Exception invalidPack) {
                validPack = false;
            }
            if (!validPack || messages != null && !plugin.getLanguageManager().hasLocale(code)) {
                error("pack", "path", "languages", "locale", code);
            }
        }
        for (String path : Arrays.asList("default-locale", "source-locale")) {
            if (!enabled.contains(LanguageManager.normalize(config.getString(path)))) error("locale", "path", path);
        }
    }

    private void range(String path, int min, int max) {
        if (!config.contains(path)) return; // Older installations use the service defaults.
        if (config.isInt(path) && config.getInt(path) >= min && config.getInt(path) <= max) return;
        if ("gui.rows".equals(path)) error("rows", "path", path);
        else if (max == Integer.MAX_VALUE) error("minimum", "path", path, "min", String.valueOf(min));
        else error("range", "path", path, "min", String.valueOf(min), "max", String.valueOf(max));
    }

    private void choice(String path, String... choices) {
        if (!config.contains(path)) return;
        Object value = config.get(path);
        if (!(value instanceof String) || !Arrays.asList(choices).contains(((String) value).trim().toLowerCase(Locale.ROOT))) {
            error("choice", "path", path, "choices", String.join(", ", choices));
        }
    }

    private void stringList(String path, String... choices) {
        if (!config.contains(path)) return;
        // getStringList would silently convert numbers or drop invalid elements.
        Object list = config.get(path);
        if (!(list instanceof List)) {
            error("list", "path", path);
            return;
        }
        for (Object item : (List<?>) list) {
            if (!(item instanceof String) || ((String) item).trim().isEmpty()) {
                error("list", "path", path);
                return;
            }
            String value = (String) item;
            if ("translation.remote.prewarm".equals(path) && (value.length() > 300 || RemoteTranslator.isSensitive(value))) {
                error("prewarm", "path", path);
                return;
            }
            if (choices.length > 0 && !Arrays.asList(choices).contains(value.trim().toLowerCase(Locale.ROOT))) {
                error("choice", "path", path, "choices", String.join(", ", choices));
                return;
            }
        }
    }

    private boolean validTemplates() {
        Object templates = config.get("translation.templates");
        if (templates == null) return true;
        if (!(templates instanceof List)) return false;
        for (Object row : (List<?>) templates) {
            if (!(row instanceof Map)) return false;
            Map<?, ?> translations = (Map<?, ?>) row;
            if (translations.size() < 2) return false;
            Set<String> expected = null;
            for (Map.Entry<?, ?> translation : translations.entrySet()) {
                if (!Arrays.asList("en", "zh_cn", "zh_tw").contains(translation.getKey())
                        || !(translation.getValue() instanceof String)) return false;
                String text = (String) translation.getValue();
                if (text.trim().isEmpty()) return false;
                Matcher matcher = SLOT.matcher(text);
                Set<String> slots = new HashSet<>();
                while (matcher.find()) if (!slots.add(matcher.group(1))) return false;
                // Fixed prompts have an empty slot set in every language, not a missing translation.
                if (expected != null && !expected.equals(slots)) return false;
                String literal = matcher.replaceAll("");
                if (literal.indexOf('{') >= 0 || literal.indexOf('}') >= 0) return false;
                expected = slots;
            }
        }
        return true;
    }

    /** ContextTerms accepts a direct zh_cn scalar, or a locale map of scalars and detailed rules. */
    private boolean validContextTerms() {
        Object root = config.get("translation.context-terms");
        if (root == null) return true;
        if (!(root instanceof ConfigurationSection)) return false;
        Set<String> contexts = new HashSet<>();
        for (Map.Entry<String, Object> group : ((ConfigurationSection) root).getValues(false).entrySet()) {
            String context = group.getKey().trim().toLowerCase(Locale.ROOT).replace('_', '-');
            if (!FeatureCommandRouter.CONTEXTS.contains(context) || !contexts.add(context)
                    || !(group.getValue() instanceof ConfigurationSection)) return false;
            Set<String> locales = new HashSet<>();
            for (Map.Entry<String, Object> entry : ((ConfigurationSection) group.getValue()).getValues(false).entrySet()) {
                if (!(entry.getValue() instanceof ConfigurationSection)) {
                    if (!validContextRule(entry.getKey(), entry.getValue())) return false;
                    continue;
                }
                String locale = LanguageManager.normalize(entry.getKey());
                if (!locale.matches("[a-z]{2,3}(?:_[a-z0-9]{2,8})*") || !locales.add(locale)) return false;
                for (Map.Entry<String, Object> row : ((ConfigurationSection) entry.getValue()).getValues(false).entrySet()) {
                    if (!validContextRule(row.getKey(), row.getValue())) return false;
                }
            }
        }
        return true;
    }

    private static boolean validContextRule(String source, Object value) {
        if (source.trim().isEmpty()) return false;
        if (value instanceof ConfigurationSection) {
            ConfigurationSection rule = (ConfigurationSection) value;
            if (!Arrays.asList("text", "match", "priority", "translate").containsAll(rule.getKeys(false))) return false;
            String mode = rule.getString("match", "phrase").trim();
            if (!"phrase".equalsIgnoreCase(mode) && !"exact".equalsIgnoreCase(mode)) return false;
            if (rule.contains("priority") && !rule.isInt("priority")) return false;
            if (rule.contains("translate") && !rule.isBoolean("translate")) return false;
            value = rule.get("text");
            if (!rule.getBoolean("translate", true) && value == null) return true;
        }
        return value instanceof String && !((String) value).trim().isEmpty()
                || value instanceof Number || value instanceof Boolean;
    }

    private boolean validShortTerms() {
        Object root = config.get("packets.scoreboard.short-terms");
        if (root == null) return true;
        if (!(root instanceof ConfigurationSection)) return false;
        Set<String> locales = new HashSet<>();
        for (Map.Entry<String, Object> locale : ((ConfigurationSection) root).getValues(false).entrySet()) {
            String code = LanguageManager.normalize(locale.getKey());
            if (!code.matches("[a-z0-9]+(?:_[a-z0-9]+)*") || !locales.add(code)
                    || !(locale.getValue() instanceof ConfigurationSection)) return false;
            ConfigurationSection terms = (ConfigurationSection) locale.getValue();
            for (Map.Entry<String, Object> row : terms.getValues(false).entrySet()) {
                if (row.getKey().trim().isEmpty() || !(row.getValue() instanceof String)
                        || ((String) row.getValue()).trim().isEmpty()) return false;
            }
        }
        return true;
    }

    private static boolean httpEndpoint(String value) {
        if (value == null) return false;
        try {
            URI uri = URI.create(value.trim());
            return ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null && uri.getUserInfo() == null && uri.getQuery() == null && uri.getFragment() == null;
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    private void error(String key, String... placeholders) {
        if (messages == null) {
            // Only the fixed configuration path may leave this validator. Never include a value or parser cause.
            String path = placeholders.length >= 2 && "path".equals(placeholders[0]) ? " " + placeholders[1] : "";
            throw new IllegalArgumentException("validate." + key + path);
        }
        valid = false;
        messages.send(sender, "validate." + key, placeholders);
    }
}
