package fun.milkyway.bauthbridge.proxy.storage;

import net.md_5.bungee.config.Configuration;
import net.md_5.bungee.config.ConfigurationProvider;
import net.md_5.bungee.config.YamlConfiguration;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The last game server each player fully joined, cached in memory and flushed to disk when changed.
 * Same file and layout as 1.x (bridgedPlayers.yml, section "bridgedPlayers"), so existing data carries over.
 */
public final class PreviousServerStore {

    private static final String SECTION = "bridgedPlayers";

    private final File file;
    private final Logger logger;
    private final Map<UUID, String> servers = new ConcurrentHashMap<>();
    private final AtomicBoolean dirty = new AtomicBoolean();
    private final Object saveLock = new Object();

    public PreviousServerStore(@NotNull File dataFolder, @NotNull Logger logger) {
        this.file = new File(dataFolder, "bridgedPlayers.yml");
        this.logger = logger;
    }

    public void load() throws IOException {
        if (!file.exists()) {
            return;
        }
        var section = ConfigurationProvider.getProvider(YamlConfiguration.class).load(file).getSection(SECTION);
        for (String key : section.getKeys()) {
            parseUuid(key).ifPresent(id -> servers.put(id, section.getString(key)));
        }
        logger.info("Loaded previous servers of " + servers.size() + " players");
    }

    public @Nullable String get(@NotNull UUID playerId) {
        return servers.get(playerId);
    }

    public void set(@NotNull UUID playerId, @NotNull String server) {
        if (!server.equals(servers.put(playerId, server))) {
            dirty.set(true);
        }
    }

    public boolean remove(@NotNull UUID playerId) {
        boolean removed = servers.remove(playerId) != null;
        if (removed) {
            dirty.set(true);
        }
        return removed;
    }

    /** Writes the file if anything changed; safe to call from any thread. */
    public void saveIfDirty() {
        if (!dirty.getAndSet(false)) {
            return;
        }
        synchronized (saveLock) {
            try {
                write();
            } catch (IOException e) {
                dirty.set(true);
                logger.log(Level.WARNING, "Could not save " + file.getName(), e);
            }
        }
    }

    private void write() throws IOException {
        var root = new Configuration();
        servers.forEach((id, server) -> root.set(SECTION + "." + id, server));
        var temp = new File(file.getParentFile(), file.getName() + ".tmp");
        ConfigurationProvider.getProvider(YamlConfiguration.class).save(root, temp);
        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    private static @NotNull Optional<UUID> parseUuid(@NotNull String raw) {
        try {
            return Optional.of(UUID.fromString(raw));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
