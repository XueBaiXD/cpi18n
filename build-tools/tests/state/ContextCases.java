package net.bai.cpi18n;

import net.bai.cpi18n.translate.ContextTerms;
import net.bai.cpi18n.translate.CustomTerms;
import net.bai.cpi18n.translate.CustomTerms.Match;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** In-memory configuration and plain-text spans only; no plugin or server required. */
public final class ContextCases {
    private static final String ZH = "zh_cn";

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static void span(Match match, int start, int end, String value) {
        check(match.start == start && match.end == end && value.equals(match.value),
                "expected [" + start + "," + end + ") " + value + ", got [" + match.start + "," + match.end + ") " + match.value);
    }

    private static Match one(ContextTerms terms, String text, String context, String locale) {
        List<Match> hits = terms.find(text, context, locale, Collections.emptyList());
        check(hits.size() == 1, context + "/" + locale + ": " + text + " -> " + hits.size());
        return hits.get(0);
    }

    public static void main(String[] args) {
        YamlConfiguration config = new YamlConfiguration();
        try {
            config.loadFromString("translation:\n"
                    + "  context-terms:\n"
                    + "    scoreboard:\n"
                    + "      Rank: '矿区等级'\n"
                    + "      zh_cn:\n"
                    + "        Rank Up: {text: 晋级, match: phrase}\n"
                    + "    chat:\n"
                    + "      zh_cn:\n"
                    + "        Rank: 段位\n"
                    + "        Party Invite: {text: 组队邀请, match: exact}\n"
                    + "        'P[it]+': 字面量\n"
                    + "      zh_tw: {Rank: 階級}\n"
                    + "      en_us: {等级: Rank}\n"
                    + "    inventory:\n"
                    + "      zh_cn: {Rank: 品级, Cost: 售价}\n"
                    + "    item-name:\n"
                    + "      zh_cn: {Rank: 装备等级}\n"
                    + "    window:\n"
                    + "      zh_cn: {Rank: {text: 等级菜单, match: exact}}\n"
                    + "    title:\n"
                    + "      zh_cn:\n"
                    + "        Gold: 金\n"
                    + "        Gold Mine: 金矿\n"
                    + "        Mine XP: {text: 挖矿经验, priority: 10}\n"
                    + "    subtitle:\n"
                    + "      zh_cn: {Gold: {text: 忽略, translate: false}}\n"
                    + "    actionbar: {Rank: 当前等级}\n"
                    + "    tab: {Rank: 头衔}\n"
                    + "    entity:\n"
                    + "      zh_cn:\n"
                    + "        The Pit: {translate: false}\n"
                    + "    invalid:\n"
                    + "      zh_cn:\n"
                    + "        Empty: '  '\n"
                    + "        Missing: {priority: 1}\n"
                    + "        Pattern: {text: 跳过, match: regex}\n");
        } catch (InvalidConfigurationException ex) {
            throw new AssertionError(ex);
        }
        ContextTerms terms = new ContextTerms(config);
        config.set("translation.context-terms.scoreboard.Rank", "已修改");
        check(terms.has("scoreboard", ZH) && !terms.has("scoreboard", "zh_tw"), "shorthand leaked to another locale");
        check(!terms.has("invalid", ZH) && !terms.has(null, ZH) && !terms.has("chat", null), "empty index");
        span(one(terms, "rAnK: 2", "SCOREBOARD", "zh-CN"), 0, 4, "矿区等级");
        span(one(terms, "Rank", "chat", ZH), 0, 4, "段位");
        span(one(terms, "Rank", "chat", "zh_tw"), 0, 4, "階級");
        span(one(terms, "当前等级：2", "chat", "en_us"), 2, 4, "Rank");
        span(one(terms, "Rank", "tab", ZH), 0, 4, "头衔");
        span(one(terms, "Rank", "actionbar", ZH), 0, 4, "当前等级");

        String words = "SuperRank Rank2 _Rank Rank_id Ranked 7Rank [Rank]";
        int last = words.lastIndexOf("Rank");
        span(one(terms, words, "chat", ZH), last, last + 4, "段位");
        span(one(terms, "Pitt P[it]+", "chat", ZH), 5, 11, "字面量");
        span(one(terms, "\tPaRtY   invite  ", "chat", ZH), 1, 15, "组队邀请");
        check(terms.find("Party Invite!", "chat", ZH, null).isEmpty(), "exact matched part of a line");

        for (String scene : Arrays.asList("inventory", "window", "item-name", "item-lore")) {
            check(terms.has(scene, ZH) && !terms.has(scene, "en_us"), "inventory target: " + scene);
            span(one(terms, "Cost", scene, ZH), 0, 4, "售价");
        }
        span(one(terms, "Rank", "window", ZH), 0, 4, "等级菜单");
        span(one(terms, "Rank: 2", "window", ZH), 0, 4, "品级");
        span(one(terms, "Rank", "item-lore", ZH), 0, 4, "品级");
        List<Match> item = terms.find("Rank Cost", "item-name", ZH, null);
        check(item.size() == 2, "child and inherited rules must coexist");
        span(item.get(0), 0, 4, "装备等级");
        span(item.get(1), 5, 9, "售价");
        check(terms.find("Cost", "chat", ZH, null).isEmpty(), "inventory leaked into chat");

        span(one(terms, "Gold Mine", "title", ZH), 0, 9, "金矿");
        List<Match> priority = terms.find("Gold Mine XP", "title", ZH, null);
        check(priority.size() == 2, "late high-priority overlap");
        span(priority.get(0), 0, 4, "金");
        span(priority.get(1), 5, 12, "挖矿经验");
        span(one(terms, "GOLD", "subtitle", ZH), 0, 4, "GOLD");
        fallbackCases(terms);
        prisonUi();
        bilingual();
    }

