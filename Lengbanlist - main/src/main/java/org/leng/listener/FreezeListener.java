package org.leng.listener;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.leng.Lengbanlist;
import org.leng.object.FreezeEntry;
import org.leng.util.MessageUtils;
import org.leng.util.ServerScheduler;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.leng.service.MutedCommandPolicy;

public class FreezeListener implements Listener {

    private static final long NOTICE_COOLDOWN_MS = 3000L;

    private final Lengbanlist plugin;
    private final Map<UUID, Long> lastNotice = new ConcurrentHashMap<>();
    private volatile List<String> allowedCommands;

    public FreezeListener(Lengbanlist plugin) {
        this.plugin = plugin;
    }

    /** 配置重载后调用；下一次命令检查会重新读取允许列表。 */
    public void invalidateConfigCache() {
        allowedCommands = null;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        // 冻结缓存未命中时会查身份层（数据库），放到异步线程；
        // notify() 自己会切回玩家的调度器。
        String playerName = player.getName();
        ServerScheduler.runAsync(plugin, () -> {
            FreezeEntry entry = plugin.getFreezeManager().getByName(playerName);
            if (entry != null) {
                plugin.getFreezeManager().notify(player, entry.reason());
            }
        });
    }

    @EventHandler
    public void onQuit(org.bukkit.event.player.PlayerQuitEvent event) {
        lastNotice.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        if (!frozen(event.getPlayer())) {
            return;
        }
        Location from = event.getFrom();
        Location to = event.getTo();
        if (to == null) {
            return;
        }
        if (from.getWorld() != null && to.getWorld() != null && !from.getWorld().equals(to.getWorld())) {
            blocked(event.getPlayer(), event);
            return;
        }
        if (from.getX() == to.getX() && from.getY() == to.getY() && from.getZ() == to.getZ()) {
            return;
        }
        event.setTo(from);
        remind(event.getPlayer());
    }

    @EventHandler(ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        blocked(event.getPlayer(), event);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        blocked(event.getPlayer(), event);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        blocked(event.getPlayer(), event);
    }

    @EventHandler(ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getAction() == Action.PHYSICAL) {
            return;
        }
        blocked(event.getPlayer(), event);
    }

    @EventHandler(ignoreCancelled = true)
    public void onDropItem(PlayerDropItemEvent event) {
        blocked(event.getPlayer(), event);
    }

    @EventHandler(ignoreCancelled = true)
    public void onSwapHandItems(PlayerSwapHandItemsEvent event) {
        blocked(event.getPlayer(), event);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        blocked(event.getPlayer(), event);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent event) {
        blocked(event.getPlayer(), event);
    }

    @EventHandler(ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player)) {
            return;
        }
        blocked((Player) event.getWhoClicked(), event);
    }

    @EventHandler(ignoreCancelled = true)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (!(event.getWhoClicked() instanceof Player)) {
            return;
        }
        blocked((Player) event.getWhoClicked(), event);
    }

    @EventHandler(ignoreCancelled = true)
    public void onDamageByEntity(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Player)) {
            return;
        }
        blocked((Player) event.getDamager(), event);
    }

    @EventHandler(ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        Player player = event.getPlayer();
        // 先判冻结再读配置：没人被冻结时绝大多数命令不碰 YAML
        if (!frozen(player)) {
            return;
        }
        if (!plugin.getConfig().getBoolean("freeze.block-commands", true)) {
            return;
        }
        if (allowedCommand(event.getMessage())) {
            return;
        }
        blocked(player, event);
    }

    private List<String> allowedCommands() {
        List<String> cached = allowedCommands;
        if (cached == null) {
            cached = List.copyOf(plugin.getConfig().getStringList("freeze.allowed-commands"));
            allowedCommands = cached;
        }
        return cached;
    }

    private boolean allowedCommand(String message) {
        List<String> allowed = allowedCommands();
        if (allowed.isEmpty()) {
            return false;
        }
        return MutedCommandPolicy.isBlocked(message, allowed, true);
    }

    private boolean frozen(Player player) {
        if (player == null) {
            return false;
        }
        // 没人被冻结时最常见的路径：不读配置、不拼小写名字，直接放行
        org.leng.service.FreezeManager freezeManager = plugin.getFreezeManager();
        return freezeManager.hasAnyFrozen()
                && plugin.isFeatureSwitchOn("freeze")
                && freezeManager.isFrozen(player);
    }

    private void blocked(Player player, Cancellable event) {
        if (!frozen(player)) {
            return;
        }
        event.setCancelled(true);
        remind(player);
    }

    private void remind(Player player) {
        long now = System.currentTimeMillis();
        Long last = lastNotice.get(player.getUniqueId());
        if (last != null && now - last < NOTICE_COOLDOWN_MS) {
            return;
        }
        lastNotice.put(player.getUniqueId(), now);
        MessageUtils.sendMessage(player, plugin.getModelManager().getCurrentModel().getFreezeReminder());
    }
}
