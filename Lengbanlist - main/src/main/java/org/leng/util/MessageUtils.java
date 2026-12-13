package org.leng.util;

import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import net.md_5.bungee.api.chat.BaseComponent;

/** 发消息的唯一入口：统一处理 Folia 的实体线程限制。 */
public final class MessageUtils {

    private MessageUtils() {
    }

    public static void sendMessage(CommandSender sender, String message) {
        if (ServerScheduler.isFolia() && sender instanceof Entity) {
            runForEntity((Entity) sender, () -> sender.sendMessage(message));
            return;
        }
        sender.sendMessage(message);
    }

    public static void sendMessage(Player player, BaseComponent... components) {
        if (ServerScheduler.isFolia()) {
            runForEntity(player, () -> player.spigot().sendMessage(components));
            return;
        }
        player.spigot().sendMessage(components);
    }

    /** 全服广播；Folia 下逐个玩家投递，避免跨线程访问。 */
    public static void broadcastToServer(String message) {
        if (!ServerScheduler.isFolia()) {
            Bukkit.broadcastMessage(message);
            return;
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            sendMessage(player, message);
        }
        Bukkit.getConsoleSender().sendMessage(message);
    }

    private static void runForEntity(Entity entity, Runnable task) {
        org.leng.Lengbanlist plugin = org.leng.Lengbanlist.getInstance();
        if (plugin == null || !plugin.isEnabled()) return;
        ServerScheduler.runTask(plugin, entity, task);
    }
}
