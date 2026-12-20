package org.leng.command;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.leng.Lengbanlist;
import org.leng.integration.ModelManager;
import org.leng.listener.ChatListener;
import org.leng.service.WarnManager;
import org.leng.util.CommandTextUtils;
import org.leng.util.IpPatternMatcher;
import org.leng.util.MessageUtils;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.List;
import org.leng.object.WarnEntry;
import java.util.Locale;

public final class WarnCommands {

    private WarnCommands() {}

    public static final class Warn implements CommandExecutor, TabCompleter {
        private final Lengbanlist plugin;

        public Warn(Lengbanlist plugin) {
            this.plugin = plugin;
        }

        public boolean execute(CommandSender sender, String s, String[] args) {
            if (!plugin.isFeatureSwitchOn("warn")) {
                plugin.sendFeatureDisabledMessage(sender);
                return true;
            }


            if (sender instanceof Player) {
                Player player = (Player) sender;
                if (!sender.isOp() && !player.hasPermission("lengbanlist.warn")) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c你没有权限使用此命令。");
                    return false;
                }
            }


            CommandArguments.Args parsed = CommandArguments.parseSilent(args);
            boolean silent = parsed.silent();
            args = parsed.values();

            if (args.length < 2) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c用法错误喵: /warn [-s] <玩家名/IP> <原因>");
                return false;
            }

            String target = args[0];
            String rawReason = String.join(" ", Arrays.copyOfRange(args, 1, args.length));
            String reason = CommandArguments.presetReason(plugin, rawReason);
            WarnManager warnManager = plugin.getWarnManager();


            boolean isIp = IpPatternMatcher.looksLikeIp(target);
            String normalized = isIp ? IpPatternMatcher.normalizeIpOrCidr(target) : null;

            boolean allowed = isIp
                    ? plugin.getPunishmentGate().canPunishIpTarget(
                            plugin.getPunishmentGate().getStaffPriority(sender),
                            normalized != null ? normalized : target)
                    : plugin.getPunishmentGate().canPunish(sender, target);
            if (!allowed) {
                MessageUtils.sendMessage(sender, plugin.getModelManager().getCurrentModel().formatImmunityDenied(target));
                return false;
            }

