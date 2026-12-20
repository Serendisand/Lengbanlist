package org.leng.listener;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.leng.Lengbanlist;
import org.leng.service.BanManager;
import org.leng.service.BanScreenMessage;
import org.leng.object.BanIpEntry;
import org.leng.object.ReportEntry;
import org.leng.util.CommandTextUtils;
import org.leng.util.MessageUtils;
import org.leng.util.ServerScheduler;
import org.leng.service.PlayerIpHistoryService;
import org.leng.util.ErrorReporter;
import org.leng.util.TimeFormats;

import java.util.List;

public class PlayerJoinListener implements Listener {

    private final Lengbanlist plugin;

    public PlayerJoinListener(Lengbanlist plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onPreLogin(AsyncPlayerPreLoginEvent event) {
        boolean banEnabled = plugin.isFeatureSwitchOn("ban");
        boolean banIpEnabled = plugin.isFeatureSwitchOn("ban-ip");
        if (!banEnabled && !banIpEnabled) {
            return;
        }
        try {
            String ip = event.getAddress() == null ? null : event.getAddress().getHostAddress();
            BanManager.PreLoginBan ban = plugin.getBanManager().findPreLoginBan(
                    event.getName(), event.getUniqueId(), ip, banEnabled, banIpEnabled);
            if (ban == null) {
                return;
            }
            String screen = BanScreenMessage.build(plugin, event.getName(), ban.staff(),
                    ban.reason(), ban.expiresAtMillis(), ban.type(), plugin.getBanManager().appealUrl());
            event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_BANNED, screen);
            recordBlockedLogin(event.getName(), event.getUniqueId(), ip);
            plugin.getLogger().info("已拦截封禁玩家登录: " + event.getName()
                    + (ban.matchedIp() == null ? "" : "（命中 " + ban.matchedIp() + "）"));
        } catch (Throwable t) {
            ErrorReporter.record(plugin, "登录前封禁检查失败: " + event.getName(), t);
        }
    }

    /**
     * 预登录就拦下的玩家走不到 prepareJoin，这里补记 IP 与身份历史，供 /lban alts 和 IP 关联使用。
     * 写库丢到异步线程，别在 Netty 登录线程上等 SQLite 锁。
     */
    private void recordBlockedLogin(String name, java.util.UUID uuid, String ip) {
        ServerScheduler.runAsync(plugin, () -> {
            try {
                PlayerIpHistoryService.saveLoginIp(uuid, name, ip);
                if (uuid != null) {
                    plugin.getIdentityResolver().record(uuid.toString(), name, System.currentTimeMillis());
                }
            } catch (Throwable t) {
                ErrorReporter.record(plugin, "记录封禁玩家登录历史失败: " + name, t);
            }
        });
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        boolean banEnabled = plugin.isFeatureSwitchOn("ban");
        boolean banIpEnabled = plugin.isFeatureSwitchOn("ban-ip");
        // 玩家相关字段在主线程先抓出来：异步线程里碰 Player 在 Folia 上属于跨线程访问。
        String playerName = player.getName();
        java.util.UUID playerUuid = player.getUniqueId();
        String playerIp = resolvePlayerIp(player);

        // 封禁检查会读封禁缓存；缓存过期时那是一次数据库查询，绝不能压在登录主线程上。
        ServerScheduler.runAsync(plugin, () -> {
            try {
                if (banEnabled || banIpEnabled) {
                    plugin.getBanManager().checkBanOnJoin(player, playerName, playerUuid, playerIp,
                            banEnabled, banIpEnabled);
                }
                // 即使玩家随后被踢出，也要记录本次登录的 IP 与身份：
                // /lban alts、IP 关联告警与查询都依赖这份历史。
                prepareJoin(player, playerName, playerUuid, playerIp);
            } catch (Throwable t) {
                ErrorReporter.record(plugin, "玩家登录处理失败: " + playerName, t);
            }
        });

        if (plugin.isFeatureSwitchOn("vpn-detection") && playerIp != null
                && org.leng.service.IpAssociationManager.isRealIp(playerIp)) {
            ServerScheduler.runAsync(plugin, () -> {
                boolean isVpn = plugin.getIpAssociationManager().isVpnIp(playerIp);
                if (isVpn) {
                    String action = plugin.getConfig().getString("vpn-detection.action", "warn");
                    ServerScheduler.runTask(plugin, player, () -> handleVpnDetection(player, playerIp, action));
                }
            });
        }
    }

    private static String resolvePlayerIp(Player player) {
        try {
            if (player.getAddress() == null || player.getAddress().getAddress() == null) {
                return null;
            }
            return player.getAddress().getAddress().getHostAddress();
        } catch (Throwable t) {
            return null;
        }
    }

