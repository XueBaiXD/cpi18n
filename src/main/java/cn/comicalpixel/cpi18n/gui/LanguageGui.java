package cn.comicalpixel.cpi18n.gui;

import cn.comicalpixel.cpi18n.Cpi18n;
import cn.comicalpixel.cpi18n.lang.LanguageManager;
import cn.comicalpixel.cpi18n.lang.LocaleDefinition;
import cn.comicalpixel.cpi18n.translate.TranslationService;
import net.bai.cpi18n.compat.GuiCompat;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 语言选择 GUI。
 */
public final class LanguageGui implements Listener {

    private static final int SLOTS_PER_ROW = 9;
    private static final int MAX_ITEMS_PER_ROW = 7;

    private final Cpi18n plugin;
    private final LanguageManager languageManager;

    public LanguageGui(Cpi18n plugin) {
        this.plugin = plugin;
        this.languageManager = plugin.getLanguageManager();
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    public void open(Player player) {
        String locale = languageManager.getPlayerLocale(player.getUniqueId());
        int rows = clamp(plugin.getConfig().getInt("gui.rows", 3), 1, 6);
        String title = GuiCompat.title(languageManager.message(locale, "gui.title"));

        Holder holder = new Holder();
        Inventory inventory = Bukkit.createInventory(holder, rows * SLOTS_PER_ROW, title);
        holder.setInventory(inventory);
        render(inventory, holder, locale, player.getUniqueId());

        // GUI 标题本身就是玩家语言，避免被发包翻译再次处理
        TranslationService service = plugin.getTranslationService();
        if (service != null) service.exemptLegacy(player.getUniqueId(), title);
        player.openInventory(inventory);
    }

    private void render(Inventory inventory, Holder holder, String viewerLocale, java.util.UUID viewer) {
        inventory.clear();
        holder.slotLocales.clear();

        if (plugin.getConfig().getBoolean("gui.filler", true)) {
            GuiCompat.fill(inventory);
        }

        List<LocaleDefinition> definitions = new ArrayList<LocaleDefinition>(languageManager.getLocales());
        if (definitions.isEmpty()) {
            return;
        }

        int rowsNeeded = (definitions.size() + MAX_ITEMS_PER_ROW - 1) / MAX_ITEMS_PER_ROW;
        int totalRows = inventory.getSize() / SLOTS_PER_ROW;
        // 旧 GUI 不分页时，至少保证所有语言槽位落在容器内；超过容量的条目交给新分页 GUI。
        int visibleRows = Math.min(totalRows, rowsNeeded);
        int visibleItems = Math.min(definitions.size(), visibleRows * MAX_ITEMS_PER_ROW);
        int firstRow = Math.max(0, (totalRows - visibleRows) / 2);

        int index = 0;
        for (int row = 0; row < visibleRows && index < visibleItems; row++) {
            int inRow = Math.min(MAX_ITEMS_PER_ROW, definitions.size() - row * MAX_ITEMS_PER_ROW);
            int startColumn = (SLOTS_PER_ROW - inRow) / 2;
            for (int column = 0; column < inRow; column++) {
                LocaleDefinition definition = definitions.get(index++);
                int slot = (firstRow + row) * SLOTS_PER_ROW + startColumn + column;
                boolean selected = definition.getCode().equals(viewerLocale);
                ItemStack item = createItem(definition, viewerLocale, selected, viewer);
                inventory.setItem(slot, item);
                holder.slotLocales.put(slot, definition.getCode());
            }
        }
    }

    private ItemStack createItem(LocaleDefinition definition, String viewerLocale, boolean selected, java.util.UUID viewer) {
        return GuiCompat.languageBook(languageManager, plugin.getTranslationService(), definition, viewerLocale, selected, viewer);
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        Inventory top = event.getInventory();
        if (!(top.getHolder() instanceof Holder)) {
            return;
        }
        event.setCancelled(true);

        if (!(event.getWhoClicked() instanceof Player)) {
            return;
        }
        int slot = event.getRawSlot();
        if (slot < 0 || slot >= top.getSize()) {
            return;
        }
        Holder holder = (Holder) top.getHolder();
        String code = holder.slotLocales.get(slot);
        if (code == null) {
            return;
        }

        final Player player = (Player) event.getWhoClicked();
        if (plugin.getFeatureManager() != null && plugin.getFeatureManager().isLanguageLocked(player.getUniqueId())) {
            return;
        }
        languageManager.setPlayerLocale(player.getUniqueId(), code);
        LocaleDefinition definition = languageManager.getLocale(code);
        languageManager.send(player, "command.set", "name",
                definition == null ? code : definition.getDisplayName());
        // 不在 click 事务内关闭或打开视图；玩家若已关窗/离线，不重新弹出。
        plugin.getServer().getScheduler().runTask(plugin, new Runnable() {
            @Override
            public void run() {
                if (player.isOnline() && top.getViewers().contains(player)) open(player);
            }
        });
        GuiCompat.pling(player);
    }

    @EventHandler
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getInventory().getHolder() instanceof Holder) {
            event.setCancelled(true);
        }
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    /**
     * 用于识别本插件的 GUI，并保存槽位到语言的映射。
     */
    private static final class Holder implements InventoryHolder {

        private final Map<Integer, String> slotLocales = new HashMap<Integer, String>();
        private Inventory inventory;

        @Override
        public Inventory getInventory() {
            return inventory;
        }

        void setInventory(Inventory inventory) {
            this.inventory = inventory;
        }
    }
}
