package cn.comicalpixel.cpi18n.protocol;

import cn.comicalpixel.cpi18n.Cpi18n;
import net.bai.cpi18n.integration.PacketBackend;
import net.bai.cpi18n.integration.PacketEventsBinding;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import java.util.UUID;
import java.util.logging.Level;

/** Keeps the original public API loadable even when PacketEvents/Adventure are not installed. */
public final class PacketTranslator {
    private final Cpi18n plugin;
    private volatile PacketBackend backend;

    public PacketTranslator(Cpi18n plugin) { this.plugin = plugin; }

    public void register() { register(null); }

    public PacketBackend.Views snapshotViews() {
        PacketBackend active = backend;
        return active == null ? null : active.snapshotViews();
    }

    public void register(PacketBackend.Views views) {
        if (backend != null) return;
        if (!plugin.getConfig().getBoolean("packets.enabled", true)) {
            plugin.getLogger().info("packets.enabled=false：不注册任何数据包监听器。");
            return;
        }
        Plugin provider = null;
        for (Plugin installed : plugin.getServer().getPluginManager().getPlugins()) {
            if ("packetevents".equalsIgnoreCase(installed.getName())) { provider = installed; break; }
        }
        if (provider == null || !provider.isEnabled()) {
            plugin.getLogger().info("未启用 PacketEvents，跳过发包翻译；命令和语言菜单仍然可用。");
            return;
        }
        PacketBackend candidate = null;
        try {
            // The factory's public descriptor contains core types only. Optional symbols live behind it.
            candidate = PacketEventsBinding.create(plugin);
            if (views != null) candidate.restoreViews(views);
            candidate.register();
            backend = candidate;
            plugin.getLogger().info("已接入 PacketEvents " + provider.getDescription().getVersion() + "，发包翻译已开启。");
        } catch (RuntimeException | LinkageError error) {
            if (candidate != null) close(candidate);
            backend = null;
            plugin.getLogger().log(Level.WARNING, "PacketEvents 不兼容或未就绪，仅停用发包翻译；请手动检查版本。", error);
        }
    }

    public boolean isActive() { return backend != null; }
    public void refreshPlayer(Player player) {
        PacketBackend active = backend;
        if (active != null) active.refreshPlayer(player);
    }
    public void forget(UUID playerId) {
        PacketBackend active = backend;
        if (active != null) active.forget(playerId);
    }
    public void shutdown() {
        PacketBackend old = backend;
        backend = null;
        if (old != null) close(old);
    }
    private void close(PacketBackend old) {
        try { old.shutdown(); }
        catch (RuntimeException | LinkageError error) {
            plugin.getLogger().log(Level.WARNING, "释放发包监听器失败", error);
        }
    }
}
