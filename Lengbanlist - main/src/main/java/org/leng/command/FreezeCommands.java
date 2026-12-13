package org.leng.command;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.leng.Lengbanlist;
import org.leng.models.Model;
import org.leng.object.FreezeEntry;
import org.leng.util.CommandTextUtils;
import org.leng.util.MessageUtils;
import org.leng.util.TimeFormats;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;

public final class FreezeCommands {

    private FreezeCommands() {}

    public static final class Freeze implements CommandExecutor, TabCompleter {

        public static final String PERMISSION = "lengbanlist.freeze";

        private final Lengbanlist plugin;

        public Freeze(Lengbanlist plugin) {
            this.plugin = plugin;
        }

        @Override
        public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
            if (!plugin.isFeatureSwitchOn("freeze")) {
                plugin.sendFeatureDisabledMessage(sender);
                return true;
            }
            if (!sender.hasPermission(PERMISSION)) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c不是你的工作喵！");
                return true;
            }
            if (args.length == 0) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c用法错误喵: /lban freeze <玩家名> <理由> 或 /lban freeze list");
                return true;
            }
            if (args[0].equalsIgnoreCase("list")) {
                showFrozenList(sender);
                return true;
            }

            Model model = plugin.getModelManager().getCurrentModel();
            String targetName = args[0];
            String reason = args.length > 1 ? String.join(" ", Arrays.copyOfRange(args, 1, args.length)).trim() : "";
            if (reason.isEmpty()) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c用法错误喵: /lban freeze <玩家名> <理由>");
                return true;
            }

            Player target = Bukkit.getPlayer(targetName);
            if (target == null) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c玩家 §f" + targetName + " §c不在线，无法冻结。");
                return true;
            }
            if (!plugin.getPunishmentGate().canPunish(sender, target.getName())) {
                MessageUtils.sendMessage(sender, model == null
                        ? plugin.getMessagePrefix() + "§c目标权限等级不低于你，无法冻结。"
                        : model.formatImmunityDenied(target.getName()));
                return true;
            }
            if (!plugin.getFreezeManager().freeze(target, CommandTextUtils.getSenderName(sender), reason)) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§e玩家 §f" + target.getName()
                        + " §e已处于冻结状态，输入 §f/lban unfreeze " + target.getName() + " §e可解冻。");
                return true;
            }

            plugin.getFreezeManager().notify(target, reason);
            if (model != null) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + model.formatFreeze(target.getName(), reason));
            }
            plugin.getAuditManager().log("冻结玩家", CommandTextUtils.getSenderName(sender), target.getName(), reason);
            return true;
        }

        public void showFrozenList(CommandSender sender) {
            MessageUtils.sendMessage(sender, "§7--§bLengbanlist 冻结名单§7--");
            Collection<FreezeEntry> frozen = plugin.getFreezeManager().all();
            if (frozen.isEmpty()) {
                MessageUtils.sendMessage(sender, "§7当前没有处于冻结状态的玩家。");
            }
            for (FreezeEntry entry : frozen) {
                MessageUtils.sendMessage(sender, "§c被冻结者：§f" + entry.player() + " §e处理人：§f" + entry.staff()
                        + " §e理由：§f" + entry.reason() + " §f冻结时间：" + TimeFormats.formatTimestamp(entry.time()));
            }
        }

        @Override
        public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
            List<String> completions = new ArrayList<>();
            if (args.length != 1) {
                return completions;
            }
            String prefix = args[0].toLowerCase(Locale.ROOT);
            if ("list".startsWith(prefix)) {
                completions.add("list");
            }
            for (Player player : Bukkit.getOnlinePlayers()) {
                if (player.getName().toLowerCase(Locale.ROOT).startsWith(prefix)) {
                    completions.add(player.getName());
                }
            }
            return completions;
        }
    }

    public static final class Unfreeze implements CommandExecutor, TabCompleter {

        private final Lengbanlist plugin;

        public Unfreeze(Lengbanlist plugin) {
            this.plugin = plugin;
        }

        @Override
        public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
            if (!plugin.isFeatureSwitchOn("freeze")) {
                plugin.sendFeatureDisabledMessage(sender);
                return true;
            }
            if (!sender.hasPermission(Freeze.PERMISSION)) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c不是你的工作喵！");
                return true;
            }
            if (args.length == 0) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c用法喵: /lban unfreeze <玩家名|all>");
                return true;
            }

            if (args[0].equalsIgnoreCase("all")) {
                int unfrozen = plugin.getFreezeManager().unfreezeAll();
                if (unfrozen == 0) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§7当前没有处于冻结状态的玩家。");
                    return true;
                }
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§a已解冻全部 " + unfrozen + " 名玩家。");
                plugin.getAuditManager().log("解冻全部玩家", CommandTextUtils.getSenderName(sender), "", String.valueOf(unfrozen));
                return true;
            }

            FreezeEntry entry = plugin.getFreezeManager().getByName(args[0]);
            if (entry == null) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c玩家 §f" + args[0] + " §c当前没有被冻结。");
                return true;
            }
            if (!plugin.getFreezeManager().unfreeze(entry)) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c解冻失败，请查看控制台日志。");
                return true;
            }

            Model model = plugin.getModelManager().getCurrentModel();
            if (model != null) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + model.formatUnfreeze(entry.player()));
            }
            plugin.getAuditManager().log("解除冻结", CommandTextUtils.getSenderName(sender), entry.player(), entry.reason());
            return true;
        }

        @Override
        public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
            List<String> completions = new ArrayList<>();
            if (args.length != 1) {
                return completions;
            }
            String prefix = args[0].toLowerCase(Locale.ROOT);
            if ("all".startsWith(prefix)) {
                completions.add("all");
            }
            for (FreezeEntry entry : plugin.getFreezeManager().all()) {
                if (entry.player().toLowerCase(Locale.ROOT).startsWith(prefix)) {
                    completions.add(entry.player());
                }
            }
            return completions;
        }
    }
}
