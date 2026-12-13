package org.leng.util;

import org.bukkit.ChatColor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.TextComponent;

/** 命令相关的文本：可点击组件、参数转义与操作者名称。 */
public final class CommandTextUtils {

    private CommandTextUtils() {
    }

    public static TextComponent createCommandButton(String text, String command) {
        TextComponent component = new TextComponent(ChatColor.translateAlternateColorCodes('&', text));
        component.setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command));
        return component;
    }

    public static TextComponent createUrlButton(String text, String url) {
        TextComponent component = new TextComponent(ChatColor.translateAlternateColorCodes('&', text));
        component.setClickEvent(new ClickEvent(ClickEvent.Action.OPEN_URL, url));
        return component;
    }

    public static String escapeCommandArg(String input) {
        if (input == null) return "";
        StringBuilder sb = new StringBuilder(input.length() + 8);
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (c == '\\' || c == '"') {
                sb.append('\\').append(c);
            } else if (Character.isWhitespace(c)) {
                continue;
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    public static String getSenderName(CommandSender sender) {
        if (sender instanceof Player) {
            return sender.getName();
        }
        return "CONSOLE";
    }

    /** 时间格式错误时的统一提示。 */
    public static void sendTimeFormatHint(CommandSender sender, String prefix, String action) {
        String p = prefix == null ? "" : prefix;
        MessageUtils.sendMessage(sender, p + "§c时间格式错误喵，请使用以下格式:");
        MessageUtils.sendMessage(sender, p + "§c - 10s: 秒 (10 秒)");
        MessageUtils.sendMessage(sender, p + "§c - 5m: 分钟 (5 分钟)");
        MessageUtils.sendMessage(sender, p + "§c - 2h: 小时 (2 小时)");
        MessageUtils.sendMessage(sender, p + "§c - 7d: 天 (7 天)");
        MessageUtils.sendMessage(sender, p + "§c - 1w: 周 (1 周，等于 7 天)");
        MessageUtils.sendMessage(sender, p + "§c - 1M: 月 (1 月，按 30 天计算)");
        MessageUtils.sendMessage(sender, p + "§c - 1y: 年 (1 年，按 365 天计算)");
        MessageUtils.sendMessage(sender, p + "§c - forever: 永久" + action);
        MessageUtils.sendMessage(sender, p + "§c - auto: 自动计算" + action + "时间");
    }
}
