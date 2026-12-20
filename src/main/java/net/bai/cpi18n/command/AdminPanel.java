package net.bai.cpi18n.command;

import cn.comicalpixel.cpi18n.Cpi18n;
import cn.comicalpixel.cpi18n.translate.TranslationService;
import net.bai.cpi18n.compat.GuiCompat;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;

/** A shortcut never derives its command from a title, item, player input or language file. */
final class AdminPanel implements Listener {
    static final String VIEW = "cpi18n.admin";
    private static final int FIRST = 10, CAPACITY = 7, PREVIOUS = 18, CLOSE = 22, NEXT = 26;

    enum Action {
        STATS(Material.COMPASS, "stats"),
        MISSING(Material.PAPER, "missing top"),
        CUSTOM(Material.BOOK, "terms list"),
        CONFLICTS(Material.REDSTONE, "terms conflicts"),
        VALIDATE(Material.EMERALD, "terms validate"),
        LANGUAGES(Material.NAME_TAG, "languages"),
        DEPENDENCY(Material.JUKEBOX, "dependency"),
        DOCTOR(Material.BLAZE_ROD, "doctor"),
        CACHE(Material.CHEST, "cache"),
        PROTECT(Material.IRON_CHESTPLATE, "protect list"),
        DEBUG(Material.TORCH, "debug");

        final Material icon;
        final String command, permission;

        Action(Material icon, String command) {
            this.icon = icon;
            this.command = command;
            this.permission = "cpi18n." + command.split(" ")[0];
        }

        static List<Action> visible(CommandSender sender) {
            List<Action> result = new ArrayList<>();
            if (sender.hasPermission(VIEW)) {
                for (Action action : values()) if (sender.hasPermission(action.permission)) result.add(action);
            }
            return result;
        }
    }

    private final Cpi18n plugin;
    private final CommandMessages messages;
    private final BiConsumer<CommandSender, String[]> route;
    private final Set<Page> open = new HashSet<>();

