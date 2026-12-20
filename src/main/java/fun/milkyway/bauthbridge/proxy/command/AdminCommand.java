package fun.milkyway.bauthbridge.proxy.command;

import fun.milkyway.bauthbridge.proxy.config.BridgeConfig;
import fun.milkyway.bauthbridge.proxy.status.ServerStatusTracker;
import fun.milkyway.bauthbridge.proxy.storage.PreviousServerStore;
import fun.milkyway.bauthbridge.proxy.text.Messages;
import net.md_5.bungee.api.CommandSender;
import net.md_5.bungee.api.ProxyServer;
import net.md_5.bungee.api.plugin.Command;
import org.jetbrains.annotations.NotNull;

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;

/**
 * /bauthbridge status | reset &lt;player|uuid&gt;. Registered a second time as /resetserver &lt;player|uuid&gt;
 * for 1.x compatibility. Permission: bauthbridge.admin.
 */
public final class AdminCommand extends Command {

    public static final String PERMISSION = "bauthbridge.admin";

    private final ProxyServer proxy;
    private final BridgeConfig config;
    private final ServerStatusTracker status;
    private final PreviousServerStore previousServers;
    private final Messages messages;
    private final boolean resetOnly;

    public AdminCommand(@NotNull String name, boolean resetOnly, @NotNull ProxyServer proxy,
                        @NotNull BridgeConfig config, @NotNull ServerStatusTracker status,
                        @NotNull PreviousServerStore previousServers, @NotNull Messages messages) {
        super(name, PERMISSION);
        this.proxy = proxy;
        this.config = config;
        this.status = status;
        this.previousServers = previousServers;
        this.messages = messages;
        this.resetOnly = resetOnly;
    }

    @Override
    public void execute(@NotNull CommandSender sender, @NotNull String @NotNull [] args) {
        if (resetOnly) {
            reset(sender, args.length == 1 ? args[0] : null);
            return;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("status")) {
            showStatus(sender);
            return;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("reset")) {
            reset(sender, args[1]);
            return;
        }
        messages.send(sender, "admin-usage");
    }

    private void showStatus(@NotNull CommandSender sender) {
        long now = System.currentTimeMillis();
        for (var entry : new TreeMap<>(status.snapshot()).entrySet()) {
            var s = entry.getValue();
            messages.send(sender, s.reachable() ? "status-line-up" : "status-line-down",
                    "server", entry.getKey(),
                    "online", String.valueOf(s.online()),
                    "max", String.valueOf(s.max()),
                    "age", String.valueOf((now - s.checkedAt()) / 1000),
                    "fallback", String.valueOf(config.fallbackOf(entry.getKey())));
        }
    }

    private void reset(@NotNull CommandSender sender, String target) {
        if (target == null) {
            messages.send(sender, "reset-usage");
            return;
        }
        var playerId = resolve(target);
        boolean removed = previousServers.remove(playerId);
        messages.send(sender, removed ? "reset-done" : "reset-nothing", "player", target);
    }

    /** UUID as typed, an online player's UUID, or the offline-mode UUID of the name (the proxy is offline-mode). */
    private @NotNull UUID resolve(@NotNull String target) {
        return parseUuid(target)
                .or(() -> Optional.ofNullable(proxy.getPlayer(target)).map(p -> p.getUniqueId()))
                .orElseGet(() -> UUID.nameUUIDFromBytes(("OfflinePlayer:" + target).getBytes(StandardCharsets.UTF_8)));
    }

    private static @NotNull Optional<UUID> parseUuid(@NotNull String raw) {
        try {
            return Optional.of(UUID.fromString(raw));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
