package cn.comicalpixel.cpi18n.translate;

import net.bai.cpi18n.translate.ChatEcho;
import net.bai.cpi18n.translate.CustomTerms;
import net.bai.cpi18n.translate.ContextTerms;
import java.util.Collections;
import java.util.ArrayList;
import java.util.List;
import java.util.BitSet;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Protect identifiers before language detection, glossary matching, caching and network requests. */
final class TextProtection {
    private static final Pattern COLOR = Pattern.compile("(?i)[§&](?:#[a-f0-9]{6}|[0-9a-fk-orx])");
    private static final String GROUP = "(?:guild|team|party|clan|gang|faction|squad)";
    private static final String GROUP_ZH = "(?:公会|公會|队伍|隊伍|组队|組隊|战队|戰隊|帮派|幫派|家族|阵营|陣營)";
    private static final String NAMED = "(?:" + GROUP + "|pet|island|plot|home|warp|item|sword|pickaxe|shop|mine|kit)";
    private static final String NAMED_ZH = "(?:" + GROUP_ZH + "|宠物|寵物|岛屿|島嶼|地皮|物品|家|商店|矿区|礦區)";
    // Unlike ordinary Player: <ID> fields, these may contain spaces, multiple names, brackets,
    // punctuation and arbitrary player input. Stop at the next visual column, not the first word.
    private static final Pattern NAMED_VALUE = Pattern.compile(
            "(?i)(?:\\b(?:" + GROUP + "(?: (?:tag|leader|owner|members?|master|officers?|prefix))?|"
            + NAMED + " name|nick(?:name)?|display ?name|custom name|new name|channel|friends?)\\h*[:：=]\\h*"
            + "|\\b(?:nick(?:name)?|display ?name|" + NAMED + " (?:name|tag))"
            + " (?:(?:has been |was )?(?:set|changed|renamed) to|is(?: now)?)\\h+"
            + "|\\b(?:" + NAMED + " (?:(?:has been |was )?renamed to|is named)|now known as)\\h+"
            + "|\\b(?:joined|left|created|disbanded|join|invited you to) (?:the |a )?" + GROUP + "\\h+"
            + "|\\b(?:re)?named (?:your |the |this |a )?" + NAMED + "(?: to)?\\h+"
            + "|(?:" + GROUP_ZH + "(?:标签|標籤|成员|成員|会长|會長|队长|隊長)?|"
            + NAMED_ZH + "(?:名(?:称|稱)?)|昵称|暱稱|昵稱|自定义名称|自訂名稱|频道|頻道)"
            + "\\h*(?:[:：=]|(?:已)?(?:更名|改名|修改|更改|设置|設置|改|设|設)?[为為])\\h*"
            + "|(?:加入|创建|創建|退出|离开|離開)了?" + GROUP_ZH + "\\h*"
            + "|" + NAMED_ZH + "(?:已)?(?:重命名|命名|改名|更名)[为為]\\h*)"
            + "([^\\r\\n|│┃•·;；。!！]+)");
    private static final Pattern HAN_SUBJECT = Pattern.compile(
            "^(?!你(?:已|加入|离开|離開)|您(?:已|加入|离开|離開))([\\u3400-\\u9fff]{1,16}?)"
            + "(?=已(?:达到|達到|升至|晋级至|晉級至|转生|轉生)|加入了游戏|加入了遊戲|离开了游戏|離開了遊戲)");
    // Quantified Chinese numerals are slots too. Do not carve 一 out of labels such as 一键出售.
    static final Pattern HAN_COUNT = Pattern.compile(
            "(?<![0-9零〇一二两兩三四五六七八九十百千万萬亿億])([零〇一二两兩三四五六七八九十百千万萬亿億]++)"
            + "(?=个|個|件|枚|把|颗|顆|级|級|秒|分钟|分鐘|小时|小時|天|次|人|点|點)");
    private static final Pattern PARTS = Pattern.compile(
            "\\x00++|(?i:https?://|ftp://|www\\.)[^\\s<>]+|[\\w.+-]+@[\\w.-]+\\.[a-zA-Z]{2,}"
            + "|[\\w-]+(?:\\.[\\w-]+)*\\.(?i:com|net|org|gg|cn|io|xyz|me|dev|mc|us|co|cc)\\b(?:[:/][^\\s]*)?"
            + "|(?:[0-9]{1,3}\\.){3}[0-9]{1,3}(?::[0-9]+)?"
            + "|[0-9a-fA-F]{8}-(?:[0-9a-fA-F]{4}-){3}[0-9a-fA-F]{12}"
            + "|(?<=矿区|礦區|晋级至|晉級至|已从|已從|等级|等級)[A-Z](?![a-zA-Z0-9_])"
            + "|%[^%\\s]{1,96}%|%(?:\\d+\\$)?[-+,#]*\\d*(?:\\.\\d+)?[a-zA-Z](?![a-zA-Z])"
            + "|\\$?\\{[^{}\\r\\n]{1,96}\\}|<[^<>\\s]{1,96}>|" + ChatEcho.COMMAND_INPUT
            + "|(?<![a-zA-Z0-9_])/[\\p{L}_][\\p{L}\\p{N}_:.-]*|[@~～][.*]?[\\p{L}\\p{N}_-]+"
            // Dynamic values can still occur in a configured phrase (e.g. Pit 2).
            + "|(?<value>(?<![a-zA-Z0-9_])[-+]?[$€£¥￥]?[0-9]+(?:[.,:/-][0-9]+)*(?:[%％]|[kKmMbBsShHdD万萬亿億])?(?![a-zA-Z0-9_])"
            + "|[ \\t\\u3000]{2,}|[█▉▊▋▌▍▎▏░▒▓■□▮▯▬━▰▱|│┃]{2,})"
            + "|[a-z0-9_]+:(?![0-9]+(?![a-z0-9_./-]))[a-z0-9_./-]+|[a-z0-9_]+(?:\\.[a-z0-9_-]+)+"
            + "|(?<word>[a-zA-Z0-9_]+)|(?<han>[\\u3400-\\u9fff]+)");
    private static final Pattern FIELD = Pattern.compile(
            "(?i)(?:\\b(?:player(?: (?:name|id))?|user(?: ?name)?|ign|nick(?:name)?|display ?name|sender|recipient|"
            + "killer|victim|winner|owner|target|leader|member|inviter|channel|" + GROUP + ")\\b|"
            + "玩家(?:名|ID)?|昵称|暱稱|昵稱|頻道|频道|用户名|用戶名|拥有者|擁有者|队长|隊長|会长|會長|" + GROUP_ZH + ")\\s*[:：=]\\s*$");
    private static final Pattern NAME_AFTER = Pattern.compile(
            "(?i)(?:\\b(?:username|ign|killer|winner|owner|target|to player|killed by|slain by|killed|defeated|"
            + "eliminated by|eliminated|welcome(?: back)?|nick(?:name)? (?:is(?: now)?|set to|changed to)|known as|"
            + "invited|promoted|demoted|kicked|muted|banned|paid|(?:friend|party|guild|team) (?:request|invite) from)\\b"
            + "|/(?:[a-z0-9_.-]+:)?(?:msg|tell|w|pay|tp|tpa|ban|kick|mute|invite|friend add|party invite|guild invite)\\b|"
            + "玩家(?:名|ID)?|击杀者|击杀了|击败了|击败者|姓名|用户名|拥有者|所有者|目标|欢迎|歡迎|擊殺者|擊殺了|擊敗了|擁有者|目標|"
            + "(?:昵称|暱稱|昵稱)(?:已)?(?:改为|改為|设为|設為|为|為))[,：:，! ]*$");
    private static final Pattern RANK = Pattern.compile("(?:\\[[^\\]\\r\\n]{1,24}\\]|【[^】\\r\\n]{1,24}】)\\s*$");
    private static final String ITEM_NOUN = "(?:(?:sword|pickaxe|axe|shovel|hoe|helmet|chestplate|ingot|ore|block|bow|kit|"
            + "upgrade|apple|nugget|tool|generator|pick|spear|shard|key)s?|leggings|boots|armor|armour|shop|price|cost|balance)";
    private static final Pattern ITEM_AFTER = Pattern.compile("(?i)^\\s+(?:" + ITEM_NOUN + "\\b|[x×] *[0-9]+\\b)");
    private static final Pattern ITEM_PAIR = Pattern.compile("(?i)\\b(?:diamond|gold|golden|iron|stone|wood|wooden|netherite|"
            + "emerald|copper|lapis|redstone|coal|leather|chainmail|enchanted|wheat|silver|obsidian)\\s+" + ITEM_NOUN + "\\b");
    private static final Pattern ITEM_PAIR_END = Pattern.compile(ITEM_PAIR.pattern() + "$");
    private static final Pattern UI_PAIR = Pattern.compile("(?i)\\b(?:sell all|(?:private|public|prestige) mine|"
            + "(?:mine|prestige) (?:level|menu|reset|cost)|rank up)\\b");
    private static final Pattern ITEM_BEFORE = Pattern.compile(
            "(?i)(?:\\b(?:purchase[ds]?|buy|buying|bought|sell|selling|sold|costs?|price|items?|rewards?|materials?|received?|"
            + "obtained|earned|picked up|mined|balance|shop|block of|stack of)\\b[\\s:：]+|(?:购买|出售|获得|物品|奖励|商店|購買|獲得|獎勵)[:： ]*)"
            + "(?:(?:an?|the|[x×]? *[0-9][0-9,.]*[x×]?) +)?$");
    // Whole UI labels can collide with both an account and the past tense of a combat verb.
    private static final Pattern UI_LABEL = Pattern.compile("(?i)^(?:team eliminated|bed destroyed|player list|players online|"
            + "time left|blocks mined|payment received)(?:[!！.:：]|\\s)*$");
    private static final Pattern QUANTITY = Pattern.compile("(?i)(?:^|\\s)(?:[0-9]+ *[x×]|[x×] *[0-9]+) +$");
    private static final Pattern LABEL_VALUE = Pattern.compile("^\\s*[:：]\\s*(?:[-+$€£¥￥0-9]|%|\\{)");
    private static final Pattern GREETING = Pattern.compile("(?i)(?:\\bwelcome(?: back)?\\b|欢迎|歡迎)[,:：，! ]*$");
    private static final Pattern CLICK_ACTION = Pattern.compile("(?i)\\bclick to $");
    private static final Pattern NAME_BEFORE = Pattern.compile(
            "(?i)^(?:\\s+(?:(?:joined|left) the (?:game|server|lobby)|was (?:killed|slain|eliminated) by|has (?:joined|left)|"
            + "(?:joined|left) (?:the |your |a )?" + GROUP + "|is (?:now )?(?:offline|online)|killed|defeated|slayed|died|"
            + "whispers to you|sent you|invited)\\b|\\s*(?:加入了|离开了|離開了|击杀了|击败了|擊殺了|擊敗了|被击杀|邀请你|邀請你))");
    // Require a verb with an object. "Blocks Mined" and "Payment Received:" are labels, not accounts.
    private static final Pattern GAME_SUBJECT = Pattern.compile(
            "(?i)^(?:(?: (?:has )?|['’]s )(?:(?:just|successfully|already) )?"
            + "(?:ranked up\\b|(?:joined|left) (?:the |your |a )?(?:game|server|lobby|" + GROUP + ")\\b"
            + "|(?:reached|prestiged|earned|mined|received|sold|bought|paid|purchased|obtained|picked up|eliminated|"
            + "invited|killed|defeated) +(?=[^\\s:：!?！？，,。.]))"
            + "| *(?:已达到|已達到|已升至|已晋级至|已晉級至|已转生|已轉生))");
    // Only in an item announcement is the x in 3x / x3 a multiplier. X3 can itself be a player ID.
    private static final Pattern STACK = Pattern.compile("(?i)(?:[0-9]+x|x[0-9]+)");
    private static final Pattern STACK_BEFORE = Pattern.compile(
            "(?i)\\b(?:received|obtained|bought|purchased|sold|picked up)(?: [a-z]+){0,5} $");
    private static final Pattern CLOCK_BEFORE = Pattern.compile(
            "(?i)\\b(?:in|time left|time remaining|remaining time|countdown|cooldown)[:：]? (?:[0-9]+[hmsd] )?$");
    private static final Pattern CLOCK = Pattern.compile("(?i)([0-9]+(?:\\.[0-9]+)?)(?:s|secs?|m|mins?|h|hrs?|d)");
    private static final Pattern MARKER = Pattern.compile("\\{#(\\d+)\\}");
    final String text;
    private final List<String> values;
    private final List<String> termSources;
    final boolean hasTerms;
    private final BitSet glossaryValues;

