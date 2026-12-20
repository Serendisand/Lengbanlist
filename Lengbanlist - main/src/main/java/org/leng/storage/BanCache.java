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
        final List<IpRule> ipRules;
        final List<BanEntry> allActiveBans;
        /** 按目标排序后的快照，列表接口直接过滤/复制，不用每次现排。 */
        final List<BanEntry> sortedActiveBans;
        final List<BanEntry> sortedBansByTarget;

        Snapshot(Map<String, BanEntry> bansByTarget, Map<String, BanEntry> bansByUuid,
                 Map<String, BanIpEntry> ipBansByIp, List<BanIpEntry> ipBans,
                 List<IpRule> ipRules, List<BanEntry> allActiveBans,
                 List<BanEntry> sortedActiveBans, List<BanEntry> sortedBansByTarget) {
            this.bansByTarget = bansByTarget;
            this.bansByUuid = bansByUuid;
            this.ipBansByIp = ipBansByIp;
            this.ipBans = ipBans;
            this.ipRules = ipRules;
            this.allActiveBans = allActiveBans;
            this.sortedActiveBans = sortedActiveBans;
            this.sortedBansByTarget = sortedBansByTarget;
        }
    }

    /**
     * IP 封禁目标在快照构建时预先解析好的匹配规则，
     * 避免每次登录检查都重新做字符串解析 / 通配符转换。
     */
    private static final class IpRule {
        private enum Kind { EXACT_V4, EXACT_TEXT, CIDR_V4, CIDR_V6 }

        final BanIpEntry entry;
        final Kind kind;
        final long maskedBase;
        final long mask;
        final String text;
        final byte[] v6Base;
        final int prefix;

        private IpRule(BanIpEntry entry, Kind kind, long maskedBase, long mask,
                       String text, byte[] v6Base, int prefix) {
            this.entry = entry;
            this.kind = kind;
            this.maskedBase = maskedBase;
            this.mask = mask;
            this.text = text;
            this.v6Base = v6Base;
            this.prefix = prefix;
        }

        boolean matches(long inputV4, byte[] inputV6, String normalizedInput) {
            switch (kind) {
                case EXACT_V4:
                    return inputV4 >= 0 && inputV4 == maskedBase;
                case CIDR_V4:
                    return inputV4 >= 0 && (inputV4 & mask) == maskedBase;
                case EXACT_TEXT:
                    return normalizedInput != null && normalizedInput.equalsIgnoreCase(text);
                case CIDR_V6:
                    return inputV6 != null && IpPatternMatcher.prefixMatches(inputV6, v6Base, prefix);
                default:
                    return false;
            }
        }
    }

    private static IpRule compileRule(BanIpEntry entry) {
        String normalized = IpPatternMatcher.normalizeIpOrCidr(entry.getIp());
        if (normalized == null) {
            // 规范化不了的旧数据原本也匹配不上任何地址，直接跳过
            return null;
        }
        int slash = normalized.indexOf('/');
        if (slash > 0) {
            String base = normalized.substring(0, slash);
            int prefix;
            try {
                prefix = Integer.parseInt(normalized.substring(slash + 1));
            } catch (NumberFormatException e) {
                return null;
            }
            long baseV4 = IpPatternMatcher.parseIpv4(base);
            if (baseV4 >= 0) {
                if (prefix < 0 || prefix > 32) return null;
                long mask = prefix == 0 ? 0L : (0xFFFFFFFFL << (32 - prefix)) & 0xFFFFFFFFL;
                return new IpRule(entry, IpRule.Kind.CIDR_V4, baseV4 & mask, mask, null, null, prefix);
            }
            byte[] baseV6 = IpPatternMatcher.parseIpv6Bytes(base);
            if (baseV6 != null && prefix >= 0 && prefix <= 128) {
                return new IpRule(entry, IpRule.Kind.CIDR_V6, 0L, 0L, null, baseV6, prefix);
            }
            return null;
        }
        long v4 = IpPatternMatcher.parseIpv4(normalized);
        if (v4 >= 0) {
            return new IpRule(entry, IpRule.Kind.EXACT_V4, v4, 0L, null, null, 0);
        }
        return new IpRule(entry, IpRule.Kind.EXACT_TEXT, 0L, 0L, normalized, null, 0);
    }

    private static final Snapshot EMPTY = new Snapshot(
            Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap(),
            Collections.emptyList(), Collections.emptyList(), Collections.emptyList(),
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
        List<IpRule> rules = new ArrayList<>(ipBans.size());
        for (BanIpEntry ban : ipBans) {
            BanIpEntry existing = byIp.get(ban.getIp());
            if (existing == null || ban.getExpiresAtMillis() > existing.getExpiresAtMillis()) {
                byIp.put(ban.getIp(), ban);
            }
            IpRule rule = compileRule(ban);
            if (rule != null) {
                rules.add(rule);
            }
        }

        List<BanEntry> sortedAll = new ArrayList<>(allBans);
        sortedAll.sort(BY_TARGET);
        List<BanEntry> sortedByTarget = new ArrayList<>(byTarget.values());
        sortedByTarget.sort(BY_TARGET);
        List<BanIpEntry> sortedIpBans = new ArrayList<>(ipBans);
        sortedIpBans.sort(Comparator.comparing(BanIpEntry::getIp));
        return new Snapshot(byTarget, byUuid, byIp, sortedIpBans, rules, allBans,
                sortedAll, sortedByTarget);
    }

    private static String normalize(String target) {
        return target.toLowerCase(Locale.ROOT);
    }

    List<BanEntry> getActiveBans() {
        ensureFresh();
        return new ArrayList<>(snapshot.sortedActiveBans);
    }

    List<BanEntry> getUnexpiredBans() {
        ensureFresh();
        long now = System.currentTimeMillis();
        List<BanEntry> result = new ArrayList<>();
        for (BanEntry ban : snapshot.sortedBansByTarget) {
            if (ban.getExpiresAtMillis() > now) {
                result.add(ban);
            }
        }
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
        // 输入地址只解析一次，后面所有规则都是纯数值 / 字节比较
        long inputV4 = IpPatternMatcher.parseIpv4(ip);
        byte[] inputV6 = inputV4 < 0 ? IpPatternMatcher.parseIpv6Bytes(ip) : null;
        for (IpRule rule : snapshot.ipRules) {
            if (rule.entry.getExpiresAtMillis() <= now) {
                continue;
            }
            if (rule.matches(inputV4, inputV6, ip)) {
                return rule.entry;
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
