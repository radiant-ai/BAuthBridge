package fun.milkyway.bauthbridge.proxy.routing;

import org.jetbrains.annotations.NotNull;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Servers a player recently failed to join after being handed to them (stuck or kicked in the configuration phase,
 * e.g. a declined or frozen required resource pack). Routing tries other candidates first while an entry lives, so
 * a relog goes to the fallback instead of looping back into the same failure. In memory only.
 */
final class FailedJoins {

    private final long ttlMillis;
    private final Map<UUID, Map<String, Long>> expiries = new ConcurrentHashMap<>();

    FailedJoins(long ttlMillis) {
        this.ttlMillis = ttlMillis;
    }

    void record(@NotNull UUID playerId, @NotNull String server) {
        expiries.computeIfAbsent(playerId, id -> new ConcurrentHashMap<>())
                .put(server, System.currentTimeMillis() + ttlMillis);
    }

    boolean isRecent(@NotNull UUID playerId, @NotNull String server) {
        var servers = expiries.get(playerId);
        if (servers == null) {
            return false;
        }
        var expiry = servers.get(server);
        if (expiry == null) {
            return false;
        }
        if (expiry > System.currentTimeMillis()) {
            return true;
        }
        servers.remove(server, expiry);
        return false;
    }

    void forget(@NotNull UUID playerId, @NotNull String server) {
        var servers = expiries.get(playerId);
        if (servers != null) {
            servers.remove(server);
        }
    }
}
