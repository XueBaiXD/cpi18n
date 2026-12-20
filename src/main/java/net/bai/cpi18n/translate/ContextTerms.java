package net.bai.cpi18n.translate;

import net.bai.cpi18n.translate.CustomTerms.Match;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Read-only, per-context and per-target indexes. Offsets refer to the caller's plain text. */
public final class ContextTerms {
    private static final class Node {
        final Map<Character, Node> next = new HashMap<>();
        Rule phrase, exact;
    }

    private static final class Rule {
        final String value; // null protects the original spelling and spacing (translate: false)
        final int priority;

        Rule(String value, int priority) {
            this.value = value;
            this.priority = priority;
        }
    }

    private static final class Hit {
        final int start, end;
        final Rule rule;

        Hit(int start, int end, Rule rule) {
            this.start = start;
            this.end = end;
            this.rule = rule;
        }
    }

    // Within one scene: highest priority, longest span, then leftmost start.
    private static final Comparator<Hit> ORDER = Comparator.comparingInt((Hit hit) -> hit.rule.priority).reversed()
            .thenComparingInt(hit -> hit.start - hit.end).thenComparingInt(hit -> hit.start);
    private final Map<String, Map<String, Node>> indexes = new HashMap<>();
    private final boolean prison;
    private static final Pattern PRISON_LABEL = Pattern.compile(
            "^\\h*((?i:(?:left |right )?click to)\\h+)?(?i:(mine|prestige|sell all))"
            + "(?:\\h*[:：]\\h*.*|\\h+(?:[A-Z]|[0-9]+|%[^%\\s]+%|\\{[^{}\\s]+\\}))?[!！]?\\h*$");

    public ContextTerms(ConfigurationSection root) {
        prison = root != null && "prison".equalsIgnoreCase(root.getString("translation.server-profile", "").trim());
        ConfigurationSection contexts = root == null ? null : root.getConfigurationSection("translation.context-terms");
        if (contexts == null) return;
        for (String name : contexts.getKeys(false)) {
            ConfigurationSection group = contexts.getConfigurationSection(name);
            String context = scene(name);
            if (group == null || context.isEmpty()) continue;
            for (Map.Entry<String, Object> entry : group.getValues(false).entrySet()) {
                String key = entry.getKey();
                Object value = entry.getValue();
                if (!(value instanceof ConfigurationSection)) {
                    add(context, "zh_cn", key, value);
                    continue;
                }
                ConfigurationSection rows = (ConfigurationSection) value;
                if (!key.matches("(?i)[a-z]{2}[-_][a-z]{2}") && (rows.contains("text") || rows.contains("translate"))) {
                    add(context, "zh_cn", key, rows);
                    continue;
                }
                String locale = language(key);
                if (locale.isEmpty()) continue;
                for (Map.Entry<String, Object> row : rows.getValues(false).entrySet()) {
                    add(context, locale, row.getKey(), row.getValue());
                }
            }
        }
    }

    private void add(String context, String locale, String source, Object raw) {
        int start = skipSpaces(source, 0), end = contentEnd(source);
        if (start >= end) return;
        boolean exact = false, translate = true;
        int priority = 0;
        if (raw instanceof ConfigurationSection) {
            ConfigurationSection row = (ConfigurationSection) raw;
            String mode = row.getString("match", "phrase").trim();
            exact = "exact".equalsIgnoreCase(mode);
            if (!exact && !"phrase".equalsIgnoreCase(mode)) return;
            priority = row.getInt("priority", 0);
            translate = row.getBoolean("translate", true);
            raw = row.get("text");
        }
        String value = null;
        if (translate) {
            if (!(raw instanceof String || raw instanceof Number || raw instanceof Boolean)) return;
            value = raw.toString().trim();
            if (value.isEmpty()) return;
        }
        Node node = indexes.computeIfAbsent(context, k -> new HashMap<>()).computeIfAbsent(locale, k -> new Node());
        for (int i = start; i < end; ) {
            char c = fold(source.charAt(i++));
            if (c == ' ') i = skipSpaces(source, i);
            node = node.next.computeIfAbsent(c, k -> new Node());
        }
        Rule previous = exact ? node.exact : node.phrase;
        if (previous != null && previous.priority > priority) return;
        if (exact) node.exact = new Rule(value, priority);
        else node.phrase = new Rule(value, priority);
    }

