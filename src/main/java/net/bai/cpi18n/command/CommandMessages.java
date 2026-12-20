package net.bai.cpi18n.command;

import cn.comicalpixel.cpi18n.Cpi18n;
import cn.comicalpixel.cpi18n.lang.LanguageManager;
import cn.comicalpixel.cpi18n.translate.TranslationService;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Formats command text in the recipient's language and exempts the result from packet translation. */
public final class CommandMessages {
    private final Cpi18n plugin;

    public CommandMessages(Cpi18n plugin) {
        this.plugin = plugin;
    }

    public String text(CommandSender sender, String key, String... placeholders) {
        LanguageManager languages = plugin.getLanguageManager();
        String locale = sender instanceof Player ? languages.getPlayerLocale(((Player) sender).getUniqueId())
                : languages.getDefaultLocale();
        return languages.message(locale, "command." + key, placeholders);
    }

    boolean require(CommandSender sender, String permission) {
        if (sender.hasPermission(permission)) return true;
        send(sender, "permission-required", "permission", permission);
        return false;
    }

    public void send(CommandSender sender, String key, String... placeholders) {
        sendFormatted(sender, text(sender, key, placeholders));
    }

    /** Keep free-form results out of both immediate and ordered chat translation. */
    void sendLocal(CommandSender sender, String key, String... placeholders) {
        send(sender, key, placeholders);
    }

    void sendFormatted(CommandSender sender, String message) {
        exempt(sender, message);
        sender.sendMessage(message);
    }

    /** Denominator includes both provisional results and original text, never just successful translations. */
    static int readyPercent(long[] counts) {
        if (counts == null || counts.length < 3 || counts[0] < 0 || counts[1] < 0 || counts[2] < 0) return -1;
        double total = (double) counts[0] + counts[1] + counts[2];
        return total == 0 ? -1 : (int) (100.0 * counts[0] / total);
    }

    List<String> sceneLines(CommandSender sender, Map<String, long[]> snapshot) {
        List<String> lines = new ArrayList<>();
        for (Map.Entry<String, long[]> row : snapshot.entrySet()) {
            long[] counts = row.getValue();
            int percent = readyPercent(counts);
            if (percent < 0) continue;
            String scene = FeatureCommandRouter.CONTEXTS.contains(row.getKey()) ? row.getKey() : "other";
            if (lines.isEmpty()) lines.add(text(sender, "scenes.header"));
            lines.add(text(sender, "scenes.row", "scene", text(sender, "scenes." + scene),
                    "rate", String.valueOf(percent), "ready", String.valueOf(counts[0]),
                    "partial", String.valueOf(counts[1]), "fallback", String.valueOf(counts[2])));
        }
        if (lines.isEmpty()) lines.add(text(sender, "scenes.empty"));
        return lines;
    }

    public void helpLink(CommandSender sender, String key, String command, boolean navigate, String... placeholders) {
        String message = text(sender, key, placeholders);
        exempt(sender, message);
        if (sender instanceof Player && ChatLink.API != null
                && ChatLink.API.send((Player) sender, message, command, navigate)) return;
        sender.sendMessage(message);
    }

    private void exempt(CommandSender sender, String message) {
        TranslationService service = plugin.getTranslationService();
        if (!(sender instanceof Player) || service == null) return;
        UUID recipient = ((Player) sender).getUniqueId();
        for (String line : message.split("\n")) {
            // Free-form output must not exempt individual terms, even for the recipient.
            service.exemptLine(recipient, line);
        }
    }

    // Spigot provides Bungee chat at runtime. Some Bukkit implementations only support plain messages.
    private static final class ChatLink {
        static final ChatLink API = load();
        final Method parse, setClick, send;
        final Constructor<?> click;
        final Object suggest, run;

        ChatLink() throws ReflectiveOperationException {
            Class<?> base = Class.forName("net.md_5.bungee.api.chat.BaseComponent");
            Class<?> text = Class.forName("net.md_5.bungee.api.chat.TextComponent");
            Class<?> event = Class.forName("net.md_5.bungee.api.chat.ClickEvent");
            Class<?> action = Class.forName("net.md_5.bungee.api.chat.ClickEvent$Action");
            parse = text.getMethod("fromLegacyText", String.class);
            setClick = base.getMethod("setClickEvent", event);
            send = Player.Spigot.class.getMethod("sendMessage", Array.newInstance(base, 0).getClass());
            click = event.getConstructor(action, String.class);
            suggest = action.getField("SUGGEST_COMMAND").get(null);
            run = action.getField("RUN_COMMAND").get(null);
        }

        static ChatLink load() {
            try {
                return new ChatLink();
            } catch (ReflectiveOperationException | LinkageError unavailable) {
                return null;
            }
        }

        boolean send(Player player, String message, String command, boolean navigate) {
            try {
                Player.Spigot chat = player.spigot();
                if (chat == null) return false;
                Object[] parts = (Object[]) parse.invoke(null, message);
                Object event = click.newInstance(navigate ? run : suggest, command);
                for (Object part : parts) setClick.invoke(part, event);
                send.invoke(chat, (Object) parts);
                return true;
            } catch (ReflectiveOperationException | UnsupportedOperationException | LinkageError unavailable) {
                return false;
            }
        }
    }
}