    private TextProtection(String text, List<String> values, boolean hasTerms) {
        this(text, values, hasTerms, null, null);
    }

    private TextProtection(String text, List<String> values, boolean hasTerms, BitSet glossaryValues, List<String> termSources) {
        this.text = text;
        this.values = values;
        this.hasTerms = hasTerms;
        this.glossaryValues = glossaryValues;
        this.termSources = termSources;
    }

    // Single-word glossary labels are frequent inventory/scoreboard hits; no markup or identity context to scan.
    static TextProtection literal(String text) {
        return new TextProtection(text, null, false);
    }

    static TextProtection term(String value) {
        return new TextProtection("{#0}", Collections.singletonList(value), true);
    }

    /** A direct provider call must not expose a raw name field, even without the service's mask. */
    static boolean unmaskedField(String raw) {
        String plain = ChatEcho.plain(raw);
        Matcher named = NAMED_VALUE.matcher(plain);
        while (named.find()) {
            if (!MARKER.matcher(named.group(1).trim()).matches()) return true;
        }
        Matcher token = PARTS.matcher(plain);
        while (token.find()) {
            if (token.group("word") == null && token.group("han") == null) continue;
            int start = beforeRank(plain, token.start());
            if (start > 0 && FIELD.matcher(plain).region(Math.max(0, start - 48), start).find()) return true;
        }
        return false;
    }

