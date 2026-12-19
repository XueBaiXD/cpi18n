package cn.comicalpixel.cpi18n.listener;

import cn.comicalpixel.cpi18n.Cpi18n;
import cn.comicalpixel.cpi18n.translate.TranslationService;
import net.bai.cpi18n.translate.ChatEcho;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerJoinEvent;

import java.util.regex.Pattern;

/**
 * 玩家语言设置的生命周期管理。
 */
public final class PlayerListener implements Listener {

    private static final Pattern NICK_COMMAND = Pattern.compile("(?i)^/(?:[a-z0-9_.-]+:)?(?:nick|nickname|unnick|realname|enick)(?:\\s|$)");
    private final Cpi18n plugin;

    public PlayerListener(Cpi18n plugin) {
        this.plugin = plugin;
        for (Player player : plugin.getServer().getOnlinePlayers()) rememberDisplay(player);
    }

    private void rememberDisplay(Player player) {
        plugin.getPlayerNames().updateDisplayName(player.getName(), player.getDisplayName());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoinDisplay(PlayerJoinEvent event) {
        rememberDisplay(event.getPlayer());
    }

    @EventHandler
    public void onPreLogin(AsyncPlayerPreLoginEvent event) {
        // 登录前（异步线程）就把语言读出来，保证进服第一批数据包按玩家语言翻译
        plugin.loadPlayerLocaleBlocking(event.getUniqueId());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) {
        plugin.getPlayerNames().join(event.getPlayer().getName());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        plugin.getPlayerNames().quit(event.getPlayer().getName());
        plugin.getLanguageManager().forget(event.getPlayer().getUniqueId());
        TranslationService service = plugin.getTranslationService();
        if (service != null) service.forget(event.getPlayer().getUniqueId());
        if (plugin.getPacketTranslator() != null) {
            plugin.getPacketTranslator().forget(event.getPlayer().getUniqueId());
        }
    }

    /**
     * 玩家发送的聊天内容永不翻译：记录发言人与原文，
     * 聊天插件改用 SYSTEM 位置转发时同样保持原文。
     * <p>
     * 必须用 LOWEST 且不忽略已取消事件：不少聊天插件会在事件里取消原消息并
     * 立即自行发送带前缀的聊天行（如 "[初来乍到]XiaoL789zx<Hello"），
     * 如果等到 MONITOR 才记录，这条包已经被翻译发出去了。
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncPlayerChatEvent event) {
        TranslationService service = plugin.getTranslationService();
        if (service == null) {
            return;
        }
        // Only exempt chat, not a coincidentally identical item/GUI label seen by other players.
        String name = event.getPlayer().getName();
        service.exemptPlayerChat(name, event.getMessage());
        // Async chat must not read display state from the permissions/nickname plugin.
        String nickname = plugin.getPlayerNames().nickname(name);
        if (nickname != null) service.exemptPlayerChat(nickname, event.getMessage());
    }

    /**
     * 玩家输入的指令文本永不翻译（部分聊天/记录插件会把指令回显到聊天栏）。
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        TranslationService service = plugin.getTranslationService();
        String command = event.getMessage();
        if (service != null && !ChatEcho.isPrivateMessage(command)) service.exemptPlayerCommand(event.getPlayer().getUniqueId(), command);
        Player player = event.getPlayer();
        rememberDisplay(player);
        if (NICK_COMMAND.matcher(command).find()) {
            // Observe the actual result after command dispatch; it may have been cancelled or denied.
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (player.isOnline()) rememberDisplay(player);
            });
        }
    }
}
