package net.bai.cpi18n.gui;

import cn.comicalpixel.cpi18n.Cpi18n;
import cn.comicalpixel.cpi18n.lang.LanguageManager;
import cn.comicalpixel.cpi18n.lang.LocaleDefinition;
import cn.comicalpixel.cpi18n.translate.TranslationService;
import net.bai.cpi18n.compat.GuiCompat;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 语言按配置顺序逐行居中。需要分页时，末行两端用于导航，单行菜单使用两侧空槽。
 *
 * @author XueBaiXD
 */
public final class LanguagePaginationGui implements Listener {

    private static final int COLUMNS = 9;
    private static final int DEFAULT_ROWS = 4;
    private static final int MAX_ROWS = 6;
    private static final int ITEMS_PER_ROW = 7;

    private final Plugin plugin;
    private final LanguageManager languageManager;
    // null for the built-in GUI: /cpi18n reload can change rows without replacing listeners.
    private final Integer fixedRows;
    private final SelectionHandler selectionHandler;

    /** 内置 GUI 读取 gui.rows 和 gui.filler，选中语言后保存并刷新当前页。 */
    public LanguagePaginationGui(Cpi18n plugin) {
        this(plugin, plugin.getLanguageManager(), null, null);
    }

    /** 允许宿主插件指定行数（1–6）和选择行为；handler 为 null 时使用默认行为。 */
    public LanguagePaginationGui(Plugin plugin, LanguageManager languageManager,
                                 int rows, SelectionHandler handler) {
        this(plugin, languageManager, Integer.valueOf(rows), handler);
    }

    private LanguagePaginationGui(Plugin plugin, LanguageManager languageManager,
                                  Integer fixedRows, SelectionHandler handler) {
        if (plugin == null || languageManager == null) {
            throw new IllegalArgumentException("plugin 与 languageManager 不能为 null");
        }
        this.plugin = plugin;
        this.languageManager = languageManager;
        this.fixedRows = fixedRows;
        this.selectionHandler = handler;
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    /** 打开第一页。 */
    public void open(Player player) {
        open(player, 0);
    }

    /** 打开指定页；页码从 0 开始，超出范围时自动钳制。 */
    public void open(Player player, int requestedPage) {
        if (player == null || !player.isOnline()) return;
        List<LocaleDefinition> locales = snapshotLocales();
        int rows = clamp(fixedRows == null ? plugin.getConfig().getInt("gui.rows", DEFAULT_ROWS) : fixedRows, 1, MAX_ROWS);
        int capacity = Math.max(1, rows - 1) * ITEMS_PER_ROW;
        int pageCount = locales.isEmpty() ? 1 : 1 + (locales.size() - 1) / capacity;
        int page = clamp(requestedPage, 0, pageCount - 1);
        String viewerLocale = languageManager.getPlayerLocale(player.getUniqueId());
        String base = languageManager.message(viewerLocale, "gui.title");
        String title = pageCount == 1 ? GuiCompat.title(base) : GuiCompat.pageTitle(base, page + 1, pageCount);

        PagedHolder holder = new PagedHolder(this, page);
        Inventory inventory = Bukkit.createInventory(holder, rows * COLUMNS, title);
        holder.inventory = inventory;
        if (fixedRows == null && plugin.getConfig().getBoolean("gui.filler", false)) {
            GuiCompat.fill(inventory);
        }
        int start = page * capacity;
        int count = Math.min(capacity, locales.size() - start);
        int visibleRows = (count + ITEMS_PER_ROW - 1) / ITEMS_PER_ROW;
        int contentRows = pageCount == 1 ? rows : Math.max(1, rows - 1);
        int firstRow = (contentRows - visibleRows) / 2;
        for (int i = 0; i < count; i++) {
            int row = i / ITEMS_PER_ROW;
            int rowSize = Math.min(ITEMS_PER_ROW, count - row * ITEMS_PER_ROW);
            int slot = (firstRow + row) * COLUMNS + (COLUMNS - rowSize) / 2 + i % ITEMS_PER_ROW;
            LocaleDefinition definition = locales.get(start + i);
            inventory.setItem(slot, createLocaleItem(player, definition,
                    definition.getCode().equals(viewerLocale), viewerLocale));
            holder.localeSlots.put(slot, definition.getCode());
        }
        if (page > 0) {
            holder.previousSlot = (rows - 1) * COLUMNS;
            inventory.setItem(holder.previousSlot, arrow(player, viewerLocale, "gui.previous"));
        }
        if (page + 1 < pageCount) {
            holder.nextSlot = inventory.getSize() - 1;
            inventory.setItem(holder.nextSlot, arrow(player, viewerLocale, "gui.next"));
        }
        if (plugin instanceof Cpi18n) {
            TranslationService service = ((Cpi18n) plugin).getTranslationService();
            if (service != null) service.exemptLegacy(player.getUniqueId(), title);
        }
        player.openInventory(inventory);
    }

    private ItemStack createLocaleItem(Player player, LocaleDefinition definition, boolean selected, String viewerLocale) {
        TranslationService translations = plugin instanceof Cpi18n ? ((Cpi18n) plugin).getTranslationService() : null;
        return GuiCompat.languageBook(languageManager, translations, definition, viewerLocale, selected, player.getUniqueId());
    }

    private ItemStack arrow(Player player, String locale, String key) {
        ItemStack item = new ItemStack(Material.ARROW);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            String name = languageManager.message(locale, key + ".name");
            String hint = languageManager.message(locale, key + ".hint");
            List<String> lore = hint.isEmpty() ? Collections.<String>emptyList() : Collections.singletonList(hint);
            meta.setDisplayName(name);
            meta.setLore(lore);
            item.setItemMeta(meta);
            exemptItem(player, name, lore);
        }
        return item;
    }

