package org.leng.service;

import org.bukkit.entity.Player;
import org.leng.Lengbanlist;

import java.util.List;

public class PlayerIpHistoryService {

    public static boolean isPublicIp(String ip) {
        if (ip == null) return false;
        if (ip.startsWith("10.") || ip.startsWith("127.") || ip.startsWith("192.168.")) {
            return false;
        }
        if (ip.startsWith("172.")) {
            int dot = ip.indexOf('.', 4);
            if (dot > 0) {
                try {
                    int secondOctet = Integer.parseInt(ip.substring(4, dot));
                    if (secondOctet >= 16 && secondOctet <= 31) {
                        return false;
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        }
        if (ip.equalsIgnoreCase("::1") || ip.equals("0:0:0:0:0:0:0:1")) {
            return false;
        }
        if (ip.startsWith("fd") || ip.startsWith("fc")) {
            return false;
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
