package org.leng.storage;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.leng.Lengbanlist;
import org.leng.object.BanEntry;
import org.leng.object.BanIpEntry;
import org.leng.object.MuteEntry;
import org.leng.object.ReportEntry;
import org.leng.object.WarnEntry;

import java.io.File;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class StorageMigrationManager {
    private final Lengbanlist plugin;
    private final DatabaseManager databaseManager;

    public StorageMigrationManager(Lengbanlist plugin, DatabaseManager databaseManager) {
        this.plugin = plugin;
        this.databaseManager = databaseManager;
    }

    public void migrateYamlIfNeeded() {
        migratePlayerIps();
        migrateBans();
        migrateIpBans();
        migrateMutes();
        migrateWarnings();
        migrateReports();
    }

    private void migratePlayerIps() {
        File file = new File(plugin.getDataFolder(), "ip.yml");
        if (!file.exists() || alreadyMigrated("yaml.ip.migrated", file)) return;
        int count = 0;
        int failures = 0;
        for (String entry : load(file).getStringList("ip")) {
            int index = entry.indexOf(':');
            if (index <= 0 || index == entry.length() - 1) {
                warn(file, entry, null);
                continue;
            }
            if (databaseManager.upsertPlayerIp(entry.substring(0, index), entry.substring(index + 1), System.currentTimeMillis())) {
                count++;
            } else {
                failures++;
            }
        }
        finish("yaml.ip.migrated", file, count, failures);
    }

    private void migrateBans() {
        File file = new File(plugin.getDataFolder(), "ban-list.yml");
        if (!file.exists() || alreadyMigrated("yaml.bans.migrated", file)) return;
        int count = 0;
        int failures = 0;
        for (String entry : load(file).getStringList("ban-list")) {
            ParsedEntry parsed = parseEntry(entry, 3, true);
            if (parsed == null) {
                warn(file, entry, null);
                continue;
            }
            try {
                DatabaseManager.WriteResult result = databaseManager.upsertBan(
                        new BanEntry(parsed.parts.get(0), parsed.parts.get(1), Long.parseLong(parsed.parts.get(2)), parsed.reason, parsed.flag));
                if (result != DatabaseManager.WriteResult.APPLIED) {
                    warn(file, entry, new IllegalStateException("迁移封禁写入失败: " + result));
                    failures++;
                    continue;
                }
                count++;
            } catch (Exception e) {
                warn(file, entry, e);
                failures++;
            }
        }
        finish("yaml.bans.migrated", file, count, failures);
    }

    private void migrateIpBans() {
        File file = new File(plugin.getDataFolder(), "banip-list.yml");
        if (!file.exists() || alreadyMigrated("yaml.ip_bans.migrated", file)) return;
        int count = 0;
        int failures = 0;
        for (String entry : load(file).getStringList("banip-list")) {
            ParsedEntry parsed = parseIpEntry(entry);
            if (parsed == null) {
                warn(file, entry, null);
                continue;
            }
            try {
                DatabaseManager.WriteResult result = databaseManager.upsertIpBan(
                        new BanIpEntry(parsed.parts.get(0), parsed.parts.get(1), Long.parseLong(parsed.parts.get(2)), parsed.reason, parsed.flag));
                if (result != DatabaseManager.WriteResult.APPLIED) {
                    warn(file, entry, new IllegalStateException("迁移 IP 封禁写入失败: " + result));
                    failures++;
                    continue;
                }
                count++;
            } catch (Exception e) {
                warn(file, entry, e);
                failures++;
            }
        }
        finish("yaml.ip_bans.migrated", file, count, failures);
    }

    private void migrateMutes() {
        File file = new File(plugin.getDataFolder(), "mute-list.yml");
        if (!file.exists() || alreadyMigrated("yaml.mutes.migrated", file)) return;
        int count = 0;
        int failures = 0;
        for (String entry : load(file).getStringList("mute-list")) {
            ParsedEntry parsed = parseEntry(entry, 3, false);
            if (parsed == null) {
                warn(file, entry, null);
                continue;
            }
            try {
                if (databaseManager.upsertMute(new MuteEntry(parsed.parts.get(0), parsed.parts.get(1), Long.parseLong(parsed.parts.get(2)), parsed.reason))) {
                    count++;
                } else {
                    failures++;
                }
            } catch (Exception e) {
                warn(file, entry, e);
                failures++;
            }
        }
        finish("yaml.mutes.migrated", file, count, failures);
    }

    private void migrateWarnings() {
        File file = new File(plugin.getDataFolder(), "warn-list.yml");
        if (!file.exists() || alreadyMigrated("yaml.warnings.migrated", file)) return;
        FileConfiguration config = load(file);
        List<String> entries = new ArrayList<>();
        entries.addAll(config.getStringList("warnings"));
        entries.addAll(config.getStringList("players"));
        int count = 0;
        int failures = 0;
        for (String entry : entries) {
            ParsedEntry parsed = parseEntry(entry, 3, true);
            if (parsed == null) {
                warn(file, entry, null);
                continue;
            }
            try {
                String player = parsed.parts.get(0);
                String staff = parsed.parts.get(1);
                long time = Long.parseLong(parsed.parts.get(2));
                WarnEntry warnEntry = new WarnEntry(stableId(player + "|" + staff + "|" + time + "|" + parsed.reason + "|" + parsed.flag), player, staff, time, parsed.reason);
                if (parsed.flag) {
                    warnEntry = warnEntry.revoke();
                }
                if (databaseManager.upsertWarning(warnEntry)) {
                    count++;
                } else {
                    failures++;
                }
            } catch (Exception e) {
                warn(file, entry, e);
                failures++;
            }
        }
        finish("yaml.warnings.migrated", file, count, failures);
    }

    private void migrateReports() {
        File file = new File(plugin.getDataFolder(), "reports.yml");
        if (!file.exists() || alreadyMigrated("yaml.reports.migrated", file)) return;
        FileConfiguration config = load(file);
        ConfigurationSection section = config.getConfigurationSection("reports");
        if (section == null) {
            finish("yaml.reports.migrated", file, 0, 0);
            return;
        }
        int count = 0;
        int failures = 0;
        for (String key : section.getKeys(false)) {
            ConfigurationSection reportSection = section.getConfigurationSection(key);
            if (reportSection == null) continue;
            try {
                Map<String, Object> values = reportSection.getValues(false);
                if (!values.containsKey("id")) {
                    values.put("id", key);
                }
                ReportEntry report = ReportEntry.deserialize(values);
                if (report != null) {
                    if (databaseManager.upsertReport(report)) {
                        count++;
                    } else {
                        failures++;
                    }
                }
            } catch (Exception e) {
                warn(file, key, e);
                failures++;
            }
        }
        finish("yaml.reports.migrated", file, count, failures);
    }

    /**
     * IP 行不能简单按冒号切三刀：IPv6 地址本身就含冒号。
     * 从左往右尝试每个前缀，第一个能构成合法 IP/CIDR/通配符、且后面跟着
     * staff/时间/布尔标记的，就是真正的地址。
     */
    private ParsedEntry parseIpEntry(String entry) {
        if (entry == null) {
            return null;
        }
        String[] raw = entry.split(":", -1);
        if (raw.length < 5) {
            return null;
        }
        String last = raw[raw.length - 1];
        if (!"true".equalsIgnoreCase(last) && !"false".equalsIgnoreCase(last)) {
            return null;
        }
        int maxIpTokens = raw.length - 4;
        for (int tokens = 1; tokens <= maxIpTokens; tokens++) {
            String candidate = String.join(":", java.util.Arrays.copyOfRange(raw, 0, tokens));
            if (!org.leng.util.IpPatternMatcher.isValidIpOrCidrOrWildcard(candidate)) {
                continue;
            }
            long time;
            try {
                time = Long.parseLong(raw[tokens + 1]);
            } catch (NumberFormatException e) {
                continue;
            }
            ParsedEntry parsed = new ParsedEntry();
            parsed.parts.add(candidate);
            parsed.parts.add(raw[tokens]);
            parsed.parts.add(String.valueOf(time));
            StringBuilder reason = new StringBuilder();
            for (int i = tokens + 2; i < raw.length - 1; i++) {
                if (reason.length() > 0) reason.append(':');
                reason.append(raw[i]);
            }
            parsed.reason = reason.toString();
            parsed.flag = Boolean.parseBoolean(last);
            return parsed;
        }
        return null;
    }

    private ParsedEntry parseEntry(String entry, int fixedPrefixFields, boolean booleanSuffix) {
        String[] raw = entry.split(":");
        int minimum = fixedPrefixFields + 1 + (booleanSuffix ? 1 : 0);
        if (raw.length < minimum) return null;
        ParsedEntry parsed = new ParsedEntry();
        for (int i = 0; i < fixedPrefixFields; i++) {
            parsed.parts.add(raw[i]);
        }
        int reasonEnd = raw.length;
        if (booleanSuffix) {
            String last = raw[raw.length - 1];
            if (!"true".equalsIgnoreCase(last) && !"false".equalsIgnoreCase(last)) {
                return null;
            }
            parsed.flag = Boolean.parseBoolean(last);
            reasonEnd--;
        }
        StringBuilder reason = new StringBuilder();
        for (int i = fixedPrefixFields; i < reasonEnd; i++) {
            if (i > fixedPrefixFields) reason.append(':');
            reason.append(raw[i]);
        }
        parsed.reason = reason.toString();
        return parsed;
    }

    private boolean alreadyMigrated(String metaKey, File file) {
        if (databaseManager.getMeta(metaKey) == null) {
            return false;
        }
        plugin.getLogger().info(file.getName() + " 中的数据此前已迁移过，本次跳过"
                + "（确需重新导入请先删除 schema_meta 表中的 " + metaKey + " 记录）。");
        return true;
    }

    private FileConfiguration load(File file) {
        return YamlConfiguration.loadConfiguration(file);
    }

    private void finish(String metaKey, File file, int count, int failures) {
        if (failures > 0) {
            plugin.getLogger().severe("从 " + file.getName() + " 迁移 " + count + " 条旧数据，其中 " + failures
                    + " 条写入失败；本次不记录迁移标记，下次启动会自动重试（已导入的数据不会重复）。");
            return;
        }
        databaseManager.setMeta(metaKey, String.valueOf(System.currentTimeMillis()));
        plugin.getLogger().info("已从 " + file.getName() + " 迁移 " + count + " 条旧数据到数据库。");
    }

    private void warn(File file, String entry, Exception e) {
        String message = "迁移 " + file.getName() + " 时跳过无法解析的数据: " + entry;
        if (e == null) {
            plugin.getLogger().warning(message);
        } else {
            org.leng.util.ErrorReporter.record(plugin, message, e);
        }
    }

    private String stableId(String value) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-1");
        byte[] bytes = digest.digest(value.getBytes("UTF-8"));
        StringBuilder builder = new StringBuilder();
        for (byte b : bytes) {
            builder.append(String.format("%02x", b));
        }
        return builder.toString();
    }

    private static class ParsedEntry {
        private final List<String> parts = new ArrayList<>();
        private String reason;
        private boolean flag;
    }
}
