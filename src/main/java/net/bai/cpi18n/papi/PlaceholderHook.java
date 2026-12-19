package net.bai.cpi18n.papi;

import cn.comicalpixel.cpi18n.Cpi18n;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.event.server.PluginEnableEvent;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.InvocationTargetException;
import java.util.logging.Level;

/** Bukkit 主线程上的可选接入点。即使没有 PAPI，Bukkit 也可以反射本监听器的所有成员。 */
public final class PlaceholderHook implements Listener, AutoCloseable {
    private static final String PAPI = "PlaceholderAPI";
    private final Cpi18n plugin;
    private boolean started;
    private Plugin provider;
    private Binding binding;

    public PlaceholderHook(Cpi18n plugin) {
        this.plugin = plugin;
    }

    /** PAPI 无需先于本插件启用。多次调用不会重复安装监听器或扩展。 */
    public void start() {
        if (!started) {
            plugin.getServer().getPluginManager().registerEvents(this, plugin);
            started = true;
        }
        connect(plugin.getServer().getPluginManager().getPlugin(PAPI));
    }

    @EventHandler
    public void onEnable(PluginEnableEvent event) {
        if (started && PAPI.equalsIgnoreCase(event.getPlugin().getName())) connect(event.getPlugin());
    }

    @EventHandler
    public void onDisable(PluginDisableEvent event) {
        if (event.getPlugin() == provider) disconnect();
    }

    /** 管理命令查询的是当前槽位的实际所有者，不是“曾调用过注册”的历史标志。 */
    public boolean isRegistered() {
        if (binding == null || !provider.isEnabled()) return false;
        try {
            return binding.ownsSlot();
        } catch (RuntimeException | LinkageError error) {
            log("无法检查 PlaceholderAPI 注册状态", error);
            return false;
        }
    }

    @Override
    public void close() {
        if (!started) return;
        started = false;
        HandlerList.unregisterAll(this);
        disconnect();
    }

    private void connect(Plugin enabled) {
        if (enabled == null || !enabled.isEnabled()) {
            disconnect();
            return;
        }
        if (enabled != provider) disconnect();
        try {
            if (binding == null) {
                // 唯一的延迟加载边界；扩展类、PAPI 事件类型均不出现在 core 的符号引用中。
                Class<? extends Binding> type = Class.forName("net.bai.cpi18n.papi.PapiRegistration", true,
                        PlaceholderHook.class.getClassLoader()).asSubclass(Binding.class);
                binding = type.getConstructor(Cpi18n.class, Plugin.class).newInstance(plugin, enabled);
                provider = enabled;
                binding.listen();
            }
            binding.reconcile();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            disconnect();
            log("PlaceholderAPI 接入失败，不影响语言功能", error);
        }
    }

    private void disconnect() {
        Binding old = binding;
        binding = null;
        provider = null;
        if (old != null) {
            try {
                old.close();
            } catch (RuntimeException | LinkageError error) {
                log("释放 PlaceholderAPI 接入失败", error);
            }
        }
    }

    private void log(String message, Throwable error) {
        Throwable cause = error instanceof InvocationTargetException && error.getCause() != null
                ? error.getCause() : error;
        plugin.getLogger().log(Level.WARNING, message, cause);
    }

    interface Binding {
        void listen();
        void reconcile();
        boolean ownsSlot();
        void close();
    }
}
