package org.leng.service;

import org.leng.Lengbanlist;
import org.leng.integration.ModelManager;
import org.leng.models.Model;
import org.leng.util.TimeFormats;

import java.util.ArrayList;
import java.util.List;

/**
 * 封禁提示屏：把模型文件里的 {@code messages.ban-screen} 渲染成玩家看到的踢出文本。
 *
 * <p>文案归模型所有（角色口吻由模型作者决定），核心只负责准备占位符与兜底。
 * 配置里只剩 {@code enabled} / {@code language} / {@code fallback-label} 这类外壳开关，
 * 不再放中英文两套硬编码行。
 */
public final class BanScreenMessage {

    private static final List<String> FALLBACK_ZH = List.of(
            "§c{player} 已被 §e{model} §c封禁！",
            "§7封禁理由：§f{reason}",
            "§7封禁解除时间：§f{expires}",
            "§7此封禁由：§f{staff} §7裁定",
            "",
            "§e请好好反思自己的行为"
    );

    private static final List<String> FALLBACK_EN = List.of(
            "§c{player} has been banned by §e{model}§c!",
            "§7Reason: §f{reason}",
            "§7Unban time: §f{expires}",
            "§7Decided by: §f{staff}",
            "",
            "§ePlease reflect on your behavior"
    );

    private BanScreenMessage() {
    }

    public static String build(Lengbanlist plugin, String player, String staff, String reason,
                               long expiresAt, String type, String appealUrl) {
        boolean english = TimeFormats.isEnglishLocale();
        if (plugin != null && !plugin.isBanScreenEnabled()) {
            return "§c" + player + " §7- §f" + reason;
        }

        String model = modelLabel();
        String expires = expiresAt == Long.MAX_VALUE
                ? (english ? "never (permanent)" : "永久")
                : TimeFormats.formatTimestamp(expiresAt);
        String duration = expiresAt == Long.MAX_VALUE
                ? (english ? "permanent" : "永久")
                : TimeFormats.formatDurationBetween(System.currentTimeMillis(), expiresAt, english);

        List<String> lines = modelLines(player, model, staff, reason, expires, duration, type, appealUrl);
        boolean fromModel = !lines.isEmpty();
        if (!fromModel) {
            lines = english ? FALLBACK_EN : FALLBACK_ZH;
        }

        List<String> rendered = new ArrayList<>(lines.size());
        for (String line : lines) {
            rendered.add(render(line, player, model, staff, reason, expires, duration, type, appealUrl));
        }
        String message = String.join("\n", rendered);
        // 模型自己决定申诉链接放哪；内置兜底文案没有这一行，才由核心补上
        if (!fromModel && appealUrl != null && !appealUrl.isBlank()) {
            message += (message.isEmpty() ? "" : "\n") + "§f申诉地址: §b" + appealUrl;
        }
        return message;
    }

    private static List<String> modelLines(String player, String model, String staff,
                                           String reason, String expires, String duration,
                                           String type, String appeal) {
        try {
            Model current = ModelManager.getCurrentModel();
            if (current == null) {
                return List.of();
            }
            List<String> lines = current.getBanScreenLines(player, model, staff, reason,
                    expires, duration, type, appeal);
            return lines == null ? List.of() : lines;
        } catch (Exception e) {
            // 模型文案坏了也不能让玩家留在服务器里，交给内置兜底
            return List.of();
        }
    }

    private static String render(String line, String player, String model, String staff,
                                 String reason, String expires, String duration, String type, String appeal) {
        String text = line == null ? "" : line;
        return text.replace("{player}", safe(player))
                .replace("{model}", model)
                .replace("{staff}", safe(staff))
                .replace("{reason}", safe(reason))
                .replace("{expires}", expires)
                .replace("{duration}", duration)
                .replace("{type}", safe(type))
                .replace("{appeal}", safe(appeal));
    }

    /**
     * 首行展示名：模型自己声明了 {@code display-name} 就用它；
     * 没声明时按语言回落到“胡桃 / Hutao”，Default 与未知模型显示“系统”。
     */
    public static String modelLabel() {
        String modelName = currentModelName();
        if (isDefaultModel(modelName)) {
            return "系统";
        }
        String declared = currentModelDisplayName();
        return declared.isBlank() ? (TimeFormats.isEnglishLocale() ? "Hutao" : "胡桃") : declared;
    }

    private static boolean isDefaultModel(String modelName) {
        return modelName == null || modelName.isBlank() || modelName.equalsIgnoreCase("default")
                || "未知模型".equals(modelName);
    }

    private static String currentModelDisplayName() {
        try {
            Model model = ModelManager.getCurrentModel();
            if (model == null) {
                return "";
            }
            String display = model.getDisplayName();
            return display == null ? "" : display.trim();
        } catch (Exception e) {
            return "";
        }
    }

    private static String currentModelName() {
        try {
            return ModelManager.getCurrentModelName();
        } catch (Exception e) {
            return null;
        }
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }
}