    private void exemptItem(Player player, String name, List<String> lore) {
        if (!(plugin instanceof Cpi18n)) return;
        TranslationService service = ((Cpi18n) plugin).getTranslationService();
        if (service != null) {
            service.exemptLegacy(player.getUniqueId(), name);
            for (String line : lore) service.exemptLegacy(player.getUniqueId(), line);
        }
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        // InventoryEvent#getInventory() is the upper inventory in old and new Bukkit.
        Inventory top = event.getInventory();
        InventoryHolder owner = top.getHolder();
        if (!(owner instanceof PagedHolder) || ((PagedHolder) owner).gui != this) return;
        event.setCancelled(true);
        int slot = event.getRawSlot();
        if (!(event.getWhoClicked() instanceof Player) || slot < 0 || slot >= top.getSize()) return;
        PagedHolder holder = (PagedHolder) owner;
        Player player = (Player) event.getWhoClicked();
        if (plugin instanceof Cpi18n) {
            Cpi18n main = (Cpi18n) plugin;
            if (main.getFeatureManager() != null && main.getFeatureManager().isLanguageLocked(player.getUniqueId())) {
                return;
            }
        }
        if (slot == holder.previousSlot || slot == holder.nextSlot) {
            boolean previous = slot == holder.previousSlot;
            openNextTick(player, top, holder.page + (previous ? -1 : 1));
            GuiCompat.click(player, 0.7F, previous ? 0.8F : 1.2F);
            return;
        }
        String code = holder.localeSlots.get(slot);
        if (code == null) return;
        if (languageManager.getLocale(code) == null) {
            openNextTick(player, top, holder.page);
            return;
        }
        if (selectionHandler != null) {
            selectionHandler.select(player, code);
            return;
        }
        languageManager.setPlayerLocale(player.getUniqueId(), code);
        LocaleDefinition definition = languageManager.getLocale(code);
        languageManager.send(player, "command.set", "name", definition == null ? code : definition.getDisplayName());
        openNextTick(player, top, holder.page);
        GuiCompat.click(player, 0.8F, 1.5F);
    }

    // Bukkit forbids changing the open view during the InventoryClickEvent transaction.
    private void openNextTick(final Player player, final Inventory source, final int page) {
        plugin.getServer().getScheduler().runTask(plugin, new Runnable() {
            @Override public void run() {
                if (player.isOnline() && source.getViewers().contains(player)) open(player, page);
            }
        });
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        InventoryHolder owner = event.getInventory().getHolder();
        if (owner instanceof PagedHolder && ((PagedHolder) owner).gui == this) event.setCancelled(true);
    }

    private List<LocaleDefinition> snapshotLocales() {
        Collection<LocaleDefinition> locales = languageManager.getLocales();
        return new ArrayList<LocaleDefinition>(locales == null
                ? Collections.<LocaleDefinition>emptyList() : locales);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }


    /** 语言被点击时的回调，便于宿主插件接入自己的持久化逻辑。 */
    public interface SelectionHandler {
        void select(Player player, String languageCode);
    }

    private static final class PagedHolder implements InventoryHolder {
        private final LanguagePaginationGui gui;
        private final int page;
        private final Map<Integer, String> localeSlots = new HashMap<Integer, String>();
        private int previousSlot = -1, nextSlot = -1;
        private Inventory inventory;

        private PagedHolder(LanguagePaginationGui gui, int page) {
            this.gui = gui;
            this.page = page;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }
}
