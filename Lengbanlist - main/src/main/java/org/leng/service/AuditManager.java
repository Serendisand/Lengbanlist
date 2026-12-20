package org.leng.service;

import org.bukkit.command.CommandSender;
import org.json.JSONObject;
import org.leng.Lengbanlist;
import org.leng.object.AuditEntry;
import org.leng.util.MessageUtils;
import org.leng.util.ServerScheduler;
import org.leng.util.TimeFormats;

import java.io.BufferedWriter;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import org.leng.storage.DatabaseManager;
import org.leng.integration.WebhookNotifier;

public class AuditManager {
    private final Lengbanlist plugin;
    private final DatabaseManager db;

    public AuditManager(Lengbanlist plugin) {
        this.plugin = plugin;
        this.db = plugin.getDatabaseManager();
    }

    public void log(String action, String actor, String target, String reason) {
        log(action, actor, target, reason, true);
    }

    public void log(String action, String actor, String target, String reason, boolean success) {
        String safeActor = actor == null || actor.trim().isEmpty() ? "System" : actor;
        WebhookNotifier notifier = plugin.getWebhookNotifier();
        if (notifier != null) {
            notifier.notifyEvent(action, safeActor, target, reason, success);
        }
        if (!plugin.isFeatureSwitchOn("audit")) {
            return;
        }
        boolean recorded;
        if (plugin.isFeatureSwitchOn("audit-chain")) {
            recorded = db.addAuditLogChained(safeActor, action, target == null ? "" : target, reason == null ? "" : reason, success);
        } else {
            recorded = db.addAuditLog(safeActor, action, target == null ? "" : target, reason == null ? "" : reason, success);
        }
        if (!recorded) {
            plugin.getLogger().severe("审计日志写入失败（操作: " + action + "，操作人: " + safeActor + "，目标: " + (target == null ? "" : target) + "）：该操作已执行但未记录，请检查数据库状态。");
        }
    }

    public List<AuditEntry> getLogs(String actorOrTarget, int limit) {
        return db.getAuditLogs(actorOrTarget == null ? "" : actorOrTarget.trim(), Math.max(1, Math.min(limit, 200)));
    }

    public List<AuditEntry> getLogsByActor(String actor, int limit) {
        return db.getAuditLogsByActor(actor == null ? "" : actor.trim(), Math.max(1, Math.min(limit, 200)));
    }

