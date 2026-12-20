package fun.milkyway.bauthbridge.proxy.session;

import net.md_5.bungee.api.connection.ProxiedPlayer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Sessions of connected players. A session is bound to the {@link ProxiedPlayer} instance, not just the UUID, so a
 * lookup for a new connection of the same player never returns the state of an old one.
 */
public final class SessionRegistry {

    private final Map<ProxiedPlayer, PlayerSession> sessions = new ConcurrentHashMap<>();

    public @NotNull PlayerSession open(@NotNull ProxiedPlayer player) {
        var session = new PlayerSession(player);
        sessions.put(player, session);
        return session;
    }

    public @Nullable PlayerSession close(@NotNull ProxiedPlayer player) {
        return sessions.remove(player);
    }

    public @Nullable PlayerSession get(@NotNull ProxiedPlayer player) {
        return sessions.get(player);
    }

    public boolean isAuthorized(@NotNull ProxiedPlayer player) {
        var session = sessions.get(player);
        return session != null && session.isAuthorized();
    }
}
