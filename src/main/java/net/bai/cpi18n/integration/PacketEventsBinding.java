package net.bai.cpi18n.integration;

import cn.comicalpixel.cpi18n.Cpi18n;
import cn.comicalpixel.cpi18n.protocol.PacketEventsTranslator;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.PacketEventsAPI;

/** Only resolved after Bukkit confirms PacketEvents is enabled; this method's descriptor is core-only. */
public final class PacketEventsBinding {
    private PacketEventsBinding() {}

    public static PacketBackend create(Cpi18n plugin) {
        PacketEventsAPI<?> api = PacketEvents.getAPI();
        if (api == null || !api.isInitialized() || api.isTerminated()) {
            throw new IllegalStateException("PacketEvents API 未初始化或已关闭");
        }
        return new PacketEventsTranslator(plugin);
    }
}
