package net.bai.cpi18n.translate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Whole-line templates. Only protected markers and bounded A-Z mine/rank codes can bind slots. */
public final class GameTemplates {
    private static final Pattern SLOT = Pattern.compile("\\{([0-9]|[a-zA-Z][a-zA-Z0-9_]{0,31})\\}");
    private static final String COLOR = "(?i:[§&](?:#[0-9a-f]{6}|[0-9a-fk-orx]))";
    private static final Pattern STYLED_VALUE = Pattern.compile("(?:" + COLOR + ")*+(\\{#[0-9]+\\})(?:" + COLOR + ")*+");
    // A coloured noun following a count starts just after that count in the translated phrase too.
    private static final Pattern LABEL_COLOR = Pattern.compile("(\\{#[0-9]+\\}(?:" + COLOR + ")*+)( ?[xX×]? )"
            + "((?:" + COLOR + ")++)(?=[a-zA-Z])");
    private static final Pattern LEADING = Pattern.compile("^(?:" + COLOR + ")++");
    private static final Pattern TRAILING = Pattern.compile("(?:[!！?？.。…]|" + COLOR + ")++\\z");

    // Match the complete configured sentence first, then a tagged broadcast or a mine/rank letter.
    private static final String COLORS = "(?:" + COLOR + ")*+";
    private static final Pattern TAG = Pattern.compile("^" + COLORS + "\\[" + COLORS
            + "(?i:prison|auto ?sell|rank ?up|prestige|mines?|bed ?wars|sky ?wars|server|\\{#0\\})"
            + COLORS + "\\]" + COLORS + " ");
    private static final Pattern MARKER = Pattern.compile("\\{#[0-9]+\\}");
    private static final Pattern LETTER = Pattern.compile("(?<= )" + COLORS + "[A-Z]" + COLORS + "(?= |[!！?？.。…]|\\z)");
    private static final Pattern RANK_BEFORE = Pattern.compile("(?i)(?:^| )" + COLORS + "(?:mine|rank|ranked up (?:to|from)"
            + "|ranked up from (?:" + COLORS + "[a-z]" + COLORS + "|\\{#[0-9]+\\}) to"
            + "|(?:ranked up to|reached|are now) " + COLORS + "\\{#[0-9]+\\}" + COLORS + ") $");

    // Only fold known grammatical forms. In particular, never drop negations or match a free-text tail.
    private static final Pattern NEGATIVE = Pattern.compile("^you don['’]t have ");
    private static final Pattern RANK_UP = Pattern.compile(" to rank[ -]?up$");
    private static final Pattern ACTION = Pattern.compile("^(you|\\{#0\\})(?: (?:have|has)|['’](?:ve|s))?"
            + "(?: (?:just|successfully|already))?(?= (?:mined|earned|gained|received|obtained|bought|purchased|"
            + "sold|reached|prestiged|ranked up|found|upgraded|unlocked|joined|left|paid|picked up)\\b)");
    private static final Pattern COUNTDOWN = Pattern.compile("^(?:the )?"
            + "(game|match|round|server|(?:your )?(?:mine|mine \\{#0\\}|private mine|\\{#0\\})) "
            + "(?:will (?:be )?|is (?:going to )?)?(start|end|reset|restart)(?:s|ing|ting)? in ");
    private static final String[][] UNITS = {
            {"second", "秒", "秒"}, {"minute", "分钟", "分鐘"}, {"hour", "小时", "小時"}, {"day", "天", "天"}
    };
    private static final String[][] PREFIXES = {
            {"you purchased ", "you bought "}, {"you obtained ", "you received "}, {"you gained ", "you earned "},
            {"your balance: ", "your balance is "}, {"time remaining: ", "time left: "}, {"remaining time: ", "time left: "}
    };
    private static final Pattern PLURAL = Pattern.compile("\\b(block|coin|item|token|gem|level|player|point|"
            + "diamond|emerald|ingot|pickaxe|sword|axe|shovel|apple|reward|key|shard|orb|crystal)(?:s|\\(s\\))(?![a-z0-9_])");
    private static final Pattern LEVEL_UP = Pattern.compile("^(your (?:pickaxe|backpack|\\{#0\\})) "
            + "(?:has )?(?:levell?ed up|(?:been )?upgraded) to (?:level )?");
    private static final Pattern TIME = Pattern.compile("(\\{#[0-9]+\\}) ?((?:second|sec|minute|min|hour|hr|day)"
            + "(?:s|\\(s\\))?|[smhd])(?![a-z0-9_])");
    private static final Pattern MULTIPLIER = Pattern.compile(" (?:[x×] ?(\\{#0\\})|(\\{#0\\}) ?[x×]) (?=\\S)");
    private static final Pattern AFTER_ITEM = Pattern.compile("^(you (?:received|bought|sold|picked up)) "
            + "([a-z]+(?: [a-z]+){0,4}) [x×] ?(\\{#0\\})(?= for |$)");
    private static final Pattern LABEL = Pattern.compile(" ?[:：] ?(?=\\{#)");
    private final Map<String,String> translations = new HashMap<>();
    private final Map<String,String> variants = new HashMap<>();

