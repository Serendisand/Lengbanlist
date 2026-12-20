package org.leng.service;

import org.bukkit.entity.Player;
import org.leng.Lengbanlist;

import java.util.List;

public class PlayerIpHistoryService {

    private static final String[] EXTRA_NON_PUBLIC_CIDRS = {
            "100.64.0.0/10",   // CGNAT
            "192.0.0.0/24",    // IETF 协议保留
            "192.0.2.0/24",    // TEST-NET-1
            "198.18.0.0/15",   // 基准测试
            "198.51.100.0/24", // TEST-NET-2
            "203.0.113.0/24",  // TEST-NET-3
            "224.0.0.0/4",     // 组播
            "240.0.0.0/4",     // 保留段
            "ff00::/8",        // IPv6 组播
            "2001:db8::/32"    // IPv6 文档段
    };

    /** 是否是可在公网路由的单播 IP；非法字符串、内网/回环/组播与文档段都算非公网。 */
    public static boolean isPublicIp(String ip) {
        if (ip == null) return false;
        String normalized = org.leng.util.IpPatternMatcher.normalizeIpOrCidr(ip);
        if (normalized == null || !org.leng.util.IpPatternMatcher.isIp(normalized)) {
            return false;
        }
        if (org.leng.util.IpPatternMatcher.isLoopback(normalized)
                || org.leng.util.IpPatternMatcher.isPrivateOrReserved(normalized)) {
            return false;
        }
        for (String cidr : EXTRA_NON_PUBLIC_CIDRS) {
            if (org.leng.util.IpPatternMatcher.cidrMatches(normalized, cidr)) {
                return false;
            }
        }
        return true;
    }

    public static void savePlayerIp(Player player) {
        java.net.InetSocketAddress addr = player.getAddress();
        if (addr == null) return;
        java.net.InetAddress inet = addr.getAddress();
        if (inet == null) return;
        saveLoginIp(player.getUniqueId(), player.getName(), inet.getHostAddress());
    }

    /** 无需 Player 实体的版本，登录前事件也能写入 IP 历史。 */
    public static void saveLoginIp(java.util.UUID uuid, String playerName, String ip) {
        if (!isPublicIp(ip)) return;
        Lengbanlist plugin = Lengbanlist.getInstance();
        if (plugin == null) return;
        plugin.getDatabaseManager().recordPlayerLoginIp(
                uuid == null ? "" : uuid.toString(), playerName, ip, System.currentTimeMillis());
    }

    public static String getPlayerIp(String player) {
        return Lengbanlist.getInstance().getDatabaseManager().getPlayerIp(player);
    }

    public static List<String> getPlayersByIp(String ip) {
        return Lengbanlist.getInstance().getDatabaseManager().getPlayersByIp(ip);
    }
}
