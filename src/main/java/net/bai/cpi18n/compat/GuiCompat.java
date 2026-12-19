package net.bai.cpi18n.compat;

import cn.comicalpixel.cpi18n.lang.LanguageManager;
import cn.comicalpixel.cpi18n.lang.LocaleDefinition;
import cn.comicalpixel.cpi18n.translate.TranslationService;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

/** Bukkit GUI differences; intentionally no InventoryView, Sound, registry or optional-plugin linkage. */
public final class GuiCompat {
    private static final int SHORT_TITLE_LIMIT = 32;
    private static final int MINOR = minecraftMinor(Bukkit.getBukkitVersion());

    private GuiCompat() { }

    // getBukkitVersion() starts with the game version (1.8.8-R..., 1.21.11-R..., 26.1.2-...).
    // Unrecognized forks get the conservative title limit; a missing client sound is only cosmetic.
    private static int minecraftMinor(String version) {
        if (version != null) {
            String[] parts = version.split("[.\\-]", 3);
            try {
                int major = Integer.parseInt(parts[0]);
                if (major > 1) return Integer.MAX_VALUE;
                if (major == 1 && parts.length > 1) return Integer.parseInt(parts[1]);
            } catch (NumberFormatException ignored) { }
        }
        return 8;
    }

    public static String title(String base) {
        return titleWithSuffix(base, "");
    }

    public static String pageTitle(String base, int page, int pageCount) {
        return titleWithSuffix(base, " §3(" + page + "/" + pageCount + ")");
    }

    private static String titleWithSuffix(String base, String suffix) {
        if (base == null) base = "";
        // 1.8-era inventories count Java chars, including formatting, not visible glyphs.
        int budget = SHORT_TITLE_LIMIT - suffix.length();
        if (MINOR < 14 && base.length() > budget) {
            int end = budget;
            while (end > 0 && (base.charAt(end - 1) == '§' || Character.isHighSurrogate(base.charAt(end - 1)))) {
                end--;
            }
            base = base.substring(0, end);
        }
        return base + suffix;
    }

    /** Player's String overload exists on both sides of the Sound enum -> registry/interface change. */
    public static void click(Player player, float volume, float pitch) {
        player.playSound(player.getLocation(), MINOR <= 8 ? "random.click" : "ui.button.click", volume, pitch);
    }

    public static void pling(Player player) {
        String key = MINOR <= 8 ? "note.pling" : MINOR < 13 ? "block.note.pling" : "block.note_block.pling";
        player.playSound(player.getLocation(), key, 1.0F, 1.5F);
    }

    /** Both language menus use the same configurable book and selection state. */
    public static ItemStack languageBook(LanguageManager languageManager, TranslationService service,
                                         LocaleDefinition definition, String viewerLocale, boolean selected, java.util.UUID viewer) {
        ItemStack item = localeIcon(definition.getIcon(), selected);
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return item;
        String label = definition.getDisplayName();
        if (label == null || label.trim().isEmpty()) label = definition.getCode();
        String name = languageManager.message(viewerLocale, selected ? "gui.selected-name" : "gui.name",
                "name", ChatColor.translateAlternateColorCodes('&', label),
                "code", definition.getCode());
        meta.setDisplayName(name);
        List<String> lore = new ArrayList<String>();
        String codeLine = languageManager.message(viewerLocale, "gui.code", "code", definition.getCode());
        if (!codeLine.isEmpty()) lore.add(codeLine);
        String description = definition.getDescription();
        if (description != null && !description.trim().isEmpty()) {
            if (!lore.isEmpty()) lore.add("");
            String colored = ChatColor.translateAlternateColorCodes('&', description);
            for (String line : colored.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1)) {
                lore.add(line.isEmpty() || line.startsWith("§") ? line : "§f" + line);
            }
        }
        String hint = languageManager.message(viewerLocale, selected ? "gui.selected" : "gui.click");
        if (!hint.isEmpty()) {
            if (!lore.isEmpty() && !lore.get(lore.size() - 1).isEmpty()) lore.add("");
            lore.add(hint);
        }
        meta.setLore(lore);
        item.setItemMeta(meta);
        if (service != null) {
            service.exemptLegacy(viewer, name);
            for (String line : lore) service.exemptLegacy(viewer, line);
        }
        return item;
    }

    public static ItemStack localeIcon(Material configured, boolean selected) {
        return new ItemStack(selected ? Material.ENCHANTED_BOOK
                : configured == null || configured == Material.AIR ? Material.BOOK : configured);
    }

    /** Resolve names rather than linking either era's field; damage 7 is grey only before flattening. */
    @SuppressWarnings("deprecation")
    public static void fill(Inventory inventory) {
        Material material = Material.getMaterial("GRAY_STAINED_GLASS_PANE");
        ItemStack pane;
        if (material != null) {
            pane = new ItemStack(material);
        } else {
            material = Material.getMaterial("STAINED_GLASS_PANE");
            if (material == null) return;
            pane = new ItemStack(material, 1, (short) 7);
        }
        ItemMeta meta = pane.getItemMeta();
        if (meta != null) {
            meta.setDisplayName("§3 ");
            pane.setItemMeta(meta);
        }
        for (int slot = 0; slot < inventory.getSize(); slot++) inventory.setItem(slot, pane);
    }
}
