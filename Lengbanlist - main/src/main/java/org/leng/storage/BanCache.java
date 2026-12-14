package org.leng.storage;

import org.leng.object.BanEntry;
import org.leng.object.BanIpEntry;
import org.leng.util.IpPatternMatcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

final class BanCache {

    record BanRow(BanEntry entry, String uuid) {

        BanRow {
            uuid = uuid == null ? "" : uuid.trim().toLowerCase(Locale.ROOT);
        }
    }

    interface Loader {

        List<BanRow> loadActiveBans();

        List<BanIpEntry> loadActiveIpBans();
    }

    static final class LoadFailure extends RuntimeException {
        LoadFailure(Throwable cause) {
            super(cause);
        }
    }

    static final long FAILURE_RETRY_MILLIS = 1000L;

    private static final class Snapshot {
        final Map<String, BanEntry> bansByTarget;
        final Map<String, BanEntry> bansByUuid;
        final Map<String, BanIpEntry> ipBansByIp;
        final List<BanIpEntry> ipBans;
        final List<BanEntry> allActiveBans;

        Snapshot(Map<String, BanEntry> bansByTarget, Map<String, BanEntry> bansByUuid,
                 Map<String, BanIpEntry> ipBansByIp, List<BanIpEntry> ipBans, List<BanEntry> allActiveBans) {
            this.bansByTarget = bansByTarget;
            this.bansByUuid = bansByUuid;
            this.ipBansByIp = ipBansByIp;
            this.ipBans = ipBans;
            this.allActiveBans = allActiveBans;
        }
    }

    private static final Snapshot EMPTY = new Snapshot(
            Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap(),
            Collections.emptyList(), Collections.emptyList());

    private static final Comparator<BanEntry> BY_TARGET =
            Comparator.comparing(BanEntry::getTarget, String.CASE_INSENSITIVE_ORDER);

    private final Loader loader;
    private final Logger logger;
    private final Object refreshLock = new Object();

    private volatile Snapshot snapshot = EMPTY;
    private volatile long loadedAt;
    private volatile long ttlMillis;
    private volatile boolean degraded;

    BanCache(Loader loader, long ttlMillis, Logger logger) {
        this.loader = loader;
        this.logger = logger;
        setTtlMillis(ttlMillis);
    }

    void setTtlMillis(long ttlMillis) {
        this.ttlMillis = Math.max(1000L, ttlMillis);
    }

    void invalidate() {
        synchronized (refreshLock) {
            loadedAt = 0L;
        }
    }

    void reload() {
        invalidate();
        ensureFresh();
    }

    private void ensureFresh() {
        long stamp = loadedAt;
        if (stamp != 0L && System.currentTimeMillis() - stamp < ttlMillis) {
            return;
        }
        synchronized (refreshLock) {

            stamp = loadedAt;
            if (stamp != 0L && System.currentTimeMillis() - stamp < ttlMillis) {
                return;
            }
            try {
                snapshot = build();
                loadedAt = System.currentTimeMillis();
                if (degraded) {
                    degraded = false;
                    logger.info("封禁缓存已恢复刷新，重新以数据库结果为准。");
                }
            } catch (RuntimeException e) {

                scheduleRetryIn(FAILURE_RETRY_MILLIS);
                if (!degraded) {
                    degraded = true;
                    logger.log(Level.WARNING, "封禁缓存刷新失败，沿用上一次快照继续拦截封禁玩家，"
                            + FAILURE_RETRY_MILLIS + " 毫秒后重试。", e.getCause() == null ? e : e.getCause());
                }
            }
        }
    }

    private void scheduleRetryIn(long millis) {
        loadedAt = System.currentTimeMillis() + millis - ttlMillis;
    }

    private Snapshot build() {
        List<BanRow> bans = loader.loadActiveBans();
        List<BanIpEntry> ipBans = loader.loadActiveIpBans();

        Map<String, BanEntry> byTarget = new HashMap<>(Math.max(16, bans.size() * 2));
        Map<String, BanEntry> byUuid = new HashMap<>(Math.max(16, bans.size() * 2));
        List<BanEntry> allBans = new ArrayList<>(bans.size());
        for (BanRow row : bans) {
            BanEntry ban = row.entry();
            allBans.add(ban);
            String key = normalize(ban.getTarget());
            BanEntry existing = byTarget.get(key);

            if (existing == null || ban.getExpiresAtMillis() > existing.getExpiresAtMillis()) {
                byTarget.put(key, ban);
            }

            if (!row.uuid().isEmpty()) {
                BanEntry existingUuid = byUuid.get(row.uuid());
                if (existingUuid == null || ban.getExpiresAtMillis() > existingUuid.getExpiresAtMillis()) {
                    byUuid.put(row.uuid(), ban);
                }
            }
        }

        Map<String, BanIpEntry> byIp = new HashMap<>(Math.max(16, ipBans.size() * 2));
        for (BanIpEntry ban : ipBans) {
            BanIpEntry existing = byIp.get(ban.getIp());
            if (existing == null || ban.getExpiresAtMillis() > existing.getExpiresAtMillis()) {
                byIp.put(ban.getIp(), ban);
            }
        }

        return new Snapshot(byTarget, byUuid, byIp, new ArrayList<>(ipBans), allBans);
    }

