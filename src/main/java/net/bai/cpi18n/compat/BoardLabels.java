package net.bai.cpi18n.compat;

import org.bukkit.configuration.ConfigurationSection;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Explicit source overrides and optional abbreviations of already translated labels. */
public final class BoardLabels {
    private static final Pattern FORMATTING = Pattern.compile("(?i)[§&](?:#[0-9a-f]{6}|[0-9a-fk-orx])");
    private final Map<String,Map<String,String>> labels = new HashMap<>();

    public BoardLabels(ConfigurationSection config) {
        if (config == null) return;
        for (String code : config.getKeys(false)) {
            ConfigurationSection group = config.getConfigurationSection(code);
            if (group == null) continue;
            Map<String,String> terms = new HashMap<>();
            for (String key : group.getKeys(false)) {
                if (!group.isString(key)) continue;
                String replacement = group.getString(key).trim();
                if (key.trim().isEmpty() || FORMATTING.matcher(replacement).replaceAll("").trim().isEmpty()
                        || replacement.endsWith("§") || replacement.codePoints().anyMatch(Character::isISOControl)) continue;
                terms.put(key.trim().toLowerCase(Locale.ROOT), replacement);
            }
            if (!terms.isEmpty()) labels.put(normalize(code), terms);
        }
    }

    public String match(String text, String locale) {
        if (labels.isEmpty() || text == null || text.isEmpty() || text.startsWith("i18n:") || text.charAt(0) == '/') return null;
        Map<String,String> terms = labels.get(normalize(locale));
        if (terms == null) return null;
        int end = 0;
        while (end < text.length() && text.charAt(end) != ':' && text.charAt(end) != '：') end++;
        if (end < text.length()) {
            int value = end + 1;
            while (value < text.length() && Character.isWhitespace(text.charAt(value))) value++;
            if (text.startsWith("//", value) || text.startsWith("／／", value)) return null;
        }
        // The caller strips leading colours. Preserve trailing formatting, spaces and values verbatim.
        while (end > 0) {
            if (Character.isWhitespace(text.charAt(end - 1))) end--;
            else if (end >= 2 && (text.charAt(end - 2) == '§' || text.charAt(end - 2) == '&')
                    && "0123456789abcdefklmnorx".indexOf(Character.toLowerCase(text.charAt(end - 1))) >= 0) end -= 2;
            else break;
        }
        if (end == 0) return null;
        String value = terms.get(text.substring(0, end).toLowerCase(Locale.ROOT));
        return value == null ? null : value + text.substring(end);
    }

    // Only exact label matches. Do not abbreviate substrings of names, messages or variable values.
    private static final Map<String, String> SIMPLIFIED = new HashMap<>();
    private static final Map<String, String> TRADITIONAL = new HashMap<>();
    private static final Map<String, String> ENGLISH = new HashMap<>();

