package fun.milkyway.bauthbridge.proxy.routing;

import net.md_5.bungee.api.config.ServerInfo;
import net.md_5.bungee.api.scheduler.ScheduledTask;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * One routing run for one player: the ordered candidates and the attempt in progress. Mutated only by
 * {@link Router} while holding the owning session's lock.
 * <p>
 * An attempt has two phases. Before the switch the player is still in play on their previous server and can be
 * sent anywhere else. After {@code ServerSwitchEvent} the client is in the target's configuration phase and can no
 * longer be moved (a vanilla client never finishes a second server's configuration), so it can only finish there
 * or be disconnected.
 */
public final class Route {

    private final RouteKind kind;
    private final @Nullable String wanted;
    private final List<ServerInfo> candidates;
    private final Set<String> failed = new HashSet<>();
    private @Nullable ServerInfo current;
    private @Nullable ScheduledTask watchdog;
    private boolean switched;
    private int attempts;

    Route(@NotNull RouteKind kind, @Nullable String wanted, @NotNull List<ServerInfo> candidates) {
        this.kind = kind;
        this.wanted = wanted;
        this.candidates = List.copyOf(candidates);
    }

    public @NotNull RouteKind kind() {
        return kind;
    }

    /** The server the player would ideally end up on (first candidate before any availability check). */
    public @Nullable String wanted() {
        return wanted;
    }

    @NotNull List<ServerInfo> candidates() {
        return candidates;
    }

    boolean hasFailed(@NotNull ServerInfo server) {
        return failed.contains(server.getName());
    }

    void markFailed(@NotNull ServerInfo server) {
        failed.add(server.getName());
    }

    public @Nullable ServerInfo current() {
        return current;
    }

    boolean isCurrent(@NotNull ServerInfo server) {
        return current != null && current.getName().equals(server.getName());
    }

    /** The client has been handed to the current target and is in its configuration phase. */
    boolean isSwitched() {
        return switched;
    }

    void startAttempt(@NotNull ServerInfo server, @NotNull ScheduledTask newWatchdog) {
        replaceWatchdog(newWatchdog);
        current = server;
        switched = false;
        attempts++;
    }

    void markSwitched(@NotNull ScheduledTask newWatchdog) {
        replaceWatchdog(newWatchdog);
        switched = true;
    }

    int attempts() {
        return attempts;
    }

    void cancelWatchdog() {
        if (watchdog != null) {
            watchdog.cancel();
            watchdog = null;
        }
    }

    private void replaceWatchdog(@NotNull ScheduledTask newWatchdog) {
        cancelWatchdog();
        watchdog = newWatchdog;
    }
}
