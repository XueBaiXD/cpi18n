package net.bai.cpi18n;

import net.bai.cpi18n.compat.BoardLabels;
import net.bai.cpi18n.compat.ScoreboardLayout;
import net.bai.cpi18n.compat.ScoreboardLayout.Strategy;
import org.bukkit.configuration.MemoryConfiguration;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/** Java 8, offline. Only the supplied callbacks can produce translations. */
public final class BoardCases {
    private static final ScoreboardLayout OLD = new ScoreboardLayout(false, false, 16);
    private static final ScoreboardLayout MODERN = new ScoreboardLayout(true, true, 16);
    private static final Function<String, String> NEVER = text -> {
        throw new AssertionError("Unexpected lookup: [" + text + "]");
    };

    private static void equal(Object want, Object got) {
        if (!Objects.equals(want, got)) throw new AssertionError("expected [" + want + "], got [" + got + "]");
    }

    private static void row(String left, String right, String[] parts) {
        equal(Arrays.asList(left, right), Arrays.asList(parts));
    }

    private static void spacing() {
        Function<String, String> narrow = s -> s.replace('W', 'i');
        // Same UTF-16 length, but four wide glyphs becoming four narrow glyphs save 16 pixels.
        equal("§biiii       §f12§r", OLD.display("§bWWWW   §f12§r", narrow));
        equal("§liiii      §r9", OLD.display("§lWWWW   §r9", narrow));
        equal("§liiii§r       9", OLD.display("§lWWWW§r   9", narrow));
        equal("金    5", OLD.display("WWW  5", s -> "金"));
        equal("WWWW   9", OLD.display("iiii   9", s -> "WWWW"));
        equal("  iiii  §r", OLD.display("  WWWW  §r", narrow));
        equal("iiii 9", OLD.display("WWWW 9", narrow));
        equal("iiii", OLD.display("WWWW", narrow));
        equal("iiii   9", ScoreboardLayout.fit("WWWW   9", 8, narrow));
        equal("iiii     9", ScoreboardLayout.fit("WWWW   9", 10, narrow));
        equal("iii   9", ScoreboardLayout.fit("iii   9", 7, s -> "WWWW"));
        equal("iiii   9", MODERN.display("WWWW   9", narrow));
        equal("i  i   9", OLD.display("WWWW   9", s -> "i  i"));

        List<String> calls = new ArrayList<>();
        equal("ii    ii    10", OLD.display("WW  WW  10", s -> {
            calls.add(s);
            return "ii ii"; // A flattened but unambiguous gap between two translated cells.
        }));
        equal(Arrays.asList("WW  WW"), calls);
        equal("A    §bB", OLD.display("A    §bB", s -> "one cell"));
        row("ii    ", "§f42", OLD.team("WW  ", "§f42", true, narrow));
        row("ii", "    §f42", OLD.team("WW", "  §f42", true, narrow));
        row("ii ", " §f42", OLD.team("WW ", " §f42", false, narrow));
        row("ii  ", "§r", OLD.team("WW  ", "§r", true, narrow));
    }

    private static void decorationAndLookups() {
        String bar = "[§a██§7░░] 50%";
        equal(bar, OLD.display(bar, NEVER));
        row("§a|||§7|||", "§f10§8/§b20§r", OLD.team("§a|||§7|||", "§f10§8/§b20§r", true, NEVER));
        row(null, "§a§l  §r§x", OLD.team(null, "§a§l  §r§x", true, NEVER));
        equal("§eii    " + bar, OLD.display("§eWW  " + bar, s -> {
            equal("WW", s);
            return "ii";
        }));
        equal("ii [§a██  §7░░]", OLD.display("WW [§a██  §7░░]", s -> "ii"));
        equal("§b😀金币§r§x", OLD.display("§b😀Coins§r§x", s -> "金币"));
        equal("A §a██ §fB", OLD.display("A §a██ §fB", s -> "译文"));
        equal("§a名§r", OLD.display("§a名§r", s -> "§b§l"));
        equal("名", OLD.display("名", s -> "broken§"));
        equal("名", OLD.display("名", s -> "broken\uD83D"));

        List<String> calls = new ArrayList<>();
        Function<String, String> lookup = s -> {
            calls.add(s);
            if ("Sky Block".equals(s)) return "空岛";
            if ("SkyBlock".equals(s)) return "浮空岛";
            return s;
        };
        row("§a空岛", "", OLD.team("§aSky ", "Block", true, lookup));
        row("浮空岛", "", OLD.team("Sky", "Block", true, lookup));
        row("No", "Match", OLD.team("No", "Match", true, lookup));
        row("Sky ", "Block", OLD.team("Sky ", "Block", false, lookup));
        row("Sky ", "§bBlock", OLD.team("Sky ", "§bBlock", true, lookup));
        equal(Arrays.asList("Sky Block", "SkyBlock", "NoMatch", "Sky", "Block", "Sky", "Block"), calls);
    }

