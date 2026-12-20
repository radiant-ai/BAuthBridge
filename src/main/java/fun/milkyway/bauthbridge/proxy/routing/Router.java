package fun.milkyway.bauthbridge.proxy.routing;

import fun.milkyway.bauthbridge.proxy.config.BridgeConfig;
import fun.milkyway.bauthbridge.proxy.session.PlayerSession;
import fun.milkyway.bauthbridge.proxy.status.ServerStatusTracker;
import fun.milkyway.bauthbridge.proxy.storage.PreviousServerStore;
import fun.milkyway.bauthbridge.proxy.text.Messages;
import net.md_5.bungee.api.ProxyServer;
import net.md_5.bungee.api.ServerConnectRequest;
import net.md_5.bungee.api.config.ServerInfo;
import net.md_5.bungee.api.event.ServerConnectEvent;
import net.md_5.bungee.api.plugin.Plugin;
import net.md_5.bungee.api.scheduler.ScheduledTask;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.logging.Logger;

/**
 * Moves authorized players to the right game server.
 * <p>
 * Candidates come from {@link RoutePlanner}. Servers whose cached status says they answer pings go first, so a
 * player whose server is down goes straight to a live fallback; if nothing is confirmed live, the rest are still
 * tried in order (a busy server may miss a ping and still accept a join).
 * <p>
 * Every attempt has two phases ({@link Route}):
 * <ol>
 *     <li>Before the switch the player is still in play on their previous server. A failed TCP connect, a cancelled
 *     connect, a refused login, or no LoginSuccess within {@code connect.login-timeout-ms} (a backend that accepts
 *     TCP but hangs, e.g. a frozen main thread) moves on to the next candidate.</li>
 *     <li>After {@code ServerSwitchEvent} the client is in the target's configuration phase (resource-pack prompt and
 *     download, dialogs). A vanilla client cannot be moved from there, so the router waits up to
 *     {@code connect.join-timeout-ms}; a timeout, a kick or the server dying in this phase ends the run: the player
 *     is disconnected with a message and the server is skipped for them for a while ({@link FailedJoins}).</li>
 * </ol>
 * An attempt only counts as done on {@code ServerConnectedEvent}, which on 1.20.2+ fires once the player is in the
 * world. BungeeCord's connect callback reports SUCCESS as soon as TCP connects, so it is not used for that.
 * <p>
 * All route state is changed while holding the session's lock; BungeeCord callbacks arrive on any thread.
 */
public final class Router {

    private static final long DISCONNECT_DELAY_MS = 100;

    private final Plugin plugin;
    private final ProxyServer proxy;
    private final BridgeConfig config;
    private final RoutePlanner planner;
    private final ServerStatusTracker status;
    private final PreviousServerStore previousServers;
    private final FailedJoins failedJoins;
    private final Messages messages;
    private final Logger logger;

    public Router(@NotNull Plugin plugin, @NotNull BridgeConfig config, @NotNull RoutePlanner planner,
                  @NotNull ServerStatusTracker status, @NotNull PreviousServerStore previousServers,
                  @NotNull Messages messages) {
        this.plugin = plugin;
        this.proxy = plugin.getProxy();
        this.config = config;
        this.planner = planner;
        this.status = status;
        this.previousServers = previousServers;
        this.failedJoins = new FailedJoins(TimeUnit.MINUTES.toMillis(config.connect().failedJoinMemoryMinutes()));
        this.messages = messages;
        this.logger = plugin.getLogger();
    }

    /** Starts a route in the background: refreshes stale statuses of the candidates, then connects. */
    public void start(@NotNull PlayerSession session, @NotNull RouteKind kind, @Nullable String subject) {
        var route = newRoute(session, kind, subject);
        synchronized (session) {
            cancelRoute(session);
            session.route(route);
        }
        status.ensureFresh(route.candidates()).whenComplete((ignored, error) -> advance(session, route));
    }

