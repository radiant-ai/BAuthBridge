package fun.milkyway.bauthbridge.proxy.command;

import fun.milkyway.bauthbridge.proxy.config.BridgeConfig;
import fun.milkyway.bauthbridge.proxy.routing.RouteKind;
import fun.milkyway.bauthbridge.proxy.routing.Router;
import fun.milkyway.bauthbridge.proxy.session.SessionRegistry;
import net.md_5.bungee.api.CommandSender;
import net.md_5.bungee.api.connection.ProxiedPlayer;
import net.md_5.bungee.api.plugin.Command;
import org.jetbrains.annotations.NotNull;

/** /lobby and /hub: the global fallback server, or its fallback chain if it is down. No permission needed. */
public final class LobbyCommand extends Command {

    private final BridgeConfig config;
    private final SessionRegistry sessions;
    private final Router router;

    public LobbyCommand(@NotNull BridgeConfig config, @NotNull SessionRegistry sessions, @NotNull Router router) {
        super("lobby", null, "hub");
        this.config = config;
        this.sessions = sessions;
        this.router = router;
    }

    @Override
    public void execute(@NotNull CommandSender sender, @NotNull String @NotNull [] args) {
        if (!(sender instanceof ProxiedPlayer player)) {
            return;
        }
        var session = sessions.get(player);
        if (session == null || !session.isAuthorized()) {
            return;
        }
        router.start(session, RouteKind.REQUESTED, config.globalFallback());
    }
}