    static {
        zh("挖掘", "挖掘", "已挖掘方块数", "已挖掘方塊數", "挖掘方块数", "挖掘方塊數", "已挖掘方块", "已挖掘方塊",
                "已挖掘的方块", "已挖掘的方塊", "已挖掘的方块数", "已挖掘的方塊數", "已挖掘方块数量", "已挖掘方塊數量",
                "已挖掘的方块数量", "已挖掘的方塊數量");
        zh("破坏", "破壞", "已破坏方块数", "已破壞方塊數");
        zh("放置", "放置", "已放置方块数", "已放置方塊數");
        zh("总挖掘", "總挖掘", "累计挖掘方块数", "累計挖掘方塊數", "总挖掘方块数", "總挖掘方塊數");
        zh("余块", "餘塊", "剩余方块数", "剩餘方塊數");
        zh("余额", "餘額", "你的余额", "你的餘額", "您的余额", "您的餘額", "当前余额", "當前餘額", "目前餘額",
                "账户余额", "帳戶餘額", "可用余额", "可用餘額", "你的账户余额", "你的帳戶餘額", "你的余额为", "你的餘額為");
        zh("存款", "存款", "银行余额", "銀行餘額");
        zh("代币", "代幣", "代币余额", "代幣餘額");
        zh("金币", "金幣", "你的金币", "你的金幣", "金币数量", "金幣數量", "当前金币", "目前金幣");
        zh("等级", "等級", "当前等级", "當前等級", "目前等級", "你的等级", "你的等級", "玩家等级", "玩家等級");
        zh("下级", "下級", "下一级", "下一級", "下一等级", "下一等級", "下一矿区等级", "下一礦區等級");
        zh("矿阶", "礦階", "矿区等级", "礦區等級", "当前矿区等级", "目前礦區等級");
        zh("晋级", "晉級", "晋级进度", "晉級進度");
        zh("经验", "經驗", "经验值", "經驗值", "当前经验值", "目前經驗值", "经验进度", "經驗進度", "经验点数", "經驗點數");
        zh("生命", "生命", "生命值", "剩余生命值", "剩餘生命值", "当前生命值", "目前生命值");
        zh("在线", "線上", "在线玩家", "線上玩家", "在線玩家", "在线人数", "線上人數", "在线玩家数", "線上玩家數");
        zh("存活", "存活", "剩余玩家", "剩餘玩家", "剩余玩家数", "剩餘玩家數", "存活玩家", "存活玩家数", "存活玩家數");
        zh("剩余", "剩餘", "剩余时间", "剩餘時間", "剩余游戏时间", "剩餘遊戲時間");
        zh("时长", "時長", "游戏时长", "遊戲時長", "游戏时间", "遊戲時間", "在线时长", "線上時長");
        zh("模式", "模式", "游戏模式", "遊戲模式");
        zh("击杀", "擊殺", "击杀数", "擊殺數", "击杀次数", "擊殺次數");
        zh("终杀", "終殺", "最终击杀", "最終擊殺", "最终击杀数", "最終擊殺數", "最终击杀次数", "最終擊殺次數");
        zh("死亡", "死亡", "死亡次数", "死亡次數", "死亡数", "死亡數");
        zh("终死", "終死", "最终死亡次数", "最終死亡次數");
        zh("助攻", "助攻", "助攻数", "助攻數", "助攻次数", "助攻次數");
        zh("总杀", "總殺", "总击杀数", "總擊殺數");
        zh("总死亡", "總死亡", "总死亡次数", "總死亡次數");
        zh("总助攻", "總助攻", "总助攻数", "總助攻數");
        zh("总胜", "總勝", "总胜场数", "總勝場數");
        zh("连杀", "連殺", "连杀数", "連殺數", "连续击杀数", "連續擊殺數", "当前连杀数", "當前連殺數", "目前連殺數");
        zh("连胜", "連勝", "连胜场次", "連勝場次", "连胜次数", "連勝次數", "当前连胜场次", "當前連勝場次", "目前連勝場次");
        zh("最高连杀", "最高連殺", "最高连杀数", "最高連殺數");
        zh("最高连胜", "最高連勝", "最高连胜场次", "最高連勝場次");
        zh("场次", "場次", "对局场次", "對局場次", "已进行的对局", "已進行的對局");
        zh("拆床", "拆床", "拆床数", "拆床數", "摧毁的床数", "摧毀的床數");

        en("Mined", "blocks mined");
        en("Broken", "blocks broken");
        en("Placed", "blocks placed");
        en("Total mined", "total blocks mined");
        en("Blocks left", "blocks remaining");
        en("Bal", "your balance", "your balance is", "account balance", "available balance", "current balance", "balance");
        en("Bank", "bank balance");
        en("Tokens", "token balance");
        en("Coins", "your coins");
        en("Rank", "current rank", "your rank");
        en("Rankup", "rankup progress", "rank up progress");
        en("Lvl", "level", "current level", "player level", "your level", "experience level");
        en("Next lvl", "next level");
        en("XP", "experience", "experience points", "experience progress", "current experience");
        en("HP", "health", "remaining health", "health points");
        en("Pts", "points", "your points");
        en("Online", "online players", "players online");
        en("Alive", "players remaining", "remaining players", "players left", "players alive", "alive players");
        en("Left", "time remaining", "remaining time", "time left");
        en("Time", "playtime", "time played", "play time");
        en("Mode", "game mode");
        en("W", "wins");
        en("L", "losses");
        en("Total K", "total kills");
        en("Total D", "total deaths");
        en("Total A", "total assists");
        en("Total W", "total wins");
        en("K", "kills");
        en("D", "deaths");
        en("A", "assists");
        en("FK", "final kills", "final kill");
        en("FD", "final deaths");
        en("KS", "kill streak", "killstreak", "current kill streak");
        en("WS", "win streak", "winstreak", "current win streak");
        en("Games", "games played");
        en("Beds", "beds destroyed", "beds broken");
    }

    private static void zh(String simplified, String traditional, String... labels) {
        for (String label : labels) {
            SIMPLIFIED.put(label, simplified);
            TRADITIONAL.put(label, traditional);
        }
    }

    private static void en(String shortForm, String... labels) {
        for (String label : labels) ENGLISH.put(label, shortForm);
    }

    private static String normalize(String locale) {
        return locale == null ? "" : locale.trim().toLowerCase(Locale.ROOT).replace('-', '_');
    }

    static String abbreviation(String label, String locale) {
        String code = normalize(locale);
        String brief;
        if (code.equals("en") || code.startsWith("en_")) {
            brief = ENGLISH.get(label.toLowerCase(Locale.ROOT));
        } else if (code.equals("zh") || code.startsWith("zh_")) {
            boolean traditional = code.startsWith("zh_hant") || code.equals("zh_tw") || code.equals("zh_hk") || code.equals("zh_mo");
            brief = (traditional ? TRADITIONAL : SIMPLIFIED).get(label);
        } else return null;
        return brief != null && brief.length() < label.length() ? brief : null;
    }
}