    static TextProtection prepare(String raw, PlayerNames players, DictionaryTranslator dictionary) {
        return prepare(raw, players, dictionary, null);
    }

    static TextProtection prepare(String raw, PlayerNames players, DictionaryTranslator dictionary, String target) {
        return prepare(raw, players, dictionary, target, null, null);
    }

    /** Plain offsets point back to the original UTF-16 string, including intra-word colour changes. */
    private static final class Plain {
        final String text;
        final int[] offsets;

        Plain(String raw) {
            Matcher colors = raw.indexOf('§') < 0 && raw.indexOf('&') < 0 ? null : COLOR.matcher(raw);
            if (colors == null || !colors.find()) {
                text = raw;
                offsets = null;
                return;
            }
            offsets = new int[raw.length()];
            StringBuilder stripped = new StringBuilder(raw.length());
            int pos = 0;
            do {
                while (pos < colors.start()) {
                    offsets[stripped.length()] = pos;
                    stripped.append(raw.charAt(pos++));
                }
                pos = colors.end();
            } while (colors.find());
            while (pos < raw.length()) {
                offsets[stripped.length()] = pos;
                stripped.append(raw.charAt(pos++));
            }
            text = stripped.toString();
        }

        int offset(int index) { return offsets == null ? index : offsets[index]; }