    private static void overflow() {
        String word = "abcdefghijklmnopq";
        row("§babcdefghijklmn", "§bopq§a42", OLD.team("§b短", "§a42", true, s -> word));
        row("§7#§babcdefghijk", "§blmnopq", OLD.team("§7#", "§b短", true, s -> word));
        row("§aabcdefghijklmn", "§aopq", OLD.team("§a", "短", true, s -> word));
        row("§a§labcdefghijkl", "§a§lmnopq§r", OLD.team("§a§l短", "§r", true, s -> word));
        row("§a§labcdefghijkl", "§amnopqrstuvwxy!", OLD.team("§a§l短", "!", true, s -> word + "rstuvwxy"));
        row("§xabcdefghijklmn", "§ropq!", OLD.team("§x短", "!", true, s -> word));
        row("§aabcdefghijklm", "§a   §f42§r", OLD.team("§aWWWW   §f42", "§r", true, s -> "abcdefghijklm"));
        row("§b短", "§eOK", OLD.team("§b短", "§e后", false, s -> "短".equals(s) ? word : "OK"));
        row(null, "短", OLD.team(null, "短", false, s -> word));
        row("123456789012345", "§aABC!", OLD.team("短", "!", true, s -> "123456789012345§aABC"));
        // At 32 units the text and original codes take precedence over a repeated continuation colour.
        String half = "12345678901234";
        row("§a" + half, half + "§r", OLD.team("§a短", "§r", true, s -> half + half));
        row("§a短", "§r", OLD.team("§a短", "§r", true, s -> half + half + "!"));
        row("短", "§c1234567890", OLD.team("短", "§c1234567890", true, s -> word + "more"));
        ScoreboardLayout small = new ScoreboardLayout(false, false, 4);
        row("12345678", "§r😀!", small.team("短", "!", true, s -> "12345678😀"));

        String fifteen = "123456789012345";
        row(fifteen, "§r😀abc!", OLD.team("短", "!", true, s -> fifteen + "😀abc"));
        row(fifteen, "§re\u0301!", OLD.team("短", "!", true, s -> fifteen + "e\u0301"));
        row("1234567890123", "§r👩‍💻!", OLD.team("短", "!", true, s -> "1234567890123👩‍💻"));
        row(half, "§r🇨🇳!", OLD.team("短", "!", true, s -> half + "🇨🇳"));
        String rgb = "§x§1§2§3§4§5§6";
        row("12345678", rgb + "AB", OLD.team("短", "", true, s -> "12345678" + rgb + "AB"));
        row("短", "", OLD.team("短", "", true, s -> fifteen + "😀" + fifteen));
        String title = fifteen + fifteen + "😀";
        equal(title, OLD.display("短", s -> title));
        equal("短", OLD.display("短", s -> title + "!"));
        equal(40, OLD.entryLimit);
        equal(40, new ScoreboardLayout(true, false, 16).entryLimit);
        equal(32767, MODERN.entryLimit);
        row(title + title, "!", MODERN.team("短", "!", true, s -> title + title));
    }

