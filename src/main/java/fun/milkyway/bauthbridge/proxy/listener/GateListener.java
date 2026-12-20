package fun.milkyway.bauthbridge.proxy.listener;

import fun.milkyway.bauthbridge.proxy.config.BridgeConfig;
import fun.milkyway.bauthbridge.proxy.routing.RouteKind;
import fun.milkyway.bauthbridge.proxy.routing.Router;
import fun.milkyway.bauthbridge.proxy.session.PlayerSession;
import fun.milkyway.bauthbridge.proxy.session.SessionRegistry;
import fun.milkyway.bauthbridge.proxy.text.Messages;
import net.md_5.bungee.api.ProxyServer;
import net.md_5.bungee.api.config.ServerInfo;
import net.md_5.bungee.api.connection.ProxiedPlayer;
import net.md_5.bungee.api.event.ChatEvent;
import net.md_5.bungee.api.event.ServerConnectEvent;
import net.md_5.bungee.api.event.TabCompleteEvent;
import net.md_5.bungee.api.plugin.Listener;
import net.md_5.bungee.event.EventHandler;
import net.md_5.bungee.event.EventPriority;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Access control: an unauthorized connection can only be on the auth server and only use the login commands;
 * an authorized one never goes back to the auth server. BungeeCord's own fallback to the auth server (the only
 * entry in the listener priorities) is turned into a fallback-chain redirect.
 */
public final class GateListener implements Listener {

    private static final Set<String> LOGIN_COMMANDS = Set.of("login", "l", "register", "reg");
    private static final String ANTIBOT_CLICK_PREFIX = "bauth-antibotclick-";
    /** Captcha answers are plain numbers typed in chat. */
    private static final Pattern CAPTCHA_ANSWER = Pattern.compile("^-?\\d{1,3}$");

    private final ProxyServer proxy;
    private final BridgeConfig config;
    private final SessionRegistry sessions;
    private final Router router;
    private final Messages messages;

    public GateListener(@NotNull ProxyServer proxy, @NotNull BridgeConfig config, @NotNull SessionRegistry sessions,
                        @NotNull Router router, @NotNull Messages messages) {
        this.proxy = proxy;
        this.config = config;
        this.sessions = sessions;
        this.router = router;
        this.messages = messages;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onServerConnect(@NotNull ServerConnectEvent event) {
        var player = event.getPlayer();
        var session = sessions.get(player);
        boolean toAuth = isAuth(event.getTarget());
        if (session == null || !session.isAuthorized()) {
            if (!toAuth) {
                event.setTarget(proxy.getServerInfo(config.authServer()));
            }
            return;
        }
        if (!toAuth) {
            return;
        }
        switch (event.getReason()) {
            case SERVER_DOWN_REDIRECT -> redirectFromLostServer(event, session);
            case LOBBY_FALLBACK, KICK_REDIRECT -> redirectFromProxyFallback(event, session);
            default -> {
                event.setCancelled(true);
                messages.send(player, "auth-server-disallowed");
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onChat(@NotNull ChatEvent event) {
        if (!(event.getSender() instanceof ProxiedPlayer player) || sessions.isAuthorized(player)) {
            return;
        }
        if (isOnAuthServer(player) && isAllowedBeforeLogin(event)) {
            return;
        }
        event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onTabComplete(@NotNull TabCompleteEvent event) {
        if (event.getSender() instanceof ProxiedPlayer player && !sessions.isAuthorized(player)) {
            event.setCancelled(true);
        }
    }

    /** The server the player was on died; BungeeCord wants to send them to the auth server. */
    private void redirectFromLostServer(@NotNull ServerConnectEvent event, @NotNull PlayerSession session) {
        var player = event.getPlayer();
        var current = player.getServer();
        var lost = current == null ? null : current.getInfo();
        if (lost != null && router.isSwitchedAttempt(session, lost)) {
            router.abandonSwitchedAttempt(session, lost, "server went down during the configuration phase");
            event.setCancelled(true);
            player.disconnect(messages.render("join-failed", "server", lost.getName()));
            return;
        }
        ServerInfo next;
        if (lost != null && router.isCurrentAttempt(session, lost)) {
            next = router.replaceFailedAttempt(session, lost);
        } else {
            next = router.redirect(session, RouteKind.LEFT_SERVER, lost == null ? null : lost.getName());
        }
        if (next == null) {
            event.setCancelled(true);
            player.disconnect(messages.render("no-server-available"));
            return;
        }
        event.setTarget(next);
        messages.send(player, "server-down-redirect", "from", lost == null ? "?" : lost.getName(),
                "server", next.getName());
    }

    /**
     * BungeeCord's own retry/kick fallback picked the auth server. Our requests never use BungeeCord retries and
     * kicks are handled in {@link ConnectionListener}, so this comes from other plugins or commands: stay put on a
     * live game server, otherwise find one.
     */
    private void redirectFromProxyFallback(@NotNull ServerConnectEvent event, @NotNull PlayerSession session) {
        var player = event.getPlayer();
        var current = player.getServer();
        if (current != null && current.isConnected() && !isAuth(current.getInfo())) {
            event.setCancelled(true);
            return;
        }
        var next = router.redirect(session, RouteKind.LEFT_SERVER, null);
        if (next == null) {
            event.setCancelled(true);
            player.disconnect(messages.render("no-server-available"));
            return;
        }
        event.setTarget(next);
    }

    private boolean isAllowedBeforeLogin(@NotNull ChatEvent event) {
        var message = event.getMessage();
        if (!event.isCommand()) {
            return CAPTCHA_ANSWER.matcher(message.strip()).matches();
        }
        var command = message.substring(1).split(" ", 2)[0].toLowerCase(Locale.ROOT);
        return LOGIN_COMMANDS.contains(command) || command.startsWith(ANTIBOT_CLICK_PREFIX);
    }

    private boolean isOnAuthServer(@NotNull ProxiedPlayer player) {
        var server = player.getServer();
        return server != null && isAuth(server.getInfo());
    }

    private boolean isAuth(@Nullable ServerInfo server) {
        return server != null && server.getName().equals(config.authServer());
    }
}
