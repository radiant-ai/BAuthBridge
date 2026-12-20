package fun.milkyway.bauthbridge.proxy.listener;

import fun.milkyway.bauthbridge.common.BridgeProtocol;
import fun.milkyway.bauthbridge.proxy.config.BridgeConfig;
import fun.milkyway.bauthbridge.proxy.routing.RouteKind;
import fun.milkyway.bauthbridge.proxy.routing.Router;
import fun.milkyway.bauthbridge.proxy.session.SessionRegistry;
import net.md_5.bungee.api.connection.ProxiedPlayer;
import net.md_5.bungee.api.connection.Server;
import net.md_5.bungee.api.event.PluginMessageEvent;
import net.md_5.bungee.api.plugin.Listener;
import net.md_5.bungee.event.EventHandler;
import net.md_5.bungee.event.EventPriority;
import org.jetbrains.annotations.NotNull;

import java.util.logging.Logger;

/**
 * Accepts an authorization only if it was sent by the auth server, on the connection of the player it names.
 * Messages on the channel are always cancelled: never forwarded to clients, and client-sent ones are dropped.
 */
public final class AuthMessageListener implements Listener {

    private final BridgeConfig config;
    private final SessionRegistry sessions;
    private final Router router;
    private final Logger logger;

    public AuthMessageListener(@NotNull BridgeConfig config, @NotNull SessionRegistry sessions,
                               @NotNull Router router, @NotNull Logger logger) {
        this.config = config;
        this.sessions = sessions;
        this.router = router;
        this.logger = logger;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPluginMessage(@NotNull PluginMessageEvent event) {
        if (!BridgeProtocol.CHANNEL.equals(event.getTag())) {
            return;
        }
        event.setCancelled(true);
        if (!(event.getSender() instanceof Server server)) {
            logger.warning("Dropped a " + BridgeProtocol.CHANNEL + " message sent by client " + event.getSender());
            return;
        }
        if (!(event.getReceiver() instanceof ProxiedPlayer player)) {
            return;
        }
        if (!server.getInfo().getName().equals(config.authServer())) {
            logger.warning("Dropped an authorization from non-auth server " + server.getInfo().getName());
            return;
        }
        var decoded = BridgeProtocol.decode(event.getData());
        if (decoded.isEmpty()) {
            logger.warning("Dropped a malformed authorization for " + player.getName());
            return;
        }
        var message = decoded.get();
        if (!message.playerId().equals(player.getUniqueId())) {
            logger.warning("Dropped an authorization for " + message.playerId() + " carried by " + player.getName());
            return;
        }
        authorize(player, message.action());
    }

    private void authorize(@NotNull ProxiedPlayer player, @NotNull BridgeProtocol.Action action) {
        var session = sessions.get(player);
        if (session == null || !session.authorize()) {
            return;
        }
        logger.info(player.getName() + " authorized (" + action + ")");
        var kind = action == BridgeProtocol.Action.REGISTER ? RouteKind.FIRST_JOIN : RouteKind.RETURNING;
        router.start(session, kind, null);
    }
}
