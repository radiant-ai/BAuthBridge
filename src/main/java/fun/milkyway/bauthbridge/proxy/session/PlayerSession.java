package fun.milkyway.bauthbridge.proxy.session;

import fun.milkyway.bauthbridge.proxy.routing.Route;
import net.md_5.bungee.api.connection.ProxiedPlayer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * State of one proxy connection. It starts unauthorized for every new connection and dies with it, so an
 * authorization can never outlive the connection it was granted to. Guard mutations with {@code synchronized(this)}.
 */
public final class PlayerSession {

    private final ProxiedPlayer player;
    private boolean authorized;
    private @Nullable Route route;

    public PlayerSession(@NotNull ProxiedPlayer player) {
        this.player = player;
    }

    public @NotNull ProxiedPlayer player() {
        return player;
    }

    public synchronized boolean isAuthorized() {
        return authorized;
    }

    /** @return false if the session was already authorized */
    public synchronized boolean authorize() {
        if (authorized) {
            return false;
        }
        authorized = true;
        return true;
    }

    public synchronized @Nullable Route route() {
        return route;
    }

    public synchronized void route(@Nullable Route route) {
        this.route = route;
    }
}
