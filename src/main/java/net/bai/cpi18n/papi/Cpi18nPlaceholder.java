package net.bai.cpi18n.papi;

import cn.comicalpixel.cpi18n.Cpi18n;
import cn.comicalpixel.cpi18n.lang.LanguageManager;
import cn.comicalpixel.cpi18n.lang.LocaleDefinition;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

/** Read-only %cpi18n_language_code%, %cpi18n_locale%, %cpi18n_language_name%. */
public final class Cpi18nPlaceholder extends PlaceholderExpansion {
    private final Cpi18n plugin;

    public Cpi18nPlaceholder(Cpi18n plugin) {
        this.plugin = plugin;
    }

    @Override public String getIdentifier() { return "cpi18n"; }
    @Override public String getAuthor() { return "SmallGodGold (cpi18n), XueBaiXD (PlaceholderAPI)"; }
    @Override public String getVersion() { return plugin.getDescription().getVersion(); }
    @Override public boolean persist() { return true; }

    @Override
    public String onRequest(OfflinePlayer player, String params) {
        boolean name = "language_name".equalsIgnoreCase(params);
        if (!name && !"language_code".equalsIgnoreCase(params) && !"locale".equalsIgnoreCase(params)) return null;
        // 离线玩家可能只有 UUID，语言又已在退出时清除；不能以服务器默认值冒充其语言。
        if (player == null || !player.isOnline()) return "";
        LanguageManager languages = plugin.getLanguageManager();
        if (languages == null) return "";
        String code = languages.getPlayerLocale(player.getUniqueId());
        LocaleDefinition definition = code == null ? null : languages.getLocale(code);
        // 语言包全无或 reload 刚移除了该包，不伪造一个不存在的语言。
        if (definition == null) return "";
        return name ? definition.getDisplayName() : definition.getCode();
    }

    @Override
    public String onPlaceholderRequest(Player player, String params) {
        return onRequest(player, params);
    }
}
