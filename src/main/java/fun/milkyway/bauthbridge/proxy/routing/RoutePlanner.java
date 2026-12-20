package fun.milkyway.bauthbridge.proxy.routing;

import fun.milkyway.bauthbridge.proxy.config.BridgeConfig;
import fun.milkyway.bauthbridge.proxy.storage.PreviousServerStore;
import net.md_5.bungee.api.ProxyServer;
import net.md_5.bungee.api.config.ServerInfo;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

/**
 * Builds the ordered list of servers to try. Each start server is expanded into its fallback chain
 * (server, fallbacks[server], fallbacks[fallbacks[server]], ...), followed by the default server's chain and the
 * global fallback's chain. Duplicates, the auth server, unknown names and cycles are dropped.
 */
public final class RoutePlanner {

    public record Plan(@Nullable String wanted, @NotNull List<ServerInfo> candidates) {
    }

    private final ProxyServer proxy;
    private final BridgeConfig config;
    private final PreviousServerStore previousServers;

    public RoutePlanner(@NotNull ProxyServer proxy, @NotNull BridgeConfig config,
                        @NotNull PreviousServerStore previousServers) {
        this.proxy = proxy;
        this.config = config;
        this.previousServers = previousServers;
    }

    /**
     * @param subject for LEFT_SERVER the server the player left (excluded from the plan),
     *                for REQUESTED the requested server, otherwise ignored
     */
    public @NotNull Plan plan(@NotNull RouteKind kind, @NotNull UUID playerId, @Nullable String subject) {
        return switch (kind) {
            case FIRST_JOIN -> build(firstNonNull(config.firstJoinServer(), config.defaultServer()), null);
            case RETURNING -> build(returningStart(playerId), null);
            case LEFT_SERVER -> build(subject == null ? null : config.fallbackOf(subject), subject);
            case REQUESTED -> build(subject, null);
        };
    }

    private @Nullable String returningStart(@NotNull UUID playerId) {
        var previous = previousServers.get(playerId);
        if (previous == null || previous.equals(config.authServer())) {
            return config.defaultServer();
        }
        if (config.excludedPreviousServers().contains(previous)) {
            return firstNonNull(config.fallbackOf(previous), config.defaultServer());
        }
        return previous;
    }

    private @NotNull Plan build(@Nullable String start, @Nullable String excluded) {
        var names = new LinkedHashSet<String>();
        appendChain(names, start);
        appendChain(names, config.defaultServer());
        appendChain(names, config.globalFallback());
        if (excluded != null) {
            names.remove(excluded);
        }
        names.remove(config.authServer());

        var servers = new ArrayList<ServerInfo>(names.size());
        for (String name : names) {
            var info = proxy.getServerInfo(name);
            if (info != null) {
                servers.add(info);
            }
        }
        var wanted = servers.isEmpty() ? null : servers.getFirst().getName();
        return new Plan(wanted, servers);
    }

    private void appendChain(@NotNull LinkedHashSet<String> names, @Nullable String start) {
        var seen = new LinkedHashSet<String>();
        for (var name = start; name != null && seen.add(name); name = config.fallbackOf(name)) {
            names.add(name);
        }
    }

    private static @Nullable String firstNonNull(@Nullable String first, @Nullable String second) {
        return first != null ? first : second;
    }
}
