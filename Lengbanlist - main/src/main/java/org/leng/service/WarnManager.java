package org.leng.service;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.leng.Lengbanlist;
import org.leng.api.events.LengbanlistUnwarnEvent;
import org.leng.api.events.LengbanlistWarnEvent;
import org.leng.object.BanEntry;
import org.leng.object.BanIpEntry;
import org.leng.object.WarnEntry;
import org.leng.storage.DatabaseManager;
import org.leng.util.CommandTextUtils;
import org.leng.util.ErrorReporter;
import org.leng.util.IpPatternMatcher;
import org.leng.util.MessageUtils;
import org.leng.util.TimeFormats;

import java.util.List;
import java.util.stream.Collectors;

public class WarnManager {

    /** 自动封禁使用的操作人标识，同时用于识别一条封禁是不是 LBAC 自动产生的。 */
    public static final String AUTO_STAFF = "LBAC";

    private final Lengbanlist plugin;
    private final DatabaseManager db;
    private volatile WarnPolicy policy = WarnPolicy.defaults();

    public WarnManager(Lengbanlist plugin) {
        this.plugin = plugin;
        this.db = plugin.getDatabaseManager();
        reloadPolicy();
    }

    public void reloadPolicy() {
        this.policy = WarnPolicy.fromConfig(plugin.getConfig(), plugin.getLogger());
    }

    public WarnPolicy getPolicy() {
        return policy;
    }

    public boolean warnPlayer(String player, String staff, String reason) {
        if (player == null || player.isBlank()) {
            return false;
        }
        // IP / CIDR / 通配符目标统一成入库形态，命令、Web、GUI 走同一套写法
        String normalizedTarget = IpPatternMatcher.normalizeIpOrCidr(player);
        if (normalizedTarget != null) {
            player = normalizedTarget;
        }
        String safeStaff = staff == null || staff.isBlank() ? "System" : staff;
        String safeReason = reason == null ? "" : reason;
        WarnEntry entry = new WarnEntry(player, safeStaff, System.currentTimeMillis(), safeReason);
        if (!db.upsertWarning(entry)) {
            plugin.getLogger().warning("警告写入失败: target=" + player + ", staff=" + safeStaff);
            return false;
        }
        plugin.getAuditManager().log("警告", safeStaff, player, safeReason);
        Bukkit.getPluginManager().callEvent(new LengbanlistWarnEvent(entry));
        checkAutoBan(player);
        if (plugin.isFeatureSwitchOn("offline-warn") && !IpPatternMatcher.looksLikeIp(player)) {
            Player targetPlayer = plugin.getServer().getPlayer(player);
            if (targetPlayer == null) {
                Player staffPlayer = plugin.getServer().getPlayer(safeStaff);
                if (staffPlayer != null) {
                    MessageUtils.sendMessage(staffPlayer, plugin.getModelManager().getCurrentModel().onWarnOffline(player, safeReason));
                }
            }
        }
        return true;
    }

    public int countActiveWarnings(String target) {
        return db.countWarnings(target, true);
    }

    public int countWarnedPlayers() {
        return db.countWarnedPlayers();
    }

    public List<WarnEntry> getAllWarnings(String target) {
        return db.getWarnings(target, false);
    }

    public List<String> getWarnedPlayers() {
        return db.getWarnedPlayers();
    }

    public List<WarnEntry> getActiveWarnings(String target) {
        long oneDayAgo = System.currentTimeMillis() - 24L * 60 * 60 * 1000;
        return db.getWarnings(target, true).stream()
                .filter(e -> e.getTime() > oneDayAgo)
                .collect(Collectors.toList());
    }

    public boolean unwarnPlayer(String target, int warnId, CommandSender actor) {
        List<WarnEntry> playerWarnings = getAllWarnings(target);
        if (warnId > 0 && warnId <= playerWarnings.size()) {
            WarnEntry entry = playerWarnings.get(warnId - 1);
            if (!entry.isRevoked()) {
                entry = entry.revoke();
                if (!db.updateWarningRevoked(entry.getId(), true, target)) {
                    return false;
                }
                plugin.getAuditManager().log("取消警告", CommandTextUtils.getSenderName(actor), target, "警告ID: " + entry.getId());
                Bukkit.getPluginManager().callEvent(new LengbanlistUnwarnEvent(target, entry.getId(), CommandTextUtils.getSenderName(actor)));
                checkUnbanIfNecessary(target);
                return true;
            }
        }
        return false;
    }

