package org.leng.models;

import org.bukkit.command.CommandSender;

import java.util.List;

/**
 * 角色模型：一段可被服务器替换的文案集合。
 *
 * <p>方法名统一两类：<b>格式化</b>（返回给玩家看的文案，前缀 {@code format}）与
 * <b>取值</b>（{@code getXxx}）。早期以 {@code onXxx} / {@code addXxx} 命名的方法
 * 只是返回文案、并不会执行动作，新名字已补上并保留旧名转发，避免已发布扩展失效。
 */
public interface Model {

    String getName();

    /**
     * 模型的展示名（封禁提示、更新提示首行用）。
     *
     * <p>模型文件里写 {@code display-name: "胡桃"} 即可；留空时核心按语言回落到
     * 内置的“胡桃 / Hutao”，不需要在配置里逐个模型硬编码映射。
     */
    default String getDisplayName() {
        return "";
    }

    void showHelp(CommandSender sender);

    @Deprecated
    String toggleBroadcast(boolean enabled);

    @Deprecated
    String reloadConfig();

    @Deprecated
    String addBan(String player, String duration, String reason);

    @Deprecated
    String removeBan(String player);

    @Deprecated
    String addMute(String player, String reason);

    @Deprecated
    String removeMute(String player);

    @Deprecated
    String addBanIp(String ip, String duration, String reason);

    @Deprecated
    String removeBanIp(String ip);

    @Deprecated
    String addWarn(String player, String reason);

    @Deprecated
    String removeWarn(String player);

    String getKickMessage(String reason);

    @Deprecated
    String onKickSuccess(String playerName, String reason);

    String getHistory(String player, List<String> entries);

    String onMuteCommandBlocked();

    String onWarnOffline(String player, String reason);

    String getPendingWarningsNotice(int count);

    String getExpiryReminder(String type, String target, String remaining);

    @Deprecated
    String onEscalatedBan(String player, int offenseCount, String duration);

    String getAltsResult(String player, int count);

    String getNoAlts(String player);

    @Deprecated
    String onReportBan(String player, String duration);

    String getExportResult(int count);

    String getVerifyResult(boolean valid, int count);

    String getSyncStatus(String detail);

    @Deprecated
    String getImmunityDenied(String target);

    String getFreezeNotify(String reason);

    String getFreezeTitle();

    String getFreezeSubtitle(String reason);

    String getFreezeReminder();

    @Deprecated
    String onFreeze(String player, String reason);

    @Deprecated
    String onUnfreeze(String player);

    @Deprecated
    String onVanish(boolean vanished);

    String getRollbackPreview(int matched, String actor, String timeRange);

    String getRollbackResult(int matched, int executed, int skipped);

    String getRollbackNoRecords(String actor);

    @Deprecated
    default String getConsole(String key) {
        return "";
    }

    // ------------------------------------------------------------ 新名字（转发到旧名）
    // 这些方法只返回文案，不会真的执行封禁/冻结；名字里用 format 才不会被误读。

    default String formatBroadcastToggle(boolean enabled) {
        return toggleBroadcast(enabled);
    }

    default String formatReloadSuccessMessage() {
        return reloadConfig();
    }

    default String formatBanAdded(String player, String duration, String reason) {
        return addBan(player, duration, reason);
    }

    default String formatBanRemoved(String player) {
        return removeBan(player);
    }

    default String formatMuteAdded(String player, String reason) {
        return addMute(player, reason);
    }

    default String formatMuteRemoved(String player) {
        return removeMute(player);
    }

    default String formatIpBanAdded(String ip, String duration, String reason) {
        return addBanIp(ip, duration, reason);
    }

    default String formatIpBanRemoved(String ip) {
        return removeBanIp(ip);
    }

    default String formatWarnAdded(String player, String reason) {
        return addWarn(player, reason);
    }

    default String formatWarnRemoved(String player) {
        return removeWarn(player);
    }

    default String formatKickSuccess(String playerName, String reason) {
        return onKickSuccess(playerName, reason);
    }

    default String formatEscalatedBan(String player, int offenseCount, String duration) {
        return onEscalatedBan(player, offenseCount, duration);
    }

