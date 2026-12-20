package fun.milkyway.bauthbridge.paper;

import com.destroystokyo.paper.event.server.AsyncTabCompleteEvent;
import io.papermc.paper.event.player.PlayerOpenSignEvent;
import io.papermc.paper.event.player.PlayerPickItemEvent;
import io.papermc.paper.event.world.WorldGameRuleChangeEvent;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.entity.Entity;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerCommandSendEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerEditBookEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerToggleFlightEvent;
import org.bukkit.event.vehicle.VehicleDamageEvent;
import org.bukkit.event.vehicle.VehicleDestroyEvent;
import org.bukkit.event.vehicle.VehicleEnterEvent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.Set;
import java.util.logging.Logger;

/**
 * Hard lock for players who have not logged in yet, on top of BaronessAuth's freeze. Tested gaps it closes
 * (Paper 26.3, BaronessAuth 0.2.0): every command runs during the captcha; the F3+F4 game-mode packet works for anyone
 * with gamemode permission (and in creative, existing command blocks can be edited = console commands), and so does the
 * game-rules screen packet; entities can
 * be attacked and broken; a modified client can walk freely (the freeze is only walk speed 0); tab completion lists
 * every command and online player. Only BaronessAuth's own commands and the captcha click are allowed.
 */
final class GuardListener implements Listener {

    private static final Set<String> AUTH_COMMANDS = Set.of("login", "l", "register", "reg");
    private static final String ANTIBOT_CLICK_PREFIX = "bauth-antibotclick-";
    /** Teleports the player causes themselves; plugin and command teleports (BaronessAuth's own) stay allowed. */
    private static final Set<String> PLAYER_TELEPORT_CAUSES = Set.of(
            "ENDER_PEARL", "CHORUS_FRUIT", "CONSUMABLE_EFFECT", "SPECTATE", "NETHER_PORTAL", "END_PORTAL",
            "END_GATEWAY");

    private final AuthGuard guard;
    private final Logger logger;
    /** Set while this listener itself resets a game mode, so its own change is not cancelled. */
    private boolean resettingGameMode;

    GuardListener(@NotNull AuthGuard guard, @NotNull Logger logger) {
        this.guard = guard;
        this.logger = logger;
    }

    // ---------------------------------------------------------------- state