    /**
     * Picks a replacement right now, from cached statuses only, for handlers that must answer BungeeCord
     * synchronously (kicks, lost servers). The returned server is already registered as the current attempt.
     *
     * @return where to send the player, or null if no candidate is left
     */
    public @Nullable ServerInfo redirect(@NotNull PlayerSession session, @NotNull RouteKind kind,
                                         @Nullable String subject) {
        var route = newRoute(session, kind, subject);
        synchronized (session) {
            cancelRoute(session);
            var next = pickNext(session, route);
            if (next == null) {
                return null;
            }
            session.route(route);
            route.startAttempt(next, loginWatchdog(session, route, next));
            logAttempt(session, route, next, "redirect");
            return next;
        }
    }

    /** True while a route is running and {@code server} is its current attempt. */
    public boolean isCurrentAttempt(@NotNull PlayerSession session, @NotNull ServerInfo server) {
        synchronized (session) {
            var route = session.route();
            return route != null && route.isCurrent(server);
        }
    }

    /** True if {@code server} is the current attempt and the client is already in its configuration phase. */
    public boolean isSwitchedAttempt(@NotNull PlayerSession session, @NotNull ServerInfo server) {
        synchronized (session) {
            var route = session.route();
            return route != null && route.isCurrent(server) && route.isSwitched();
        }
    }

    /**
     * The server of the current attempt refused the player before the switch (kicked while connecting, or died).
     *
     * @return replacement target for BungeeCord, or null if this was not the current attempt or nothing is left
     */
    public @Nullable ServerInfo replaceFailedAttempt(@NotNull PlayerSession session, @NotNull ServerInfo failed) {
        synchronized (session) {
            var route = session.route();
            if (route == null || !route.isCurrent(failed)) {
                return null;
            }
            if (route.isSwitched()) {
                abandon(session, route, failed, "refused during the configuration phase");
                return null;
            }
            route.markFailed(failed);
            var next = route.attempts() < config.connect().maxAttempts() ? pickNext(session, route) : null;
            if (next == null) {
                finishFailed(session, route);
                return null;
            }
            route.startAttempt(next, loginWatchdog(session, route, next));
            logAttempt(session, route, next, "replacing " + failed.getName());
            return next;
        }
    }

    /**
     * The server of the current attempt kicked the player, or died, during its configuration phase. The client cannot
     * be moved from there; the caller lets the player be disconnected. The server is skipped on their next login.
     */
    public void abandonSwitchedAttempt(@NotNull PlayerSession session, @NotNull ServerInfo server,
                                       @NotNull String reason) {
        synchronized (session) {
            var route = session.route();
            if (route != null && route.isCurrent(server)) {
                abandon(session, route, server, reason);
            }
        }
    }

    /** ServerSwitchEvent: the client now belongs to {@code server} and is in its configuration phase. */
    public void onSwitched(@NotNull PlayerSession session, @NotNull ServerInfo server) {
        synchronized (session) {
            var route = session.route();
            if (route == null || !route.isCurrent(server) || route.isSwitched()) {
                return;
            }
            route.markSwitched(joinWatchdog(session, route, server));
        }
    }

    /** ServerConnectedEvent: the player is in the world of {@code server}. Ends any running route there. */
    public void onJoined(@NotNull PlayerSession session, @NotNull ServerInfo server) {
        if (server.getName().equals(config.authServer())) {
            return;
        }
        var playerId = session.player().getUniqueId();
        failedJoins.forget(playerId, server.getName());
        if (session.isAuthorized()) {
            previousServers.set(playerId, server.getName());
        }
        synchronized (session) {
            var route = session.route();
            if (route != null) {
                complete(session, route, server);
            }
        }
    }

    public void onDisconnect(@NotNull PlayerSession session) {
        synchronized (session) {
            cancelRoute(session);
        }
    }

