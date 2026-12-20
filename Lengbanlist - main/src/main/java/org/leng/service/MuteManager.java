package org.leng.service;

import org.leng.Lengbanlist;
import org.leng.object.MuteEntry;
import org.leng.object.PlayerIdentity;
import org.leng.util.IpPatternMatcher;
import org.leng.util.ServerScheduler;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.leng.storage.DatabaseManager;

public class MuteManager {
    private static final int MAX_RELOAD_ATTEMPTS = 3;

    /**
     * 未禁言结果的短缓存。聊天和命令预处理都会走 {@link #isPlayerMuted}，
     * 没有这层缓存时每个未禁言玩家每说一句话、敲一条命令都要查一次库。
     *
     * <p>本地禁言/解禁和跨服事件都会主动清掉对应键，所以最坏只是 5 秒内
     * 看不到别处刚发生的变更，不会把正在生效的禁言长期漏掉。
     */
    private static final long MISS_TTL_MS = 5_000L;
    private static final int MISS_CACHE_LIMIT = 4096;

    private final Lengbanlist plugin;
    private final DatabaseManager db;
    private final Map<String, Long> muteCache = new ConcurrentHashMap<>();
    private final Map<String, Long> ipMuteCache = new ConcurrentHashMap<>();
    private final Map<String, Long> missCache = new ConcurrentHashMap<>();
    private final Object muteLock = new Object();
    private final Object reloadLock = new Object();
    // 读路径（每条聊天/命令）不加锁，只对比这个版本号防止读库期间有人改过缓存
    private final AtomicLong mutationGeneration = new AtomicLong();

    public MuteManager(Lengbanlist plugin) throws SQLException {
        this.plugin = plugin;
        this.db = plugin.getDatabaseManager();
        if (!reloadMuteCacheOrThrow()) {
            throw new SQLException("初始禁言缓存在并发变更中无法加载");
        }
    }

    public Long mutePlayer(MuteEntry muteEntry) {
        synchronized (muteLock) {
            String target = muteEntry.getTarget().toLowerCase(Locale.ROOT);
            Long existing = existingActiveMute(target);
            if (existing != null) {
                if (existing.equals(muteEntry.getExpiresAtMillis())) {
                    return null;
                }
                if (!db.upsertMute(muteEntry)) {
                    org.leng.util.ErrorReporter.record(plugin, "修改禁言写入数据库失败: " + muteEntry.getTarget(),
                            "upsertMute returned false");
                    return null;
                }
                muteCache.put(target, muteEntry.getExpiresAtMillis());
                missCache.remove(target);
                if (isIpTarget(target)) {
                    ipMuteCache.put(target, muteEntry.getExpiresAtMillis());
                }
                mutationGeneration.incrementAndGet();
                plugin.getAuditManager().log("修改禁言", muteEntry.getStaff(), muteEntry.getTarget(), muteEntry.getReason());
                ServerScheduler.runSync(plugin, () -> org.bukkit.Bukkit.getPluginManager()
                        .callEvent(new org.leng.api.events.LengbanlistMuteEvent(muteEntry)));
                return muteEntry.getExpiresAtMillis();
            }
            if (!db.upsertMute(muteEntry)) {
                org.leng.util.ErrorReporter.record(plugin, "禁言写入数据库失败: " + muteEntry.getTarget(),
                        "upsertMute returned false");
                return null;
            }
            muteCache.put(target, muteEntry.getExpiresAtMillis());
            missCache.remove(target);
            if (isIpTarget(target)) {
                ipMuteCache.put(target, muteEntry.getExpiresAtMillis());
            }
            mutationGeneration.incrementAndGet();
            plugin.getAuditManager().log("禁言", muteEntry.getStaff(), muteEntry.getTarget(), muteEntry.getReason());
            ServerScheduler.runSync(plugin, () -> org.bukkit.Bukkit.getPluginManager()
                    .callEvent(new org.leng.api.events.LengbanlistMuteEvent(muteEntry)));
            return muteEntry.getExpiresAtMillis();
        }
    }

    private Long existingActiveMute(String target) {
        Long cached = muteCache.get(target);
        if (cached != null) {
            if (cached == Long.MAX_VALUE || cached > System.currentTimeMillis()) {
                return cached;
            }
            muteCache.remove(target, cached);
            ipMuteCache.remove(target, cached);
            db.deleteMuteIfExpiresAt(target, cached);
            mutationGeneration.incrementAndGet();
            return null;
        }
        if (IpPatternMatcher.isIp(target) && hasEquivalentIpMute(target)) {
            return Long.MAX_VALUE;
        }
        MuteEntry entry = db.getMute(identityOf(target));
        if (entry == null) return null;
        if (entry.getExpiresAtMillis() == Long.MAX_VALUE || entry.getExpiresAtMillis() > System.currentTimeMillis()) {
            muteCache.put(target, entry.getExpiresAtMillis());
            return entry.getExpiresAtMillis();
        }
        db.deleteMuteIfExpiresAt(entry.getTarget().toLowerCase(Locale.ROOT), entry.getExpiresAtMillis());
        mutationGeneration.incrementAndGet();
        return null;
    }

