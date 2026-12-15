package org.leng.service;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.leng.Lengbanlist;
import org.leng.models.Model;
import org.leng.object.BanEntry;
import org.leng.object.BanIpEntry;
import org.leng.util.MessageUtils;
import org.leng.util.TimeFormats;
import org.leng.util.ServerScheduler;
import org.leng.util.IpPatternMatcher;

import java.util.List;
import java.util.UUID;
import org.leng.storage.DatabaseManager;

public class BanManager {

    public enum BanMutationResult {
        APPLIED,
        NOT_ACTIVE,
        STATE_CHANGED,
        REJECTED_PRIVATE_OR_RESERVED_IP,
        DATABASE_ERROR;

        public boolean isApplied() {
            return this == APPLIED;
        }
    }

    private final Lengbanlist plugin;
    private final DatabaseManager db;

    public BanManager(Lengbanlist plugin) {
        this.plugin = plugin;
        this.db = plugin.getDatabaseManager();
    }

    public BanMutationResult tryBanPlayer(BanEntry banEntry) {
        return tryBanPlayer(banEntry, false);
    }

    public BanMutationResult tryBanPlayer(BanEntry banEntry, boolean silent) {
        BanMutationResult writeResult = mapWriteResult(db.replaceActiveBan(banEntry));
        if (!writeResult.isApplied()) {
            return writeResult;
        }

        publishAppliedPlayerBan(banEntry, silent);
        return BanMutationResult.APPLIED;
    }

    void publishAppliedPlayerBan(BanEntry banEntry, boolean silent) {
        long durationMillis = issuedDurationMillis(banEntry.getExpiresAtMillis());
        String duration = TimeFormats.formatDuration(durationMillis, TimeFormats.isEnglishLocale());

        Model currentModel = plugin.getModelManager().getCurrentModel();
        String banResult = currentModel.formatBanAdded(banEntry.getTarget(), duration, banEntry.getReason());
        plugin.getAuditManager().log("封禁", banEntry.getStaff(), banEntry.getTarget(), banEntry.getReason());

        ServerScheduler.runSync(plugin, () -> {
            org.bukkit.Bukkit.getPluginManager().callEvent(new org.leng.api.events.LengbanlistBanEvent(banEntry, silent));

            Player targetPlayer = Bukkit.getPlayer(banEntry.getTarget());
            if (targetPlayer != null) {
                String kickMessage = BanScreenMessage.build(plugin, banEntry.getTarget(),
                        banEntry.getStaff(), banEntry.getReason(), banEntry.getExpiresAtMillis(),
                        "封禁", appealUrl());
                ServerScheduler.runTask(plugin, targetPlayer, () -> targetPlayer.kickPlayer(kickMessage));
            }
        });

        if (!silent) {
            if (banResult != null && !banResult.isEmpty()) {
                MessageUtils.broadcastToServer(banResult);
            } else {
                String defaultMessage = String.format("§c玩家 %s 已被封禁！原因：%s，时长：%s", banEntry.getTarget(), banEntry.getReason(), duration);
                MessageUtils.broadcastToServer(defaultMessage);
            }
        }
    }

    public BanMutationResult tryBanIp(BanIpEntry banIpEntry) {
        return tryBanIp(banIpEntry, false);
    }

    public BanMutationResult tryBanIp(BanIpEntry banIpEntry, boolean silent) {
        // 统一入库形态：扩展或 Web 直接调用服务层时，压缩形式的 IPv6 也要与登录检查一致。
        String normalized = IpPatternMatcher.normalizeIpOrCidr(banIpEntry.getIp());
        BanIpEntry entry = normalized == null || normalized.equals(banIpEntry.getIp())
                ? banIpEntry
                : new BanIpEntry(normalized, banIpEntry.getStaff(), banIpEntry.getExpiresAtMillis(),
                        banIpEntry.getReason(), banIpEntry.isAuto(), banIpEntry.isActive());
        if (isPrivateOrReservedIp(entry)) {
            return BanMutationResult.REJECTED_PRIVATE_OR_RESERVED_IP;
        }
        BanMutationResult writeResult = mapWriteResult(db.replaceActiveIpBan(entry));
        if (!writeResult.isApplied()) {
            return writeResult;
        }
        publishAppliedIpBan(entry, silent);
        return BanMutationResult.APPLIED;
    }

