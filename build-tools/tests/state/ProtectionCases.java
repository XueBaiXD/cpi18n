package net.bai.cpi18n;

import cn.comicalpixel.cpi18n.Cpi18n;
import cn.comicalpixel.cpi18n.translate.DictionaryTranslator;
import cn.comicalpixel.cpi18n.translate.PlayerNames;
import cn.comicalpixel.cpi18n.translate.TextComponents;
import cn.comicalpixel.cpi18n.translate.TranslationService;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.bai.cpi18n.translate.ChatEcho;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.lang.reflect.Proxy;
import java.util.function.Function;
import java.util.logging.Logger;

/** Dedicated source-only regression. No server, network, shared test fixtures or plugin JAR. */
public final class ProtectionCases {
    private static final Function<String,String> FORBIDDEN = text -> {
        throw new AssertionError("protected text visited: " + text);
    };

    private static void equal(Object expected, Object value) {
        if (!expected.equals(value)) throw new AssertionError("expected " + expected + ", got " + value);
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    public static void main(String[] args) throws Exception {
        File folder = new File(args[0]), resources = new File(args[1]);
        PlayerNames names = new PlayerNames();
        aliases(names);
        YamlConfiguration config = YamlConfiguration.loadConfiguration(new File(resources, "config.yml"));
        Cpi18n plugin = (Cpi18n) Proxy.newProxyInstance(Cpi18n.class.getClassLoader(), new Class<?>[]{Cpi18n.class}, (p,m,a) -> {
            switch (m.getName()) {
                case "getPlayerNames": return names;
                case "getConfig": return config;
                case "getDataFolder": return folder;
                case "getLogger": return Logger.getLogger("protection-test");
                default: throw new AssertionError(m.getName());
            }
        });
        File dictionary = new File(resources, "dictionary"), conversions = new File(dictionary, "zh_tw.yml");
        DictionaryTranslator beds = new DictionaryTranslator(new File(dictionary, "modules/bedwars.yml"), conversions);
        equal("队伍已淘汰", beds.translate("Team Eliminated", "en_us", "zh_cn"));
        equal("隊伍已淘汰!", beds.translate("Team Eliminated!", "en_us", "zh_tw"));
        DictionaryTranslator dict = new DictionaryTranslator(new File(dictionary, "terms.yml"), conversions);
        TranslationService service = new TranslationService(plugin, dict, null, "en_us", 1000, true, false);
        try {
            echoes(service);
            players(service, names);
            styles(service);
            hovers();
        } finally {
            service.shutdown();
        }
        System.out.println("PASS player/nickname, item, chat echo, channel, private, styled nodes and hover display protection");
    }

    private static void aliases(PlayerNames names) {
        names.setRecentSeconds(0);
        names.join("One");
        names.join("Two");
        names.updateDisplayName("One", "§6[VIP] §b~Go§3ld");
        names.updateDisplayName("Two", "&aGold");
        check(names.contains("GOLD") && !names.contains("VIP"), "rank or nickname parsed incorrectly");
        names.quit("One");
        check(names.contains("Gold"), "another player still owns the nickname");
        names.updateDisplayName("Two", "Balance Shop");
        check(!names.contains("Gold") && !names.contains("Shop"), "stale or unverified alias");
        names.setRecentSeconds(60);
        names.updateDisplayName("Two", "~Apple");
        names.quit("Two");
        check(names.contains("Apple") && names.contains("Two"), "recent names not retained");
        names.setRecentSeconds(0);
        check(!names.contains("Apple") && !names.contains("Two"), "disabled TTL retained names");
    }

    private static void echoes(TranslationService service) {
        for (String line : new String[]{"[Me -> Apple] Shop", "[Me -> [VIP] Apple] Shop", "[PM from Apple] hello", "[VIP] [Apple → me] hi", "From Apple: Shop", "To Gold: Shop",
                "Apple whispers to you: hello", "You whisper to Apple: Shop", "【私聊】钻石: 剑", "[PM] ~Apple » Hi",
                "[Party] [VIP] ~Gold: Shop", "Guild > Alex: hello", "[世界] 小白：你好", "/essentials:msg Gold Shop", "/r Shop"}) {
            check(service.isPlayerMessage(new TextComponents.Message("{\"text\":\"" + line + "\"}")), "unprotected envelope: " + line);
        }
        for (String line : new String[]{"Total: 20", "From stone to diamond", "[Shop] Now open", "Gold: 123", "Team Eliminated"}) {
            check(!service.containsPlayerText(line), "announcement mistaken for chat: " + line);
        }
        service.exemptPlayerText("/w");
        check(service.containsPlayerText("Terry: /w"), "bare command echo");
        service.exemptPlayerChat("Terry", "Shop");
        String json = "[{\"text\":\"Te\",\"hoverEvent\":{\"action\":\"show_entity\",\"value\":\"hidden\"}},"
                + "{\"text\":\"rry: Sh\",\"hoverEvent\":{\"action\":\"show_text\",\"contents\":\"hover\"}},\"op\"]";
        TextComponents.Message message = new TextComponents.Message(json);
        equal("Terry: Shop", message.visibleText());
        check(service.isPlayerMessage(new TextComponents.Message("[VIP] Terry: Shop")), "legacy rank prefix");
        check(service.isPlayerMessage(message), "split sender lost");
        for (String line : new String[]{"[VIP] <Terry> Shop", "§3~TErrY §b» Shop", "Terry [VIP] : Shop", "Terry<Shop"}) {
            check(service.containsPlayerText(line), "lost echo: " + line);
        }
        for (String line : new String[]{"NotTerry: Shop", "Terry: Shopping", "Terry: Shop is open", "Visit the Shop now"}) {
            check(!service.containsPlayerText(line), "false echo: " + line);
        }
        check(!ChatEcho.matches("Terry: 你好世界", "Terry", "你好"), "matched part of a Han sentence");
        check(ChatEcho.matches("Terry: /shop", null, "/shop"), "command echo");
        check(!ChatEcho.matches("Click /shop", null, "/shop"), "command help suppressed");
        equal("商店", service.translate("Shop", "zh_cn"));
    }

    private static void players(TranslationService service, PlayerNames names) {
        for (String line : new String[]{"Nickname: Diamond", "Channel: Gold", "Player: [VIP] Apple", "Your nickname is now Gold",
                "Gold eliminated Apple", "Diamond was eliminated by Apple", "Click /essentials:nick Apple", "Click /channel Gold"}) {
            String result = service.translate(line, "zh_cn");
            for (String word : new String[]{"Diamond", "Gold", "Apple"}) {
                if (line.contains(word)) check(result.contains(word), line + " -> " + result);
            }
        }
        check(service.translate("昵称: 钻石", "en_us").contains("钻石"), "Han nickname translated");
        names.join("Diamond");
        names.join("Sword");
        names.join("User123");
        names.updateDisplayName("User123", "[VIP] ~Apple");
        equal("钻石剑", service.translate("Diamond Sword", "zh_cn"));
        equal("购买钻石", service.translate("Purchase Diamond", "zh_cn"));
        equal("你击杀了 Diamond", service.translate("You killed Diamond", "zh_cn"));
        equal("玩家: Apple", service.translate("Player: Apple", "zh_cn"));
        equal("你好 Apple", service.translate("Hello Apple", "zh_cn"));
        check(service.translate("Buy 2x Apple", "zh_cn").contains("苹果"), "quantity did not disambiguate item");
    }

    private static void styles(TranslationService service) {
        Function<String,String> local = TextComponents.contextual(service, "zh_cn", s -> service.translate(s, "zh_cn"));
        String split = "[\"You \",{\"text\":\"mined \",\"color\":\"red\"},\"1,\",{\"text\":\"234\",\"clickEvent\":{\"action\":\"run_command\",\"value\":\"/mine\"}},\" blocks\"]";
        TextComponents.Message message = new TextComponents.Message(split);
        check(message.hasTemplate(service, "zh_cn"), "split literal/amount template not recognized");
        String result = message.translate(TextComponents.contextual(service, "zh_cn", FORBIDDEN));
        equal("你挖掘了1,234个方块", new TextComponents.Message(result).visibleText());
        check(result.contains("\"color\":\"red\"") && result.contains("\"text\":\"234\",\"clickEvent\""), "moved interaction");
        equal("[\"玩家: Dia\",\"mond!\"]", TextComponents.translateJson("[\"Player: Dia\",\"mond!\"]", local));
        equal("[\"商\",\"店\"]", TextComponents.translateJson("[\"Sh\",\"op\"]", local));
        equal("钻石剑", new TextComponents.Message(TextComponents.translateJson("[\"Dia\",\"mond \",\"Sword\"]", local)).visibleText());
        for (String data : new String[]{"[\"Pass\",\"word: \",\"hidden\"]", "[\"/ni\",\"ck Apple\"]", "[\"[Me -> \",\"Apple] hello\"]",
                "[\"Gold_\",\"123\"]", "[\"https://a.\",\"net/name\"]"}) {
            equal(data, TextComponents.translateJson(data, FORBIDDEN));
        }
    }

    private static void hovers() {
        String item = "{\"text\":\"Shop\",\"clickEvent\":{\"action\":\"run_command\",\"value\":\"/shop Apple\"},"
                + "\"hoverEvent\":{\"action\":\"show_item\",\"contents\":{\"id\":\"minecraft:apple\",\"tag\":\"{text:Shop}\",\"text\":\"Apple\"}}}";
        String result = TextComponents.translateJson(item, s -> { equal("Shop", s); return "商店"; });
        equal(item.replace("\"Shop\"", "\"商店\""), result);
        String text = "{\"text\":\"Shop\",\"hoverEvent\":{\"action\":\"show_text\",\"contents\":{\"text\":\"Hello\",\"extra\":[\" Shop\","
                + "{\"translate\":\"chat.type.text\",\"with\":[\"Apple\",\"Shop\"]},{\"nbt\":\"display.Name\",\"text\":\"Shop\"}]}}}";
        TextComponents.Message msg = new TextComponents.Message(text);
        equal("Shop", msg.visibleText());
        check(!msg.any("Hello"::equals), "hover leaked to primary display");
        JsonObject translated = new JsonParser().parse(msg.translate(s -> s.equals("Shop") ? "商店" : "你好")).getAsJsonObject();
        JsonObject hover = translated.getAsJsonObject("hoverEvent").getAsJsonObject("contents");
        equal("你好", hover.get("text").getAsString());
        equal(" 商店", hover.getAsJsonArray("extra").get(0).getAsString());
        check(hover.toString().contains("\"with\":[\"Apple\",\"Shop\"]") && hover.toString().contains("\"text\":\"Shop\""), "modified vanilla/NBT");
        String old = "{\"text\":\"\",\"hoverEvent\":{\"action\":\"show_text\",\"value\":\"Shop\"}}";
        String modern = old.replace("hoverEvent", "hover_event");
        equal(modern.replace("Shop", "商店"), TextComponents.translateJson(modern, s -> "商店"));
        equal(old.replace("Shop", "商店"), TextComponents.translateJson(old, s -> "商店"));
        for (String data : new String[]{old.replace("Shop", "/msg Apple hello"), old.replace("Shop", "{id:Shop}"), old.replace("Shop", "minecraft:stone"),
                old.replace("\"Shop\"", "[\"Password: \",\"hidden\"]"), old.replace("show_text", "show_entity"),
                "{\"text\":\"Apple\",\"clickEvent\":{\"action\":\"suggest_command\",\"value\":\"/msg Apple \"}}",
                "{\"text\":\"Apple\",\"insertion\":\"Apple\"}", "{\"nbt\":\"Shop\",\"text\":\"Shop\",\"extra\":[\"Shop\"]}"}) {
            equal(data, TextComponents.translateJson(data, FORBIDDEN));
            equal(data, TextComponents.limitSubtitle(data, 1, 2));
        }
    }
}
