package fun.milkyway.bauthbridge.paper;

import fun.milkyway.bauthbridge.common.BridgeProtocol;
import fun.milkyway.bauthbridge.common.BridgeProtocol.Action;
import fun.milkyway.bauthbridge.common.BridgeProtocol.AuthMessage;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;
import ru.baronessdev.paid.auth.api.events.AuthPlayerLoginEvent;
import ru.baronessdev.paid.auth.api.events.AuthPlayerRegisterEvent;
import ru.baronessdev.paid.auth.api.events.AuthPlayerSessionSavedEvent;

/**
 * Auth server side: tells the proxy that BaronessAuth has authenticated a player, and locks down players who have
 * not logged in yet ({@link GuardListener}).
 * No Adventure here on purpose: the shaded copy is relocated for the proxy and must not leak into Paper calls.
 */
public final class BAuthBridgePaper extends JavaPlugin implements Listener {

    private final AuthGuard guard = new AuthGuard();

    @Override
    public void onEnable() {
        getServer().getMessenger().registerOutgoingPluginChannel(this, BridgeProtocol.CHANNEL);
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getPluginManager().registerEvents(new GuardListener(guard, getLogger()), this);
        // Players online at a reload stay guarded until they log in again: never unlock someone by accident.
    }

    @Override
    public void onDisable() {
        getServer().getMessenger().unregisterOutgoingPluginChannel(this);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onLogin(@NotNull AuthPlayerLoginEvent event) {
        notifyProxy(event.getPlayer(), Action.LOGIN);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onSessionLogin(@NotNull AuthPlayerSessionSavedEvent event) {
        notifyProxy(event.getPlayer(), Action.LOGIN);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRegister(@NotNull AuthPlayerRegisterEvent event) {
        notifyProxy(event.getPlayer(), Action.REGISTER);
    }

    /**
     * Unlocks the player at once; the proxy message is sent one tick later so BaronessAuth finishes its own
     * bookkeeping first, and on the player's own connection.
     */
    private void notifyProxy(@NotNull Player player, @NotNull Action action) {
        guard.markAuthenticated(player);
        player.updateCommands();
        byte[] payload = BridgeProtocol.encode(new AuthMessage(action, player.getUniqueId()));
        getServer().getScheduler().runTask(this, () -> send(player, action, payload));
    }

    private void send(@NotNull Player player, @NotNull Action action, byte @NotNull [] payload) {
        if (!player.isOnline()) {
            return;
        }
        if (!player.getListeningPluginChannels().contains(BridgeProtocol.CHANNEL)) {
            getLogger().warning("Proxy did not register " + BridgeProtocol.CHANNEL + " for " + player.getName()
                    + ": is BAuthBridge installed on the proxy? The player stays on the auth server.");
            return;
        }
        player.sendPluginMessage(this, BridgeProtocol.CHANNEL, payload);
        getLogger().info("Sent " + action + " for " + player.getName());
    }
}