    public void exportAudit(CommandSender sender, int limit) {
        ServerScheduler.runAsync(plugin, () -> {
            try {
                int max = limit <= 0 ? 10000 : Math.max(1, Math.min(limit, 100000));
                int step = 1000;
                int total = 0;
                File dir = new File(plugin.getDataFolder(), "exports");
                dir.mkdirs();
                File file = new File(dir, "audit_export_" + System.currentTimeMillis() + ".json");
                try (BufferedWriter writer = Files.newBufferedWriter(file.toPath(), StandardCharsets.UTF_8)) {
                    writer.write('[');
                    boolean first = true;
                    long cursor = 0L;
                    while (total < max) {
                        int fetch = Math.min(step, max - total);
                        List<AuditEntry> rows = db.getAuditLogsAfter(cursor, fetch);
                        if (rows.isEmpty()) {
                            break;
                        }
                        for (AuditEntry row : rows) {
                            String hash = DatabaseManager.hashRow(row.getPrevHash(), row.getTimestamp(), row.getActor(), row.getAction(), row.getTarget(), row.getReason(), row.isSuccess());
                            if (!first) {
                                writer.write(',');
                            }
                            first = false;
                            writer.write("{\"id\":" + row.getId() + ",\"timestamp\":" + row.getTimestamp() + ",\"actor\":" + JSONObject.quote(row.getActor()) + ",\"action\":" + JSONObject.quote(row.getAction()) + ",\"target\":" + JSONObject.quote(row.getTarget()) + ",\"reason\":" + JSONObject.quote(row.getReason()) + ",\"success\":" + row.isSuccess() + ",\"server\":" + JSONObject.quote(row.getServer()) + ",\"prev_hash\":" + JSONObject.quote(row.getPrevHash()) + ",\"hash\":" + JSONObject.quote(hash) + "}");
                            total++;
                        }
                        cursor = rows.get(rows.size() - 1).getId();
                        if (rows.size() < fetch) {
                            break;
                        }
                    }
                    writer.write(']');
                }
                cleanupExports(dir);
                final String fPath = file.getAbsolutePath();
                final int fTotal = total;
                ServerScheduler.runTask(plugin, () -> MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§a审计日志已导出：" + fPath + "，共 " + fTotal + " 行"));
            } catch (Exception e) {
                plugin.getLogger().warning("导出审计日志失败: " + e.getMessage());
                ServerScheduler.runTask(plugin, () -> MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c导出审计日志失败: " + e.getMessage()));
            }
        });
    }

    public int cleanupExports(File dir) {
        int maxFiles = plugin.getConfig().getInt("audit.export.max-files", 20);
        if (maxFiles <= 0) return 0;
        File[] files = dir.listFiles((d, name) -> name.startsWith("audit_export_") && name.endsWith(".json"));
        if (files == null || files.length <= maxFiles) return 0;
        Arrays.sort(files, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        int removed = 0;
        for (int i = 0; i < files.length - maxFiles; i++) {
            if (files[i].delete()) removed++;
        }
        if (removed > 0) {
            plugin.getLogger().info("已清理 " + removed + " 个旧审计导出文件,保留 " + maxFiles + " 个最新文件");
        }
        return removed;
    }

    public void verifyAudit(CommandSender sender) {
        if (!plugin.isFeatureSwitchOn("audit-chain")) {
            MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c审计哈希链未启用（config.yml features.audit-chain），无法校验。");
            return;
        }
        ServerScheduler.runAsync(plugin, () -> {
            long start = System.currentTimeMillis();
            int total = 0;
            boolean intact = true;
            String brokenId = "";
            long brokenTimestamp = 0;
            String brokenActor = "";
            String brokenExpected = "";
            String brokenActual = "";
            try {
                int step = 1000;
                long cursor = 0L;
                AuditEntry prevRow = null;
                while (intact) {
                    List<AuditEntry> rows = db.getAuditLogsAfter(cursor, step);
                    if (rows.isEmpty()) {
                        break;
                    }
                    for (AuditEntry row : rows) {
                        String expected;
                        if (prevRow == null) {
                            // 首行必须指向创世哈希，防止有人改掉/删掉链表头
                            expected = DatabaseManager.ZERO_HASH;
                        } else {
                            expected = DatabaseManager.hashRow(prevRow.getPrevHash(), prevRow.getTimestamp(), prevRow.getActor(), prevRow.getAction(), prevRow.getTarget(), prevRow.getReason(), prevRow.isSuccess());
                        }
                        if (!row.getPrevHash().equals(expected)) {
                            intact = false;
                            brokenId = String.valueOf(row.getId());
                            brokenTimestamp = row.getTimestamp();
                            brokenActor = row.getActor();
                            brokenExpected = expected;
                            brokenActual = row.getPrevHash();
                            break;
                        }
                        prevRow = row;
                        total++;
                    }
                    cursor = rows.get(rows.size() - 1).getId();
                }
            } catch (Exception e) {
                plugin.getLogger().warning("校验审计日志失败: " + e.getMessage());
                ServerScheduler.runTask(plugin, () -> MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c校验审计日志失败: " + e.getMessage()));
                return;
            }
            long elapsed = System.currentTimeMillis() - start;
            final boolean fIntact = intact;
            final int fTotal = total;
            final long fElapsed = elapsed;
            final String fBrokenId = brokenId;
            final long fBrokenTimestamp = brokenTimestamp;
            final String fBrokenActor = brokenActor;
            final String fBrokenExpected = brokenExpected;
            final String fBrokenActual = brokenActual;
            ServerScheduler.runTask(plugin, () -> {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§7审计链校验完成：共 " + fTotal + " 行，耗时 " + fElapsed + " 毫秒");
                if (fIntact) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§a审计链完整");
                } else {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c审计链断裂");
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§7首个断裂行：ID " + fBrokenId + "，时间 " + TimeFormats.formatTimestamp(fBrokenTimestamp) + "，操作人 " + fBrokenActor);
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§7（该行 prev_hash 与期望不符，其前驱行可能被篡改）");
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§7期望 prev_hash：" + fBrokenExpected);
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§7实际 prev_hash：" + fBrokenActual);
                }
            });
        });
    }
}
