package fun.milkyway.bauthbridge.proxy;

import fun.milkyway.bauthbridge.common.BridgeProtocol;
import fun.milkyway.bauthbridge.proxy.command.AdminCommand;
import fun.milkyway.bauthbridge.proxy.command.LobbyCommand;
import fun.milkyway.bauthbridge.proxy.config.BridgeConfig;
import fun.milkyway.bauthbridge.proxy.config.ConfigLoader;
import fun.milkyway.bauthbridge.proxy.listener.AuthMessageListener;
import fun.milkyway.bauthbridge.proxy.listener.ConnectionListener;
import fun.milkyway.bauthbridge.proxy.listener.GateListener;
import fun.milkyway.bauthbridge.proxy.routing.RoutePlanner;
import fun.milkyway.bauthbridge.proxy.routing.Router;
import fun.milkyway.bauthbridge.proxy.session.SessionRegistry;
import fun.milkyway.bauthbridge.proxy.status.ServerStatusTracker;
import fun.milkyway.bauthbridge.proxy.storage.PreviousServerStore;
import fun.milkyway.bauthbridge.proxy.text.Messages;
import net.md_5.bungee.api.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashSet;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

/**
 * Proxy side. Without a working configuration the proxy is stopped: running without this plugin would let
 * unauthenticated players reach every server.
 */
public final class BAuthBridgeProxy extends Plugin {

    private static final long SAVE_INTERVAL_SECONDS = 30;

    private @Nullable PreviousServerStore previousServers;

    @Override
    public void onEnable() {
        try {
            enable();
        } catch (Exception e) {
            getLogger().log(Level.SEVERE, "BAuthBridge failed to start, stopping the proxy to keep servers safe", e);
            getProxy().stop("Authorization bridge failed to start");
        }
    }

    @Override
    public void onDisable() {
        if (previousServers != null) {
            previousServers.saveIfDirty();
        }
        getProxy().unregisterChannel(BridgeProtocol.CHANNEL);
    }

    private void enable() throws Exception {
        var config = new ConfigLoader(this).load();
        validate(config);

        var store = new PreviousServerStore(getDataFolder(), getLogger());
        store.load();
        previousServers = store;

        var messages = new Messages(config);
        var status = new ServerStatusTracker(getProxy(), config, getLogger());
        var sessions = new SessionRegistry();
        var router = new Router(this, config, new RoutePlanner(getProxy(), config, store), status, store, messages);

        getProxy().registerChannel(BridgeProtocol.CHANNEL);
        var plugins = getProxy().getPluginManager();
        plugins.registerListener(this, new AuthMessageListener(config, sessions, router, getLogger()));
        plugins.registerListener(this, new GateListener(getProxy(), config, sessions, router, messages));
        plugins.registerListener(this, new ConnectionListener(config, sessions, router, messages));
        plugins.registerCommand(this, new LobbyCommand(config, sessions, router));
        plugins.registerCommand(this, new AdminCommand("bauthbridge", false, getProxy(), config, status, store, messages));
        plugins.registerCommand(this, new AdminCommand("resetserver", true, getProxy(), config, status, store, messages));

        var scheduler = getProxy().getScheduler();
        scheduler.schedule(this, status::refreshAll, 0, config.status().pingIntervalMs(), TimeUnit.MILLISECONDS);
        scheduler.schedule(this, store::saveIfDirty, SAVE_INTERVAL_SECONDS, SAVE_INTERVAL_SECONDS, TimeUnit.SECONDS);

        getLogger().info("Auth server " + config.authServer() + ", first join " + config.firstJoinServer()
                + ", default " + config.defaultServer() + ", global fallback " + config.globalFallback()
                + ", fallbacks " + config.fallbacks());
    }

    private void validate(@NotNull BridgeConfig config) {
        if (getProxy().getServerInfo(config.authServer()) == null) {
            throw new IllegalStateException("auth-server '" + config.authServer() + "' is not in the proxy config");
        }
        var names = new LinkedHashSet<String>();
        names.add(config.globalFallback());
        if (config.firstJoinServer() != null) {
            names.add(config.firstJoinServer());
        }
        if (config.defaultServer() != null) {
            names.add(config.defaultServer());
        }
        names.addAll(config.fallbacks().keySet());
        names.addAll(config.fallbacks().values());
        names.addAll(config.excludedPreviousServers());
        for (String name : names) {
            if (getProxy().getServerInfo(name) == null) {
                getLogger().warning("Server '" + name + "' from config.yml is not in the proxy config; it is skipped");
            }
        }
    }
}
