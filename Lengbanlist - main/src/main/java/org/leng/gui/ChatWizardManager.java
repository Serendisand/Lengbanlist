package org.leng.gui;

import org.bukkit.entity.Player;
import org.bukkit.metadata.FixedMetadataValue;
import org.leng.Lengbanlist;
import org.leng.service.ReportManager;
import org.leng.util.IpPatternMatcher;
import org.leng.util.MessageUtils;
import org.leng.util.PermissionUtils;
import org.leng.util.TimeFormats;

public class ChatWizardManager {

    private static final String META_ACTION = "lengbanlist-action";
    private static final String META_STEP = "lengbanlist-step";
    private static final String META_TARGET = "lengbanlist-target";
    private static final String META_TIME = "lengbanlist-time";
    private static final String META_SILENT = "lengbanlist-silent";
    private static final String META_REPORT_ID = "lengbanlist-report-id";

    private static final String STEP_TARGET = "target";
    private static final String STEP_TIME = "time";
    private static final String STEP_REASON = "reason";

    private static final String CANCEL_HINT = "§e（输入 §fcancel §e取消）：";
    private static final String TIME_HINT = "§e请在聊天栏输入§f时间§e（如：10m, 1d, forever, auto）：";

    private final Lengbanlist plugin;

    public ChatWizardManager(Lengbanlist plugin) {
        this.plugin = plugin;
    }

    public void startWizard(Player player, String action) {
        // 新向导必须从干净状态开始：上一轮残留的 -s/目标/时间不能带进这一轮。
        cancelWizard(player);
        switch (action) {
            case "ban":
                if (!PermissionUtils.hasPermissionAndFeature(plugin, player, "lengbanlist.ban", "ban")) {
                    plugin.sendFeatureDisabledMessage(player);
                    return;
                }
                setMeta(player, META_STEP, STEP_TARGET);
                MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§e请在聊天栏输入§f玩家名或IP" + CANCEL_HINT);
                break;
            case "ipban":
                if (!PermissionUtils.hasPermissionAndFeature(plugin, player, "lengbanlist.banip", "ban-ip")) {
                    plugin.sendFeatureDisabledMessage(player);
                    return;
                }
                setMeta(player, META_STEP, STEP_TARGET);
                MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§e请在聊天栏输入要§f封禁的IP地址" + CANCEL_HINT);
                break;
            case "unban":
                if (!PermissionUtils.hasPermissionAndFeature(plugin, player, "lengbanlist.unban", "unban")) {
                    plugin.sendFeatureDisabledMessage(player);
                    return;
                }
                MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§e请在聊天栏输入要§f解封的玩家名或IP" + CANCEL_HINT);
                break;
            case "mute":
                if (!PermissionUtils.hasPermissionAndFeature(plugin, player, "lengbanlist.mute", "mute")) {
                    plugin.sendFeatureDisabledMessage(player);
                    return;
                }
                setMeta(player, META_STEP, STEP_TARGET);
                MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§e请在聊天栏输入要§f禁言的玩家名" + CANCEL_HINT);
                break;
            case "unmute":
                if (!PermissionUtils.hasPermissionAndFeature(plugin, player, "lengbanlist.mute", "mute")) {
                    plugin.sendFeatureDisabledMessage(player);
                    return;
                }
                MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§e请在聊天栏输入要§f解除禁言的玩家名" + CANCEL_HINT);
                break;
            case "warn":
                if (!PermissionUtils.hasPermissionAndFeature(plugin, player, "lengbanlist.warn", "warn")) {
                    plugin.sendFeatureDisabledMessage(player);
                    return;
                }
                setMeta(player, META_STEP, STEP_TARGET);
                MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§e请在聊天栏输入要§f警告的玩家名" + CANCEL_HINT);
                break;
            case "freeze":
                if (!PermissionUtils.hasPermissionAndFeature(plugin, player, "lengbanlist.freeze", "freeze")) {
                    plugin.sendFeatureDisabledMessage(player);
                    return;
                }
                setMeta(player, META_STEP, STEP_TARGET);
                MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§e请在聊天栏输入要§f冻结的玩家名" + CANCEL_HINT);
                break;
            case "unfreeze":
                if (!PermissionUtils.hasPermissionAndFeature(plugin, player, "lengbanlist.freeze", "freeze")) {
                    plugin.sendFeatureDisabledMessage(player);
                    return;
                }
                MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§e请在聊天栏输入要§f解除冻结的玩家名或 all" + CANCEL_HINT);
                break;
            default:
                return;
        }
        setMeta(player, META_ACTION, action);
    }