    private @NotNull Route newRoute(@NotNull PlayerSession session, @NotNull RouteKind kind,
                                    @Nullable String subject) {
        var plan = planner.plan(kind, session.player().getUniqueId(), subject);
        return new Route(kind, plan.wanted(), plan.candidates());
    }

    private void advance(@NotNull PlayerSession session, @NotNull Route route) {
        synchronized (session) {
            if (session.route() != route) {
                return;
            }
            if (!session.player().isConnected()) {
                cancelRoute(session);
                return;
            }
            var next = route.attempts() < config.connect().maxAttempts() ? pickNext(session, route) : null;
            if (next == null) {
                finishFailed(session, route);
                return;
            }
            connect(session, route, next);
        }
    }

    private void connect(@NotNull PlayerSession session, @NotNull Route route, @NotNull ServerInfo target) {
        route.startAttempt(target, loginWatchdog(session, route, target));
        logAttempt(session, route, target, "connect");
        var request = ServerConnectRequest.builder()
                .target(target)
                .reason(ServerConnectEvent.Reason.PLUGIN)
                .retry(false)
                .connectTimeout(config.connect().tcpTimeoutMs())
                .callback((result, error) -> onConnectResult(session, route, target, result, error))
                .build();
        session.player().connect(request);
    }

    private void onConnectResult(@NotNull PlayerSession session, @NotNull Route route, @NotNull ServerInfo target,
                                 @NotNull ServerConnectRequest.Result result, @Nullable Throwable error) {
        synchronized (session) {
            if (session.route() != route || !route.isCurrent(target)) {
                return;
            }
            switch (result) {
                // TCP is up or a connection is already pending: wait for the switch or the login watchdog.
                case SUCCESS, ALREADY_CONNECTING -> {
                }
                case ALREADY_CONNECTED -> complete(session, route, target);
                case EVENT_CANCEL -> failAttempt(session, route, target, "connection cancelled by a plugin");
                case FAIL -> {
                    status.markUnreachable(target.getName());
                    failAttempt(session, route, target, error == null ? "connect failed" : error.toString());
                }
            }
        }
    }

    private void onLoginTimeout(@NotNull PlayerSession session, @NotNull Route route, @NotNull ServerInfo target) {
        synchronized (session) {
            if (session.route() != route || !route.isCurrent(target) || route.isSwitched()) {
                return;
            }
            failAttempt(session, route, target, "login not accepted within "
                    + config.connect().loginTimeoutMs() + " ms (server hangs)");
        }
    }

    private void onJoinTimeout(@NotNull PlayerSession session, @NotNull Route route, @NotNull ServerInfo target) {
        synchronized (session) {
            if (session.route() != route || !route.isCurrent(target) || !route.isSwitched()) {
                return;
            }
            abandon(session, route, target, "not in the world " + config.connect().joinTimeoutFor(target.getName())
                    + " ms after the switch (stuck in the configuration phase)");
            var player = session.player();
            proxy.getScheduler().schedule(plugin,
                    () -> player.disconnect(messages.render("join-failed", "server", target.getName())),
                    DISCONNECT_DELAY_MS, TimeUnit.MILLISECONDS);
        }
    }

    private void failAttempt(@NotNull PlayerSession session, @NotNull Route route, @NotNull ServerInfo target,
                             @NotNull String reason) {
        route.markFailed(target);
        logger.info(session.player().getName() + ": " + target.getName() + " failed: " + reason);
        advance(session, route);
    }

    /** Ends the run on a server the client was already handed to; remembers it so the next login avoids it. */
    private void abandon(@NotNull PlayerSession session, @NotNull Route route, @NotNull ServerInfo server,
                         @NotNull String reason) {
        failedJoins.record(session.player().getUniqueId(), server.getName());
        logger.warning(session.player().getName() + ": could not join " + server.getName() + ": " + reason
                + "; it is skipped for them for " + config.connect().failedJoinMemoryMinutes() + " min");
        cancelRoute(session);
    }

