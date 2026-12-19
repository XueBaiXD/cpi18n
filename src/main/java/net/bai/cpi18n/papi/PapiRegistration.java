package net.bai.cpi18n.papi;

import cn.comicalpixel.cpi18n.Cpi18n;
import me.clip.placeholderapi.PlaceholderAPIPlugin;
import me.clip.placeholderapi.events.ExpansionsLoadedEvent;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import me.clip.placeholderapi.expansion.manager.LocalExpansionManager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;

import java.util.logging.Level;

/** 只在 Bukkit 确认 PAPI 已启用后加载。一个 binding 对应一个 provider 和一个扩展对象。 */
public final class PapiRegistration implements PlaceholderHook.Binding, Listener {
    private final Cpi18n plugin;
    private final LocalExpansionManager manager;
    private final Cpi18nPlaceholder expansion;
    private boolean closed;
    private boolean registering;

    public PapiRegistration(Cpi18n plugin, Plugin provider) {
        this.plugin = plugin;
        // 锁定本次启用实例的 manager；释放时不查可能已清空或指向其他实例的全局 singleton。
        this.manager = ((PlaceholderAPIPlugin) provider).getLocalExpansionManager();
        this.expansion = new Cpi18nPlaceholder(plugin);
    }

    @Override
    public void listen() {
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onExpansionsLoaded(ExpansionsLoadedEvent event) {
        // 2.11.6 的磁盘扫描异步完成后，主线程才会收到此事件；不要假设延迟一 tick 就已完成。
        reconcile();
    }

    @Override
    public boolean ownsSlot() {
        // PlaceholderExpansion.equals/isRegistered 会按 id、作者、版本比较，并非对象身份。
        return !closed && manager.getExpansion(expansion.getIdentifier()) == expansion;
    }

    @Override
    public void reconcile() {
        if (closed || registering) return;
        registering = true;
        try {
            PlaceholderExpansion current = manager.getExpansion(expansion.getIdentifier());
            if (current == expansion) return;
            if (current != null) {
                plugin.getLogger().warning("PlaceholderAPI 标识符 cpi18n 已被其他扩展使用，保留原扩展。");
                return;
            }
            // 2.11.6 PlaceholderExpansion.register() 直接返回此调用。INTERNAL 不检查冲突，
            // 遇到旧对象会主动移除它；因此上面的槽位检查不能省，false（如事件被取消）也不是成功。
            boolean accepted = manager.register(expansion);
            if (closed) { // 注册事件中宿主也可能被关闭；PAPI 在事件返回后才写入映射。
                releaseOwned();
            } else if (!accepted) {
                plugin.getLogger().warning("PlaceholderAPI 拒绝注册 cpi18n（register 返回 false）。");
            } else if (ownsSlot()) {
                plugin.getLogger().info("PlaceholderAPI 变量已注册。");
            } else {
                plugin.getLogger().warning("PlaceholderAPI 注册后 cpi18n 槽位不属于本插件。");
            }
        } catch (RuntimeException | LinkageError error) {
            // PAPI 在写入映射之后仍会记日志、访问配置；异常不代表它没有占用槽位。
            try {
                releaseOwned();
            } catch (RuntimeException | LinkageError cleanupError) {
                if (cleanupError != error) error.addSuppressed(cleanupError);
            }
            plugin.getLogger().log(Level.WARNING, "PlaceholderAPI 变量注册失败，不影响语言功能", error);
        } finally {
            registering = false;
        }
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        HandlerList.unregisterAll(this);
        releaseOwned();
    }

    private void releaseOwned() {
        // 2.11.6 的 unregister 只按 identifier 删除；禁止对已被替换或移除的对象调用。
        if (manager.getExpansion(expansion.getIdentifier()) == expansion && !manager.unregister(expansion)) {
            plugin.getLogger().warning("PlaceholderAPI 未注销本次 cpi18n 扩展（unregister 返回 false）。");
        }
    }
}