    public boolean unmutePlayer(String target) {
        return unmutePlayer(target, null);
    }

    /** @return 数据库删除是否成功；失败时缓存保留，禁言仍然有效 */
    public boolean unmutePlayer(String target, String actor) {
        synchronized (muteLock) {
            List<String> storedTargets = storedTargetsFor(target);
            boolean wasMuted = false;
            boolean anyDeleted = false;
            for (String storedTarget : storedTargets) {
                String cacheKey = storedTarget.toLowerCase(Locale.ROOT);
                Long cached = muteCache.get(cacheKey);
                if (cached != null && isActive(cached)) {
                    wasMuted = true;
                } else {
                    MuteEntry storedEntry = db.getMute(cacheKey);
                    if (storedEntry != null && isActive(storedEntry.getExpiresAtMillis())) {
                        wasMuted = true;
                    }
                }
                if (!db.deleteMute(cacheKey)) {
                    // 删除失败时保留缓存，宁可继续禁言也不能让记录在下次刷新后“复活”。
                    org.leng.util.ErrorReporter.record(plugin, "解除禁言时删除数据库记录失败: " + cacheKey,
                            "deleteMute returned false");
                    continue;
                }
                anyDeleted = true;
                muteCache.remove(cacheKey);
                ipMuteCache.remove(storedTarget);
                missCache.remove(cacheKey);
            }
            mutationGeneration.incrementAndGet();
            if (wasMuted && anyDeleted) {
                plugin.getAuditManager().log("解除禁言", actor, target, "");
                ServerScheduler.runSync(plugin, () -> org.bukkit.Bukkit.getPluginManager()
                        .callEvent(new org.leng.api.events.LengbanlistUnmuteEvent(target, actor == null ? "System" : actor)));
            }
            return anyDeleted;
        }
    }

    public boolean unmutePlayerIfMuted(String target, String actor) {
        synchronized (muteLock) {
            if (!hasActiveMuteLocked(target)) {
                return false;
            }
        }
        return unmutePlayer(target, actor);
    }

    private boolean hasActiveMuteLocked(String target) {
        String key = target.toLowerCase(Locale.ROOT);
        Long cached = muteCache.get(key);
        if (cached != null) {
            return isActive(cached);
        }
        MuteEntry entry = db.getMute(identityOf(key));
        return entry != null && isActive(entry.getExpiresAtMillis());
    }

    public void invalidate(String target) {
        if (target == null || target.isEmpty()) {
            return;
        }
        String key = target.toLowerCase(Locale.ROOT);
        synchronized (muteLock) {
            muteCache.remove(key);
            ipMuteCache.remove(key);
            missCache.remove(key);
        }
    }

    public boolean reloadMuteCache() {
        try {
            boolean reloaded = reloadMuteCacheOrThrow();
            if (!reloaded) {
                plugin.getLogger().warning("刷新禁言缓存失败：加载期间缓存持续变更");
            }
            return reloaded;
        } catch (SQLException e) {
            org.leng.util.ErrorReporter.record(plugin, "刷新禁言缓存失败，将保留现有缓存", e);
            return false;
        }
    }

    private boolean reloadMuteCacheOrThrow() throws SQLException {
        synchronized (reloadLock) {
            return loadStableMuteSnapshot();
        }
    }

    private boolean loadStableMuteSnapshot() throws SQLException {
        for (int attempt = 0; attempt < MAX_RELOAD_ATTEMPTS; attempt++) {
            long generationBeforeLoad = mutationGeneration.get();

            Map<String, Long> loadedMutes = new HashMap<>();
            Map<String, Long> loadedIpMutes = new HashMap<>();
            long now = System.currentTimeMillis();
            for (MuteEntry entry : db.loadMutesForCache()) {
                if (entry.getExpiresAtMillis() == Long.MAX_VALUE || entry.getExpiresAtMillis() > now) {
                    String targetKey = entry.getTarget().toLowerCase(Locale.ROOT);
                    loadedMutes.put(targetKey, entry.getExpiresAtMillis());
                    if (isIpTarget(targetKey)) {
                        loadedIpMutes.put(targetKey, entry.getExpiresAtMillis());
                    }
                } else {
                    db.deleteMuteIfExpiresAt(entry.getTarget().toLowerCase(Locale.ROOT), entry.getExpiresAtMillis());
                }
            }

            synchronized (muteLock) {
                if (mutationGeneration.get() != generationBeforeLoad) {
                    continue;
                }
                muteCache.clear();
                muteCache.putAll(loadedMutes);
                ipMuteCache.clear();
                ipMuteCache.putAll(loadedIpMutes);
                missCache.clear();
                mutationGeneration.incrementAndGet();
                return true;
            }
        }
        return false;
    }