    void publishAppliedIpBan(BanIpEntry entry, boolean silent) {
        long durationMillis = issuedDurationMillis(entry.getExpiresAtMillis());
        String duration = TimeFormats.formatDuration(durationMillis, TimeFormats.isEnglishLocale());

        Model currentModel = plugin.getModelManager().getCurrentModel();
        String banIpResult = currentModel.formatIpBanAdded(entry.getIp(), duration, entry.getReason());
        plugin.getAuditManager().log("封禁IP", entry.getStaff(), entry.getIp(), entry.getReason());

        ServerScheduler.runSync(plugin, () -> {
            org.bukkit.Bukkit.getPluginManager().callEvent(new org.leng.api.events.LengbanlistBanIpEvent(entry, silent));
            // 在线且命中该 IP 封禁的玩家立即踢出，提示与登录检查完全一致。
            // 逐个走实体调度器：Folia 下玩家属于各自的区域线程，不能在全局线程读地址。
            for (Player online : Bukkit.getOnlinePlayers()) {
                ServerScheduler.runTask(plugin, online, () -> {
                    if (!online.isOnline() || online.getAddress() == null
                            || online.getAddress().getAddress() == null) {
                        return;
                    }
                    String ip = online.getAddress().getAddress().getHostAddress();
                    if (matchesIpBanTarget(ip, entry.getIp())) {
                        online.kickPlayer(BanScreenMessage.build(plugin, online.getName(),
                                entry.getStaff(), entry.getReason(), entry.getExpiresAtMillis(),
                                "封禁 IP", appealUrl()));
                    }
                });
            }
        });

        if (!silent) {
            if (banIpResult != null && !banIpResult.isEmpty()) {
                MessageUtils.broadcastToServer(banIpResult);
            } else {
                String defaultMessage = String.format("§cIP %s 已被封禁！原因：%s，时长：%s", entry.getIp(), entry.getReason(), duration);
                MessageUtils.broadcastToServer(defaultMessage);
            }
        }
    }

    public BanMutationResult tryUnbanPlayer(String target, String actor, boolean silent) {
        long now = System.currentTimeMillis();
        BanMutationResult writeResult = mapWriteResult(db.deactivateBanForUnban(target, now));
        if (writeResult.isApplied()) {
            Model currentModel = plugin.getModelManager().getCurrentModel();
            String unbanResult = currentModel.formatBanRemoved(target);
            plugin.getAuditManager().log("解封", actor, target, "");
            ServerScheduler.runSync(plugin, () -> org.bukkit.Bukkit.getPluginManager()
                    .callEvent(new org.leng.api.events.LengbanlistUnbanEvent(target, false, actor)));
            if (!silent) {
                if (unbanResult != null && !unbanResult.isEmpty()) {
                    MessageUtils.broadcastToServer(unbanResult);
                } else {
                    MessageUtils.broadcastToServer(String.format("§a玩家 %s 已被解封", target));
                }
            }
            return BanMutationResult.APPLIED;
        }
        return writeResult;
    }

    public BanMutationResult tryUnbanIp(String ip, String actor, boolean silent) {
        long now = System.currentTimeMillis();
        String normalized = IpPatternMatcher.normalizeIpOrCidr(ip);
        if (normalized != null) {
            ip = normalized;
        }
        BanMutationResult writeResult = mapWriteResult(db.deactivateIpBanForUnban(ip, now));
        if (writeResult == BanMutationResult.NOT_ACTIVE) {
            // 兜底旧数据：历史上可能以通配符或未归一化的 IPv6 形态入库，
            // 用缓存匹配到实际存储的等价目标再解一次。
            // 必须排除“命中更宽 CIDR”的情况：解封 1.2.3.4 不能顺手解掉 1.2.3.0/24。
            BanIpEntry matching = getMatchingIpBan(ip);
            if (matching != null && !matching.getIp().equals(ip) && isEquivalentIpTarget(ip, matching.getIp())) {
                writeResult = mapWriteResult(db.deactivateIpBanForUnban(matching.getIp(), now));
                if (writeResult.isApplied()) {
                    ip = matching.getIp();
                }
            }
        }
        if (writeResult.isApplied()) {
            final String effectiveIp = ip;
            Model currentModel = plugin.getModelManager().getCurrentModel();
            String unbanIpResult = currentModel.formatIpBanRemoved(effectiveIp);
            plugin.getAuditManager().log("解封IP", actor, effectiveIp, "");
            ServerScheduler.runSync(plugin, () -> org.bukkit.Bukkit.getPluginManager()
                    .callEvent(new org.leng.api.events.LengbanlistUnbanEvent(effectiveIp, true, actor)));
            if (!silent) {
                if (unbanIpResult != null && !unbanIpResult.isEmpty()) {
                    MessageUtils.broadcastToServer(unbanIpResult);
                } else {
                    MessageUtils.broadcastToServer(String.format("§aIP %s 已被解封", effectiveIp));
                }
            }
            return BanMutationResult.APPLIED;
        }
        return writeResult;
    }

