package fun.milkyway.bauthbridge.proxy.status;

import fun.milkyway.bauthbridge.proxy.config.BridgeConfig;
import net.md_5.bungee.api.ProxyServer;
import net.md_5.bungee.api.ServerPing;
import net.md_5.bungee.api.config.ServerInfo;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

/**
 * Knows which backends answer a status ping, so routing can pick a live server immediately instead of waiting for
 * a failed connect. Every server except the auth server is pinged in the background; a status older than
 * {@code status.max-age-ms} is refreshed on demand before a routing decision.
 * <p>
 * {@link ServerInfo#ping} only gives up after the proxy's read timeout (30 s by default) when a backend accepts TCP
 * but never answers, so every ping is capped by our own {@code status.ping-timeout-ms}. A ping that is still in
 * flight is reused instead of stacking new ones on a hung server.
 */
public final class ServerStatusTracker {

    public record Status(boolean reachable, boolean full, int online, int max, long checkedAt) {

        static @NotNull Status unreachable() {
            return new Status(false, false, 0, 0, System.currentTimeMillis());
        }
    }

    private final ProxyServer proxy;
    private final BridgeConfig config;
    private final Logger logger;
    private final Map<String, Status> statuses = new ConcurrentHashMap<>();
    private final Map<String, CompletableFuture<Status>> inFlight = new ConcurrentHashMap<>();

    public ServerStatusTracker(@NotNull ProxyServer proxy, @NotNull BridgeConfig config, @NotNull Logger logger) {
        this.proxy = proxy;
        this.config = config;
        this.logger = logger;
    }

    /** Background refresh of every server except the auth server. */
    public void refreshAll() {
        for (ServerInfo server : java.util.List.copyOf(proxy.getServers().values())) {
            if (!server.getName().equals(config.authServer())) {
                refresh(server);
            }
        }
    }

    /** Refreshes the servers whose status is missing or older than max-age; completes when all are known. */
    public @NotNull CompletableFuture<Void> ensureFresh(@NotNull Collection<ServerInfo> servers) {
        var pending = servers.stream()
                .filter(server -> !isFresh(server.getName()))
                .map(this::refresh)
                .toArray(CompletableFuture[]::new);
        return CompletableFuture.allOf(pending);
    }

    /** Fresh status says the server answers pings (and is not full, if configured). */
    public boolean isUsable(@NotNull String server) {
        var status = statuses.get(server);
        if (status == null || !isFresh(server) || !status.reachable()) {
            return false;
        }
        return !(config.status().skipFullServers() && status.full());
    }

    public @Nullable Status status(@NotNull String server) {
        return statuses.get(server);
    }

    /** A connect attempt failed at TCP level: treat the server as down until the next successful ping. */
    public void markUnreachable(@NotNull String server) {
        statuses.put(server, Status.unreachable());
    }

    public @NotNull Map<String, Status> snapshot() {
        return Map.copyOf(statuses);
    }

    private boolean isFresh(@NotNull String server) {
        var status = statuses.get(server);
        return status != null && System.currentTimeMillis() - status.checkedAt() <= config.status().maxAgeMs();
    }

    private @NotNull CompletableFuture<Status> refresh(@NotNull ServerInfo server) {
        var name = server.getName();
        var future = new CompletableFuture<Status>();
        var running = inFlight.putIfAbsent(name, future);
        if (running != null) {
            return running;
        }
        // A ping may complete synchronously (BungeeCord's remote_ping_cache), so never touch the map inside compute().
        ping(server).whenComplete((status, error) -> {
            inFlight.remove(name, future);
            future.complete(error == null ? status : record(name, null));
        });
        return future;
    }

    private @NotNull CompletableFuture<Status> ping(@NotNull ServerInfo server) {
        var result = new CompletableFuture<ServerPing>();
        server.ping((ping, error) -> result.complete(error == null ? ping : null));
        return result
                .completeOnTimeout(null, config.status().pingTimeoutMs(), TimeUnit.MILLISECONDS)
                .thenApply(ping -> record(server.getName(), ping));
    }

    private @NotNull Status record(@NotNull String server, @Nullable ServerPing ping) {
        var status = toStatus(ping);
        var previous = statuses.put(server, status);
        if (previous != null && previous.reachable() != status.reachable()) {
            logger.info("Server " + server + " is now " + (status.reachable() ? "reachable" : "unreachable"));
        }
        return status;
    }

    private static @NotNull Status toStatus(@Nullable ServerPing ping) {
        if (ping == null) {
            return Status.unreachable();
        }
        var players = ping.getPlayers();
        int online = players == null ? 0 : players.getOnline();
        int max = players == null ? 0 : players.getMax();
        return new Status(true, max > 0 && online >= max, online, max, System.currentTimeMillis());
    }
}