    public GameTemplates(List<Map<?,?>> rows) {
        String[] codes = {"en", "zh_cn", "zh_tw"};
        for (Map<?,?> row : rows) {
            for (String source : codes) {
                if (!(row.get(source) instanceof String)) continue;
                Map<String,String> slots = new HashMap<>();
                String from = replace((String) row.get(source), slots, true);
                if (from == null) continue;
                from = from.toLowerCase(Locale.ROOT);
                String variant = source.equals("en") ? english(from) : null;
                for (String target : codes) {
                    if (source.equals(target) || !(row.get(target) instanceof String)) continue;
                    String to = replace((String) row.get(target), new HashMap<>(slots), false);
                    if (to == null) continue;
                    translations.put(target + '\0' + from, to);
                    String time = slots.get("time");
                    if (time != null && target.equals("en")) {
                        // Mirror the generated duration forms for Chinese -> English too. A
                        // configured exact sentence (including its own unit) always wins.
                        for (String[] unit : UNITS) {
                            String label = unit[source.equals("zh_tw") ? 2 : 1];
                            variants.putIfAbsent("en\0" + from.replace(time, time + label),
                                    to.replace(time, time + " " + unit[0] + "s"));
                        }
                    }
                    if (variant == null) continue;
                    String key = target + '\0' + variant;
                    variants.put(key, to);
                    // A duration can also appear mid-sentence. Explicit unit translations win.
                    if (time == null) continue;
                    for (String[] unit : UNITS) {
                        String label = unit[target.equals("zh_tw") ? 2 : 1];
                        variants.putIfAbsent(key.replace(time, time + " " + unit[0]), to.replace(time, time + label));
                    }
                    if (variant.endsWith(time)) {
                        String seconds = "{#" + slots.size() + "}";
                        variants.putIfAbsent(key + " minute " + seconds + " second",
                                to.replace(time, time + "分" + seconds + "秒"));
                    }
                }
            }
        }
    }

    private static String replace(String str, Map<String,String> slots, boolean collect) {
        if (str.trim().isEmpty()) return null;
        Matcher match = SLOT.matcher(str);
        // Empty slot sets are valid for fixed prompts, but malformed slots are not literal text.
        String literal = match.replaceAll("");
        if (literal.indexOf('{') >= 0 || literal.indexOf('}') >= 0) return null;
        match.reset();
        StringBuffer out = new StringBuffer();
        while (match.find()) {
            String id = match.group(1);
            String marker;
            if (collect) {
                marker = "{#" + slots.size() + "}";
                if (slots.put(id, marker) != null) return null;
            } else {
                marker = slots.remove(id);
                if (marker == null) return null;
            }
            match.appendReplacement(out, marker);
        }
        return collect || slots.isEmpty() ? match.appendTail(out).toString() : null;
    }

    public String render(String text, String target) {
        if (translations.isEmpty() || text == null || target == null || text.isEmpty()) return null;
        String locale = target.toLowerCase(Locale.ROOT).replace('-', '_');
        if (locale.startsWith("en")) locale = "en";
        else if ("zh_hk".equals(locale) || "zt".equals(locale)) locale = "zh_tw";
        String result = renderLine(text, locale);
        if (result != null || !locale.startsWith("zh") || text.indexOf(' ') < 0) return result;
        return broadcast(text, locale);
    }

    /** Keep a plugin tag verbatim. Re-number the body only for this lookup, not for the cache or caller. */
    private String broadcast(String text, String locale) {
        Matcher tag = TAG.matcher(text);
        String prefix = tag.find() ? tag.group() : "";
        String body = text.substring(prefix.length());
        Matcher letters = LETTER.matcher(body);
        boolean letter = letters.find();
        if (!letter && prefix.isEmpty()) return null;
        int expected = prefix.contains("{#0}") ? 1 : 0;
        Matcher markers = MARKER.matcher(body);
        boolean marker = markers.find();
        List<String> values = new ArrayList<>();
        StringBuilder key = new StringBuilder();
        int last = 0;
        while (marker || letter) {
            boolean code = letter && (!marker || letters.start() < markers.start());
            Matcher value = code ? letters : markers;
            if (code) {
                // No player names, free text, lowercase articles or arbitrary words in a slot.
                if (!RANK_BEFORE.matcher(body).region(Math.max(0, value.start() - 96), value.start()).find()) return null;
            } else if (!value.group().equals("{#" + expected++ + "}")) return null;
            key.append(body, last, value.start()).append("{#").append(values.size()).append('}');
            values.add(value.group());
            last = value.end();
            if (code) letter = letters.find();
            else marker = markers.find();
        }
        String rendered = renderLine(key.append(body, last, body.length()).toString(), locale);
        if (rendered == null) return null;
        Matcher slots = MARKER.matcher(rendered);
        StringBuffer out = new StringBuffer(prefix);
        while (slots.find()) {
            int index = Integer.parseInt(slots.group().substring(2, slots.group().length() - 1));
            slots.appendReplacement(out, Matcher.quoteReplacement(values.get(index)));
        }
        return slots.appendTail(out).toString();
    }

