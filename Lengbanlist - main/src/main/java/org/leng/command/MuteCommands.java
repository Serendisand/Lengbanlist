package org.leng.command;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.leng.Lengbanlist;
import org.leng.integration.ModelManager;
import org.leng.listener.ChatListener;
import org.leng.models.Model;
import org.leng.object.MuteEntry;
import org.leng.util.CommandTextUtils;
import org.leng.util.IpPatternMatcher;
import org.leng.util.MessageUtils;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import org.leng.util.TimeFormats;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

public final class MuteCommands {

    private MuteCommands() {}

    public static final class Mute implements CommandExecutor {
        private final Lengbanlist plugin;

        public Mute(Lengbanlist plugin) {
            this.plugin = plugin;
        }

        @Override
        public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
            if (!plugin.isFeatureSwitchOn("mute")) {
                plugin.sendFeatureDisabledMessage(sender);
                return true;
            }
            if (!sender.hasPermission("lengbanlist.mute")) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c你没有权限使用此命令。");
                return true;
            }
            CommandArguments.Args parsed = CommandArguments.parseSilent(args);
            boolean silent = parsed.silent();
            args = parsed.values();

            if (args.length < 3) {
                sendUsage(sender, label);
                return true;
            }
            String target = args[0];
            String timeArg = args[1];
            String rawReason = String.join(" ", Arrays.copyOfRange(args, 2, args.length));
            String reason = CommandArguments.presetReason(plugin, rawReason);
            String normalized = IpPatternMatcher.normalizeIpOrCidr(target);
            boolean ipTarget = normalized != null;
            boolean allowed = ipTarget
                    ? plugin.getPunishmentGate().canPunishIpTarget(
                            plugin.getPunishmentGate().getStaffPriority(sender), normalized)
                    : plugin.getPunishmentGate().canPunish(sender, target);
            if (!allowed) {
                MessageUtils.sendMessage(sender, plugin.getModelManager().getCurrentModel().formatImmunityDenied(target));
                return true;
            }
            if (ipTarget) target = normalized;
            long duration;
            if (timeArg.equalsIgnoreCase("auto")) {
                duration = plugin.getDurationPolicy().autoMute(target).durationMillis();
            } else {
                duration = TimeFormats.parseDurationToMillis(timeArg);
                if (duration <= 0) {
                    CommandTextUtils.sendTimeFormatHint(sender, plugin.getMessagePrefix(), "禁言");
                    return true;
                }
            }
            MuteEntry entry = new MuteEntry(target, CommandTextUtils.getSenderName(sender), TimeFormats.calculateEndTime(duration), reason);
            Long newDuration = plugin.getMuteManager().mutePlayer(entry);
            if (newDuration == null) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§e该目标已有相同时长的禁言记录，或数据库写入失败，请稍后重试。");
                return true;
            }
            String muteMessage = currentModel().formatMuteAdded(target, reason);
            if (silent) {
                MessageUtils.sendMessage(sender, muteMessage);
            } else {
                MessageUtils.broadcastToServer(muteMessage);
            }
            return true;
        }

        private Model currentModel() {
            return ModelManager.getInstance().getCurrentModel();
        }

        private void sendUsage(CommandSender sender, String label) {
            MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c用法错误喵: /" + label + " <玩家> <时间/auto> <原因>");
            MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c时间单位喵: s(秒), m(分), h(时), d(天), w(周), M(月), y(年)");
            MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c使用 auto 会根据警告次数自动计算禁言时间喵");
            MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§7在第一位加上 -s 可静默执行（不向全服广播）喵");
        }
    }

    public static final class Unmute implements CommandExecutor {
        private final Lengbanlist plugin;

        public Unmute(Lengbanlist plugin) {
            this.plugin = plugin;
        }

        @Override
        public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
            if (!plugin.isFeatureSwitchOn("mute")) {
                plugin.sendFeatureDisabledMessage(sender);
                return true;
            }
            if (!sender.hasPermission("lengbanlist.mute")) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c你没有权限使用此命令。");
                return true;
            }
            CommandArguments.Args parsed = CommandArguments.parseSilent(args);
            boolean silent = parsed.silent();
            args = parsed.values();
            if (args.length < 1) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c用法喵: /" + label + " <玩家名>");
                return true;
            }
            String normalized = IpPatternMatcher.normalizeIpOrCidr(args[0]);
            if (normalized != null) args[0] = normalized;

            boolean removed = plugin.getMuteManager().unmutePlayerIfMuted(args[0], CommandTextUtils.getSenderName(sender));
            if (!removed) {
                String reason = plugin.getMuteManager().isPlayerMuted(args[0])
                        ? "§c解除禁言失败，请查看控制台日志" : "§e玩家 " + args[0] + " 当前并未被禁言";
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + reason);
                return true;
            }
            String message = ModelManager.getInstance().getCurrentModel().formatMuteRemoved(args[0]);
            if (silent) {
                MessageUtils.sendMessage(sender, message);
            } else {
                MessageUtils.broadcastToServer(message);
            }
            return true;
        }
    }

    public static final class ListMute implements CommandExecutor {
        private final Lengbanlist plugin;

        public ListMute(Lengbanlist plugin) {
            this.plugin = plugin;
        }

        @Override
        public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
            if (!plugin.isFeatureSwitchOn("mute")) {
                plugin.sendFeatureDisabledMessage(sender);
                return true;
            }
            if (!sender.hasPermission("lengbanlist.listmute")) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c你没有权限使用此命令。");
                return true;
            }
            MessageUtils.sendMessage(sender, "§7--§bLengbanlist 禁言名单§7--");
            Map<String, Long> muteStarts = plugin.getDatabaseManager().getActiveStartTimes("mutes");
            for (MuteEntry entry : plugin.getMuteManager().getMuteList()) {
                Long start = muteStarts.get(entry.getTarget().toLowerCase(Locale.ROOT));
                MessageUtils.sendMessage(sender, "§c被禁言者：§f" + entry.getTarget() + " §e处理人：§f" + entry.getStaff() + " §e禁言原因：§f" + entry.getReason() + " §f禁言时长：§e" + TimeFormats.formatDurationBetween(start == null ? 0L : start, entry.getExpiresAtMillis()) + " §f解禁时间：§b" + TimeFormats.formatTimestamp(entry.getExpiresAtMillis()));
            }
            return true;
        }
    }

    public static final class AllowMsg implements CommandExecutor {
        private final Lengbanlist plugin;

        public AllowMsg(Lengbanlist plugin) {
            this.plugin = plugin;
        }

        @Override
        public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
            if (!plugin.isFeatureSwitchOn("chat-filter")) {
                plugin.sendFeatureDisabledMessage(sender);
                return true;
            }


            if (!sender.hasPermission("lengbanlist.allowmsg")) {
                sender.sendMessage(plugin.getMessagePrefix() + "§c只有管理员可以使用此命令。");
                return true;
            }

            if (args.length < 1) {
                sender.sendMessage(plugin.getMessagePrefix() + "§c用法错误喵: /allowmsg <玩家名>");
                return true;
            }

            Player target = Bukkit.getPlayer(args[0]);
            if (target == null) {
                sender.sendMessage(plugin.getMessagePrefix() + "§c玩家 " + args[0] + " 不在线或不存在。");
                return true;
            }


            ChatListener chatListener = plugin.getChatListener();
            String pendingId = args.length > 1 ? args[1] : null;
            String pending = chatListener == null ? null : chatListener.takePendingChat(target.getName(), pendingId);
            if (pending == null) {
                sender.sendMessage(plugin.getMessagePrefix() + "§e玩家 " + target.getName()
                        + " 没有待放行的消息（可能已过期或已被处理）。");
                return true;
            }

            // 原消息被聊天过滤拦下了，管理员判定"正常"后要真正把它放出去
            MessageUtils.broadcastToServer("§f<" + target.getName() + "> §f" + pending);
            MessageUtils.sendMessage(target, plugin.getMessagePrefix() + "§a管理员已放行你刚才的消息。");
            sender.sendMessage(plugin.getMessagePrefix() + "§a已放行并广播玩家 " + target.getName() + " 的消息。");
            return true;
        }
    }
}
