package net.bai.cpi18n.compat;

import cn.comicalpixel.cpi18n.translate.TextComponents;

import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The server and the viewing client must both support the wider wire format. */
public final class ScoreboardLayout {
    // A § pair may also be an invisible line identifier, not necessarily a Bukkit colour.
    private static final String CODE = "§x(?:§[0-9a-f]){6}|&x(?:&[0-9a-f]){6}|[§&]#[0-9a-f]{6}|§\\S|&[0-9a-fk-orx]";
    private static final Pattern FORMAT = Pattern.compile(CODE, Pattern.CASE_INSENSITIVE);
    private static final Pattern CODE_RUN = Pattern.compile("(?:" + CODE + ")++", Pattern.CASE_INSENSITIVE);
    private static final Pattern BAR = Pattern.compile("[\\[\\]|─━│┃▀-▟■□▪▫▮▯▰▱▬❚●○◆◇♥♡❤]");
    private static final String GRAPHICS = BAR.pattern() + "+|[-=#>]{3,}|(?-i:(?:[Il](?:" + CODE + ")*+){4,}+)"
            + "|[\\p{So}\\p{Co}\\x{1F000}-\\x{1FAFF}\\x{200D}\\x{FE0F}]+";
    private static final String DECORATION = CODE + "|" + GRAPHICS + "|%[^%\\s]{1,128}%|\\$?\\{[^{}\\s]{1,128}\\}";
    private static final Pattern FRAME = Pattern.compile(DECORATION + "| {2,}", Pattern.CASE_INSENSITIVE);
    private static final Pattern FLAT_FRAME = Pattern.compile(DECORATION + "| +", Pattern.CASE_INSENSITIVE);
    private static final Pattern GAP = Pattern.compile(" {2,}");
    // Only the leading label, never a word inside a player name or after a value separator.
    private static final Pattern LABEL = Pattern.compile("(?:" + DECORATION + "|[ »•➤])*+(\\p{L}++(?: \\p{L}++)*+)"
            + "(?=$| |[:：](?!//)|" + GRAPHICS + "|(?:" + CODE + ")++(?![\\p{L}_]))", Pattern.CASE_INSENSITIVE);
    private static final String VALUE = "(?i:(?<!\\w)x)?[+−-]?\\p{Sc}?[+−-]?\\p{Nd}++(?:[.,:/-]\\p{Nd}++)*+"
            + "(?:[%％]|(?i:ms|k|m|b|g|t|s|h|d|x)(?![\\p{L}_]))?";
    private static final Pattern NUMBER = Pattern.compile(VALUE);
    private static final Pattern VALUE_CELL = Pattern.compile("(?:[ :：/()]+|" + VALUE + ")++");
    private static final Pattern LABEL_END = Pattern.compile("(?:" + CODE + "| )*+"
            + "(?:$|[:：](?!(?:" + CODE + "| )*+[/／])|" + GRAPHICS + "|" + VALUE + "(?![\\p{L}_]))",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern VALUE_PREFIX = Pattern.compile("[:：](?:" + CODE + "| )*+$", Pattern.CASE_INSENSITIVE);

    private final int fieldLimit;
    private final int displayLimit;
    public final int entryLimit;

    public ScoreboardLayout(boolean components, boolean longEntries, int legacyLimit) {
        fieldLimit = components ? Integer.MAX_VALUE : Math.max(8, Math.min(16, legacyLimit));
        displayLimit = components ? Integer.MAX_VALUE : 32;
        entryLimit = longEntries ? 32767 : 40;
    }

    public enum Strategy {
        FULL, BALANCED, COMPACT, ORIGINAL;

        public static Strategy parse(String value) {
            if (value != null) {
                String name = value.trim();
                for (Strategy strategy : values()) if (strategy.name().equalsIgnoreCase(name)) return strategy;
            }
            return BALANCED;
        }
    }

    /** Compatibility API: automatic labels only when the complete translation will not fit. */
    public static Function<String, String> compact(Function<String, String> fn, String locale) {
        return withStrategy(fn, locale, Strategy.BALANCED, true);
    }

    /**
     * Wrap the final board callback, including for unbounded component scores. FULL never abbreviates,
     * BALANCED spends both fields first, COMPACT prefers known abbreviations.
     * ORIGINAL still translates, but rejects overflow without borrowing, style edits or abbreviations.
     * The legacy auto-short switch affects automatic labels only, not explicit dictionary overrides.
     */
    public static Function<String, String> withStrategy(Function<String, String> fn, String locale,
                                                        Strategy strategy, boolean autoShort) {
        return withStrategy(fn, locale, strategy, autoShort, null);
    }

    /** Overrides are a local exact-label lookup, never another translation or remote request. */
    public static Function<String, String> withStrategy(Function<String, String> fn, String locale,
                                                        Strategy strategy, boolean autoShort,
                                                        Function<String,String> overrides) {
        if (strategy == null) strategy = Strategy.BALANCED;
        if (!autoShort && strategy != Strategy.ORIGINAL) strategy = Strategy.FULL;
        if (strategy == Strategy.FULL && overrides == null) return fn;
        return new Policy(fn, locale, strategy, overrides);
    }

    private static boolean originalOnOverflow(Function<String, String> translate) {
        return translate instanceof Policy && ((Policy) translate).strategy == Strategy.ORIGINAL;
    }

    private static final class Policy implements Function<String, String> {
        private final Function<String, String> delegate;
        private final Function<String, String> overrides;
        private final String locale;
        private final Strategy strategy;

        private Policy(Function<String, String> delegate, String locale, Strategy strategy, Function<String,String> overrides) {
            this.delegate = Objects.requireNonNull(delegate);
            this.overrides = overrides;
            this.locale = locale;
            this.strategy = strategy;
        }

        @Override
        public String apply(String text) {
            if (overrides != null) {
                String override = overrides.apply(text);
                if (override != null) return override;
            }
            String result = delegate.apply(text);
            if (strategy != Strategy.COMPACT || text == null || result == null || text.equals(result)) return result;
            return valid(result) && preservesNumbers(text, result) ? shorten(text, result) : text;
        }

        private String shorten(String source, String translated) {
            // Never abbreviate a miss, a protected name or a label whose value alone changed.
            if (strategy == Strategy.FULL || translated == null || translated.equals(source)) return translated;
            Matcher label = LABEL.matcher(translated);
            if (!label.lookingAt() || !LABEL_END.matcher(translated).region(label.end(1), translated.length()).lookingAt()) {
                return translated;
            }
            String full = label.group(1);
            String shortForm = BoardLabels.abbreviation(full, locale);
            if (shortForm == null) return translated;
            Matcher before = LABEL.matcher(source);
            if (before.lookingAt() && (full.equalsIgnoreCase(before.group(1))
                    || overrides != null && overrides.apply(before.group(1)) != null)) return translated;
            return translated.substring(0, label.start(1)) + shortForm + translated.substring(label.end(1));
        }
    }

    public String display(String original, Function<String, String> translate) {
        return fit(original, displayLimit, translate);
    }

    /** A separate value node (e.g. Player: <colored name>) is not a leading label. */
    public static Function<String,String> valueLocalizer(String prefix, Function<String,String> translate) {
        if (prefix == null || !VALUE_PREFIX.matcher(prefix).find()) return translate;
        return withoutShortening(translate);
    }

    private static Function<String,String> withoutShortening(Function<String,String> translate) {
        if (!(translate instanceof Policy)) return translate;
        Policy policy = (Policy) translate;
        if (originalOnOverflow(translate)) return policy.overrides == null ? translate
                : new Policy(policy.delegate, policy.locale, policy.strategy, null);
        return policy.delegate;
    }

    /** Keep JSON colours (including RGB), fonts, interaction data and child boundaries intact.
     * In a multi-node label we cannot prove that an individual node is a whole label. */
    public static String component(String json, Function<String,String> translate) {
        TextComponents.Message message = new TextComponents.Message(json);
        int[] literals = {0};
        boolean multiple = message.any(part -> !part.trim().isEmpty() && ++literals[0] > 1);
        Function<String,String> local = multiple ? withoutShortening(translate) : translate;
        return message.translate(text -> fit(text, Integer.MAX_VALUE, local));
    }

    public static String fit(String original, int limit, Function<String, String> translate) {
        if (limit <= 0) return original;
        String result = localize(original, translate);
        if (Objects.equals(result, original)) return original;
        if (result.length() > limit) {
            if (originalOnOverflow(translate)) return original;
            String lean = simplify(result);
            if (lean.length() <= limit) result = lean;
            else if (translate instanceof Policy) {
                result = ((Policy) translate).shorten(original, result);
                if (result.length() > limit) result = simplify(result);
            }
            if (result.length() > limit) return original;
        }
        if (limit > 40 || !original.contains("  ")) return result;
        String[] row = {result};
        align(original, row, limit);
        return row[0];
    }

    /** A visible team member is part of the line. Never move text across a player name. */
    public String[] team(String prefix, String suffix, boolean invisible, Function<String, String> translate) {
        Function<String,String> rightLookup = valueLocalizer(prefix, translate);
        if (!invisible || fieldLimit > 16) {
            return new String[]{fit(prefix, fieldLimit, translate), fit(suffix, fieldLimit, rightLookup)};
        }

        // The callback may queue a remote request. Choose the lookup unit *before* calling it.
        String source = join(prefix, suffix);
        boolean together = phrase(prefix, suffix);
        String leftSource = together ? source : prefix, rightSource = together ? "" : suffix;
        String left = localize(leftSource, translate), right = localize(rightSource, rightLookup);
        if (source.equals(join(left, right))) return new String[]{prefix, suffix};

        // A hidden entry represents one row. On strict overflow keep its original seam and both fields.
        if (originalOnOverflow(translate) && (!fits(left) || !fits(right))) return new String[]{prefix, suffix};
        String[] row = place(left, right);
        if (row == null && translate instanceof Policy) {
            Policy policy = (Policy) translate;
            String briefLeft = policy.shorten(leftSource, left);
            String briefRight = rightLookup == translate ? policy.shorten(rightSource, right) : right;
            boolean canLeft = !Objects.equals(left, briefLeft), canRight = !Objects.equals(right, briefRight);
            // Prefer changing only the overflowing field. A shorter neighbour may free a legal seam.
            if (canLeft && !fits(left)) row = place(briefLeft, right);
            if (row == null && canRight) row = place(left, briefRight);
            if (row == null && canLeft && fits(left)) row = place(briefLeft, right);
            if (row == null && canLeft && canRight) row = place(briefLeft, briefRight);
        }
        if (row == null || source.equals(join(row[0], row[1]))) return new String[]{prefix, suffix};
        if (source.contains("  ")) align(source, row, fieldLimit);
        return row;
    }

    private String[] place(String left, String right) {
        String[] row = borrow(left, right);
        if (row != null) return row;
        String leanLeft = simplify(left), leanRight = simplify(right);
        if (Objects.equals(leanLeft, left) && Objects.equals(leanRight, right)) return null;
        return borrow(leanLeft, leanRight);
    }

    private String[] borrow(String left, String right) {
        if (fits(left) && fits(right)) return new String[]{left, right};
        String line = join(left, right);
        return line.length() > 2 * fieldLimit ? null : split(line);
    }

    private static String join(String left, String right) {
        return (left == null ? "" : left) + (right == null ? "" : right);
    }

    // A split word or a single word separator (Sky|Block, Sky |Block), not two columns.
    private static boolean phrase(String left, String right) {
        if (left == null || right == null) return false;
        int end = left.length(), start = 0;
        if (left.endsWith(" ")) end--;
        else if (right.startsWith(" ")) start++;
        return end > 0 && start < right.length() && Character.isLetter(left.codePointBefore(end))
                && Character.isLetter(right.codePointAt(start))
                && (end < 2 || (left.charAt(end - 2) != '§' && left.charAt(end - 2) != '&'));
    }

    /** Keep non-text columns, progress bars and outer codes out of the translation/cache key. */
    private static String localize(String text, Function<String, String> translate) {
        if (text == null || text.isEmpty()) return text;
        Matcher frame = FRAME.matcher(text);
        int first = -1, last = 0, from = 0;
        while (true) {
            int to = frame.find() ? frame.start() : text.length();
            if (letters(text, from, to)) {
                if (first < 0) first = from;
                last = to;
            }
            if (to == text.length()) break;
            from = frame.end();
        }
        if (first < 0) return text;
        String body = text.substring(first, last);
        String result = TextComponents.translateLegacy(body, translate);
        if (body.equals(result) || !valid(result)) return text;
        if (!preservesNumbers(body, result)) return text;
        // Interior columns stay one template: never retry a miss by translating individual cells.
        result = restoreFrame(body, result);
        return result == null ? text : text.substring(0, first) + result + text.substring(last);
    }

    // Inline values can share the lookup key with the label. Never display a changed count or
    // timer. Colours are not digits, and an explicit message key is not a numbered label.
    private static boolean preservesNumbers(String body, String result) {
        Matcher before = NUMBER.matcher(FORMAT.matcher(body).replaceAll(""));
        if (!before.find() || body.trim().startsWith("i18n:")) return true;
        Matcher after = NUMBER.matcher(FORMAT.matcher(result).replaceAll(""));
        do {
            if (!after.find() || !before.group().equals(after.group())) return false;
        } while (before.find());
        return !after.find();
    }

    private static boolean letters(String text, int from, int to) {
        for (int i = from; i < to; i++) {
            if (Character.isLetter(text.charAt(i))) return !VALUE_CELL.matcher(text).region(from, to).matches();
        }
        return false;
    }

    private static boolean valid(String result) {
        if (result == null || result.endsWith("§") || FORMAT.matcher(result).replaceAll("").trim().isEmpty()) return false;
        for (int i = 0; i < result.length(); i++) {
            char c = result.charAt(i);
            if (Character.isISOControl(c)) return false;
            if (Character.isHighSurrogate(c)) {
                if (++i == result.length() || !Character.isLowSurrogate(result.charAt(i))) return false;
            } else if (Character.isLowSurrogate(c)) return false;
        }
        return true;
    }

    /** Restore unambiguous gaps. Reject missing colours/bars/columns rather than guessing their position. */
    private static String restoreFrame(String body, String result) {
        Matcher old = FRAME.matcher(body);
        if (!old.find()) return result;
        boolean collapsed = body.contains("  ") && !result.contains("  ");
        Matcher now = (collapsed ? FLAT_FRAME : FRAME).matcher(result);
        StringBuilder out = new StringBuilder();
        int a = 0, b = 0;
        do {
            if (!now.find()) return null;
            String before = body.substring(a, old.start()), after = result.substring(b, now.start());
            if (letters(before, 0, before.length())) {
                if (after.trim().isEmpty() || !preservesNumbers(before, after)) return null;
            } else if (!before.equals(after)) return null;
            out.append(after);
            String token = old.group();
            if (!token.equals(now.group()) && !(token.startsWith(" ") && now.group().startsWith(" "))) return null;
            out.append(token);
            a = old.end();
            b = now.end();
        } while (old.find());
        if (now.find() || result.substring(b).trim().isEmpty() || !preservesNumbers(body.substring(a), result.substring(b))) return null;
        return out.append(result, b, result.length()).toString();
    }

    /**
     * Only canonicalise adjacent, understood codes before visible text, and only after overflow.
     * A colour/reset supersedes earlier styles in that run. Never touch a trailing ID, an unknown
     * or incomplete RGB sequence, or a run spanning the two original fields.
     */
    private static String simplify(String text) {
        if (text == null || text.length() < 5) return text;
        Matcher codes = CODE_RUN.matcher(text);
        StringBuilder out = null;
        int copied = 0;
        while (codes.find()) {
            int start = codes.start(), end = codes.end();
            if (end == text.length()) break;
            if (end - start < 4) continue;
            char marker = text.charAt(start);
            if (marker == '&' && start > 0 && Character.isLetterOrDigit(text.codePointBefore(start))) continue;
            StringBuilder run = new StringBuilder();
            int styles = 0;
            boolean safe = true;
            for (int i = start; i < end; i += 2) {
                if (text.charAt(i) != marker || i + 1 >= end) {
                    safe = false;
                    break;
                }
                char code = Character.toLowerCase(text.charAt(i + 1));
                if (resets(code, 2)) {
                    styles = 0;
                    run.setLength(0);
                } else {
                    int index = "klmno".indexOf(code);
                    if (index < 0) { // Includes x: leave an entire RGB run untouched.
                        safe = false;
                        break;
                    }
                    if ((styles & (1 << index)) != 0) continue;
                    styles |= 1 << index;
                }
                run.append(text, i, i + 2);
            }
            if (safe && run.length() < end - start) {
                if (out == null) out = new StringBuilder(text.length());
                out.append(text, copied, start).append(run);
                copied = end;
            }
        }
        return out == null ? text : out.append(text, copied, text.length()).toString();
    }

    private boolean fits(String text) { return text == null || text.length() <= fieldLimit; }

    /** Scan legal UTF-16 boundaries. Prefer an existing colour change, then a style continuation. */
    private String[] split(String line) {
        Matcher format = FORMAT.matcher(line);
        int fallback = -1, best = -1;
        String color = "§r", style = color, resume = "";
        for (int i = 0; i <= fieldLimit; ) {
            boolean code = format.region(i, line.length()).lookingAt();
            boolean reset = code && resets(line.charAt(i + 1), format.end() - i);
            if (line.length() - i <= fieldLimit && boundary(line, i)) {
                if (reset) return new String[]{line.substring(0, i), line.substring(i)};
                fallback = i;
                boolean insideGap = line.charAt(i - 1) == ' ' && line.charAt(i) == ' ';
                int room = fieldLimit - (line.length() - i);
                if ((!insideGap || best < 0) && style.length() <= room) {
                    best = i;
                    resume = style;
                } else if (best < 0) {
                    resume = color.length() <= room ? color : "";
                }
            }
            if (code) {
                if (reset) style = color = format.group();
                else if ("klmno".indexOf(Character.toLowerCase(line.charAt(i + 1))) >= 0) style += format.group();
                i = format.end();
            } else i += Character.charCount(line.codePointAt(i));
        }
        // Do not sacrifice a glyph or an original code for an optional style repeat.
        int cut = best >= 0 ? best : fallback;
        return cut < 0 ? null : new String[]{line.substring(0, cut), resume + line.substring(cut)};
    }

    private static boolean resets(char code, int length) {
        // A complete RGB sequence sets a colour. A bare §x can be a unique ID; never repeat it.
        return length == 14 || length == 8 || "0123456789abcdefr".indexOf(Character.toLowerCase(code)) >= 0;
    }

    private static boolean continuation(int cp) {
        int type = Character.getType(cp);
        return cp == 0x200D || type == Character.NON_SPACING_MARK || type == Character.ENCLOSING_MARK
                || type == Character.COMBINING_SPACING_MARK || (cp >= 0x1F3FB && cp <= 0x1F3FF);
    }

    private static boolean boundary(String text, int i) {
        int next = text.codePointAt(i), prev = text.codePointBefore(i);
        if (continuation(next) || prev == 0x200D || prev == '§') return false;
        if (!regional(next)) return true;
        // A cut between two flags is legal, a cut in the middle of either pair is not.
        int count = 0;
        for (int p = i; p > 0 && regional(text.codePointBefore(p)); p -= 2) count++;
        return (count & 1) == 0;
    }

    private static boolean regional(int cp) {
        return cp >= 0x1F1E6 && cp <= 0x1F1FF;
    }

    /** Only spend spare units in a field already containing the original column gap. */
    private static void align(String source, String[] row, int limit) {
        String text = row.length == 1 ? row[0] : join(row[0], row[1]);
        if (text.indexOf('\n') >= 0 || source.indexOf('\n') >= 0) return;
        int seam = row[0] == null ? 0 : row[0].length();
        Matcher old = GAP.matcher(source), now = GAP.matcher(text);
        // A new gap in a translated phrase or a code inserted inside a run makes pairing ambiguous.
        while (old.find()) if (!now.find()) return;
        if (now.find()) return;
        old.reset();
        now.reset();
        int addedPixels = 0;
        int[] inserted = new int[row.length];
        while (old.find() && now.find()) {
            int side = now.start() < seam ? 0 : 1;
            int room = limit - row[side].length();
            if (room <= 0) continue;
            int rendered = pixels(text, now.end());
            int deficit = pixels(source, old.end()) - rendered - addedPixels;
            int space = rendered - pixels(text, now.end() - 1);
            int count = Math.min(room, (deficit + (space - 1) / 2) / space);
            if (count <= 0 || !columnGap(source, old)) continue;
            int insert = now.start() - (side == 0 ? 0 : seam) + inserted[side];
            StringBuilder field = new StringBuilder(row[side]);
            for (int i = 0; i < count; i++) field.insert(insert, ' ');
            row[side] = field.toString();
            inserted[side] += count;
            addedPixels += count * space;
        }
    }

    private static boolean columnGap(String source, Matcher gap) {
        String left = FORMAT.matcher(source.substring(0, gap.start())).replaceAll("").trim();
        String right = FORMAT.matcher(source.substring(gap.end())).replaceAll("").trim();
        if (left.isEmpty() || right.isEmpty()) return false;
        // Empty segments inside a progress bar are part of the bar, not padding for the next column.
        return !BAR.matcher(left).region(left.length() - 1, left.length()).matches() || !BAR.matcher(right).lookingAt();
    }

    // Approximate default-font advances, not wire lengths. Codes are zero-width; bold adds a pixel.
    private static int pixels(String text, int end) {
        Matcher format = FORMAT.matcher(text);
        int width = 0;
        boolean bold = false;
        for (int i = 0; i < end; ) {
            if (format.region(i, end).lookingAt()) {
                char code = Character.toLowerCase(text.charAt(i + 1));
                if (resets(code, format.end() - i)) bold = false;
                else if (code == 'l') bold = true;
                i = format.end();
                continue;
            }
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if (continuation(cp)) continue;
            if ("!.,:;i|'".indexOf(cp) >= 0) width += 2;
            else if ("`l".indexOf(cp) >= 0) width += 3;
            else if (" It[]\"".indexOf(cp) >= 0) width += 4;
            else if ("fk(){}<>".indexOf(cp) >= 0) width += 5;
            else if (cp == '@' || cp == '~') width += 7;
            else width += cp >= 0x2E80 ? 9 : 6;
            if (bold) width++;
        }
        return width;
    }
}
