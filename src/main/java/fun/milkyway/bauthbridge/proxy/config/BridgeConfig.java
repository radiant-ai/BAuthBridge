package fun.milkyway.bauthbridge.proxy.config;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.Set;

/**
 * Immutable view of config.yml. Server names are as in the proxy's config.yml; empty optional names are null.
 */
public record BridgeConfig(
        @NotNull String authServer,
        @Nullable String firstJoinServer,
        @Nullable String defaultServer,
        @NotNull String globalFallback,
        @NotNull Map<String, String> fallbacks,
        @NotNull Set<String> excludedPreviousServers,
        boolean redirectOnKick,
        @NotNull Status status,
        @NotNull Connect connect,
        @NotNull Map<String, String> messages
) {

    public record Status(int pingIntervalMs, int pingTimeoutMs, int maxAgeMs, boolean skipFullServers) {
    }

    /**
     * @param loginTimeoutMs until the target accepts the login (player still on their previous server, movable)
     * @param joinTimeoutMs  after the switch, until the player is in the world (configuration phase, not movable)
     */
    public record Connect(int tcpTimeoutMs, int loginTimeoutMs, int joinTimeoutMs,
                          @NotNull Map<String, Integer> joinTimeoutPerServer, int maxAttempts,
                          int failedJoinMemoryMinutes) {

        public int joinTimeoutFor(@NotNull String server) {
            return joinTimeoutPerServer.getOrDefault(server, joinTimeoutMs);
        }
    }

    public @Nullable String fallbackOf(@NotNull String server) {
        return fallbacks.get(server);
    }

    public @NotNull String message(@NotNull String key) {
        return messages.getOrDefault(key, key);
    }
}