    public List<MuteEntry> getMuteList() {
        return db.getMutes();
    }

    public int countActiveMutes() {
        return db.countActiveMutes();
    }

    public Long getActiveMuteEndTime(String target) {
        if (target == null) {
            return null;
        }
        String normalized = target.toLowerCase(Locale.ROOT);
        long generationBeforeRead = mutationGeneration.get();
        Long expired = null;
        Long cached = muteCache.get(normalized);
        if (cached != null) {
            if (cached == Long.MAX_VALUE || cached > System.currentTimeMillis()) {
                return cached;
            }
            muteCache.remove(normalized, cached);
            ipMuteCache.remove(normalized, cached);
            expired = cached;
        }
        if (expired != null) {
            db.deleteMuteIfExpiresAt(normalized, expired);
            mutationGeneration.incrementAndGet();
        }
        if (isKnownUnmuted(normalized)) {
            return null;
        }
        MuteEntry entry;
        try {
            entry = db.getMuteOrThrow(identityOf(normalized));
        } catch (SQLException e) {
            // 查询失败不能当成“未禁言”缓存，否则数据库瞬断会放行被禁言玩家。
            org.leng.util.ErrorReporter.record(plugin, "查询禁言状态失败，本次不缓存未禁言结果", e);
            return null;
        }
        if (entry == null) {
            rememberUnmuted(normalized);
            return null;
        }
        long endTime = entry.getExpiresAtMillis();
        if (endTime == Long.MAX_VALUE || endTime > System.currentTimeMillis()) {
            synchronized (muteLock) {
                // 读库期间可能已经解禁；此时不能把旧记录写回缓存，否则会“复活”禁言。
                if (mutationGeneration.get() == generationBeforeRead) {
                    muteCache.put(normalized, endTime);
                }
            }
            return endTime;
        }
        db.deleteMuteIfExpiresAt(entry.getTarget().toLowerCase(Locale.ROOT), endTime);
        markMutated();
        rememberUnmuted(normalized);
        return null;
    }

    public boolean isPlayerMuted(String playerName) {
        if (playerName == null) {
            return false;
        }
        String normalized = playerName.toLowerCase(Locale.ROOT);
        long generationBeforeRead = mutationGeneration.get();
        Long expired = null;
        Long cached = muteCache.get(normalized);
        if (cached != null) {
            if (cached == Long.MAX_VALUE || cached > System.currentTimeMillis()) {
                return true;
            }
            muteCache.remove(normalized, cached);
            ipMuteCache.remove(normalized, cached);
            expired = cached;
        }
        if (expired != null) {
            db.deleteMuteIfExpiresAt(normalized, expired);
            mutationGeneration.incrementAndGet();
        }
        if (isKnownUnmuted(normalized)) {
            return false;
        }
        MuteEntry entry;
        try {
            entry = db.getMuteOrThrow(identityOf(normalized));
        } catch (SQLException e) {
            // 查询失败不能当成“未禁言”缓存，否则数据库瞬断会放行被禁言玩家。
            org.leng.util.ErrorReporter.record(plugin, "查询禁言状态失败，本次不缓存未禁言结果", e);
            return false;
        }
        if (entry == null) {
            rememberUnmuted(normalized);
            return false;
        }
        long endTime = entry.getExpiresAtMillis();
        if (endTime == Long.MAX_VALUE || endTime > System.currentTimeMillis()) {
            synchronized (muteLock) {
                // 读库期间可能已经解禁；此时不能把旧记录写回缓存，否则会“复活”禁言。
                if (mutationGeneration.get() == generationBeforeRead) {
                    muteCache.put(normalized, endTime);
                }
            }
            return true;
        }
        db.deleteMuteIfExpiresAt(entry.getTarget().toLowerCase(Locale.ROOT), endTime);
        markMutated();
        rememberUnmuted(normalized);
        return false;
    }