    /** 撤销目标全部未撤销警告，返回实际撤销条数。 */
    public int unwarnAll(String target, CommandSender actor) {
        String actorName = CommandTextUtils.getSenderName(actor);
        StringBuilder reason = new StringBuilder();
        int revoked = 0;
        for (WarnEntry warning : getAllWarnings(target)) {
            if (warning.isRevoked()) {
                continue;
            }
            WarnEntry entry = warning.revoke();
            if (!db.updateWarningRevoked(entry.getId(), true, target)) {
                continue;
            }
            Bukkit.getPluginManager().callEvent(new LengbanlistUnwarnEvent(target, entry.getId(), actorName));
            if (reason.length() > 0) {
                reason.append(',');
            }
            reason.append("警告ID: ").append(entry.getId());
            revoked++;
        }
        if (revoked > 0) {
            plugin.getAuditManager().log("取消警告", actorName, target, reason.toString());
            checkUnbanIfNecessary(target);
        }
        return revoked;
    }

    private void checkAutoBan(String player) {
        if (!policy.enabled()) {
            return;
        }
        try {
            String target = normalize(player);
            long now = System.currentTimeMillis();
            List<WarnEntry> validWarnings = validWarnings(target, now);
            if (validWarnings.size() < policy.threshold()) {
                return;
            }
            int triggerCount = policy.triggerCount(validWarnings.size());
            if (triggerCount <= 0) {
                return;
            }

            long banDuration = policy.durationForTrigger(triggerCount);
            long endTime = TimeFormats.calculateEndTime(banDuration);
            String reason = policy.formatReason(validWarnings.size(), triggerCount);
            String durationText = TimeFormats.formatDuration(banDuration);

            if (IpPatternMatcher.isValidIpOrCidr(target)) {
                BanIpEntry existingIpBan = plugin.getBanManager().getBanIpEntry(target);
                if (existingIpBan != null && isBanStillActive(existingIpBan.getExpiresAtMillis(), now)) {
                    // 手动封禁优先：LBAC 不能把管理员写的时长/理由覆盖掉。
                    if (!isLbacBan(existingIpBan.getStaff())) {
                        return;
                    }
                    int previousTrigger = WarnPolicy.parseTrigger(existingIpBan.getReason());
                    if (triggerCount <= previousTrigger) {
                        return;
                    }
                }

                BanIpEntry ipBanEntry = new BanIpEntry(target, AUTO_STAFF, endTime, reason, true);
                BanManager.BanMutationResult result = plugin.getBanManager().tryBanIp(ipBanEntry);
                if (result.isApplied()) {
                    broadcastOrLog(String.format(
                            "§6[LBAC] §e%s §c因累计%d次警告被自动封禁§a%s §6<此封禁由系统决定>",
                            target, validWarnings.size(), durationText));
                } else {
                    logAutomaticMutationFailure("封禁 IP", target, result);
                }
            } else {
                BanEntry existingBan = plugin.getBanManager().getBanEntry(target);
                if (existingBan != null && isBanStillActive(existingBan.getExpiresAtMillis(), now)) {
                    // 同上：已有的手动封禁不被自动封禁覆盖。
                    if (!isLbacBan(existingBan.getStaff())) {
                        return;
                    }
                    int previousTrigger = WarnPolicy.parseTrigger(existingBan.getReason());
                    if (triggerCount <= previousTrigger) {
                        return;
                    }
                }

                BanEntry banEntry = new BanEntry(target, AUTO_STAFF, endTime, reason, true);
                BanManager.BanMutationResult result = plugin.getBanManager().tryBanPlayer(banEntry);
                if (result.isApplied()) {
                    broadcastOrLog(String.format(
                            "§6[LBAC] §e%s §c因累计%d次警告被自动封禁§a%s §6<此封禁由系统决定>",
                            target, validWarnings.size(), durationText));
                } else {
                    logAutomaticMutationFailure("封禁玩家", target, result);
                }
            }
        } catch (Exception e) {
            ErrorReporter.record(plugin, "警告自动封禁检查失败", e);
        }
    }