        // Only the scanner sees NUL runs. UTF-16 offsets and the original (possibly styled)
        // value are unchanged; both the glossary veto and split-node walk use the same spans.
        Matcher tokens() {
            StringBuilder scan = hide(null, NAMED_VALUE.matcher(text));
            if (TextComponents.containsHan(text)) {
                scan = hide(scan, HAN_SUBJECT.matcher(text));
                scan = hide(scan, HAN_COUNT.matcher(text));
            }
            return PARTS.matcher(scan == null ? text : scan);
        }

        private StringBuilder hide(StringBuilder scan, Matcher fields) {
            while (fields.find()) {
                if (scan == null) scan = new StringBuilder(text);
                int end = fields.end(1);
                while (end > fields.start(1) && Character.isWhitespace(text.charAt(end - 1))) end--;
                for (int i = fields.start(1); i < end; i++) scan.setCharAt(i, '\0');
            }
            return scan;
        }
    }

    static TextProtection prepare(String raw, PlayerNames players, DictionaryTranslator dictionary, String target,
                                  ContextTerms scenes, String context) {
        Plain source = new Plain(raw);
        String plain = source.text;
        if (plain.trim().startsWith("/") || ChatEcho.isPrivateMessage(plain) || ChatEcho.isChannelMessage(plain)
                || players.contains(plain.trim())) {
            return new TextProtection("{#0}", Collections.singletonList(raw), false);
        }
        List<CustomTerms.Match> terms = dictionary == null ? Collections.emptyList()
                : dictionary.customTerms().find(plain, target);
        if (scenes != null && scenes.has(context, target)) terms = scenes.resolve(plain, context, target, terms);
        Matcher match = source.tokens();
        // Operator terms override fuzzy ID heuristics, never an actual account, URL, command or placeholder.
        if (!terms.isEmpty()) {
            BitSet reserved = new BitSet();
            int candidate = 0;
            while (match.find()) {
                while (candidate < terms.size() && terms.get(candidate).end <= match.start()) candidate++;
                if (candidate == terms.size()) break;
                CustomTerms.Match term = terms.get(candidate);
                if (term.start >= match.end()) continue;
                String word = match.group("word");
                if (match.group("value") != null) {
                    // A literal "Pit 2" is valid, but must not eat part of "Pit 2.5" or "Pit 2万".
                    if (term.start > match.start() || term.end < match.end()) reserved.set(match.start(), match.end());
                    continue;
                }
                if (match.group("han") != null && !hanName(plain, match, players)) continue;
                if (word == null || isAccount(plain, match.start(), match.end(), word, players)) {
                    reserved.set(match.start(), match.end());
                } else if (isNameInContext(plain, match.start(), match.end(), word)) {
                    // "Welcome Cloud Plaza" can refer to a configured phrase. Never override a known
                    // account or explicit ID field, or treat a lone word after Welcome as a phrase.
                    boolean greetedPhrase = term.start == match.start() && term.end > match.end()
                            && Character.isWhitespace(plain.charAt(match.end()))
                            && GREETING.matcher(plain).region(Math.max(0, term.start - 30), term.start).find();
                    if (!greetedPhrase) reserved.set(match.start(), match.end());
                }
            }
            terms.removeIf(term -> {
                int first = reserved.nextSetBit(term.start);
                return first >= 0 && first < term.end;
            });
            match.reset();
        }
        List<String> values = null;
        BitSet glossary = terms.isEmpty() ? null : new BitSet();
        List<String> termSources = terms.isEmpty() ? null : new ArrayList<>();
        StringBuilder out = null;
        int last = 0, index = 0;
        boolean token = match.find();
        while (token || index < terms.size()) {
            CustomTerms.Match term = index < terms.size() ? terms.get(index) : null;
            int from, to;
            String replacement = null;
            if (term != null && (!token || term.start <= match.start())) {
                from = term.start;
                to = term.end;
                replacement = term.value;
                index++;
                while (token && match.start() < to) token = match.find();
            } else {
                from = match.start();
                to = match.end();
                String word = match.group("word");
                boolean ordinaryHan = match.group("han") != null && !hanName(plain, match, players);
                token = match.find();
                if (ordinaryHan) continue;
                if (word != null && !protectWord(plain, from, to, word, players, dictionary)) continue;
                // Keep the unit in the template key, not inside a cached number. Slice by plain-text
                // offsets so a colour change between the digits and the unit stays in the original text.
                if (word != null && STACK.matcher(word).matches()
                        && STACK_BEFORE.matcher(plain).region(Math.max(0, from - 64), from).find()) {
                    if (Character.isDigit(word.charAt(0))) to--;
                    else from++;
                } else if (to - from >= 2 && Character.isDigit(plain.charAt(from)) && Character.isLetter(plain.charAt(to - 1))
                        && CLOCK_BEFORE.matcher(plain).region(Math.max(0, from - 40), from).find()) {
                    Matcher clock = CLOCK.matcher(plain).region(from, to);
                    if (clock.matches()) to = clock.end(1);
                }
            }
            if (values == null) {
                values = new ArrayList<>();
                out = new StringBuilder(raw.length());
            }
            int start = source.offset(from);
            int end = source.offset(to - 1) + 1;
            if (start < last) continue;
            out.append(raw, last, start).append("{#").append(values.size()).append('}');
            if (replacement != null && (itemContext(plain, from, to)
                    || CLICK_ACTION.matcher(plain).region(Math.max(0, from - 12), from).find())) glossary.set(values.size());
            // A translate:false rule protects the actual source, including colours inside a word.
            String original = raw.substring(start, end);
            if (termSources != null) termSources.add(replacement == null ? null : original);
            values.add(replacement == null || replacement.equals(plain.substring(from, to)) ? original : replacement);
            last = end;
        }
        return new TextProtection(out == null ? raw : out.append(raw, last, raw.length()).toString(),
                values, glossary != null, glossary, termSources);
    }