    public boolean isIpMuted(String ip) {
        if (ip == null || ipMuteCache.isEmpty()) {
            return false;
        }
        long now = System.currentTimeMillis();
        Long exact = ipMuteCache.get(ip);
        if (exact != null) {
            if (exact == Long.MAX_VALUE || exact > now) {
                return true;
            }
            expireIpMute(ip, exact);
        }
        for (Map.Entry<String, Long> entry : ipMuteCache.entrySet()) {
            String target = entry.getKey();
            if (target.equals(ip)) {
                continue;
            }
            Long time = entry.getValue();
            boolean matches = IpPatternMatcher.isCidrLike(target)
                    ? IpPatternMatcher.cidrMatches(ip, target)
                    : IpPatternMatcher.sameIp(ip, target);
            if (matches) {
                if (time == Long.MAX_VALUE || time > now) {
                    return true;
                }
                expireIpMute(target, time);
            }
        }
        return false;
    }

    private void expireIpMute(String target, long time) {
        if (!ipMuteCache.remove(target, time)) {
            return;
        }
        muteCache.remove(target, time);
        missCache.remove(target);
        db.deleteMuteIfExpiresAt(target, time);
        mutationGeneration.incrementAndGet();
    }

    private boolean isKnownUnmuted(String key) {
        Long until = missCache.get(key);
        if (until == null) {
            return false;
        }
        if (until > System.currentTimeMillis()) {
            return true;
        }
        missCache.remove(key, until);
        return false;
    }

    private void rememberUnmuted(String key) {
        long now = System.currentTimeMillis();
        if (missCache.size() >= MISS_CACHE_LIMIT) {
            missCache.entrySet().removeIf(entry -> entry.getValue() <= now);
            if (missCache.size() >= MISS_CACHE_LIMIT) {
                missCache.clear();
            }
        }
        missCache.put(key, now + MISS_TTL_MS);
    }

    private void markMutated() {
        mutationGeneration.incrementAndGet();
    }

    private static boolean isIpTarget(String target) {
        return IpPatternMatcher.isIp(target) || IpPatternMatcher.isCidrLike(target);
    }

    private boolean hasEquivalentIpMute(String target) {
        long now = System.currentTimeMillis();
        for (Map.Entry<String, Long> entry : ipMuteCache.entrySet()) {
            String storedTarget = entry.getKey();
            Long time = entry.getValue();
            if (!IpPatternMatcher.sameIp(target, storedTarget)) {
                continue;
            }
            if (time == Long.MAX_VALUE || time > now) {
                return true;
            }
            ipMuteCache.remove(storedTarget, time);
            muteCache.remove(storedTarget, time);
            db.deleteMuteIfExpiresAt(storedTarget, time);
            mutationGeneration.incrementAndGet();
        }
        return false;
    }

    private PlayerIdentity identityOf(String target) {
        if (target == null || target.isEmpty()) {
            return PlayerIdentity.EMPTY;
        }
        String value = target.trim();
        if (isIpTarget(value) || IpPatternMatcher.looksLikeIp(value)) {
            return PlayerIdentity.ofName(value);
        }
        return db.getIdentityResolver().resolve(value);
    }

    private List<String> storedTargetsFor(String target) {
        List<String> storedTargets = new ArrayList<>();
        if (IpPatternMatcher.isIp(target)) {
            for (String storedTarget : ipMuteCache.keySet()) {
                if (IpPatternMatcher.sameIp(target, storedTarget)) {
                    storedTargets.add(storedTarget);
                }
            }
        } else if (IpPatternMatcher.isCidrLike(target)) {
            for (String storedTarget : ipMuteCache.keySet()) {
                boolean matches;
                if (IpPatternMatcher.isIp(storedTarget)) {
                    matches = IpPatternMatcher.cidrMatches(storedTarget, target);
                } else if (IpPatternMatcher.isCidrLike(storedTarget)) {
                    String storedBase = storedTarget.substring(0, storedTarget.indexOf('/'));
                    matches = IpPatternMatcher.cidrMatches(storedBase, target);
                } else {
                    matches = false;
                }
                if (matches) {
                    storedTargets.add(storedTarget);
                }
            }
        } else {
            PlayerIdentity identity = identityOf(target);
            storedTargets.addAll(identity.lowerNames());
            for (String stored : db.getMuteTargets(identity)) {
                String key = stored.toLowerCase(Locale.ROOT);
                if (!storedTargets.contains(key)) {
                    storedTargets.add(key);
                }
            }
        }
        if (storedTargets.isEmpty()) {
            storedTargets.add(target);
        }
        return storedTargets;
    }

    private static boolean isActive(long endTime) {
        return endTime == Long.MAX_VALUE || endTime > System.currentTimeMillis();
    }

    public boolean isPlayerMuted(org.bukkit.entity.Player player) {
        if (isPlayerMuted(player.getName())) return true;
        if (player.getAddress() != null && player.getAddress().getAddress() != null) {
            String ip = player.getAddress().getAddress().getHostAddress();
            return isIpMuted(ip);
        }
        return false;
    }
}