    private static String normalize(String target) {
        return target.toLowerCase(Locale.ROOT);
    }

    List<BanEntry> getActiveBans() {
        ensureFresh();
        List<BanEntry> result = new ArrayList<>(snapshot.allActiveBans);
        result.sort(BY_TARGET);
        return result;
    }

    List<BanEntry> getUnexpiredBans() {
        ensureFresh();
        long now = System.currentTimeMillis();
        List<BanEntry> result = new ArrayList<>();
        for (BanEntry ban : snapshot.bansByTarget.values()) {
            if (ban.getExpiresAtMillis() > now) {
                result.add(ban);
            }
        }
        result.sort(BY_TARGET);
        return result;
    }

    BanEntry getBan(String target) {
        if (target == null) {
            return null;
        }
        ensureFresh();
        return snapshot.bansByTarget.get(normalize(target));
    }

    boolean isBanned(String target) {
        BanEntry ban = getBan(target);
        return ban != null && ban.getExpiresAtMillis() > System.currentTimeMillis();
    }

    BanEntry getBanByUuid(String uuid) {
        if (uuid == null || uuid.trim().isEmpty()) {
            return null;
        }
        ensureFresh();
        return snapshot.bansByUuid.get(uuid.trim().toLowerCase(Locale.ROOT));
    }

    boolean isBannedByUuid(String uuid) {
        BanEntry ban = getBanByUuid(uuid);
        return ban != null && ban.getExpiresAtMillis() > System.currentTimeMillis();
    }

    List<BanIpEntry> getUnexpiredIpBans() {
        ensureFresh();
        long now = System.currentTimeMillis();
        List<BanIpEntry> result = new ArrayList<>();
        for (BanIpEntry ban : snapshot.ipBans) {
            if (ban.getExpiresAtMillis() > now) {
                result.add(ban);
            }
        }
        result.sort(Comparator.comparing(BanIpEntry::getIp));
        return result;
    }

    BanIpEntry getIpBan(String ip) {
        if (ip == null) {
            return null;
        }
        ensureFresh();
        return snapshot.ipBansByIp.get(ip);
    }

    boolean isIpBanned(String ip) {
        BanIpEntry ban = getIpBan(ip);
        return ban != null && ban.getExpiresAtMillis() > System.currentTimeMillis();
    }

    /**
     * 精确匹配 + CIDR 兜底。直接扫快照里的列表，不走 {@link #getUnexpiredIpBans()}
     * 的复制与排序——这个方法在登录检查和踢人循环里会被反复调用。
     */
    BanIpEntry findMatchingIpBan(String ip) {
        if (ip == null) {
            return null;
        }
        String normalized = IpPatternMatcher.normalizeIpOrCidr(ip);
        if (normalized != null) {
            ip = normalized;
        }
        ensureFresh();
        long now = System.currentTimeMillis();
        BanIpEntry exact = snapshot.ipBansByIp.get(ip);
        if (exact != null && exact.getExpiresAtMillis() > now) {
            return exact;
        }
        for (BanIpEntry ban : snapshot.ipBans) {
            if (ban.getExpiresAtMillis() <= now) {
                continue;
            }
            String stored = ban.getIp();
            // 兼容旧版本以 203.0.113.x 形式入库的通配符记录。
            if (IpPatternMatcher.isWildcardIp(stored)) {
                String asCidr = IpPatternMatcher.wildcardToCidr(stored);
                if (asCidr != null && IpPatternMatcher.cidrMatches(ip, asCidr)) {
                    return ban;
                }
                continue;
            }
            if (IpPatternMatcher.cidrMatches(ip, stored) || IpPatternMatcher.sameIp(ip, stored)) {
                return ban;
            }
        }
        return null;
    }

    int countUnexpiredBans() {
        ensureFresh();
        long now = System.currentTimeMillis();
        int count = 0;
        for (BanEntry ban : snapshot.bansByTarget.values()) {
            if (ban.getExpiresAtMillis() > now) {
                count++;
            }
        }
        return count;
    }

    int countUnexpiredIpBans() {
        ensureFresh();
        long now = System.currentTimeMillis();
        int count = 0;
        for (BanIpEntry ban : snapshot.ipBans) {
            if (ban.getExpiresAtMillis() > now) {
                count++;
            }
        }
        return count;
    }
}