    /** 数据库里的封禁行可能已过期但定时清理还没跑，不能当成“手动封禁优先”。 */
    private static boolean isBanStillActive(long expiresAt, long now) {
        return expiresAt == Long.MAX_VALUE || expiresAt > now;
    }

    public void checkUnbanIfNecessary(String player) {
        if (!policy.enabled() || !policy.autoUnban()) {
            return;
        }
        try {
            String target = normalize(player);
            long now = System.currentTimeMillis();
            List<WarnEntry> validWarnings = validWarnings(target, now);
            if (plugin.getDatabaseManager().isWarnCacheDegraded(target)) {
                // 读库失败时警告列表可能是空的，误判成“警告清零”会直接解掉 LBAC 封禁。
                plugin.getLogger().warning("警告缓存处于降级状态，本次跳过自动解封检查: " + player);
                return;
            }
            if (validWarnings.size() >= policy.threshold()) {
                return;
            }

            if (IpPatternMatcher.isValidIpOrCidr(target)) {
                BanIpEntry existingIpBan = plugin.getBanManager().getBanIpEntry(target);
                if (existingIpBan != null && isLbacBan(existingIpBan.getStaff())) {
                    BanManager.BanMutationResult result = plugin.getBanManager()
                            .tryUnbanIp(existingIpBan.getIp(), AUTO_STAFF, false);
                    if (result.isApplied()) {
                        broadcastOrLog(String.format(
                                "§6[LBAC] §e%s §a因警告次数减少至%d次，自动解封",
                                target, validWarnings.size()));
                    } else {
                        logAutomaticMutationFailure("解封 IP", target, result);
                    }
                }
            } else {
                BanEntry existingBan = plugin.getBanManager().getBanEntry(target);
                if (existingBan != null && isLbacBan(existingBan.getStaff())) {
                    BanManager.BanMutationResult result = plugin.getBanManager()
                            .tryUnbanPlayer(existingBan.getTarget(), AUTO_STAFF, false);
                    if (result.isApplied()) {
                        broadcastOrLog(String.format(
                                "§6[LBAC] §e%s §a因警告次数减少至%d次，自动解封",
                                target, validWarnings.size()));
                    } else {
                        logAutomaticMutationFailure("解封玩家", target, result);
                    }
                }
            }
        } catch (Exception e) {
            ErrorReporter.record(plugin, "警告自动解封检查失败", e);
        }
    }

    private String normalize(String player) {
        String normalized = IpPatternMatcher.normalizeIpOrCidr(player);
        return normalized != null ? normalized : player;
    }

    private List<WarnEntry> validWarnings(String target, long now) {
        return getAllWarnings(target).stream()
                .filter(entry -> !entry.isRevoked())
                .filter(entry -> policy.withinWindow(entry.getTime(), now))
                .collect(Collectors.toList());
    }

    private boolean isLbacBan(String staff) {
        return AUTO_STAFF.equals(staff);
    }

    private void broadcastOrLog(String message) {
        if (policy.broadcast()) {
            if (org.leng.util.ServerScheduler.isFolia()) {
                MessageUtils.broadcastToServer(message);
            } else {
                plugin.getServer().broadcastMessage(message);
            }
        } else if (plugin.getLogger() != null) {
            plugin.getLogger().info(ChatColor.stripColor(message));
        }
    }

    private void logAutomaticMutationFailure(String action, String target,
                                             BanManager.BanMutationResult result) {
        if (result == BanManager.BanMutationResult.DATABASE_ERROR) {
            plugin.getLogger().warning("LBAC 自动" + action + "失败: target=" + target
                    + ", result=" + result);
        }
    }

    public long calculateBanDuration(int triggerCount) {
        return policy.durationForTrigger(triggerCount);
    }

}