    private @NotNull ScheduledTask loginWatchdog(@NotNull PlayerSession session, @NotNull Route route,
                                                 @NotNull ServerInfo target) {
        return proxy.getScheduler().schedule(plugin, () -> onLoginTimeout(session, route, target),
                config.connect().loginTimeoutMs(), TimeUnit.MILLISECONDS);
    }

    private @NotNull ScheduledTask joinWatchdog(@NotNull PlayerSession session, @NotNull Route route,
                                                @NotNull ServerInfo target) {
        return proxy.getScheduler().schedule(plugin, () -> onJoinTimeout(session, route, target),
                config.connect().joinTimeoutFor(target.getName()), TimeUnit.MILLISECONDS);
    }

    /**
     * In plan order: live servers the player did not just fail to join, then any such server, then (last resort)
     * servers they recently failed to join. Never a server that already failed in this run.
     */
    private @Nullable ServerInfo pickNext(@NotNull PlayerSession session, @NotNull Route route) {
        UUID playerId = session.player().getUniqueId();
        Predicate<ServerInfo> fresh = server -> !failedJoins.isRecent(playerId, server.getName());
        Predicate<ServerInfo> live = server -> status.isUsable(server.getName());
        var next = firstCandidate(route, fresh.and(live));
        if (next == null) {
            next = firstCandidate(route, fresh);
        }
        return next != null ? next : firstCandidate(route, server -> true);
    }

    private static @Nullable ServerInfo firstCandidate(@NotNull Route route, @NotNull Predicate<ServerInfo> filter) {
        for (ServerInfo candidate : route.candidates()) {
            if (!route.hasFailed(candidate) && filter.test(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    private void complete(@NotNull PlayerSession session, @NotNull Route route, @NotNull ServerInfo server) {
        cancelRoute(session);
        var player = session.player();
        var name = server.getName();
        logger.info(player.getName() + ": routed to " + name + " (" + route.kind() + ", wanted " + route.wanted()
                + ", attempts " + route.attempts() + ")");
        switch (route.kind()) {
            case FIRST_JOIN -> messages.send(player, "connected-first-join", "server", name);
            case RETURNING, REQUESTED -> {
                if (name.equals(route.wanted())) {
                    messages.send(player, route.kind() == RouteKind.RETURNING ? "connected-previous" : "connected",
                            "server", name);
                } else {
                    messages.send(player, "connected-fallback", "server", name,
                            "wanted", String.valueOf(route.wanted()));
                }
            }
            case LEFT_SERVER -> {
            }
        }
    }

    private void finishFailed(@NotNull PlayerSession session, @NotNull Route route) {
        cancelRoute(session);
        var player = session.player();
        logger.warning(player.getName() + ": no server available (" + route.kind() + ", candidates "
                + route.candidates().stream().map(ServerInfo::getName).toList() + ")");
        if (route.kind() == RouteKind.REQUESTED && isOnLiveGameServer(session)) {
            messages.send(player, "no-server-available");
            return;
        }
        // Delayed: this can run inside BungeeCord's own kick handling.
        proxy.getScheduler().schedule(plugin, () -> player.disconnect(messages.render("no-server-available")),
                DISCONNECT_DELAY_MS, TimeUnit.MILLISECONDS);
    }

    private boolean isOnLiveGameServer(@NotNull PlayerSession session) {
        var server = session.player().getServer();
        return server != null && server.isConnected() && !server.getInfo().getName().equals(config.authServer());
    }

    private void logAttempt(@NotNull PlayerSession session, @NotNull Route route, @NotNull ServerInfo target,
                            @NotNull String how) {
        logger.info(session.player().getName() + ": " + how + " -> " + target.getName() + " (" + route.kind()
                + ", attempt " + route.attempts() + ", live=" + status.isUsable(target.getName()) + ")");
    }

    private static void cancelRoute(@NotNull PlayerSession session) {
        var route = session.route();
        if (route == null) {
            return;
        }
        route.cancelWatchdog();
        session.route(null);
    }
}
