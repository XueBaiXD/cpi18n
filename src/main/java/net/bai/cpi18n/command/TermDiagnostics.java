package net.bai.cpi18n.command;

import net.bai.cpi18n.FeatureManager.TermLayer;
import net.bai.cpi18n.translate.CustomTerms;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Definitions on disk, not a prediction of runtime translation, cache or player-name protection. */
final class TermDiagnostics {
    private static final Pattern SLOT = Pattern.compile("%[a-zA-Z0-9_.:-]+%|\\{[#a-zA-Z0-9_.:-]+}");
    private final Map<String, Row> global = new LinkedHashMap<>();
    private final Map<String, Row> contexts = new LinkedHashMap<>();
    final List<Conflict> conflicts = new ArrayList<>();
    final List<Issue> issues = new ArrayList<>();
    boolean replaced;

    static final class Row {
        final String layer, source, value, english, traditional, mode;
        final int priority;

        Row(String layer, CustomTerms.Entry entry) {
            this.layer = layer;
            source = entry.source;
            value = entry.simplified;
            english = entry.english;
            traditional = entry.traditional;
            mode = null;
            priority = 0;
        }

        Row(String scope, String source, String value, String mode, int priority) {
            this.layer = scope;
            this.source = source;
            this.value = value; // null means translate: false
            this.mode = mode;
            this.priority = priority;
            english = traditional = null;
        }

        boolean matches(String needle, boolean exact) {
            return matches(source, needle, exact) || matches(value, needle, exact)
                    || matches(english, needle, exact) || matches(traditional, needle, exact);
        }

        private static boolean matches(String text, String needle, boolean exact) {
            if (text == null) return false;
            String key = CustomTerms.normalize(text);
            return exact ? key.equals(needle) : key.contains(needle);
        }
    }

    static final class Conflict {
        final Row previous, winner;
        final String reverse;

        Conflict(Row previous, Row winner, String reverse) {
            this.previous = previous;
            this.winner = winner;
            this.reverse = reverse;
        }
    }

    static final class Issue {
        final String type, layer, key;

        Issue(String type, String layer, String key) {
            this.type = type;
            this.layer = layer;
            this.key = key;
        }
    }

    TermDiagnostics(List<TermLayer> layers, ConfigurationSection config) {
        for (TermLayer layer : layers) {
            if (layer.replaceBase) {
                replaced = true;
                global.clear();
                conflicts.clear();
            }
            if (layer.unreadable) issues.add(new Issue("unreadable", layer.name, ""));
            for (String key : layer.invalid) issues.add(new Issue("invalid", layer.name, key));
            for (String key : layer.duplicates) issues.add(new Issue("duplicate", layer.name, key));
            for (CustomTerms.Entry entry : layer.rows) {
                Row row = new Row(layer.name, entry);
                String key = CustomTerms.normalize(row.source);
                // Last occurrence also moves to the end of the reverse index.
                Row previous = global.remove(key);
                global.put(key, row);
                validate(row);
                if (previous == null) continue;
                boolean duplicate = previous.layer.equals(row.layer);
                if (duplicate) issues.add(new Issue("duplicate", row.layer, row.source));
                if (duplicate || !previous.value.equals(row.value) || !previous.english.equals(row.english)
                        || !Objects.equals(previous.traditional, row.traditional)) {
                    conflicts.add(new Conflict(previous, row, null));
                }
            }
        }
        if (global.isEmpty()) issues.add(new Issue("empty", replaced ? "custom" : "disk", ""));
        Map<String, Row> aliases = new HashMap<>();
        for (Row row : global.values()) {
            reverse(aliases, row, row.value);
            if (row.traditional != null) reverse(aliases, row, row.traditional);
        }
        if (config != null) readContexts(config.get("translation.context-terms"));
    }

    private void reverse(Map<String, Row> aliases, Row row, String alias) {
        String key = CustomTerms.normalize(alias);
        // Stock synonyms are intentional and use first-wins. Explicit aliases use last-wins.
        Row previous = "stock".equals(row.layer) ? aliases.putIfAbsent(key, row) : aliases.put(key, row);
        if (previous != null && previous != row && !"stock".equals(row.layer)
                && !previous.english.equalsIgnoreCase(row.english)) conflicts.add(new Conflict(previous, row, alias));
    }