    private static void automaticLabels() {
        Function<String, String> lookup = s -> s.replace("Ore", "已挖掘方块数");
        Function<String, String> auto = ScoreboardLayout.compact(lookup, "zh_cn");
        String original = "§bOre§7: §e2,504", full = "§b已挖掘方块数§7: §e2,504", brief = "§b挖掘§7: §e2,504";
        equal("已挖掘方块数", auto.apply("Ore"));
        equal(full, ScoreboardLayout.fit(original, full.length(), auto));
        equal(brief, ScoreboardLayout.fit(original, full.length() - 1, auto));
        equal(brief, ScoreboardLayout.fit(original, brief.length(), auto));
        equal(original, ScoreboardLayout.fit(original, brief.length() - 1, auto));
        equal(original, ScoreboardLayout.fit(original, 16, lookup)); // switch off
        row("§b已挖掘方块数", "§7: §e2,504§r", OLD.team(original, "§r", true, auto)); // borrow before shortening
        row(full, "§r", MODERN.team(original, "§r", true, auto));

        String money = "§e餘額：-$1,234.50";
        equal(money, ScoreboardLayout.fit("§e金：-$1,234.50", money.length(),
                ScoreboardLayout.compact(s -> s.replace("金", "你的餘額"), "ZH-TW")));
        equal("終殺: 27", ScoreboardLayout.fit("FK: 27", 6,
                ScoreboardLayout.compact(s -> s.replace("FK", "最終擊殺數"), "zh_hant")));
        equal("Left: 01:23", ScoreboardLayout.fit("时间: 01:23", 11,
                ScoreboardLayout.compact(s -> s.replace("时间", "TIME REMAINING"), "en-GB")));
        equal("XP: 12/50", ScoreboardLayout.fit("值: 12/50", 9,
                ScoreboardLayout.compact(s -> s.replace("值", "Experience"), "en_us")));
        equal("值: 12/50", ScoreboardLayout.fit("值: 12/50", 9,
                ScoreboardLayout.compact(s -> "Experience: 12/5", "en_us")));

        String bar = "[§a██§7░░] 50%";
        List<String> calls = new ArrayList<>();
        Function<String, String> title = ScoreboardLayout.compact(s -> {
            calls.add(s);
            return "Experience Points";
        }, "en_us");
        equal("§bXP " + bar + "§r", OLD.display("§b值 " + bar + "§r", title));
        equal("§bExperience Points " + bar + "§r", MODERN.display("§b值 " + bar + "§r", title));
        equal(Arrays.asList("值", "值"), calls);
        equal(bar, OLD.display(bar, ScoreboardLayout.compact(NEVER, "en_us")));
        String rgb = "§x§1§2§3§4§5§6";
        equal(rgb + "XP§r§x", ScoreboardLayout.fit(rgb + "值§r§x", 20, title));
        equal("§8» §aXP  §f12", ScoreboardLayout.fit("§8» §a值  §f12", 14, title));

        // Never shorten a protected/missed lookup, a value, a partial word or an unsupported locale.
        equal("Experience", ScoreboardLayout.fit("Experience", 4, ScoreboardLayout.compact(s -> s, "en_us")));
        for (String value : Arrays.asList("User: Experience", "Experience_42", "Experience§aAce", "Experience Boost", "Experience://x")) {
            equal("名", ScoreboardLayout.fit("名", 8, ScoreboardLayout.compact(s -> value, "en_us")));
        }
        equal("名", ScoreboardLayout.fit("名", 4, ScoreboardLayout.compact(s -> "Experience", "fr_fr")));
    }

    private static void automaticTeams() {
        List<String> calls = new ArrayList<>();
        Function<String, String> auto = ScoreboardLayout.compact(s -> {
            calls.add(s);
            return s.replace("剩余 玩家", "Players Remaining").replace("方", "Blocks Mined")
                    .replace("血", "Health").replace("杀", "Kills");
        }, "en_us");
        row("§bPlayers Remain", "§bing", OLD.team("§b剩余 ", "玩家", true, auto));
        equal(Arrays.asList("剩余 玩家"), calls);
        calls.clear();
        ScoreboardLayout small = new ScoreboardLayout(false, false, 8);
        row("Mined: ", "§a123!", small.team("方: §a123", "!", true, auto));
        // At exactly 16 units the only seam would split §a. Shorten the neighbour locally.
        row("Mined: ", "§a1HP", small.team("方: §a1", "血", true, auto));
        row("Mined: ", "§a1Kills", small.team("方: §a1", "杀", true, auto));
        equal(Arrays.asList("方:", "方:", "血", "方:", "杀"), calls);
        row("方: §a123", "Health", small.team("方: §a123", "血", false, auto));
        row(null, "Mined: 1", small.team(null, "方: 1", false, auto));
        row("!Blocks ", "Mined: 1", small.team("!", "方: 1", true, auto));
        row("方: §a123", "§b12345", small.team("方: §a123", "§b12345", true, auto));
    }