    /** 单地址的 /32（IPv4）或 /128（IPv6）折叠成裸 IP；其他形态原样返回 null。 */
    static String collapseSingleHostCidr(String value) {
        if (value == null) {
            return null;
        }
        String normalized = IpPatternMatcher.normalizeIpOrCidr(value);
        if (normalized == null || !IpPatternMatcher.isCidrLike(normalized)) {
            return null;
        }
        int slash = normalized.indexOf('/');
        int prefix;
        try {
            prefix = Integer.parseInt(normalized.substring(slash + 1));
        } catch (NumberFormatException e) {
            return null;
        }
        boolean ipv4 = IpPatternMatcher.isIpv4(normalized.substring(0, slash));
        boolean singleHost = (ipv4 && prefix == 32) || (!ipv4 && prefix == 128);
        return singleHost ? normalized.substring(0, slash) : null;
    }

    /** 判断一个具体 IP 是否命中通配符 / CIDR / 单地址形态的封禁目标。 */
    static boolean matchesIpBanTarget(String ip, String target) {
        if (ip == null || target == null) {
            return false;
        }
        String normalized = IpPatternMatcher.normalizeIpOrCidr(target);
        if (normalized == null) {
            return false;
        }
        if (IpPatternMatcher.isWildcardIp(normalized)) {
            String cidr = IpPatternMatcher.wildcardToCidr(normalized);
            return cidr != null && IpPatternMatcher.cidrMatches(ip, cidr);
        }
        if (IpPatternMatcher.isCidrLike(normalized)) {
            return IpPatternMatcher.cidrMatches(ip, normalized);
        }
        return IpPatternMatcher.sameIp(ip, normalized);
    }

    static boolean isEquivalentIpTarget(String requested, String stored) {
        // 1.2.3.4/32 与 1.2.3.4 等价；先折叠成裸地址再比较
        String normalizedRequested = collapseSingleHostCidr(requested);
        if (normalizedRequested != null) {
            requested = normalizedRequested;
        }
        if (IpPatternMatcher.isWildcardIp(stored)) {
            String wildcardCidr = IpPatternMatcher.wildcardToCidr(stored);
            return wildcardCidr != null && IpPatternMatcher.cidrMatches(requested, wildcardCidr);
        }
        String normalizedStored = IpPatternMatcher.normalizeIpOrCidr(stored);
        if (normalizedStored == null) {
            return false;
        }
        if (IpPatternMatcher.isCidrLike(normalizedStored)) {
            int slash = normalizedStored.indexOf('/');
            String base = normalizedStored.substring(0, slash);
            int prefix;
            try {
                prefix = Integer.parseInt(normalizedStored.substring(slash + 1));
            } catch (NumberFormatException e) {
                return false;
            }
            // 单地址的 /32 或 /128 与裸 IP 语义等价；更宽的网段不能借解封单 IP 顺手解掉。
            return (prefix == 32 || prefix == 128) && IpPatternMatcher.sameIp(requested, base);
        }
        return IpPatternMatcher.sameIp(requested, normalizedStored);
    }

    public boolean isPlayerBanned(String target) {
        return db.isPlayerBanned(target);
    }

