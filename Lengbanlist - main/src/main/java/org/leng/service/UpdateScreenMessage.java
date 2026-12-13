package org.leng.service;

import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.ComponentBuilder;
import net.md_5.bungee.api.chat.HoverEvent;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.entity.Player;
import org.leng.Lengbanlist;
import org.leng.integration.GitHubReleaseClient;
import org.leng.models.Model;
import org.leng.util.MessageUtils;

/**
 * 更新提示屏：把 {@link GitHubReleaseClient.ReleaseSummary} 渲染成三行提示。
 *
 * <p>文案完全归模型所有（{@code messages.update-notice} 与
 * {@code messages.update-link-text}），核心只负责准备计数与兜底；
 * 开关在 {@code config.yml} 的 {@code update-check.notify}。
 */
public final class UpdateScreenMessage {

    private UpdateScreenMessage() {
    }

    /**
     * 前两行：交给当前模型渲染，模型缺失或加载失败时退回通用文案。
     */
    public static String noticeLines(Lengbanlist plugin, GitHubReleaseClient.ReleaseSummary summary) {
        String modelLabel = BanScreenMessage.modelLabel();
        try {
            Model model = plugin.getModelManager().getCurrentModel();
            if (model != null) {
                return model.formatUpdateNotice(modelLabel, summary.previousVersion(),
                        summary.version(), summary.headline(), summary.features(), summary.fixes(),
                        summary.improvements(), summary.others());
            }
        } catch (Exception ignored) {
            // 模型文案有问题时不能把更新提示一起拖垮，走下面的兜底
        }
        return fallbackLines(summary, modelLabel);
    }

    private static String fallbackLines(GitHubReleaseClient.ReleaseSummary summary, String modelLabel) {
        String first = "§a" + modelLabel + " §7发现新版本：§e" + summary.previousVersion()
                + " §7-> §a" + summary.version();
        String counts = summary.categoryLine();
        String second = counts.isEmpty()
                ? (summary.headline() == null || summary.headline().isBlank()
                ? "发布说明见更新页面" : summary.headline())
                : (summary.headline() == null || summary.headline().isBlank()
                ? counts : summary.headline() + "；" + counts);
        return first + "\n§7" + second;
    }

    /** 第 3 行的链接文字，由模型提供。 */
    public static String linkText(Lengbanlist plugin) {
        try {
            Model model = plugin.getModelManager().getCurrentModel();
            if (model != null) {
                String text = model.getUpdateLinkText();
                if (text != null && !text.isBlank()) {
                    return text;
                }
            }
        } catch (Exception ignored) {
            // 模型坏了就用默认链接文字
        }
        return "§b【点击前往下载】";
    }

    /**
     * 把三行提示发给玩家：两行文案 + 一行可点击下载链接。
     *
     * <p>必须在玩家所属线程调用；耗时获取由调用方在异步线程完成。
     */
    public static void send(Player player, Lengbanlist plugin, GitHubReleaseClient.ReleaseSummary summary) {
        for (String line : noticeLines(plugin, summary).split("\n")) {
            MessageUtils.sendMessage(player, line);
        }
        TextComponent link = new TextComponent(linkText(plugin));
        String url = summary.pageUrl() == null || summary.pageUrl().isBlank()
                ? summary.downloadUrl() : summary.pageUrl();
        link.setClickEvent(new ClickEvent(ClickEvent.Action.OPEN_URL, url));
        link.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                new ComponentBuilder("§a" + url).create()));
        player.spigot().sendMessage(link);
    }
}