    /**
     * 举报 GUI 点玩家头颅后调用：玩家名已经确定，在聊天栏输入举报原因。
     */
    public void startReportReason(Player player, String target) {
        if (!allowed(player, "lengbanlist.report", "report")) {
            return;
        }
        String safeTarget = target == null ? "" : target.trim();
        if (safeTarget.isEmpty()) {
            MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c玩家名不能为空喵。");
            return;
        }
        if (safeTarget.equalsIgnoreCase(player.getName())) {
            MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c不能举报自己喵！");
            return;
        }
        cancelWizard(player);
        setMeta(player, META_ACTION, "report-submit");
        setMeta(player, META_TARGET, safeTarget);
        setMeta(player, META_STEP, STEP_REASON);
        MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§e请在聊天栏输入对§f" + safeTarget
                + "§e的举报原因" + CANCEL_HINT);
    }

    /**
     * 举报管理 GUI 的「自定义警告原因」入口：警告完成后回到该举报详情。
     */
    public void startWarnTarget(Player player, String target, String reportId) {
        if (!allowed(player, "lengbanlist.warn", "warn")) {
            return;
        }
        String safeTarget = target == null ? "" : target.trim();
        if (safeTarget.isEmpty()) {
            MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c玩家名不能为空喵。");
            return;
        }
        cancelWizard(player);
        setMeta(player, META_ACTION, "report-warn");
        setMeta(player, META_TARGET, safeTarget);
        setMeta(player, META_REPORT_ID, reportId == null ? "" : reportId);
        setMeta(player, META_STEP, STEP_REASON);
        MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§e请在聊天栏输入对§f" + safeTarget
                + "§e的警告原因" + CANCEL_HINT);
    }

    private boolean allowed(Player player, String permission, String feature) {
        if (!plugin.isFeatureAvailable(feature)) {
            plugin.sendFeatureDisabledMessage(player);
            return false;
        }
        if (!player.hasPermission(permission)) {
            MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c不是你的工作喵！");
            return false;
        }
        return true;
    }

    public boolean isRunning(Player player) {
        return player.hasMetadata(META_ACTION);
    }

    public void handleChatInput(Player player, String input) {
        if (!isRunning(player)) {
            return;
        }
        if (input.equalsIgnoreCase("cancel") || input.equals("取消")) {
            cancelWizard(player);
            MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§7已取消本次操作。");
            return;
        }

        String action = player.getMetadata(META_ACTION).get(0).asString();
        switch (action) {
            case "ban":
                if (check(player, "lengbanlist.ban", "ban")) {
                    handlePunish(player, input, "lban add", "封禁");
                }
                break;
            case "ipban":
                if (check(player, "lengbanlist.banip", "ban-ip")
                        && (!STEP_TARGET.equals(stepOf(player)) || validIp(player, input))) {
                    handlePunish(player, input, "lban add", "封禁");
                }
                break;
            case "mute":
                if (check(player, "lengbanlist.mute", "mute")) {
                    handlePunish(player, input, "lban mute", "禁言");
                }
                break;
            case "warn":
                if (check(player, "lengbanlist.warn", "warn")) {
                    handleSingleStep(player, input, "lban warn");
                }
                break;
            case "report-submit":
                if (check(player, "lengbanlist.report", "report")) {
                    String target = meta(player, META_TARGET, "");
                    String reason = input.trim();
                    if (reason.isEmpty()) {
                        MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c举报原因不能为空喵。");
                        return;
                    }
                    cancelWizard(player);
                    ReportManager manager = plugin.getReportManager();
                    ReportManager.SubmitOutcome outcome =
                            manager.submitReport(player, target, reason);
                    manager.sendSubmitFeedback(player, outcome);
                }
                break;
            case "report-warn":
                if (check(player, "lengbanlist.warn", "warn")) {
                    String target = meta(player, META_TARGET, "");
                    String reportId = meta(player, META_REPORT_ID, "");
                    String reason = input.trim();
                    if (reason.isEmpty()) {
                        MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c警告原因不能为空喵。");
                        return;
                    }
                    cancelWizard(player);
                    if (!plugin.getPunishmentGate().canPunishIpTarget(
                            plugin.getPunishmentGate().getStaffPriority(player), target)) {
                        MessageUtils.sendMessage(player, plugin.getModelManager().getCurrentModel().formatImmunityDenied(target));
                        return;
                    }
                    if (!plugin.getWarnManager().warnPlayer(target, player.getName(), reason)) {
                        MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c警告写入失败，请稍后再试。");
                        return;
                    }
                    MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§a已警告玩家 " + target + "。");
                    if (!reportId.isEmpty()) {
                        plugin.getReportManageGui().openDetail(player, reportId);
                    }
                }
                break;
            case "freeze":
                if (check(player, "lengbanlist.freeze", "freeze")) {
                    handleSingleStep(player, input, "lban freeze");
                }
                break;
            case "unban":
                if (check(player, "lengbanlist.unban", "unban")) {
                    cancelWizard(player);
                    player.performCommand("lban remove " + input);
                }
                break;
            case "unmute":
                if (check(player, "lengbanlist.mute", "mute")) {
                    cancelWizard(player);
                    player.performCommand("lban unmute " + input);
                }
                break;
            case "unfreeze":
                if (check(player, "lengbanlist.freeze", "freeze")) {
                    cancelWizard(player);
                    player.performCommand("lban unfreeze " + input);
                }
                break;
            default:
                cancelWizard(player);
                break;
        }
    }

    private void handlePunish(Player player, String input, String command, String label) {
        String step = stepOf(player);
        if (STEP_TARGET.equals(step)) {
            if (input.equalsIgnoreCase("-s")) {
                setMeta(player, META_SILENT, true);
                MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§e已开启静默模式，请输入要" + label + "的目标" + CANCEL_HINT);
                return;
            }
            setMeta(player, META_TARGET, input);
            setMeta(player, META_STEP, STEP_TIME);
            MessageUtils.sendMessage(player, plugin.getMessagePrefix() + TIME_HINT);
            return;
        }
        if (STEP_TIME.equals(step)) {
            if (!TimeFormats.isValidTimeFormat(input)) {
                MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c时间格式无效喵，请使用：10s, 5m, 2h, 7d, 1w, 1M, 1y, forever, auto");
                return;
            }
            setMeta(player, META_TIME, input);
            setMeta(player, META_STEP, STEP_REASON);
            MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§e请在聊天栏输入§f原因§e：");
            return;
        }
        if (STEP_REASON.equals(step)) {
            String target = meta(player, META_TARGET, "");
            String time = meta(player, META_TIME, "");
            boolean silent = player.hasMetadata(META_SILENT);
            cancelWizard(player);
            player.performCommand(command + " " + (silent ? "-s " : "") + target + " " + time + " " + input);
        }
    }

    private void handleSingleStep(Player player, String input, String command) {
        String step = stepOf(player);
        if (STEP_TARGET.equals(step)) {
            setMeta(player, META_TARGET, input);
            setMeta(player, META_STEP, STEP_REASON);
            MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§e请在聊天栏输入§f原因§e：");
            return;
        }
        if (STEP_REASON.equals(step)) {
            String target = meta(player, META_TARGET, "");
            cancelWizard(player);
            player.performCommand(command + " " + target + " " + input);
        }
    }

    private boolean check(Player player, String permission, String feature) {
        if (PermissionUtils.hasPermissionAndFeature(plugin, player, permission, feature)) {
            return true;
        }
        MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c不是你的工作喵！");
        cancelWizard(player);
        return false;
    }

    private boolean validIp(Player player, String input) {
        if (IpPatternMatcher.isValidIpOrCidrOrWildcard(input)) {
            return true;
        }
        MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§cIP格式无效喵，请输入合法的 IPv4/IPv6 地址、CIDR 或通配符。");
        return false;
    }

    private String stepOf(Player player) {
        return meta(player, META_STEP, "");
    }

    private String meta(Player player, String key, String fallback) {
        return player.hasMetadata(key) && !player.getMetadata(key).isEmpty()
                ? player.getMetadata(key).get(0).asString()
                : fallback;
    }

    private void setMeta(Player player, String key, Object value) {
        player.setMetadata(key, new FixedMetadataValue(plugin, value));
    }

    public void cancelWizard(Player player) {
        player.removeMetadata(META_ACTION, plugin);
        player.removeMetadata(META_STEP, plugin);
        player.removeMetadata(META_TARGET, plugin);
        player.removeMetadata(META_TIME, plugin);
        player.removeMetadata(META_SILENT, plugin);
        player.removeMetadata(META_REPORT_ID, plugin);
    }
}