    private static boolean protectWord(String text, int start, int end, String word,
                                       PlayerNames players, DictionaryTranslator dictionary) {
        if (isAccount(text, start, end, word, players) || (dictionary != null && dictionary.isProtectedText(word))) return true;
        boolean lower = false, camelCase = false;
        for (int i = 0; i < word.length(); i++) {
            char c = word.charAt(i);
            if (c == '_' || Character.isDigit(c)) return true;
            if (Character.isLowerCase(c)) lower = true;
            else if (lower) camelCase = true;
        }
        if (word.length() > 16) return false;
        boolean term = dictionary != null && dictionary.isGlossaryWord(word);
        if (!term && (camelCase || (!lower && word.length() >= 2))) return true;
        // Sentence/title capitalization alone does not make every unknown noun a user name.
        if (!term && Character.isUpperCase(word.charAt(0)) && start == 0 && end == text.length()) return true;
        return isNameInContext(text, start, end, word);
    }

    // A player named Diamond must not prevent "Diamond Sword" from matching the item glossary.
    private static boolean isAccount(String text, int start, int end, String word, PlayerNames players) {
        if (!players.contains(word)) return false;
        if (isNameInContext(text, start, end, word)) return true;
        if (itemContext(text, start, end) || UI_LABEL.matcher(text).matches()) return false;
        return end == text.length() || !LABEL_VALUE.matcher(text).region(end, text.length()).lookingAt();
    }