    public boolean isPlayerBannedByUuid(String uuid) {
        return db.isPlayerBannedByUuid(uuid);
    }

    public boolean isIpBanned(String ip) {
        return db.isIpBanned(ip);
    }

    public List<BanEntry> getBanList() {
        return db.getBans();
    }

    public List<BanIpEntry> getBanIpList() {
        return db.getIpBans();
    }

    public int countActiveBans() {
        return db.countActiveBans();
    }

    public int countActiveIpBans() {
        return db.countActiveIpBans();
    }

    public void checkBanOnJoin(Player player) {
        checkBanOnJoin(player, plugin.isFeatureSwitchOn("ban"), plugin.isFeatureSwitchOn("ban-ip"));
    }

    /**
     * 登录封禁检查。配置开关由调用方在主线程读好再传进来，方法本身只碰缓存与数据库，
     * 可以在异步线程执行——避免封禁缓存过期时把一次数据库查询压在登录主线程上。
     *
     * @return 是否已判定为需要拦截并安排了踢出
     */
    public boolean checkBanOnJoin(Player player, boolean banEnabled, boolean banIpEnabled) {
        if (banEnabled) {
            BanEntry nameBan = getBanEntry(player.getName());
            BanEntry ban = nameBan != null ? nameBan : getBanEntryByUuid(
                    player.getUniqueId() == null ? "" : player.getUniqueId().toString());
            if (ban != null) {
                long currentTime = System.currentTimeMillis();
                if (ban.getExpiresAtMillis() <= currentTime) {
                    BanMutationResult result = tryUnbanPlayer(ban.getTarget(), null, true);
                    if (result == BanMutationResult.DATABASE_ERROR) {
                        plugin.getLogger().warning("清理玩家过期封禁失败，本次按未封禁放行: " + player.getName());
                    }
                } else {
                    String kickMessage = BanScreenMessage.build(plugin, player.getName(),
                            ban.getStaff(), ban.getReason(), ban.getExpiresAtMillis(),
                            "封禁", appealUrl());
                    ServerScheduler.runTask(plugin, player, () -> player.kickPlayer(kickMessage));
                    return true;
                }
            }
        }

        if (banIpEnabled && player.getAddress() != null && player.getAddress().getAddress() != null) {
            String ip = player.getAddress().getAddress().getHostAddress();
            BanIpEntry banIp = getMatchingIpBan(ip);
            if (banIp != null) {
                long currentTime = System.currentTimeMillis();
                if (banIp.getExpiresAtMillis() <= currentTime) {
                    BanMutationResult result = tryUnbanIp(banIp.getIp(), null, true);
                    if (result == BanMutationResult.DATABASE_ERROR) {
                        plugin.getLogger().warning("清理过期 IP 封禁失败，本次按未封禁放行: " + banIp.getIp());
                    }
                } else {
                    String kickMessage = BanScreenMessage.build(plugin, player.getName(),
                            banIp.getStaff(), banIp.getReason(), banIp.getExpiresAtMillis(),
                            "封禁 IP", appealUrl());
                    ServerScheduler.runTask(plugin, player, () -> player.kickPlayer(kickMessage));
                    return true;
                }
            }
        }
        return false;
    }

    public record PreLoginBan(String target, String staff, String reason, long expiresAtMillis,
                              String type, String matchedIp) {
    }

    /** 登录前的封禁判定，不碰 Player，可在异步线程执行；未命中或已过期返回 null。 */
    public PreLoginBan findPreLoginBan(String name, UUID uuid, String rawIp,
                                       boolean banEnabled, boolean banIpEnabled) {
        long now = System.currentTimeMillis();
        if (banEnabled) {
            BanEntry ban = name == null || name.isEmpty() ? null : getBanEntry(name);
            if (ban == null && uuid != null) {
                ban = getBanEntryByUuid(uuid.toString());
            }
            if (ban != null) {
                if (ban.getExpiresAtMillis() <= now) {
                    expireBanQuietly(ban.getTarget());
                } else {
                    return new PreLoginBan(name, ban.getStaff(), ban.getReason(),
                            ban.getExpiresAtMillis(), "封禁", null);
                }
            }
        }
        if (banIpEnabled && rawIp != null && !rawIp.isEmpty()) {
            BanIpEntry banIp = getMatchingIpBan(rawIp);
            if (banIp != null) {
                if (banIp.getExpiresAtMillis() <= now) {
                    expireIpBanQuietly(banIp.getIp());
                } else {
                    return new PreLoginBan(name, banIp.getStaff(), banIp.getReason(),
                            banIp.getExpiresAtMillis(), "封禁 IP", banIp.getIp());
                }
            }
        }
        return null;
    }