    AdminPanel(Cpi18n plugin, CommandMessages messages, BiConsumer<CommandSender, String[]> route) {
        this.plugin = plugin;
        this.messages = messages;
        this.route = route;
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    boolean handle(CommandSender sender, String[] args) {
        if (!messages.require(sender, VIEW)) return true;
        if (!(sender instanceof Player)) messages.send(sender, "player-only");
        else if (args.length != 1) messages.send(sender, "help.entries.admin");
        else show((Player) sender, 0);
        return true;
    }

    static final class Page implements InventoryHolder {
        final UUID viewer;
        final int index, pages;
        private final Action[] actions = new Action[CAPACITY];
        Inventory inventory;
        boolean pending;

        Page(UUID viewer, int requested, List<Action> allowed) {
            this.viewer = viewer;
            pages = Math.max(1, (allowed.size() + CAPACITY - 1) / CAPACITY);
            index = Math.max(0, Math.min(requested, pages - 1));
            int start = index * CAPACITY;
            int size = Math.min(CAPACITY, allowed.size() - start);
            for (int i = 0; i < size; i++) actions[(CAPACITY - size) / 2 + i] = allowed.get(start + i);
        }

        @Override public Inventory getInventory() { return inventory; }

        Action at(int slot) {
            return slot >= FIRST && slot < FIRST + CAPACITY ? actions[slot - FIRST] : null;
        }

        boolean accepts(UUID player, ClickType click, InventoryAction action) {
            return !pending && viewer.equals(player) && click == ClickType.LEFT && action == InventoryAction.PICKUP_ALL;
        }
    }

    private void show(Player player, int index) {
        List<Action> allowed = Action.visible(player);
        Page page = new Page(player.getUniqueId(), index, allowed);
        String title = GuiCompat.pageTitle(messages.text(player, "admin.title"), page.index + 1, page.pages);
        exempt(player, title);
        Inventory top = plugin.getServer().createInventory(page, 27, title);
        page.inventory = top;
        for (int i = 0; i < CAPACITY; i++) {
            Action action = page.at(FIRST + i);
            if (action == null) continue;
            String key = action.command.replace(' ', '-');
            List<String> lore = new ArrayList<>();
            if (action == Action.STATS) {
                TranslationService service = plugin.getTranslationService();
                if (service == null) lore.add(messages.text(player, "service-unavailable"));
                else lore.addAll(messages.sceneLines(player, service.sceneStats()));
            }
            lore.add(messages.text(player, "admin.hint", "command", "/cpi18n " + action.command));
            top.setItem(FIRST + i, button(player, action.icon, key, lore.toArray(new String[0])));
        }
        if (allowed.isEmpty()) top.setItem(13, button(player, Material.PAPER, "empty"));
        if (page.index > 0) top.setItem(PREVIOUS, button(player, Material.ARROW, "previous"));
        if (page.index + 1 < page.pages) top.setItem(NEXT, button(player, Material.ARROW, "next"));
        top.setItem(CLOSE, button(player, Material.BARRIER, "close"));
        player.openInventory(top);
        if (top.getViewers().contains(player)) open.add(page);
    }

    private ItemStack button(Player player, Material material, String key, String... lore) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            String name = messages.text(player, "admin." + key);
            meta.setDisplayName(name);
            exempt(player, name);
            meta.setLore(Arrays.asList(lore));
            for (String line : lore) exempt(player, line);
            item.setItemMeta(meta);
        }
        return item;
    }

    private void exempt(Player player, String text) {
        TranslationService service = plugin.getTranslationService();
        if (service != null) service.exemptLegacy(player.getUniqueId(), text);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void click(InventoryClickEvent event) {
        InventoryHolder holder = event.getInventory().getHolder();
        if (!(holder instanceof Page)) return;
        boolean blocked = event.isCancelled();
        event.setCancelled(true); // Includes the bottom inventory, outside clicks, hotbar swaps and shift-clicks.
        if (blocked || !(event.getWhoClicked() instanceof Player)) return;
        Page page = (Page) holder;
        Player player = (Player) event.getWhoClicked();
        if (!open.contains(page) || !page.accepts(player.getUniqueId(), event.getClick(), event.getAction())) return;
        int slot = event.getRawSlot();
        Action action = page.at(slot);
        boolean back = slot == PREVIOUS && page.index > 0;
        boolean next = slot == NEXT && page.index + 1 < page.pages;
        if (action == null && slot != CLOSE && !back && !next) return;
        page.pending = true;
        // Do not open/close a view during its inventory transaction. A closed page cannot replay a click.
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            page.pending = false;
            if (!open.contains(page) || !player.isOnline() || !page.inventory.getViewers().contains(player)) return;
            if (slot == CLOSE || !messages.require(player, VIEW)) {
                player.closeInventory();
            } else if (action != null) {
                player.closeInventory();
                if (player.hasPermission(VIEW) && messages.require(player, action.permission)) {
                    route.accept(player, action.command.split(" ")); // the command rechecks its own permission
                }
            } else show(player, page.index + (back ? -1 : 1));
        });
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void drag(InventoryDragEvent event) {
        if (event.getInventory().getHolder() instanceof Page) event.setCancelled(true);
    }

    @EventHandler
    public void close(InventoryCloseEvent event) {
        InventoryHolder holder = event.getInventory().getHolder();
        if (holder instanceof Page && ((Page) holder).viewer.equals(event.getPlayer().getUniqueId())) open.remove(holder);
    }

    @EventHandler
    public void disable(PluginDisableEvent event) {
        if (event.getPlugin() != plugin) return;
        for (Page page : new ArrayList<>(open)) {
            for (HumanEntity viewer : new ArrayList<>(page.inventory.getViewers())) viewer.closeInventory();
        }
        open.clear();
    }
}
