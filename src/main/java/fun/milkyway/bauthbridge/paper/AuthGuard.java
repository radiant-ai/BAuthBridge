package fun.milkyway.bauthbridge.paper;

import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Who has logged in on this auth server. Everyone is unauthenticated until BaronessAuth fires a login, session or
 * register event for them, and becomes unauthenticated again on quit. Kept separately from BaronessAuth's own state on
 * purpose: its query is created after join, and its freeze misses several actions (see {@link GuardListener}).
 */
public final class AuthGuard {

    private final Set<UUID> authenticated = ConcurrentHashMap.newKeySet();

    public boolean isGuarded(@Nullable Player player) {
        return player != null && !authenticated.contains(player.getUniqueId());
    }

    void markAuthenticated(@NotNull Player player) {
        authenticated.add(player.getUniqueId());
    }

    void forget(@NotNull Player player) {
        authenticated.remove(player.getUniqueId());
    }
}
