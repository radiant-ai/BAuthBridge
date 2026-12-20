package fun.milkyway.bauthbridge.proxy.listener;

import fun.milkyway.bauthbridge.proxy.config.BridgeConfig;
import fun.milkyway.bauthbridge.proxy.routing.RouteKind;
import fun.milkyway.bauthbridge.proxy.routing.Router;
import fun.milkyway.bauthbridge.proxy.session.PlayerSession;
import fun.milkyway.bauthbridge.proxy.session.SessionRegistry;
import fun.milkyway.bauthbridge.proxy.text.Messages;
import net.md_5.bungee.api.chat.BaseComponent;
import net.md_5.bungee.api.chat.TextComponent;
import net.md_5.bungee.api.config.ServerInfo;
import net.md_5.bungee.api.event.PlayerDisconnectEvent;
import net.md_5.bungee.api.event.PostLoginEvent;
import net.md_5.bungee.api.event.ServerConnectedEvent;
import net.md_5.bungee.api.event.ServerKickEvent;
import net.md_5.bungee.api.event.ServerSwitchEvent;
import net.md_5.bungee.api.plugin.Listener;
import net.md_5.bungee.event.EventHandler;
import net.md_5.bungee.event.EventPriority;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Session lifecycle and the events that end or redirect a route: arriving in a world, kicks, disconnects.
 */
public final class ConnectionListener implements Listener {

    private final BridgeConfig config;
    private final SessionRegistry sessions;
    private final Router router;
    private final Messages messages;

    public ConnectionListener(@NotNull BridgeConfig config, @NotNull SessionRegistry sessions,
                              @NotNull Router router, @NotNull Messages messages) {
        this.config = config;
        this.sessions = sessions;
        this.router = router;
        this.messages = messages;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPostLogin(@NotNull PostLoginEvent event) {
        sessions.open(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDisconnect(@NotNull PlayerDisconnectEvent event) {
        var session = sessions.close(event.getPlayer());
        if (session != null) {
            router.onDisconnect(session);
        }
    }

    /** On 1.20.2+ this fires when the target accepts the login, before its configuration phase. */
    @EventHandler
    public void onServerSwitch(@NotNull ServerSwitchEvent event) {
        var session = sessions.get(event.getPlayer());
        var server = event.getPlayer().getServer();
        if (session != null && server != null) {
            router.onSwitched(session, server.getInfo());
        }
    }

    @EventHandler
    public void onServerConnected(@NotNull ServerConnectedEvent event) {
        var session = sessions.get(event.getPlayer());
        if (session != null) {
            router.onJoined(session, event.getServer().getInfo());
        }
    }

    /**
     * An authorized player kicked by a game server goes to that server's fallback chain instead of being
     * disconnected. A kick from the server of the attempt in progress while connecting moves on to the next
     * candidate; a kick during its configuration phase (e.g. a declined required resource pack) cannot be redirected
     * (the client cannot be moved from there), so BungeeCord disconnects the player with the server's reason.
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onKick(@NotNull ServerKickEvent event) {
        var session = sessions.get(event.getPlayer());
        var from = event.getKickedFrom();
        if (session == null || !session.isAuthorized() || from.getName().equals(config.authServer())) {
            return;
        }
        var next = replacementFor(session, from, event.getState(), event.getReason());
        if (next == null) {
            return;
        }
        event.setCancelled(true);
        event.setCancelServer(next);
        event.getPlayer().sendMessage(messages.render("kicked-redirect", "reason", event.getReason(),
                "from", from.getName(), "server", next.getName()));
    }

    private @Nullable ServerInfo replacementFor(@NotNull PlayerSession session, @NotNull ServerInfo from,
                                                @NotNull ServerKickEvent.State state,
                                                @NotNull BaseComponent reason) {
        if (router.isSwitchedAttempt(session, from)) {
            router.abandonSwitchedAttempt(session, from, "kicked: " + TextComponent.toLegacyText(reason));
            return null;
        }
        if (router.isCurrentAttempt(session, from)) {
            return router.replaceFailedAttempt(session, from);
        }
        // A refused connection that we did not start (e.g. /server): BungeeCord tells the player, they stay put.
        if (state == ServerKickEvent.State.CONNECTING || !config.redirectOnKick()) {
            return null;
        }
        return router.redirect(session, RouteKind.LEFT_SERVER, from.getName());
    }
}
