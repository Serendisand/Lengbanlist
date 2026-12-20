package org.leng.integration;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.leng.Lengbanlist;
import org.leng.object.BanEntry;
import org.leng.object.WarnEntry;
import org.leng.util.TimeFormats;

import java.util.List;
import java.util.Locale;

public class PlaceholderAPIHook extends PlaceholderExpansion {

    /** 计分板类插件可能每 tick 取一次占位符，聚合查询别每次都打数据库。 */
    private static final long AGGREGATE_TTL_MS = 5_000L;

    private record AggregateCounts(int bans, int ipBans, int mutes, int pendingReports, long expiresAt) {
    }

    private final Lengbanlist plugin;
    private volatile AggregateCounts aggregateCounts;

    public PlaceholderAPIHook(Lengbanlist plugin) {
        this.plugin = plugin;
    }

    private AggregateCounts aggregateCounts() {
        AggregateCounts cached = aggregateCounts;
        long now = System.currentTimeMillis();
        if (cached != null && cached.expiresAt() > now) {
            return cached;
        }
        synchronized (this) {
            cached = aggregateCounts;
            if (cached != null && cached.expiresAt() > now) {
                return cached;
            }
            cached = new AggregateCounts(
                    plugin.getBanManager().countActiveBans(),
                    plugin.getBanManager().countActiveIpBans(),
                    plugin.getMuteManager().countActiveMutes(),
                    plugin.getReportManager().getPendingReportCount(),
                    now + AGGREGATE_TTL_MS);
            aggregateCounts = cached;
        }
        return cached;
    }

    @Override
    public String getIdentifier() {
        return "lengbanlist";
    }

    @Override
    public String getAuthor() {
        return "Serendisand";
    }

    @Override
    public String getVersion() {
        return plugin.getPluginVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public String onRequest(OfflinePlayer player, String params) {
        if (params == null) {
            return null;
        }

        String lower = params.toLowerCase(Locale.ROOT);

        if (lower.equals("bans")) {
            return String.valueOf(aggregateCounts().bans());
        }
        if (lower.equals("ip_bans")) {
            return String.valueOf(aggregateCounts().ipBans());
        }
        if (lower.equals("total_bans")) {
            AggregateCounts counts = aggregateCounts();
            return String.valueOf(counts.bans() + counts.ipBans());
        }
        if (lower.equals("mutes")) {
            return String.valueOf(aggregateCounts().mutes());
        }
        if (lower.equals("pending_reports")) {
            return String.valueOf(aggregateCounts().pendingReports());
        }

        if (lower.equals("banned")) {
            return String.valueOf(isBanned(player));
        }
        if (lower.equals("muted")) {
            return String.valueOf(isMutedByName(player));
        }
        if (lower.equals("ban_expire")) {
            return banExpire(player == null ? null : player.getName());
        }
        if (lower.equals("ban_remaining")) {
            return banRemaining(player == null ? null : player.getName());
        }
        if (lower.equals("ban_reason")) {
            return banReason(player == null ? null : player.getName());
        }
        if (lower.equals("ban_actor")) {
            return banActor(player == null ? null : player.getName());
        }
        if (lower.equals("ban_active")) {
            return banActive(player == null ? null : player.getName());
        }
        if (lower.equals("mute_remaining")) {
            return muteRemaining(player == null ? null : player.getName());
        }
        if (lower.equals("warnings")) {
            return String.valueOf(activeWarnings(player == null ? null : player.getName()));
        }
        if (lower.equals("warnings_total")) {
            return String.valueOf(totalWarnings(player == null ? null : player.getName()));
        }
        if (lower.equals("last_warn_reason")) {
            return lastWarnReason(player == null ? null : player.getName());
        }

        if (lower.startsWith("banned_")) {
            return String.valueOf(plugin.getBanManager().isPlayerBanned(params.substring(7)));
        }
        if (lower.startsWith("muted_")) {
            return String.valueOf(plugin.getMuteManager().isPlayerMuted(params.substring(6)));
        }
        if (lower.startsWith("ban_expire_")) {
            return banExpire(params.substring(11));
        }
        if (lower.startsWith("ban_remaining_")) {
            return banRemaining(params.substring(14));
        }
        if (lower.startsWith("ban_reason_")) {
            return banReason(params.substring(11));
        }
        if (lower.startsWith("ban_actor_")) {
            return banActor(params.substring(10));
        }
        if (lower.startsWith("mute_remaining_")) {
            return muteRemaining(params.substring(15));
        }
        if (lower.startsWith("warnings_total_")) {
            return String.valueOf(totalWarnings(params.substring(15)));
        }
        if (lower.startsWith("warnings_")) {
            return String.valueOf(activeWarnings(params.substring(9)));
        }
        return null;
    }

    private boolean isBanned(OfflinePlayer player) {
        if (player == null) {
            return false;
        }
        if (plugin.getBanManager().isPlayerBanned(player.getName())) {
            return true;
        }
        return player.getUniqueId() != null
                && plugin.getBanManager().isPlayerBannedByUuid(player.getUniqueId().toString());
    }

    private boolean isMutedByName(OfflinePlayer player) {
        return player != null && plugin.getMuteManager().isPlayerMuted(player.getName());
    }

    private String banExpire(String target) {
        if (target == null) return "无";
        BanEntry ban = plugin.getBanManager().getBanEntry(target);
        if (ban != null && ban.time() > System.currentTimeMillis()) {
            return TimeFormats.formatTimestamp(ban.time());
        }
        return "无";
    }

    private String banRemaining(String target) {
        if (target == null) return "无";
        BanEntry ban = plugin.getBanManager().getBanEntry(target);
        if (ban != null) {
            return TimeFormats.formatRemainingTime(ban.time());
        }
        return "无";
    }

    private String banReason(String target) {
        if (target == null) return "无";
        BanEntry ban = plugin.getBanManager().getBanEntry(target);
        return ban == null ? "无" : ban.reason();
    }

    private String banActor(String target) {
        if (target == null) return "无";
        BanEntry ban = plugin.getBanManager().getBanEntry(target);
        return ban == null ? "无" : ban.staff();
    }

    private String banActive(String target) {
        if (target == null) return "false";
        BanEntry ban = plugin.getBanManager().getBanEntry(target);
        return ban == null ? "false" : String.valueOf(ban.active());
    }

    private String muteRemaining(String target) {
        if (target == null) return "无";
        Long endTime = plugin.getMuteManager().getActiveMuteEndTime(target);
        return endTime == null ? "无" : TimeFormats.formatRemainingTime(endTime);
    }

    private int activeWarnings(String target) {
        if (target == null) return 0;
        return plugin.getWarnManager().countActiveWarnings(target);
    }

    private int totalWarnings(String target) {
        if (target == null) return 0;
        return plugin.getWarnManager().getAllWarnings(target).size();
    }

    private String lastWarnReason(String target) {
        if (target == null) return "无";
        List<WarnEntry> warnings = plugin.getWarnManager().getAllWarnings(target);
        if (warnings.isEmpty()) return "无";

        WarnEntry latest = warnings.get(0);
        for (WarnEntry w : warnings) {
            if (w.time() > latest.time()) latest = w;
        }
        return latest.reason();
    }
}