    private void prepareJoin(Player player, String playerName, java.util.UUID playerUuid, String playerIp) {
        PlayerIpHistoryService.saveLoginIp(playerUuid, playerName, playerIp);
        plugin.getIdentityResolver().record(playerUuid.toString(), playerName, System.currentTimeMillis());

        if (plugin.isFeatureSwitchOn("ip-association")) {
            List<String> associatedPlayers = plugin.getIpAssociationManager()
                    .getOtherPlayersOnIp(playerName, playerUuid, playerIp);
            if (!associatedPlayers.isEmpty()) {
                ServerScheduler.runTask(plugin, player, () -> notifyIpAssociation(player, associatedPlayers));
            }
        }

        if (plugin.isFeatureSwitchOn("report")) {
            List<ReportEntry> reports = plugin.getReportManager()
                    .getReportsByReporterWithStatus(playerName, "受理中");
            if (!reports.isEmpty()) {
                ServerScheduler.runTask(plugin, player, () -> notifyHandledReports(player, reports));
            }
        }

        if (plugin.isFeatureSwitchOn("offline-warn") && plugin.getConfig().getBoolean("offline-warn.notify-on-join", true)) {
            int count = plugin.getWarnManager().countActiveWarnings(playerName);
            if (count > 0) {
                String msg = plugin.getModelManager().getCurrentModel().getPendingWarningsNotice(count);
                ServerScheduler.runTask(plugin, player, () -> {
                    if (player.isOnline()) {
                        MessageUtils.sendMessage(player, msg);
                    }
                });
            }
        }

        if (plugin.isFeatureSwitchOn("appeal")
                && plugin.getConfig().getBoolean("appeal.enabled", true)) {
            org.leng.object.AppealEntry appeal = plugin.getAppealManager().pendingResultFor(playerName);
            if (appeal != null) {
                plugin.getAppealManager().markNotified(appeal.id());
                ServerScheduler.runTask(plugin, player, () -> MessageUtils.sendMessage(player, plugin.getMessagePrefix()
                        + "§7你的申诉（" + appeal.status() + "）"
                        + (appeal.response().isEmpty() ? "" : "：§f" + appeal.response())));
            }
        }
    }

    private void notifyIpAssociation(Player joined, List<String> associatedPlayers) {
        String message = plugin.getMessagePrefix() + "§e玩家 §f" + joined.getName() + " §e的 IP 曾由以下玩家使用: §f"
                + String.join("§7, §f", associatedPlayers);
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (online.hasPermission("lengbanlist.check") || online.isOp()) {
                MessageUtils.sendMessage(online, "§7[§cIP关联§7] §f" + joined.getName() + " §e的 IP 存在关联账号");
            }
        }
        Bukkit.getConsoleSender().sendMessage("§7[§cIP关联§7] " + message);
    }

    private void notifyHandledReports(Player reporter, List<ReportEntry> reports) {
        MessageUtils.sendMessage(reporter, plugin.getMessagePrefix() + "§7——————————");
        MessageUtils.sendMessage(reporter, plugin.getMessagePrefix() + "§a你的举报已被处理。");
        reporter.spigot().sendMessage(
                new net.md_5.bungee.api.chat.TextComponent(plugin.getMessagePrefix() + " "),
                CommandTextUtils.createCommandButton("§a【我已阅读】", "/report ack " + reports.get(0).getId())
        );
        MessageUtils.sendMessage(reporter, plugin.getMessagePrefix() + "§7——————————");
    }

    private void handleVpnDetection(Player player, String ip, String action) {
        String prefix = plugin.getMessagePrefix();
        switch (action == null ? "warn" : action.toLowerCase(java.util.Locale.ROOT)) {
            case "ban":
                String banDurationStr = plugin.getConfig().getString("vpn-detection.ban-duration", "7d");
                String banReason = plugin.getConfig().getString("vpn-detection.ban-reason", "使用代理/VPN 登录");
                long duration = TimeFormats.parseTime(banDurationStr);
                if (duration <= 0) duration = TimeFormats.daysToMillis(7);
                long endTime = TimeFormats.calculateEndTime(duration);
                BanManager.BanMutationResult banResult = plugin.getBanManager().tryBanIp(
                        new BanIpEntry(ip, "VPN-Detection", endTime, banReason, false));
                if (!banResult.isApplied()) {
                    plugin.getLogger().warning("VPN 检测自动封禁失败: player=" + player.getName()
                            + ", ip=" + ip + ", result=" + banResult);
                    break;
                }
                player.kickPlayer("§c检测到代理/VPN 连接\n\n§f" + banReason + "\n§e请联系管理员解决");
                for (Player online : Bukkit.getOnlinePlayers()) {
                    if (online.hasPermission("lengbanlist.check") || online.isOp()) {
                        MessageUtils.sendMessage(online, "§7[§cVPN检测§7] " + prefix + "§c" + player.getName() + " §e因使用代理/VPN 已被自动封禁");
                    }
                }
                Bukkit.getConsoleSender().sendMessage("§7[§cVPN检测§7] " + player.getName() + " 因使用代理/VPN 已被自动封禁 (IP: " + ip + ")");
                break;
            case "kick":
                String kickMsg = plugin.getConfig().getString("vpn-detection.kick-message", "请关闭代理/VPN后重新加入");
                player.kickPlayer("§c检测到代理/VPN 连接\n\n§f" + kickMsg);
                for (Player online : Bukkit.getOnlinePlayers()) {
                    if (online.hasPermission("lengbanlist.check") || online.isOp()) {
                        MessageUtils.sendMessage(online, "§7[§cVPN检测§7] " + prefix + "§e" + player.getName() + " §e因使用代理/VPN 被踢出");
                    }
                }
                Bukkit.getConsoleSender().sendMessage("§7[§cVPN检测§7] " + player.getName() + " 因使用代理/VPN 被踢出 (IP: " + ip + ")");
                break;
            default:
                for (Player online : Bukkit.getOnlinePlayers()) {
                    if (online.hasPermission("lengbanlist.check") || online.isOp()) {
                        MessageUtils.sendMessage(online, "§7[§cVPN检测§7] " + prefix + "§e" + player.getName() + " §c可能正在使用代理/VPN 登录");
                    }
                }
                Bukkit.getConsoleSender().sendMessage("§7[§cVPN检测§7] " + player.getName() + " 可能正在使用代理/VPN (IP: " + ip + ")");
                break;
        }
    }
}
