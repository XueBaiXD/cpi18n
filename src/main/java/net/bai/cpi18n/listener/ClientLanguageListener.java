package net.bai.cpi18n.listener;

import cn.comicalpixel.cpi18n.Cpi18n;
import cn.comicalpixel.cpi18n.lang.LanguageManager;
import net.bai.cpi18n.FeatureManager;
import net.bai.cpi18n.nms.NmsAccess;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerEvent;
import org.bukkit.event.player.PlayerJoinEvent;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.UUID;

/** 根据 Minecraft 客户端 locale 自动选择已安装的语言包。 */
public final class ClientLanguageListener implements Listener {
    // Relative delays: 20, 60 and 160 ticks after join; no permanent polling task.
    private static final long[] DELAYS = {20L, 40L, 100L};
    private final Cpi18n plugin;
    private final Set<Player> queued = Collections.synchronizedSet(
            Collections.newSetFromMap(new IdentityHashMap<Player, Boolean>()));
    public ClientLanguageListener(Cpi18n plugin) { this.plugin = plugin; }

    public void register() {
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        try {
            // Keep the 1.8 classpath valid: the event does not exist on those servers.
            Class<? extends PlayerEvent> change = Class.forName("org.bukkit.event.player.PlayerLocaleChangeEvent",
                    false, PlayerEvent.class.getClassLoader()).asSubclass(PlayerEvent.class);
            plugin.getServer().getPluginManager().registerEvent(change, this, EventPriority.MONITOR, (listener, event) -> {
                if (!change.isInstance(event)) return;
                Player player = change.cast(event).getPlayer();
                if (queued.add(player)) {
                    // Some implementations publish the event before updating the player setting.
                    plugin.getServer().getScheduler().runTask(plugin, () -> {
                        queued.remove(player);
                        probe(player);
                    });
                }
            }, plugin);
        } catch (ClassNotFoundException | RuntimeException | LinkageError unavailable) {
            // The bounded join probes also work without this optional Bukkit event.
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        probeAfterJoin(event.getPlayer());
    }

    public void probeAfterJoin(Player player) {
        if (!plugin.getLanguageManager().hasSelectedLocale(player.getUniqueId())) schedule(player, 0);
    }

    private void schedule(Player player, int attempt) {
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (probe(player) && attempt + 1 < DELAYS.length) schedule(player, attempt + 1);
        }, DELAYS[attempt]);
    }

    private boolean probe(Player player) {
        UUID id = player.getUniqueId();
        if (!player.isOnline() || plugin.getServer().getPlayer(id) != player) return false;
        LanguageManager languages = plugin.getLanguageManager();
        FeatureManager features = plugin.getFeatureManager();
        if (features == null || languages.hasSelectedLocale(id) || features.isLanguageLocked(id)) return false;
        String code = NmsAccess.clientLanguage(player);
        if (code != null) {
            String before = languages.getPlayerLocale(id);
            languages.applyClientLocale(id, languages.hasLocale(code) ? code : FeatureManager.mapClientLanguage(code));
            if (!before.equals(languages.getPlayerLocale(id)) && plugin.getPacketTranslator() != null) {
                plugin.getPacketTranslator().refreshPlayer(player);
            }
        }
        // Even a valid early en_US may just be the server's initial value.
        return true;
    }
}