    private void validate(Row row) {
        if (control(row.source) || control(row.value) || control(row.english) || control(row.traditional)) {
            issues.add(new Issue("control", row.layer, row.source));
        }
        if (row.value == null) return;
        List<String> slots = slots(row.source);
        if (!slots.equals(slots(row.value)) || row.traditional != null && !slots.equals(slots(row.traditional))
                || row.english != null && !slots.equals(slots(row.english))) {
            issues.add(new Issue("slots", row.layer, row.source));
        }
    }

    private static boolean control(String text) {
        return text != null && text.chars().anyMatch(Character::isISOControl);
    }

    private static List<String> slots(String text) {
        if (text.indexOf('%') < 0 && text.indexOf('{') < 0) return Collections.emptyList();
        List<String> slots = new ArrayList<>();
        Matcher matcher = SLOT.matcher(text);
        while (matcher.find()) slots.add(matcher.group());
        Collections.sort(slots);
        return slots;
    }

    private void readContexts(Object root) {
        if (root == null) return;
        if (!(root instanceof ConfigurationSection)) {
            issues.add(new Issue("rule", "context", "context-terms"));
            return;
        }
        ((ConfigurationSection) root).getValues(false).forEach((name, group) -> {
            String scene = name.trim().toLowerCase(Locale.ROOT).replace('_', '-');
            if (!FeatureCommandRouter.CONTEXTS.contains(scene) || !(group instanceof ConfigurationSection)) {
                issues.add(new Issue("rule", "context", name));
                return;
            }
            ((ConfigurationSection) group).getValues(false).forEach((key, raw) -> {
                if (raw instanceof ConfigurationSection) {
                    String locale = key.trim().toLowerCase(Locale.ROOT).replace('-', '_');
                    if (!locale.matches("[a-z]{2,3}(?:_[a-z0-9]{2,8})*")) {
                        issues.add(new Issue("rule", "context", scene + "/" + key));
                        return;
                    }
                    ((ConfigurationSection) raw).getValues(false).forEach((source, rule) ->
                            context(scene + "/" + locale, source, rule));
                } else context(scene + "/zh_cn", key, raw);
            });
        });
    }

    private void context(String scope, String key, Object raw) {
        ConfigurationSection rule = raw instanceof ConfigurationSection ? (ConfigurationSection) raw : null;
        String mode = rule == null ? "phrase" : rule.getString("match", "phrase").trim().toLowerCase(Locale.ROOT);
        boolean translate = rule == null || rule.getBoolean("translate", true);
        Object text = rule == null ? raw : rule.get("text");
        if (key.trim().isEmpty() || !("phrase".equals(mode) || "exact".equals(mode))
                || rule != null && (!Arrays.asList("text", "match", "priority", "translate").containsAll(rule.getKeys(false))
                || rule.contains("priority") && !rule.isInt("priority")
                || rule.contains("translate") && !rule.isBoolean("translate"))
                || translate && (!(text instanceof String || text instanceof Number || text instanceof Boolean)
                || text.toString().trim().isEmpty())) {
            issues.add(new Issue("rule", scope, key));
            return;
        }
        Row row = new Row(scope, key, translate ? text.toString().trim() : null, mode, rule == null ? 0 : rule.getInt("priority"));
        validate(row);
        String id = scope + "/" + mode + "/" + CustomTerms.normalize(key);
        Row old = contexts.get(id);
        if (old != null) {
            issues.add(new Issue("duplicate", scope, key));
            boolean wins = row.priority >= old.priority;
            conflicts.add(wins ? new Conflict(old, row, null) : new Conflict(row, old, null));
            if (!wins) return;
        }
        contexts.put(id, row);
    }

    int globalCount() { return global.size(); }
    int contextCount() { return contexts.size(); }

    /** An exact lookup also explains why a former translation or reverse alias is no longer selected. */
    List<Object> check(String text) {
        List<Object> result = new ArrayList<>(matches(text, true));
        String needle = CustomTerms.normalize(text);
        for (Conflict conflict : conflicts) {
            if (conflict.previous.matches(needle, true) || conflict.winner.matches(needle, true)) result.add(conflict);
        }
        return result;
    }

    List<Row> matches(String text, boolean exact) {
        String needle = CustomTerms.normalize(text);
        List<Row> result = new ArrayList<>();
        for (Row row : global.values()) if (row.matches(needle, exact)) result.add(row);
        for (Row row : contexts.values()) if (row.matches(needle, exact)) result.add(row);
        result.sort(Comparator.comparing(row -> row.source, String.CASE_INSENSITIVE_ORDER));
        return result;
    }
}
