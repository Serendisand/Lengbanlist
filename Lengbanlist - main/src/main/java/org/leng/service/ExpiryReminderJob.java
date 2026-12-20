package org.leng.service;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.leng.Lengbanlist;
import org.leng.models.Model;
import org.leng.object.BanEntry;
import org.leng.object.MuteEntry;
import org.leng.util.ServerScheduler;
import org.leng.util.TimeFormats;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.leng.integration.ModelManager;

public class ExpiryReminderJob implements Runnable {
    private final Lengbanlist plugin;

    private final Map<String, Long> announced = new ConcurrentHashMap<>();

    public ExpiryReminderJob(Lengbanlist plugin) {
        this.plugin = plugin;
    }

    @Override
    public void run() {
        try {
            runOnce();
        } catch (Throwable t) {
            org.leng.util.ErrorReporter.record(plugin, "封禁到期提醒任务执行失败", t);
        }
    }

    private void runOnce() {
        long now = System.currentTimeMillis();
        long leadTime = plugin.getConfig().getInt("expiry-reminder.lead-time", 600) * 1000L;
        Model model = ModelManager.getCurrentModel();
        boolean english = TimeFormats.isEnglishLocale();
        List<String> messages = new ArrayList<>();

        long deadline = now + leadTime;
        pruneAnnounced(now);
        for (BanEntry ban : plugin.getDatabaseManager().getBansExpiringBetween(now, deadline)) {
            long endTime = ban.getExpiresAtMillis();
            if (isDue(now, endTime, leadTime) && claim("封禁", ban.getTarget(), endTime)) {
                messages.add(model.getExpiryReminder(english ? "ban" : "封禁", ban.getTarget(),
                        formatRemaining(now, endTime, english)));
            }
        }
        for (MuteEntry mute : plugin.getDatabaseManager().getMutesExpiringBetween(now, deadline)) {
            long endTime = mute.getExpiresAtMillis();
            if (isDue(now, endTime, leadTime) && claim("禁言", mute.getTarget(), endTime)) {
                messages.add(model.getExpiryReminder(english ? "mute" : "禁言", mute.getTarget(),
                        formatRemaining(now, endTime, english)));
            }
        }
        if (messages.isEmpty()) {
            return;
        }
        ServerScheduler.runTask(plugin, () -> {
            for (Player player : Bukkit.getOnlinePlayers()) {
                if (player.hasPermission("lengbanlist.audit")) {
                    for (String msg : messages) {
                        org.leng.util.MessageUtils.sendMessage(player, msg);
                    }
                }
            }
        });
    }

    static boolean isDue(long now, long endTime, long leadTime) {
        return endTime != Long.MAX_VALUE && endTime > now && endTime - now <= leadTime;
    }

    /** 不足 1 秒按 1 秒显示，避免出现「0秒」这种别扭文案。 */
    static String formatRemaining(long now, long endTime, boolean english) {
        return TimeFormats.formatDuration(Math.max(endTime - now, 1000L), english);
    }

    private boolean claim(String kind, String target, long endTime) {
        String key = kind + "|" + target + "|" + endTime;
        long keepUntil = Math.max(endTime, System.currentTimeMillis() + 60_000L);
        return announced.putIfAbsent(key, keepUntil) == null;
    }

    /** 每次任务只清一遍过期键，别每认领一条就全表扫一次。 */
    private void pruneAnnounced(long now) {
        Iterator<Map.Entry<String, Long>> it = announced.entrySet().iterator();
        while (it.hasNext()) {
            if (it.next().getValue() <= now) {
                it.remove();
            }
        }
    }
}