            if (isIp) {
                if (!IpPatternMatcher.isValidIpOrCidrOrWildcard(target)) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c无效的IP地址");
                    return false;
                }
                if (normalized != null) target = normalized;
            }

            if (!warnManager.warnPlayer(target, CommandTextUtils.getSenderName(sender), reason)) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c警告写入失败，请稍后再试。");
                return true;
            }
            if (!silent) {
                MessageUtils.sendMessage(sender, ModelManager.getInstance().getCurrentModel().formatWarnAdded(target, reason));
            }
            return true;
        }

        @Override
        public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
            if (args.length == 1) {
                String prefix = args[0].toLowerCase(Locale.ROOT);
                List<String> completions = new ArrayList<>();
                for (Player p : Bukkit.getOnlinePlayers()) {
                    if (p.getName().toLowerCase(Locale.ROOT).startsWith(prefix)) completions.add(p.getName());
                }
                return completions;
            }
            if (args.length == 2) {
                String prefix = args[1].toLowerCase(Locale.ROOT);
                List<String> presets = new ArrayList<>();
                if (plugin.getConfig().isConfigurationSection("preset-reasons")) {
                    presets.addAll(plugin.getConfig().getConfigurationSection("preset-reasons").getKeys(false));
                }
                List<String> completions = new ArrayList<>();
                for (String key : presets) {
                    if (key.toLowerCase(Locale.ROOT).startsWith(prefix)) completions.add(key);
                }
                return completions;
            }
            return null;
        }

        @Override
        public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
            return execute(sender, label, args);
        }
    }

    public static final class Unwarn implements CommandExecutor {
        private final Lengbanlist plugin;

        public Unwarn(Lengbanlist plugin) {
            this.plugin = plugin;
        }

        public boolean execute(CommandSender sender, String s, String[] args) {
            if (!plugin.isFeatureSwitchOn("unwarn")) {
                plugin.sendFeatureDisabledMessage(sender);
                return true;
            }

            if (sender instanceof Player) {
                Player player = (Player) sender;
                if (!sender.isOp() && !player.hasPermission("lengbanlist.unwarn")) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c你没有权限使用此命令。");
                    return false;
                }
            }

            CommandArguments.Args parsed = CommandArguments.parseSilent(args);
            boolean silent = parsed.silent();
            args = parsed.values();

            if (args.length < 1) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c用法错误喵: /unwarn [-s] <玩家名/IP> [警告ID]");
                return false;
            }

            String target = args[0];
            String normalized = IpPatternMatcher.normalizeIpOrCidr(target);
            if (normalized != null) target = normalized;
            WarnManager warnManager = plugin.getWarnManager();

            List<WarnEntry> allWarnings = warnManager.getAllWarnings(target);
            if (allWarnings.isEmpty()) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c玩家 " + target + " 没有警告记录。");
                return false;
            }

            try {

                if (args.length > 1) {
                    int warnId = parseWarnId(args[1], allWarnings);
                    if (warnId == -1) {
                        MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c警告ID无效");
                        return true;
                    }
                    if (allWarnings.get(warnId - 1).isRevoked()) {
                        MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c警告 #" + warnId + " 已经被移除");
                        return true;
                    }
                    if (!warnManager.unwarnPlayer(target, warnId, sender)) {
                        MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c警告 #" + warnId + " 移除失败");
                        return true;
                    }
                    if (!silent) {
                        MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§a警告 #" + warnId + " 已移除");
                    }
                } else {
                    if (warnManager.unwarnAll(target, sender) == 0) {
                        MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c玩家 " + target + " 没有可移除的警告。");
                        return true;
                    }
                    if (!silent) {
                        MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§a已移除玩家 " + target + " 的所有警告");
                    }
                }
            } catch (Exception e) {

                String detail = e.getMessage();
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c处理警告时出错: " + (detail == null ? e.getClass().getSimpleName() : detail));
                return false;
            }

            return true;
        }

        private int parseWarnId(String input, List<WarnEntry> warnings) {
            try {
                int id = Integer.parseInt(input);
                if (id > 0 && id <= warnings.size()) {
                    return id;
                }
            } catch (NumberFormatException ignored) {
            }
            return -1;
        }

        @Override
        public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
            return execute(sender, label, args);
        }
    }

    public static final class WarnMsg implements CommandExecutor {
        private final Lengbanlist plugin;

        public WarnMsg(Lengbanlist plugin) {
            this.plugin = plugin;
        }

        @Override
        public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
            if (!plugin.isFeatureSwitchOn("warn")) {
                plugin.sendFeatureDisabledMessage(sender);
                return true;
            }


            if (!sender.hasPermission("lengbanlist.warnmsg")) {
                sender.sendMessage(plugin.getMessagePrefix() + "§c只有管理员可以使用此命令。");
                return true;
            }

            if (args.length < 1) {
                sender.sendMessage(plugin.getMessagePrefix() + "§c用法错误喵: /warnmsg <玩家名>");
                return true;
            }

            Player target = Bukkit.getPlayer(args[0]);
            if (target == null) {
                sender.sendMessage(plugin.getMessagePrefix() + "§c玩家 " + args[0] + " 不在线或不存在。");
                return true;
            }
            if (!plugin.getPunishmentGate().canPunish(sender, target.getName())) {
                MessageUtils.sendMessage(sender, plugin.getModelManager().getCurrentModel().formatImmunityDenied(target.getName()));
                return true;
            }


            if (!plugin.getWarnManager().warnPlayer(target.getName(), CommandTextUtils.getSenderName(sender), "消息违规")) {
                sender.sendMessage(plugin.getMessagePrefix() + "§c警告写入失败，请稍后再试。");
                return true;
            }
            // 判定违规后丢弃待放行消息，避免之后误点【正常】又把原消息广播出去
            ChatListener chatListener = plugin.getChatListener();
            if (chatListener != null) {
                chatListener.takePendingChat(target.getName(), args.length > 1 ? args[1] : null);
            }
            MessageUtils.sendMessage(target, plugin.getMessagePrefix() + "§c你因消息违规被警告一次。");
            sender.sendMessage(plugin.getMessagePrefix() + "§a已警告玩家 " + target.getName() + "。");
            return true;
        }
    }
}