    // Do not guess individual words inside continuous Chinese prose. Recognize only an entire isolated
    // nickname (including reverse translation), or the value of an explicit player/channel field.
    private static boolean hanName(String text, Matcher match, PlayerNames players) {
        if (match.end() - match.start() > 16) return false;
        int prefix = beforeRank(text, match.start());
        if (prefix > 0 && FIELD.matcher(text).region(Math.max(0, prefix - 48), prefix).find()) return true;
        return players != null && players.contains(match.group()) && !itemContext(text, match.start(), match.end());
    }

    private static boolean itemContext(String text, int start, int end) {
        int left = Math.max(0, start - 48);
        return (start > 0 && (ITEM_BEFORE.matcher(text).region(left, start).find()
                || QUANTITY.matcher(text).region(left, start).find()
                || ITEM_PAIR_END.matcher(text).region(left, end).find()))
                || (end < text.length() && ITEM_AFTER.matcher(text).region(end, text.length()).lookingAt());
    }

    private static int beforeRank(String text, int start) {
        while (start > 0 && " [【(（".indexOf(text.charAt(start - 1)) >= 0) start--;
        while (start > 0 && "]】".indexOf(text.charAt(start - 1)) >= 0) {
            Matcher tag = RANK.matcher(text).region(Math.max(0, start - 28), start);
            if (!tag.find()) break;
            start = tag.start();
            while (start > 0 && text.charAt(start - 1) == ' ') start--;
        }
        return start;
    }

    private static boolean isNameInContext(String text, int start, int end, String word) {
        int prefix = beforeRank(text, start);
        int left = Math.max(0, prefix - 48);
        if (prefix > 0 && FIELD.matcher(text).region(left, prefix).find()) return true;
        // A modifier following the subject is not itself the subject of "joined", "invited", etc.
        // Explicit ID fields above and confirmed accounts in isAccount still take precedence.
        if ("successfully".equalsIgnoreCase(word) || "just".equalsIgnoreCase(word) || "already".equalsIgnoreCase(word)) {
            return prefix > 0 && NAME_AFTER.matcher(text).region(left, prefix).find();
        }
        // Bare glossary clauses ("has joined the game", "was killed by") have no leading player.
        if ("you".equalsIgnoreCase(word) || "to".equalsIgnoreCase(word) || "back".equalsIgnoreCase(word)
                || "the".equalsIgnoreCase(word) || "by".equalsIgnoreCase(word) || "player".equalsIgnoreCase(word)
                || "was".equalsIgnoreCase(word) || "were".equalsIgnoreCase(word) || "been".equalsIgnoreCase(word)
                || "have".equalsIgnoreCase(word) || "has".equalsIgnoreCase(word)) return false;
        // Offline names that happen to be ordinary words (e.g. Diamond) need context, not a global blacklist.
        if (word.length() <= 16 && prefix == 0
                && GAME_SUBJECT.matcher(text).region(end, text.length()).lookingAt()) return true;
        if ("server".equalsIgnoreCase(word) && start == 0 && text.regionMatches(true, end, " is ", 0, 4)) return false;
        if (end < text.length() && NAME_BEFORE.matcher(text).region(end, text.length()).lookingAt()) return true;
        return prefix > 0 && NAME_AFTER.matcher(text).region(left, prefix).find();
    }

