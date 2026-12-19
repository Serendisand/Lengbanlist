package org.leng.service;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.leng.Lengbanlist;
import org.leng.models.Model;
import org.leng.object.FreezeEntry;
import org.leng.util.ErrorReporter;
import org.leng.util.MessageUtils;
import org.leng.util.ServerScheduler;

import java.io.File;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.leng.storage.DatabaseManager;
import org.leng.integration.ModelManager;

public class FreezeManager {

    private static final int TITLE_FADE_IN_TICKS = 10;
    private static final int TITLE_STAY_TICKS = 70;
    private static final int TITLE_FADE_OUT_TICKS = 20;
    private static final long MISS_TTL_MS = 30_000L;
    private static final int MISS_CACHE_LIMIT = 1024;

    private final Lengbanlist plugin;
    private final DatabaseManager db;
    private final Map<String, FreezeEntry> frozen = new ConcurrentHashMap<>();
    private final Map<String, Long> missCache = new ConcurrentHashMap<>();
    private volatile long mutationGeneration;

    public FreezeManager(Lengbanlist plugin) {
        this.plugin = plugin;
        this.db = plugin.getDatabaseManager();
        importLegacyFile();
        reload();
    }

    /** 当前是否有任何冻结记录；给高频事件（如移动）做零开销快速退出。 */
    public boolean hasAnyFrozen() {
        return !frozen.isEmpty();
    }

    public boolean isFrozen(Player player) {
        return player != null && lookup(player.getName()) != null;
    }

    public FreezeEntry get(Player player) {
        return player == null ? null : lookup(player.getName());
    }

    public FreezeEntry getByName(String name) {
        return name == null || name.isEmpty() ? null : lookup(name);
    }

    private FreezeEntry lookup(String name) {
        if (frozen.isEmpty()) {
            return null;
        }
        String key = key(name);
        FreezeEntry direct = frozen.get(key);
        if (direct != null) {
            return direct;
        }
        long now = System.currentTimeMillis();
        Long missUntil = missCache.get(key);
        if (missUntil != null) {
            if (missUntil > now) {
                return null;
            }
            missCache.remove(key, missUntil);
        }
        for (String known : db.getIdentityResolver().resolve(name).lowerNames()) {
            FreezeEntry entry = frozen.get(known);
            if (entry != null) {
                return entry;
            }
        }
        rememberMiss(key, now);
        return null;
    }

    private void rememberMiss(String key, long now) {
        if (missCache.size() >= MISS_CACHE_LIMIT) {
            missCache.entrySet().removeIf(entry -> entry.getValue() <= now);
            if (missCache.size() >= MISS_CACHE_LIMIT) {
                missCache.clear();
            }
        }
        missCache.put(key, now + MISS_TTL_MS);
    }

    public Collection<FreezeEntry> all() {
        return List.copyOf(frozen.values());
    }

    public int count() {
        return frozen.size();
    }

    public boolean freeze(Player target, String staff, String reason) {
        String key = key(target.getName());
        if (frozen.containsKey(key)) {
            return false;
        }
        FreezeEntry entry = new FreezeEntry(
                target.getName(),
                staff,
                System.currentTimeMillis(),
                reason == null ? "" : reason);
        try {
            if (!db.saveFreeze(entry)) {
                ErrorReporter.record(plugin, "冻结记录写入数据库失败: " + target.getName(),
                        "saveFreeze returned false");
                return false;
            }
        } catch (Exception e) {
            ErrorReporter.record(plugin, "冻结记录写入数据库失败: " + target.getName(), e);
            return false;
        }
        synchronized (frozen) {
            mutationGeneration++;
            frozen.put(key, entry);
            missCache.clear();
        }
        return true;
    }

    public boolean unfreeze(FreezeEntry entry) {
        if (entry == null) {
            return false;
        }
        String key = entry.storageKey();
        boolean databaseRemoved;
        try {
            databaseRemoved = db.deleteFreeze(entry.player());
        } catch (Exception e) {
            ErrorReporter.record(plugin, "冻结记录删除失败: " + entry.player(), e);
            return false;
        }
        synchronized (frozen) {
            mutationGeneration++;
            missCache.clear();
            boolean cachedRemoved = frozen.remove(key) != null;
            // 以数据库结果为准：缓存可能已被跨服同步刷新掉，但记录确实删除了。
            return databaseRemoved || cachedRemoved;
        }
    }

    public int unfreezeAll() {
        if (frozen.isEmpty()) {
            return 0;
        }
        int databaseRemoved;
        try {
            databaseRemoved = db.deleteAllFreezes();
        } catch (Exception e) {
            ErrorReporter.record(plugin, "清空冻结记录失败", e);
            return 0;
        }
        if (databaseRemoved < 0) {
            ErrorReporter.record(plugin, "清空冻结记录失败", "deleteAllFreezes returned -1");
            return 0;
        }
        synchronized (frozen) {
            mutationGeneration++;
            int removed = frozen.size();
            frozen.clear();
            missCache.clear();
            return removed;
        }
    }

    public boolean reload() {
        try {
            long generationBefore = mutationGeneration;
            List<FreezeEntry> entries = db.loadFreezes();
            synchronized (frozen) {
                if (mutationGeneration != generationBefore) {
                    return true;
                }
                frozen.clear();
                for (FreezeEntry entry : entries) {
                    frozen.put(entry.storageKey(), entry);
                }
                missCache.clear();
            }
            return true;
        } catch (Exception e) {
            ErrorReporter.record(plugin, "读取冻结记录失败，沿用现有缓存", e);
            return false;
        }
    }

    public void notify(Player target, String reason) {
        Model model = ModelManager.getCurrentModel();
        if (model == null) {
            return;
        }
        String message = model.getFreezeNotify(reason);
        String title = model.getFreezeTitle();
        String subtitle = model.getFreezeSubtitle(reason);
        ServerScheduler.runTask(plugin, target, () -> {
            if (!target.isOnline()) {
                return;
            }
            MessageUtils.sendMessage(target, message);
            target.sendTitle(title, subtitle, TITLE_FADE_IN_TICKS, TITLE_STAY_TICKS, TITLE_FADE_OUT_TICKS);
        });
    }

    private String key(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    private void importLegacyFile() {
        File file = new File(plugin.getDataFolder(), "frozen.yml");
        if (!file.exists()) {
            return;
        }
        int imported = 0;
        try {
            ConfigurationSection section = YamlConfiguration.loadConfiguration(file).getConfigurationSection("frozen");
            if (section != null) {
                for (String key : section.getKeys(false)) {
                    String player = section.getString(key + ".player", "");
                    if (player.isEmpty()) {
                        continue;
                    }
                    if (db.saveFreeze(new FreezeEntry(
                            player,
                            section.getString(key + ".staff", "CONSOLE"),
                            section.getLong(key + ".time", System.currentTimeMillis()),
                            section.getString(key + ".reason", "")))) {
                        imported++;
                    }
                }
            }
            File backup = new File(plugin.getDataFolder(), "frozen.yml.migrated");
            if (file.renameTo(backup)) {
                plugin.getLogger().info("已把 frozen.yml 中的 " + imported + " 条冻结记录迁移到数据库");
            }
        } catch (Exception e) {
            ErrorReporter.record(plugin, "迁移 frozen.yml 到数据库失败", e);
        }
    }
}