    private static void strategies() {
        equal(Strategy.BALANCED, Strategy.parse(null));
        equal(Strategy.BALANCED, Strategy.parse("bad-setting"));
        for (Strategy value : Strategy.values()) equal(value, Strategy.parse(" " + value.name().toLowerCase(java.util.Locale.ROOT) + " "));
        List<String> calls = new ArrayList<>();
        Function<String, String> lookup = s -> {
            calls.add(s);
            return s.replace("值", "Experience Points");
        };
        Function<String, String> full = ScoreboardLayout.withStrategy(lookup, "en_us", Strategy.FULL, true);
        Function<String, String> balanced = ScoreboardLayout.withStrategy(lookup, "en_us", null, true);
        Function<String, String> compact = ScoreboardLayout.withStrategy(lookup, "en_us", Strategy.COMPACT, true);
        row("Experience Point", "§rs§a42", OLD.team("值", "§a42", true, full));
        row("Experience Point", "§rs§a42", OLD.team("值", "§a42", true, balanced));
        row("值", "§a42", OLD.team("值", "§a42", false, full));
        row("XP", "§a42", OLD.team("值", "§a42", false, balanced));
        row("XP", "§a42", OLD.team("值", "§a42", true, compact));
        String numbers = "1234567890123456";
        row("XP", numbers, OLD.team("值", numbers, true, balanced));
        equal(Arrays.asList("值", "值", "值", "值", "值", "值"), calls); // no extra lookups for fitting
        equal("Experience Points", MODERN.display("值", balanced));
        equal("XP", MODERN.display("值", compact));
        equal("XP: 5", compact.apply("值: 5"));
        equal("Experience Points", compact.apply("Experience Points")); // a miss, not a label
        equal("值", ScoreboardLayout.fit("值", 10, ScoreboardLayout.withStrategy(lookup, "en_us", Strategy.COMPACT, false)));
        equal("值: 42", OLD.display("值: 42", ScoreboardLayout.withStrategy(s -> "Experience: 4", "en_us", Strategy.FULL, true)));

        MemoryConfiguration config = new MemoryConfiguration();
        config.set("zh-TW.Blocks Mined", "挖掘");
        BoardLabels labels = new BoardLabels(config);
        equal("挖掘&7： §e123", labels.match("Blocks Mined&7： §e123", "ZH-tw"));
        equal(null, labels.match("Player: Blocks Mined", "zh_tw"));
    }

    private static void originalOnOverflow() {
        List<String> calls = new ArrayList<>();
        Function<String, String> lookup = text -> {
            calls.add(text);
            return text.replace("值", "Experience Points").replace("血", "Health").replace("名", "Name")
                    .replace("Sky Block", "空岛");
        };
        for (boolean autoShort : new boolean[]{true, false}) {
            Function<String, String> original = ScoreboardLayout.withStrategy(lookup, "en_us", Strategy.ORIGINAL, autoShort);
            equal("Experience Points", original.apply("值")); // independent display component, no legacy limit
            equal("§bName", OLD.display("§b名", original));
            equal("Experience Points", ScoreboardLayout.fit("值", 17, original));
            equal("值", ScoreboardLayout.fit("值", 16, original)); // XP would fit, but no abbreviation
            equal("§a§a血", ScoreboardLayout.fit("§a§a血", 8, original)); // even removing a duplicate would fit
            row("空岛", "", OLD.team("Sky ", "Block", true, original));
            row("§bName", "§a42", OLD.team("§b名", "§a42", true, original));
            row(null, "Experience Points", MODERN.team(null, "值", false, original));
            row("值", "Health", OLD.team("值", "血", false, original)); // independent sides of a player
            calls.clear();
            row("值", "§a42", OLD.team("值", "§a42", true, original)); // borrowing would fit
            row("§a值", "§b名", OLD.team("§a值", "§b名", true, original)); // no partial hidden row
            equal(Arrays.asList("值", "值", "名"), calls);
            ScoreboardLayout small = new ScoreboardLayout(false, false, 8);
            row("§a§a血", "!", small.team("§a§a血", "!", true, original));
        }
    }

