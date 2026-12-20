package fun.milkyway.bauthbridge.proxy.config;

import net.md_5.bungee.api.plugin.Plugin;
import net.md_5.bungee.config.Configuration;
import net.md_5.bungee.config.ConfigurationProvider;
import net.md_5.bungee.config.YamlConfiguration;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.logging.Logger;

/**
 * Loads config.yml, writing the bundled default when missing. A 1.x config (snake_case keys) is backed up to
 * config-v1.yml and its auth server, fallback server and excluded servers are carried into the new layout.
 */
public final class ConfigLoader {

    private static final String FILE_NAME = "config.yml";

    private final Plugin plugin;
    private final Logger logger;

    public ConfigLoader(@NotNull Plugin plugin) {
        this.plugin = plugin;
        this.logger = plugin.getLogger();
    }

    public @NotNull BridgeConfig load() throws IOException {
        var folder = plugin.getDataFolder();
        Files.createDirectories(folder.toPath());
        var file = new File(folder, FILE_NAME);
        var provider = ConfigurationProvider.getProvider(YamlConfiguration.class);
        var defaults = loadBundledDefaults(provider);

        if (!file.exists()) {
            writeBundledDefault(file);
            return parse(provider.load(file, defaults), defaults);
        }
        var current = provider.load(file, defaults);
        if (current.contains("auth_server")) {
            current = migrateFromV1(file, current, provider, defaults);
        }
        return parse(current, defaults);
    }

    private @NotNull Configuration loadBundledDefaults(@NotNull ConfigurationProvider provider) throws IOException {
        try (InputStream in = plugin.getResourceAsStream(FILE_NAME)) {
            return provider.load(in);
        }
    }

    private void writeBundledDefault(@NotNull File file) throws IOException {
        try (InputStream in = plugin.getResourceAsStream(FILE_NAME)) {
            Files.copy(in, file.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
        logger.info("Wrote default " + FILE_NAME);
    }

    private @NotNull Configuration migrateFromV1(@NotNull File file, @NotNull Configuration old,
                                                 @NotNull ConfigurationProvider provider,
                                                 @NotNull Configuration defaults) throws IOException {
        var backup = new File(file.getParentFile(), "config-v1.yml");
        Files.copy(file.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING);
        writeBundledDefault(file);
        var fresh = provider.load(file, defaults);
        fresh.set("auth-server", old.getString("auth_server", "auth"));
        fresh.set("global-fallback", old.getString("fallback_server", "lobby"));
        fresh.set("excluded-previous-servers", old.getStringList("excluded_previous_servers"));
        provider.save(fresh, file);
        logger.warning("Migrated a 1.x config: old file kept as config-v1.yml. Review first-join-server, "
                + "default-server and fallbacks in config.yml (comments were lost by the migration).");
        return fresh;
    }

    private @NotNull BridgeConfig parse(@NotNull Configuration c, @NotNull Configuration defaults) {
        var status = new BridgeConfig.Status(
                positive(c, "status.ping-interval-ms"),
                positive(c, "status.ping-timeout-ms"),
                positive(c, "status.max-age-ms"),
                c.getBoolean("status.skip-full-servers"));
        var connect = new BridgeConfig.Connect(
                positive(c, "connect.tcp-timeout-ms"),
                positive(c, "connect.login-timeout-ms"),
                positive(c, "connect.join-timeout-ms"),
                intMap(c.getSection("connect.join-timeout-per-server")),
                positive(c, "connect.max-attempts"),
                positive(c, "connect.failed-join-memory-minutes"));
        return new BridgeConfig(
                c.getString("auth-server"),
                emptyToNull(c.getString("first-join-server")),
                emptyToNull(c.getString("default-server")),
                c.getString("global-fallback"),
                stringMap(c.getSection("fallbacks")),
                new LinkedHashSet<>(c.getStringList("excluded-previous-servers")),
                c.getBoolean("redirect-on-kick"),
                status,
                connect,
                mergedStrings(c.getSection("messages"), defaults.getSection("messages")));
    }

    private static int positive(@NotNull Configuration c, @NotNull String path) {
        int value = c.getInt(path);
        if (value <= 0) {
            throw new IllegalArgumentException(path + " must be > 0, got " + value);
        }
        return value;
    }

    private static @NotNull Map<String, String> stringMap(@Nullable Configuration section) {
        var map = new HashMap<String, String>();
        if (section == null) {
            return map;
        }
        for (String key : section.getKeys()) {
            map.put(key, section.getString(key));
        }
        return Map.copyOf(map);
    }

    /** Every key of the bundled defaults plus the file's own keys; a key missing from the file keeps its default. */
    private static @NotNull Map<String, String> mergedStrings(@NotNull Configuration section,
                                                              @NotNull Configuration defaultSection) {
        var map = new HashMap<String, String>();
        for (String key : defaultSection.getKeys()) {
            map.put(key, defaultSection.getString(key));
        }
        for (String key : section.getKeys()) {
            map.put(key, section.getString(key));
        }
        return Map.copyOf(map);
    }

    private static @NotNull Map<String, Integer> intMap(@Nullable Configuration section) {
        var map = new HashMap<String, Integer>();
        if (section == null) {
            return map;
        }
        for (String key : section.getKeys()) {
            map.put(key, section.getInt(key));
        }
        return Map.copyOf(map);
    }

    private static @Nullable String emptyToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