    private void expireBanQuietly(String target) {
        try {
            BanMutationResult result = tryUnbanPlayer(target, null, true);
            if (result == BanMutationResult.DATABASE_ERROR) {
                plugin.getLogger().warning("清理玩家过期封禁失败，本次按未封禁放行: " + target);
            }
        } catch (Throwable t) {
            plugin.getLogger().warning("登录前清理过期封禁异常，本次按未封禁放行: " + target + " (" + t + ")");
        }
    }

    private void expireIpBanQuietly(String ip) {
        try {
            BanMutationResult result = tryUnbanIp(ip, null, true);
            if (result == BanMutationResult.DATABASE_ERROR) {
                plugin.getLogger().warning("清理过期 IP 封禁失败，本次按未封禁放行: " + ip);
            }
        } catch (Throwable t) {
            plugin.getLogger().warning("登录前清理过期 IP 封禁异常，本次按未封禁放行: " + ip + " (" + t + ")");
        }
    }

    public BanEntry getBanEntry(String target) {
        return db.getBan(target);
    }

    public BanEntry getBanEntryByUuid(String uuid) {
        return db.getBanByUuid(uuid);
    }

    public BanIpEntry getBanIpEntry(String ip) {
        return db.getIpBan(ip);
    }

    public BanMutationResult tryUpdateBan(BanEntry entry) {
        return mapWriteResult(db.replaceExistingActiveBan(entry));
    }

    public BanMutationResult tryUpdateIpBan(BanIpEntry entry) {
        if (isPrivateOrReservedIp(entry)) {
            return BanMutationResult.REJECTED_PRIVATE_OR_RESERVED_IP;
        }
        return mapWriteResult(db.replaceExistingActiveIpBan(entry));
    }

    private static long issuedDurationMillis(long endTime) {
        if (endTime == Long.MAX_VALUE) return Long.MAX_VALUE;
        return TimeFormats.ceilToSecond(endTime - System.currentTimeMillis());
    }

    public String appealUrl() {
        AppealManager appeals = plugin.getAppealManager();
        if (appeals == null || !appeals.isPublicEnabled()) {
            return "";
        }
        String url = appeals.publicUrl();
        return url == null ? "" : url;
    }

    boolean isPrivateOrReservedIp(BanIpEntry entry) {
        if (!IpPatternMatcher.isPrivateOrReserved(entry.getIp())) {
            return false;
        }
        plugin.getLogger().warning("已阻止封禁私有/保留 IP: " + entry.getIp() + "（staff: " + entry.getStaff() + "）");
        return true;
    }

    private BanMutationResult mapWriteResult(DatabaseManager.WriteResult writeResult) {
        if (writeResult == DatabaseManager.WriteResult.APPLIED) {
            return BanMutationResult.APPLIED;
        }
        if (writeResult == DatabaseManager.WriteResult.NO_CHANGE) {
            return BanMutationResult.NOT_ACTIVE;
        }
        return BanMutationResult.DATABASE_ERROR;
    }

    public boolean isValidIp(String ip) {
        return IpPatternMatcher.isIp(ip);
    }

    public boolean isValidIpOrCidr(String value) {
        return IpPatternMatcher.isValidIpOrCidr(value);
    }

    public BanIpEntry getMatchingIpBan(String ip) {
        if (ip == null) return null;
        String normalized = IpPatternMatcher.normalizeIpOrCidr(ip);
        return db.findMatchingIpBan(normalized != null ? normalized : ip);
    }

    public boolean isIpBannedByCidr(String ip) {
        return getMatchingIpBan(ip) != null;
    }

    public boolean isBanned(String player, String reason) {
        BanEntry banEntry = getBanEntry(player);
        return banEntry != null && banEntry.getReason().contains(reason);
    }

}
