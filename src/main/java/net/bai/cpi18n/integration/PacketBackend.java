package net.bai.cpi18n.integration;

import org.bukkit.entity.Player;
import java.util.UUID;

/** The core-facing packet contract must not mention any optional PacketEvents/Adventure types. */
public interface PacketBackend {
    /** Optional in-memory handoff during /cpi18n reload. Never carries queued packets or worker tasks. */
    interface Views { }
    default Views snapshotViews() { return null; }
    default void restoreViews(Views views) { }
    void register();
    void forget(UUID playerId);
    void refreshPlayer(Player player);
    void shutdown();
}