    private static void liveRows() {
        List<String> calls = new ArrayList<>();
        Function<String,String> zh = key -> {
            calls.add(key);
            return key.replace("Balance", "余额").replace("Rankup", "晋级");
        };
        equal("&#00CCFF余额: §6-$1,250.50M§r", MODERN.display("&#00CCFFBalance: §6-$1,250.50M§r", zh));
        equal("§b晋级 §aIII§8II §f62.5%", MODERN.display("§bRankup §aIII§8II §f62.5%", zh));
        equal("§b余额: %vault_eco_balance%§x", MODERN.display("§bBalance: %vault_eco_balance%§x", zh));
        equal(Arrays.asList("Balance:", "Rankup", "Balance:"), calls);
        for (String values : Arrays.asList("§6$2.1B", "§aIII§8II §f62.5%", "§f1h 25m 30s", "§f250ms", "§b%player_name%")) {
            equal(values, MODERN.display(values, NEVER));
        }
        String old = "Coins 12§8|§fLevel 3";
        equal(old, MODERN.display(old, s -> "金币§8|§f12 等级 3")); // same digits moved to the wrong colour
        equal("Balance: $1.2M", MODERN.display("Balance: $1.2M", s -> "余额: $1.2K"));
        equal("Cost: −50%", MODERN.display("Cost: −50%", s -> "价格: 50%"));

        Function<String,String> compact = ScoreboardLayout.withStrategy(
                s -> s.replace("经验", "Experience"), "en_us", Strategy.COMPACT, true);
        for (String suffix : Arrays.asList(" §aBoost", "  Booster", " §r_42", " §b2nd", " §aGuild", ": //site")) {
            equal("Experience" + suffix, compact.apply("经验" + suffix));
        }
        equal("XP §a42", compact.apply("经验 §a42"));
        row("Player: §f", "Experience", OLD.team("Player: §f", "经验", true, compact));
        row("Player: ", "§bExperience", MODERN.team("Player: ", "§b经验", true, compact));
        String styled = "{\"text\":\"经验\",\"color\":\"#00ccff\",\"bold\":true,\"font\":\"custom:ui\","
                + "\"extra\":[{\"text\":\" Boost\",\"italic\":true},{\"text\":\"  42\",\"color\":\"red\"}]}";
        equal(styled.replace("经验", "Experience"), ScoreboardLayout.component(styled, compact));
        String cost = "{\"text\":\"Cost: 2,500.00\",\"color\":\"gold\"}";
        equal(cost, ScoreboardLayout.component(cost, value -> "价格: 25.00"));
        MemoryConfiguration config = new MemoryConfiguration();
        config.set("zh_cn.Balance", "余额");
        config.set("zh_cn.Bad", "§a§l");
        config.set("en_us.经验", "Experience");
        BoardLabels labels = new BoardLabels(config);
        equal(null, labels.match("Balance: //example.com", "zh_cn"));
        equal(null, labels.match("Bad: 12", "zh_cn"));
        for (Strategy strategy : Strategy.values()) {
            Function<String,String> manual = ScoreboardLayout.withStrategy(NEVER, "en_us", strategy, true,
                    key -> labels.match(key, "en_us"));
            equal("§bExperience: §f12", MODERN.display("§b经验: §f12", manual));
            equal("§b经验: §f12", ScoreboardLayout.fit("§b经验: §f12", 12, manual));
        }
    }

    private static void styles() {
        Function<String, String> translate = ScoreboardLayout.compact(s -> s.replace("值", "Experience"), "en_us");
        String styled = "§a§a§l§l值";
        equal("§a§a§l§lExperience", ScoreboardLayout.fit(styled, 18, translate)); // no needless edits
        equal("§a§lExperience", ScoreboardLayout.fit(styled, 14, translate)); // even before XP
        equal("§a§a§l§lXP", ScoreboardLayout.fit(styled, 10, translate));
        equal("§a§lXP", ScoreboardLayout.fit(styled, 6, translate));
        equal("§bExperience", ScoreboardLayout.fit("§a§l§b值", 12, translate));
        equal("&b&lExperience", ScoreboardLayout.fit("&b&l&l值", 14, translate));
        ScoreboardLayout small = new ScoreboardLayout(false, false, 8);
        row("§aExperi", "§aence!", small.team("§a§a§a值", "!", true, translate));
        row("§a§a§aExperience", "!", OLD.team("§a§a§a值", "!", true, translate));
        equal("§a§l值", ScoreboardLayout.fit("§a§l值", 12, s -> "Experience")); // active style is not redundant
        for (String id : Arrays.asList("§x§x", "§r§r", "§a§a", "§z§z")) {
            equal("值" + id, ScoreboardLayout.fit("值" + id, 12, s -> "Experience"));
        }
        for (String code : Arrays.asList("§x§1§1", "§x§1§1§2§2§3§3", "§z§z")) {
            equal(code + "值", ScoreboardLayout.fit(code + "值", code.length() + 8, s -> "Experience"));
        }
    }

    public static void main(String[] args) {
        spacing();
        decorationAndLookups();
        overflow();
        automaticLabels();
        automaticTeams();
        strategies();
        originalOnOverflow();
        liveRows();
        styles();
        System.out.println("PASS scoreboard spacing / progress / lookups / boundaries / UTF-16 budgets");
    }
}