    default String formatReportBan(String player, String duration) {
        return onReportBan(player, duration);
    }

    default String formatFreeze(String player, String reason) {
        return onFreeze(player, reason);
    }

    default String formatUnfreeze(String player) {
        return onUnfreeze(player);
    }

    default String formatVanish(boolean vanished) {
        return onVanish(vanished);
    }

    default String formatImmunityDenied(String target) {
        return getImmunityDenied(target);
    }

    default String getConsoleMessage(String key) {
        return getConsole(key);
    }

    /**
     * 封禁提示屏的逐行文案；返回空列表时核心使用内置默认文案。
     *
     * <p>文案写在模型文件的 {@code messages.ban-screen} 列表里，这样每个角色
     * 都能用自己的口吻说话，而不是被核心的中英文硬编码绑死。可用占位符：
     * {@code {player}}、{@code {model}}、{@code {staff}}、{@code {reason}}、
     * {@code {expires}}、{@code {duration}}、{@code {type}}、{@code {appeal}}。
     */
    default List<String> getBanScreenLines(String player, String model, String staff,
                                           String reason, String expires, String duration,
                                           String type, String appeal) {
        return List.of();
    }

    /**
     * 更新提示的前两行：版本对比与发布说明摘要。
     *
     * <p>核心会先尝试模型文件的 {@code messages.update-notice}，模型没写时用这里的通用文案。
     * 第三行的可点击链接由核心拼接，不经过模型。
     *
     * @param features     新功能条目数
     * @param fixes        问题修复条目数
     * @param improvements 优化改进条目数
     * @param others       其他条目数
     */
    default String formatUpdateNotice(String modelLabel, String currentVersion, String latestVersion,
                                      String headline, int features, int fixes,
                                      int improvements, int others) {
        StringBuilder sb = new StringBuilder();
        sb.append("§a").append(modelLabel == null || modelLabel.isBlank() ? "系统" : modelLabel)
                .append(" §7发现新版本：§e").append(currentVersion)
                .append(" §7-> §a").append(latestVersion).append('\n');
        if (headline != null && !headline.isBlank()) {
            sb.append("§7").append(headline);
            String counts = formatUpdateCounts(features, fixes, improvements, others);
            if (!counts.isEmpty()) {
                sb.append("；").append(counts);
            }
        } else {
            String counts = formatUpdateCounts(features, fixes, improvements, others);
            sb.append("§7").append(counts.isEmpty() ? "发布说明见更新页面" : counts);
        }
        return sb.toString();
    }

    /**
     * 踢出提示屏：与封禁提示同一套结构（身份、理由、执行者、空行、结尾）。
     *
     * <p>默认复用 {@code getKickMessage(reason)} 并补齐 {@code {player}} /
     * {@code {model}} / {@code {staff}} 占位符，老模型无需改动也能显示完整信息。
     */
    default String formatKickScreen(String player, String model, String staff, String reason) {
        String text = getKickMessage(reason == null ? "" : reason);
        return text == null ? "" : text
                .replace("{player}", player == null ? "" : player)
                .replace("{model}", model == null ? "" : model)
                .replace("{staff}", staff == null ? "" : staff);
    }

    /** 更新提示第三行的链接文字；模型可覆写自己的说法。 */
    default String getUpdateLinkText() {
        return "§b【点击前往下载】";
    }

    /** 发布说明分类计数文案；全为 0 时返回空串。带总数前缀，例如“本次更新共 5 项：修复 4 个问题，优化 1 项”。 */
    default String formatUpdateCounts(int features, int fixes, int improvements, int others) {
        int total = features + fixes + improvements + others;
        if (total <= 0) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        appendCount(sb, features, "新增 %d 项功能");
        appendCount(sb, fixes, "修复 %d 个问题");
        appendCount(sb, improvements, "优化 %d 项");
        appendCount(sb, others, "其他 %d 项");
        return "本次更新共 " + total + " 项：" + sb;
    }

    private static void appendCount(StringBuilder sb, int count, String template) {
        if (count <= 0) {
            return;
        }
        if (sb.length() > 0) {
            sb.append("，");
        }
        sb.append(String.format(template, count));
    }
}