    private String renderLine(String text, String locale) {
        if (text.indexOf('§') < 0 && text.indexOf('&') < 0) return lookup(text, locale);

        // Keep colours attached to their original value even if the target changes the slot order.
        String aligned = LABEL_COLOR.matcher(text).replaceAll("$1$3$2");
        Matcher values = STYLED_VALUE.matcher(aligned);
        Map<String,String> styled = new HashMap<>();
        StringBuffer plain = new StringBuffer();
        while (values.find()) {
            if (!values.group().equals(values.group(1))) styled.put(values.group(1), values.group());
            values.appendReplacement(plain, values.group(1));
        }
        String line = values.appendTail(plain).toString();
        Matcher leading = LEADING.matcher(line);
        int start = leading.find() ? leading.end() : 0;
        String translated = lookup(line.substring(start), locale);
        if (translated == null) return null;
        for (Map.Entry<String,String> part : styled.entrySet()) {
            translated = translated.replace(part.getKey(), part.getValue());
        }
        return line.substring(0, start) + translated;
    }

    private String lookup(String text, String locale) {
        String prefix = locale + '\0';
        String lower = text.toLowerCase(Locale.ROOT);
        String value = translations.get(prefix + lower);
        if (value != null) return value;
        Matcher trailing = TRAILING.matcher(text);
        String suffix = "";
        if (trailing.find()) {
            suffix = trailing.group();
            lower = text.substring(0, trailing.start()).toLowerCase(Locale.ROOT);
            value = translations.get(prefix + lower);
        }
        if (value == null) value = variants.get(prefix + (locale.equals("en") ? lower : english(lower)));
        return value == null ? null : value + suffix;
    }

    /** Canonical keys only: the configured output, stored values and original spelling never pass through here. */
    private static String english(String line) {
        String key = line;
        if (key.equals("you can't mine here") || key.equals("you can’t mine here")
                || key.equals("you can not mine here")) return "you cannot mine here";
        if (key.startsWith("you do")) key = NEGATIVE.matcher(key).replaceFirst("you do not have ");
        if (key.startsWith("you ")) key = RANK_UP.matcher(key).replaceFirst(" to rank up");
        if (key.startsWith("click here ")) return PLURAL.matcher(key).replaceAll("$1");
        key = ACTION.matcher(key).replaceFirst("$1");
        if (key.indexOf("{#") < 0) return key;
        if (key.startsWith("your ")) key = LEVEL_UP.matcher(key).replaceFirst("$1 upgraded to level ");
        key = COUNTDOWN.matcher(key).replaceFirst("$1 $2 in ");
        key = LABEL.matcher(key).replaceAll(": ");
        key = PLURAL.matcher(key).replaceAll("$1");
        for (String[] alias : PREFIXES) {
            if (key.startsWith(alias[0])) {
                key = alias[1] + key.substring(alias[0].length());
                break;
            }
        }
        if (key.contains(" prestige")) {
            key = key.replace(" prestiged to prestige ", " reached prestige ")
                    .replace(" prestiged to ", " reached prestige ").replace(" reached prestige level ", " reached prestige ");
        }
        if (key.startsWith("you received ") || key.startsWith("you bought ") || key.startsWith("you sold ")
                || key.startsWith("you picked up ")) {
            key = MULTIPLIER.matcher(key).replaceFirst(" $1$2 ");
            key = AFTER_ITEM.matcher(key).replaceFirst("$1 $3 $2");
        }
        Matcher units = TIME.matcher(key);
        if (!units.find()) return key;
        StringBuffer normalized = new StringBuffer();
        do {
            char initial = units.group(2).charAt(0);
            for (String[] unit : UNITS) {
                if (initial == unit[0].charAt(0)) {
                    units.appendReplacement(normalized, "$1 " + unit[0]);
                    break;
                }
            }
        } while (units.find());
        return units.appendTail(normalized).toString();
    }
}