    /**
     * Walk the same visible spans that were used to identify a name. Split identifiers never reach a
     * per-node provider. Only a local lookup may interpret a word split by a colour boundary.
     */
    static List<String> translateParts(List<String> parts, BitSet fixed, BitSet interactions,
                                       Function<String,String> translate, BiFunction<String,Boolean,String> local) {
        StyledLine out = new StyledLine(parts);
        Plain source = new Plain(out.raw);
        String line = source.text;
        Matcher match = source.tokens();
        while (match.find()) {
            int start = match.start(), end = match.end();
            int from = source.offset(start), to = source.offset(end - 1) + 1;
            if (from < out.position) continue;
            // Explicit language keys belong to LanguageManager, not the namespaced-ID rule.
            if (line.startsWith("i18n:", start) && out.boundaries.nextSetBit(from + 1) >= to) continue;
            if (match.group("han") != null && !hanName(line, match, null)) continue;
            boolean split = out.boundaries.nextSetBit(from + 1) < to;
            String word = match.group("word");
            boolean identity = word != null && isNameInContext(line, start, end, word);
            boolean item = word != null && !identity && itemContext(line, start, end);
            // Look up a split compound as one local item (Gold Ingot, Diamond Sword), not isolated
            // guesses. Even a partially linked noun stays attached to its original interaction.
            if (local != null && word != null && !identity && !out.overlaps(fixed, from, to)) {
                Matcher pair = (item ? ITEM_PAIR : UI_PAIR).matcher(line).region(start, line.length());
                if (pair.lookingAt()) {
                    int pairEnd = source.offset(pair.end() - 1) + 1;
                    if ((item || out.boundaries.nextSetBit(from + 1) < pairEnd)
                            && pairEnd - from == pair.group().length() && !out.overlaps(interactions, from, pairEnd)) {
                        String translated = local.apply(pair.group(), false);
                        if (translated != null && !translated.isEmpty() && !translated.equals(pair.group())) {
                            out.literals(from, fixed, translate);
                            out.write(pairEnd, translated);
                            continue;
                        }
                    }
                }
            }
            if (!split && !identity && !item && (word != null || match.group("value") != null)) continue;
            String original = out.raw.substring(from, to), value = original;
            if (local != null && word != null && !identity && (item || split) && word.equals(original)
                    && !out.overlaps(fixed, from, to) && !(split && out.overlaps(interactions, from, to))) {
                String translated = local.apply(word, item);
                if (translated != null && !translated.isEmpty()) value = translated;
            }
            if (item && !split && value.equals(original)) continue; // normal dictionary/phrase fallback
            out.literals(from, fixed, translate);
            out.write(to, value);
        }
        out.literals(out.raw.length(), fixed, translate);
        return out.result;
    }

    /** Keep values in their source nodes. A reordered template cannot preserve styled/clickable ranges. */
    List<String> splitTemplate(String translated, List<String> parts) {
        if (translated == null && hasTerms && "{#0}".equals(text)) translated = text;
        if (translated == null) return null;
        StyledLine out = new StyledLine(parts);
        int from = 0, to = 0, count = values == null ? 0 : values.size();
        for (int i = 0; i <= count; i++) {
            String marker = "{#" + i + "}";
            int a = i == count ? text.length() : text.indexOf(marker, from);
            int b = i == count ? translated.length() : translated.indexOf(marker, to);
            if (a < 0 || b < 0 || (a == from && b != to)) return null;
            if (a > from) {
                if (!out.raw.regionMatches(out.position, text, from, a - from)) return null;
                String literal = translated.substring(to, b);
                if (MARKER.matcher(literal).find()) return null;
                // A legacy colour sequence cannot be redistributed across JSON style boundaries.
                if (out.boundaries.nextSetBit(out.position + 1) < out.position + a - from
                        && (COLOR.matcher(literal).find() || COLOR.matcher(text).region(from, a).find())) return null;
                out.write(out.position + a - from, literal);
            }
            if (i == count) return out.position == out.raw.length() ? out.result : null;
            String value = values.get(i);
            String source = termSources == null ? null : termSources.get(i);
            if (source == null) source = value;
            if (!out.raw.startsWith(source, out.position)) return null;
            out.write(out.position + source.length(), value);
            from = a + marker.length();
            to = b + marker.length();
        }
        return null;
    }