    private static String scene(String name) {
        return name == null ? "" : name.trim().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    private static String language(String code) {
        return code == null ? "" : code.trim().toLowerCase(Locale.ROOT).replace('-', '_');
    }

    private static boolean inventoryChild(String context) {
        return "window".equals(context) || "item-name".equals(context) || "item-lore".equals(context);
    }

    private Node index(String context, String locale) {
        Map<String, Node> targets = indexes.get(context);
        return targets == null ? null : targets.get(locale);
    }

    public java.util.Set<String> scenes() { return java.util.Collections.unmodifiableSet(indexes.keySet()); }

    public boolean has(String context, String locale) {
        if (indexes.isEmpty() && !prison) return false;
        context = scene(context);
        locale = language(locale);
        return index(context, locale) != null || (inventoryChild(context) && index("inventory", locale) != null)
                || prisonUi(context, locale);
    }

    private boolean prisonUi(String context, String locale) {
        return prison && ("zh_cn".equals(locale) || "zh_tw".equals(locale))
                && (inventoryChild(context) || "inventory".equals(context) || "scoreboard".equals(context)
                    || "actionbar".equals(context) || "bossbar".equals(context) || "title".equals(context));
    }

    /** Only fill a missing label. Configured scenes, modules and the live glossary always win. */
    public List<Match> resolve(String text, String context, String locale, List<Match> fallback) {
        List<Match> result = find(text, context, locale, fallback);
        if (!result.isEmpty() || text == null || !prison || !prisonUi(scene(context), language(locale))) return result;
        Matcher label = PRISON_LABEL.matcher(text);
        if (!label.find()) return result;
        String word = label.group(2);
        boolean tw = "zh_tw".equals(language(locale));
        String value;
        if ("mine".equalsIgnoreCase(word)) {
            // "Mine 50 blocks" is an instruction; "Mine A" is a destination.
            if (label.group(1) != null) return result;
            value = tw ? "礦區" : "矿区";
        } else if ("prestige".equalsIgnoreCase(word)) value = tw ? "轉生" : "转生";
        else value = tw ? "出售所有礦物" : "出售全部矿物";
        result.add(new Match(label.start(2), label.end(2), value));
        return result;
    }

    /** Specific scene first, then inherited inventory rules, then intact non-overlapping glossary spans. */
    public List<Match> find(String text, String context, String locale, List<Match> fallback) {
        TreeMap<Integer, Match> accepted = new TreeMap<>();
        if (!indexes.isEmpty() && text != null && !text.isEmpty()) {
            context = scene(context);
            locale = language(locale);
            collect(index(context, locale), text, accepted);
            if (inventoryChild(context)) collect(index("inventory", locale), text, accepted);
        }
        if (fallback != null) {
            for (Match match : fallback) {
                if (free(accepted, match.start, match.end)) accepted.put(match.start, match);
            }
        }
        return new ArrayList<>(accepted.values());
    }

    private static boolean free(TreeMap<Integer, Match> accepted, int start, int end) {
        // Accepted spans are disjoint: only the last start strictly before end can conflict.
        Map.Entry<Integer, Match> previous = accepted.lowerEntry(end);
        return previous == null || previous.getValue().end <= start;
    }

    private static void collect(Node root, String text, TreeMap<Integer, Match> accepted) {
        if (root == null) return;
        int first = skipSpaces(text, 0), limit = contentEnd(text);
        List<Hit> hits = new ArrayList<>();
        for (int start = first; start < limit; start++) {
            if (Character.isWhitespace(text.charAt(start)) || insideWord(text, start)) continue;
            Node node = root;
            for (int end = start; end < limit; ) {
                char c = fold(text.charAt(end++));
                node = node.next.get(c);
                if (node == null) break;
                if (c == ' ') end = skipSpaces(text, end);
                if (insideWord(text, end)) continue;
                Rule rule = node.phrase;
                if (start == first && end == limit && node.exact != null
                        && (rule == null || node.exact.priority >= rule.priority)) rule = node.exact;
                if (rule != null) hits.add(new Hit(start, end, rule));
            }
        }
        // Resolve overlaps before ordering by position: a higher-priority phrase may start later.
        hits.sort(ORDER);
        for (Hit hit : hits) {
            if (!free(accepted, hit.start, hit.end)) continue;
            String value = hit.rule.value == null ? text.substring(hit.start, hit.end) : hit.rule.value;
            accepted.put(hit.start, new Match(hit.start, hit.end, value));
        }
    }

    private static char fold(char c) {
        return Character.isWhitespace(c) ? ' ' : Character.toLowerCase(c);
    }

    private static int skipSpaces(String text, int i) {
        while (i < text.length() && Character.isWhitespace(text.charAt(i))) i++;
        return i;
    }

    private static int contentEnd(String text) {
        int i = text.length();
        while (i > 0 && Character.isWhitespace(text.charAt(i - 1))) i--;
        return i;
    }

    private static boolean insideWord(String text, int i) {
        return i > 0 && i < text.length() && word(text.charAt(i - 1)) && word(text.charAt(i));
    }

    private static boolean word(char c) {
        return c == '_' || (c < 128 && Character.isLetterOrDigit(c));
    }
}