    private static void prisonUi() {
        YamlConfiguration config = new YamlConfiguration();
        config.set("translation.server-profile", "prison");
        config.set("translation.context-terms.item-lore.Prestige.text", "重生");
        config.set("translation.context-terms.inventory.zh_cn.Mine.translate", false);
        ContextTerms terms = new ContextTerms(config);
        CustomTerms custom = new CustomTerms(Arrays.asList(
                new CustomTerms.Entry("Prestige", "Prestige", "轮回", "輪迴"),
                new CustomTerms.Entry("Sell All", "Sell All", "一键变卖", "一鍵變賣")));
        span(terms.resolve("Mine A", "scoreboard", ZH, null).get(0), 0, 4, "矿区");
        span(terms.resolve("Prestige: 3", "actionbar", "zh-TW", null).get(0), 0, 8, "轉生");
        span(terms.resolve("Click to Sell All", "item-lore", ZH, null).get(0), 9, 17, "出售全部矿物");
        span(terms.resolve("Sell All", "item-name", ZH, custom.find("Sell All", ZH)).get(0), 0, 8, "一键变卖");
        span(terms.resolve("Prestige", "window", ZH, custom.find("Prestige", ZH)).get(0), 0, 8, "轮回");
        span(terms.resolve("Prestige", "item_lore", ZH, custom.find("Prestige", ZH)).get(0), 0, 8, "重生");
        span(terms.resolve("mINe", "window", ZH, null).get(0), 0, 4, "mINe");
        for (String text : Arrays.asList("Mine 5 blocks", "Mine A resets in 10s", "Prestige joined the game",
                "Player: Mine", "/mine", "Mine_42", "%prestige%")) {
            check(terms.resolve(text, "scoreboard", ZH, null).isEmpty(), "label escaped into prose: " + text);
        }
        check(terms.resolve("Prestige", "chat", ZH, null).isEmpty(), "UI rule leaked into chat");
        check(terms.resolve("Prestige", "title", "en_us", null).isEmpty(), "Chinese rule applied in reverse");
    }

    private static void bilingual() {
        CustomTerms custom = new CustomTerms(Arrays.asList(
                new CustomTerms.Entry("VIP", "VIP", "贵宾", "貴賓"),
                new CustomTerms.Entry("Market", "Player Market", "VIP 商店", "貴賓市集"),
                new CustomTerms.Entry("Rank", "Rank", "等级", null)));
        span(custom.find("VIP 商店", "zh-TW").get(0), 0, 6, "貴賓市集");
        span(custom.find("貴賓市集", "EN-us").get(0), 0, 4, "Player Market");
        check("等级".equals(custom.englishWord("RANK", "zh_tw")), "missing regional fallback");
        check(custom.find("MineMarket Market_1", "zh_cn").isEmpty(), "partial ID");
    }

    private static void fallbackCases(ContextTerms terms) {
        CustomTerms glossary = new CustomTerms(Arrays.asList(
                new CustomTerms.Entry("Coins", "Coins", "代币", "代幣"),
                new CustomTerms.Entry("Your Rank", "Your Rank", "你的等级", "你的等級"),
                new CustomTerms.Entry("Up", "Up", "上", "上"),
                new CustomTerms.Entry("Gems", "Gems", "宝石", "寶石"),
                new CustomTerms.Entry("The Pit", "The Pit", "天坑", "天坑")));
        String text = "Coins Your Rank Up Gems";
        List<Match> original = Collections.unmodifiableList(glossary.find(text, ZH));
        check(original.size() == 4, "fallback fixture");
        List<Match> merged = terms.find(text, "scoreboard", ZH, original);
        check(merged.size() == 3 && merged.get(0) == original.get(0) && merged.get(2) == original.get(3),
                "preserve disjoint fallback matches, discard both overlaps");
        span(merged.get(1), 11, 18, "晋级");
        merged.removeIf(hit -> hit.start == 11);
        check(merged.size() == 2 && original.size() == 4, "result must be an independent mutable list");

        String adjacent = "代币等级宝石";
        List<Match> sides = glossary.find(adjacent, "en_us");
        check(sides.size() == 2, "adjacent fallback fixture");
        List<Match> ordered = terms.find(adjacent, "chat", "en_us", Arrays.asList(sides.get(1), sides.get(0)));
        check(ordered.size() == 3, "touching spans must not block one another");
        span(ordered.get(0), 0, 2, "Coins");
        span(ordered.get(1), 2, 4, "Rank");
        span(ordered.get(2), 4, 6, "Gems");

        String literal = "[tHE  PIT]";
        List<Match> kept = terms.find(literal, "entity", ZH, glossary.find(literal, ZH));
        check(kept.size() == 1, "translate: false did not block glossary");
        span(kept.get(0), 1, 9, "tHE  PIT");

        ContextTerms empty = new ContextTerms(new YamlConfiguration());
        check(!empty.has("window", ZH), "unexpected default terms");
        List<Match> copy = empty.find(text, "window", ZH, original);
        check(copy.equals(original), "missing scene lost fallback");
        copy.clear();
        List<Match> miss = terms.find("Nothing", "chat", ZH, Collections.emptyList());
        check(miss.isEmpty() && miss.add(original.get(0)), "empty result must also be mutable");
    }
}