    /** Source positions never move, even when the target is shorter. Empty nodes retain their styles. */
    private static final class StyledLine {
        final String raw;
        final int[] ends;
        final BitSet boundaries = new BitSet();
        final List<String> result;
        private int index, position;

        StyledLine(List<String> parts) {
            raw = String.join("", parts);
            result = new ArrayList<>(Collections.nCopies(parts.size(), ""));
            ends = new int[parts.size()];
            int end = 0;
            for (int i = 0; i < parts.size(); i++) {
                end += parts.get(i).length();
                ends[i] = end;
                boundaries.set(end);
            }
        }

        boolean overlaps(BitSet nodes, int start, int end) {
            for (int i = nodes.nextSetBit(index); i >= 0; i = nodes.nextSetBit(i + 1)) {
                if (i > 0 && ends[i - 1] >= end) break;
                if (ends[i] > start) return true;
            }
            return false;
        }

        void literals(int end, BitSet fixed, Function<String,String> translate) {
            while (position < end) {
                while (ends[index] <= position) index++;
                int next = Math.min(end, ends[index]);
                String literal = raw.substring(position, next);
                write(next, fixed.get(index) ? literal : translate.apply(literal));
            }
        }

        void write(int end, String value) {
            int start = position, offset = 0;
            boolean unchanged = value.length() == end - start && raw.startsWith(value, start);
            while (position < end) {
                while (ends[index] <= position) index++;
                position = Math.min(end, ends[index]);
                int cut = value.length();
                if (position < end) {
                    if (unchanged) cut = position - start;
                    else {
                        int points = value.codePointCount(0, value.length());
                        cut = value.offsetByCodePoints(0, Math.round((float) points * (position - start) / (end - start)));
                        if (cut > 0 && cut < value.length() && value.charAt(cut - 1) == '§') cut++;
                        cut = Math.max(offset, cut);
                    }
                }
                result.set(index, result.get(index) + value.substring(offset, cut));
                offset = cut;
            }
        }
    }

    private static boolean han(char c) { return c >= '\u3400' && c <= '\u9fff'; }

    String restore(String result, String original) {
        if (result == null || (!hasTerms && result.equals(text))) return original;
        if (values == null) return result;
        Matcher marker = MARKER.matcher(result);
        StringBuilder restored = new StringBuilder();
        boolean[] seen = new boolean[values.size()];
        int last = 0, count = 0;
        boolean previousTerm = false;
        while (marker.find()) {
            if (marker.group(1).length() > 8) return original;
            int index = Integer.parseInt(marker.group(1));
            if (index >= seen.length || seen[index]) return original;
            seen[index] = true;
            count++;
            String value = values.get(index);
            int left = marker.start(), right = marker.end();
            // Adjacent Han glossary hits can be the entire line, bypassing the dictionary's
            // English assembler. Separate words, never split a variable or an account.
            boolean term = termSources != null && termSources.get(index) != null;
            if (term && previousTerm && left == last && restored.length() > 0 && !value.isEmpty()
                    && latin(restored.charAt(restored.length() - 1)) && latin(value.charAt(0))) restored.append(' ');
            previousTerm = term;
            // Drop an English word separator only for a translated item name or purchase phrase.
            // Preserve account boundaries, punctuation, numerical columns and explicit padding.
            if (glossaryValues != null && glossaryValues.get(index) && !value.isEmpty()) {
                if (left - last >= 2 && result.charAt(left - 1) == ' ' && han(result.charAt(left - 2)) && han(value.charAt(0))) left--;
                if (right + 1 < result.length() && result.charAt(right) == ' ' && han(result.charAt(right + 1)) && han(value.charAt(value.length() - 1))) right++;
            }
            restored.append(result, last, left).append(value);
            last = right;
        }
        return count == seen.length ? restored.append(result, last, result.length()).toString() : original;
    }

    private static boolean latin(char c) {
        return c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z';
    }
}