    /** A creative or spectator game mode saved on this server would give command-block and spectator powers. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(@NotNull PlayerJoinEvent event) {
        var player = event.getPlayer();
        var mode = player.getGameMode();
        if (!guard.isGuarded(player) || (mode != GameMode.CREATIVE && mode != GameMode.SPECTATOR)) {
            return;
        }
        var target = Bukkit.getDefaultGameMode();
        if (target == GameMode.CREATIVE || target == GameMode.SPECTATOR) {
            target = GameMode.ADVENTURE;
        }
        resettingGameMode = true;
        try {
            player.setGameMode(target);
        } finally {
            resettingGameMode = false;
        }
        logger.info("Reset " + player.getName() + " from " + mode + " to " + target + " until they log in");
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(@NotNull PlayerQuitEvent event) {
        guard.forget(event.getPlayer());
    }

    // ---------------------------------------------------------------- commands and completion

    @EventHandler(priority = EventPriority.LOWEST)
    public void onCommand(@NotNull PlayerCommandPreprocessEvent event) {
        if (!guard.isGuarded(event.getPlayer())) {
            return;
        }
        var label = event.getMessage().substring(1).stripLeading().split(" ", 2)[0].toLowerCase(Locale.ROOT);
        if (!AUTH_COMMANDS.contains(label) && !label.startsWith(ANTIBOT_CLICK_PREFIX)) {
            event.setCancelled(true);
        }
    }

    /** The command tree sent to the client: only the auth commands until login. */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onCommandSend(@NotNull PlayerCommandSendEvent event) {
        if (guard.isGuarded(event.getPlayer())) {
            event.getCommands().removeIf(command -> !AUTH_COMMANDS.contains(command));
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onTabComplete(@NotNull AsyncTabCompleteEvent event) {
        if (event.getSender() instanceof Player player && guard.isGuarded(player)) {
            event.setCancelled(true);
        }
    }

    // ---------------------------------------------------------------- game mode, movement, teleports

    @EventHandler(priority = EventPriority.LOWEST)
    public void onGameModeChange(@NotNull PlayerGameModeChangeEvent event) {
        if (!resettingGameMode && guard.isGuarded(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    /** The 26.x game-rules screen sends game rules straight from the client for anyone with gamerule permission. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onGameRuleChange(@NotNull WorldGameRuleChangeEvent event) {
        if (event.getCommandSender() instanceof Player player && guard.isGuarded(player)) {
            event.setCancelled(true);
        }
    }

    /** Server-side freeze: a modified client ignores BaronessAuth's walk speed 0. Looking around stays allowed. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onMove(@NotNull PlayerMoveEvent event) {
        if (event.hasChangedPosition() && guard.isGuarded(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onTeleport(@NotNull PlayerTeleportEvent event) {
        if (PLAYER_TELEPORT_CAUSES.contains(event.getCause().name()) && guard.isGuarded(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onToggleFlight(@NotNull PlayerToggleFlightEvent event) {
        cancelIfGuarded(event.getPlayer(), event);
    }

    // ---------------------------------------------------------------- world and entities

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteract(@NotNull PlayerInteractEvent event) {
        cancelIfGuarded(event.getPlayer(), event);
    }

    /** Also covers interact-at and armor stand manipulation (subclasses). */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteractEntity(@NotNull PlayerInteractEntityEvent event) {
        cancelIfGuarded(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDamageEntity(@NotNull EntityDamageByEntityEvent event) {
        cancelIfGuarded(responsiblePlayer(event.getDamager()), event);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onHangingBreak(@NotNull HangingBreakByEntityEvent event) {
        cancelIfGuarded(responsiblePlayer(event.getRemover()), event);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onVehicleDamage(@NotNull VehicleDamageEvent event) {
        cancelIfGuarded(responsiblePlayer(event.getAttacker()), event);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onVehicleDestroy(@NotNull VehicleDestroyEvent event) {
        cancelIfGuarded(responsiblePlayer(event.getAttacker()), event);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onVehicleEnter(@NotNull VehicleEnterEvent event) {
        cancelIfGuarded(responsiblePlayer(event.getEntered()), event);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onBlockBreak(@NotNull BlockBreakEvent event) {
        cancelIfGuarded(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onBlockPlace(@NotNull BlockPlaceEvent event) {
        cancelIfGuarded(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onBucketEmpty(@NotNull PlayerBucketEmptyEvent event) {
        cancelIfGuarded(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onBucketFill(@NotNull PlayerBucketFillEvent event) {
        cancelIfGuarded(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onOpenSign(@NotNull PlayerOpenSignEvent event) {
        cancelIfGuarded(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onSignChange(@NotNull SignChangeEvent event) {
        cancelIfGuarded(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProjectile(@NotNull ProjectileLaunchEvent event) {
        cancelIfGuarded(responsiblePlayer(event.getEntity()), event);
    }

    // ---------------------------------------------------------------- items and inventories

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPickup(@NotNull EntityPickupItemEvent event) {
        cancelIfGuarded(event.getEntity() instanceof Player player ? player : null, event);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrop(@NotNull PlayerDropItemEvent event) {
        cancelIfGuarded(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onConsume(@NotNull PlayerItemConsumeEvent event) {
        cancelIfGuarded(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onSwapHands(@NotNull PlayerSwapHandItemsEvent event) {
        cancelIfGuarded(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onEditBook(@NotNull PlayerEditBookEvent event) {
        cancelIfGuarded(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPickItem(@NotNull PlayerPickItemEvent event) {
        cancelIfGuarded(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInventoryOpen(@NotNull InventoryOpenEvent event) {
        cancelIfGuarded(asPlayer(event.getPlayer()), event);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInventoryClick(@NotNull InventoryClickEvent event) {
        cancelIfGuarded(asPlayer(event.getWhoClicked()), event);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInventoryDrag(@NotNull InventoryDragEvent event) {
        cancelIfGuarded(asPlayer(event.getWhoClicked()), event);
    }

    // ---------------------------------------------------------------- helpers

    private void cancelIfGuarded(@Nullable Player player, @NotNull Cancellable event) {
        if (guard.isGuarded(player)) {
            event.setCancelled(true);
        }
    }

    /** The player behind an action: the entity itself, or the shooter of a projectile. */
    private static @Nullable Player responsiblePlayer(@Nullable Entity entity) {
        if (entity instanceof Player player) {
            return player;
        }
        if (entity instanceof Projectile projectile && projectile.getShooter() instanceof Player shooter) {
            return shooter;
        }
        return null;
    }

    private static @Nullable Player asPlayer(@NotNull HumanEntity entity) {
        return entity instanceof Player player ? player : null;
    }
}
