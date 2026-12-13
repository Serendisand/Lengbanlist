package org.leng.command;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.leng.Lengbanlist;
import org.leng.object.ReportEntry;
import org.leng.service.ReportManager;
import org.leng.util.CommandTextUtils;
import org.leng.util.MessageUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class ReportCommands {

    private ReportCommands() {}

    public static final class Report implements CommandExecutor, TabCompleter {
        private final Lengbanlist plugin;

        public Report(Lengbanlist plugin) {
            this.plugin = plugin;
        }

        @Override
        public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
            if (!(sender instanceof Player)) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c此命令只能由玩家执行。");
                return true;
            }
            Player player = (Player) sender;

            if (args.length < 1) {
                if (!plugin.isFeatureSwitchOn("report")) {
                    plugin.sendFeatureDisabledMessage(player);
                    return true;
                }
                if (!player.hasPermission("lengbanlist.report")) {
                    MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c你没有权限使用此命令。");
                    return true;
                }
                if (plugin.isFeatureAvailable("chest-ui")) {
                    plugin.getReportSubmitGui().openPlayerList(player);
                } else {
                    MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c用法错误喵: /report <玩家名> <原因>");
                }
                return true;
            }

            switch (args[0].toLowerCase(Locale.ROOT)) {
                case "accept":
                    if (!plugin.isFeatureSwitchOn("admin")) {
                        plugin.sendFeatureDisabledMessage(player);
                        return true;
                    }
                    if (!player.hasPermission("lengbanlist.admin")) {
                        MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c你没有权限处理举报。");
                        return true;
                    }
                    if (args.length < 2) {
                        MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c用法错误喵: /report accept <举报编号>");
                        return true;
                    }
                    handleAccept(player, args[1]);
                    break;
                case "close":
                    if (!plugin.isFeatureSwitchOn("admin")) {
                        plugin.sendFeatureDisabledMessage(player);
                        return true;
                    }
                    if (!player.hasPermission("lengbanlist.admin")) {
                        MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c你没有权限处理举报。");
                        return true;
                    }
                    if (args.length < 2) {
                        MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c用法错误喵: /report close <举报编号>");
                        return true;
                    }
                    handleClose(player, args[1]);
                    break;
                case "ack":
                    if (!plugin.isFeatureSwitchOn("report")) {
                        plugin.sendFeatureDisabledMessage(player);
                        return true;
                    }
                    if (!player.hasPermission("lengbanlist.report")) {
                        MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c你没有权限使用此命令。");
                        return true;
                    }
                    if (args.length < 2) {
                        return true;
                    }
                    handleAck(player, args[1]);
                    break;
                default:
                    if (!plugin.isFeatureSwitchOn("report")) {
                        plugin.sendFeatureDisabledMessage(player);
                        return true;
                    }
                    if (!player.hasPermission("lengbanlist.report")) {
                        MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c你没有权限使用此命令。");
                        return true;
                    }
                    if (plugin.getReportManager().noticeReportBan(player)) {
                        return true;
                    }
                    String target = args[0];
                    if (args.length < 2) {
                        plugin.getChatWizardManager().startReportReason(player, target);
                        return true;
                    }
                    String reason = String.join(" ", java.util.Arrays.copyOfRange(args, 1, args.length));
                    handleReportSubmit(player, target, reason);
                    break;
            }
            return true;
        }

        @Override
        public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
            // 只有第一个参数是玩家名；accept/close/ack 的编号补全不在这里管
            if (args.length != 1) {
                return List.of();
            }
            String prefix = args[0].toLowerCase(Locale.ROOT);
            String self = sender instanceof Player ? sender.getName() : null;
            List<String> completions = new ArrayList<>();
            // 管理子命令也应出现在补全里，否则管理员只能靠 /lban help 记拼写
            for (String sub : new String[]{"accept", "close", "ack"}) {
                if (sub.startsWith(prefix)) {
                    completions.add(sub);
                }
            }
            for (Player p : Bukkit.getOnlinePlayers()) {
                // 自己举报自己会被拒，别让它出现在补全里
                if (self != null && p.getName().equalsIgnoreCase(self)) {
                    continue;
                }
                if (p.getName().toLowerCase(Locale.ROOT).startsWith(prefix)) {
                    completions.add(p.getName());
                }
            }
            return completions;
        }

        private void handleAccept(Player player, String reportId) {
            ReportManager manager = plugin.getReportManager();
            ReportManager.ActionResult result = manager.acceptReport(reportId, player.getName());
            manager.sendAcceptFeedback(player, result, reportId);
        }

        private void handleClose(Player player, String reportId) {
            ReportManager manager = plugin.getReportManager();
            ReportManager.ActionResult result = manager.closeReport(reportId, player.getName());
            manager.sendCloseFeedback(player, result, reportId);
        }

        private void handleAck(Player player, String reportId) {
            ReportEntry report = plugin.getReportManager().getReport(reportId);
            if (report == null) return;
            if (!report.getReporter().equalsIgnoreCase(player.getName())) {
                MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c你只能确认自己提交的举报。");
                return;
            }
            if (ReportEntry.isFinalized(report.getStatus())) {
                MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c该举报已结束，无需标记已读。");
                return;
            }
            report = report.withStatus(ReportEntry.STATUS_READ);
            if (!plugin.getReportManager().updateReport(report)) {
                MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c操作失败，请稍后再试。");
                return;
            }
            plugin.getAuditManager().log("已读举报", player.getName(), report.getTarget(), "编号: " + reportId);
            MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§a已标记举报 " + reportId + " 为已读。");
        }

        private void handleReportSubmit(Player reporter, String target, String reason) {
            ReportManager manager = plugin.getReportManager();
            ReportManager.SubmitOutcome outcome = manager.submitReport(reporter, target, reason);
            manager.sendSubmitFeedback(reporter, outcome);
        }
    }

    public static final class AdminReport implements CommandExecutor {
        private final Lengbanlist plugin;

        public AdminReport(Lengbanlist plugin) {
            this.plugin = plugin;
        }

        @Override
        public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
            if (!plugin.isFeatureSwitchOn("admin")) {
                plugin.sendFeatureDisabledMessage(sender);
                return true;
            }

            if (!sender.hasPermission("lengbanlist.admin")) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c你没有权限使用此命令。");
                return true;
            }

            if (!(sender instanceof Player)) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c此命令只能由玩家执行。");
                return true;
            }

            Player player = (Player) sender;
            if (plugin.isFeatureAvailable("chest-ui")) {
                plugin.getReportManageGui().openList(player);
            } else {
                showAdminReportUI(player);
            }
            return true;
        }

        private void showAdminReportUI(Player player) {
            ReportManager reportManager = plugin.getReportManager();

            int pendingReports = reportManager.getPendingReportCount();
            int onlineAdmins = (int) Bukkit.getOnlinePlayers().stream()
                    .filter(p -> p.hasPermission("lengbanlist.admin")).count();

            MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§bLengbanlist Report Admin");
            MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§e当前待处理举报数：§c" + pendingReports);
            MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§e当前在线管理员：§c" + onlineAdmins);

            List<ReportEntry> reports = reportManager.getPendingReports();
            if (reports.isEmpty()) {
                MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§a暂无待处理的举报！");
                return;
            }

            for (ReportEntry report : reports) {
                Player targetPlayer = Bukkit.getPlayer(report.getTarget());
                Player reporterPlayer = Bukkit.getPlayer(report.getReporter());

                String targetLoc = "";
                net.md_5.bungee.api.chat.BaseComponent targetComponent;
                if (targetPlayer != null) {
                    targetLoc = " §7(世界:" + targetPlayer.getWorld().getName() + " X:" + (int)targetPlayer.getLocation().getX() + " Y:" + (int)targetPlayer.getLocation().getY() + " Z:" + (int)targetPlayer.getLocation().getZ() + ")";
                    targetComponent = CommandTextUtils.createCommandButton("§c" + report.getTarget() + targetLoc, "/lban tp " + report.getTarget());
                } else {
                    targetComponent = new net.md_5.bungee.api.chat.TextComponent("§7" + report.getTarget());
                }

                String reporterLoc = "";
                net.md_5.bungee.api.chat.BaseComponent reporterComponent;
                if (reporterPlayer != null) {
                    reporterLoc = " §7(世界:" + reporterPlayer.getWorld().getName() + " X:" + (int)reporterPlayer.getLocation().getX() + " Y:" + (int)reporterPlayer.getLocation().getY() + " Z:" + (int)reporterPlayer.getLocation().getZ() + ")";
                    reporterComponent = CommandTextUtils.createCommandButton("§e" + report.getReporter() + reporterLoc, "/lban tp " + report.getReporter());
                } else {
                    reporterComponent = new net.md_5.bungee.api.chat.TextComponent("§7" + report.getReporter());
                }

                String status = report.getStatus() == null ? "" : "§a【当前状态：" + report.getStatus() + "】";
                MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§7————————————————");
                MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§e举报编号：§f" + report.getId() + " " + status);
                MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§e举报原因：§f" + report.getReason());

                player.spigot().sendMessage(
                    new net.md_5.bungee.api.chat.TextComponent(plugin.getMessagePrefix() + "§e被举报人："),
                    targetComponent,
                    new net.md_5.bungee.api.chat.TextComponent(" §e举报人："),
                    reporterComponent
                );

                player.spigot().sendMessage(
                    new net.md_5.bungee.api.chat.TextComponent(plugin.getMessagePrefix() + " "),
                    CommandTextUtils.createCommandButton("§a【点击受理】", "/report accept " + report.getId()),
                    new net.md_5.bungee.api.chat.TextComponent(" "),
                    CommandTextUtils.createCommandButton("§b【点击关闭】", "/report close " + report.getId()),
                    new net.md_5.bungee.api.chat.TextComponent(" "),
                    CommandTextUtils.createCommandButton("§c【点击封禁】", "/lban handle " + report.getId() + " auto")
                );
                MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§7————————————————");
            }
        }
    }
}
