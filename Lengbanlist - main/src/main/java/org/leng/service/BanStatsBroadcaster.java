package org.leng.service;

import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.ComponentBuilder;
import net.md_5.bungee.api.chat.HoverEvent;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.leng.Lengbanlist;
import org.leng.api.BroadcastService;
import org.leng.util.MessageUtils;
import org.leng.util.ServerScheduler;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 封禁人数广播。
 *
 * <p>文案、间隔与开关都在 {@code broadcast.yml}；本类同时实现
 * {@link BroadcastService}，箱子菜单与 Web 面板通过注册表拿到它，
 * 所以广播不再是"装了扩展才有"的可选功能。
 */
public class BanStatsBroadcaster implements Runnable, BroadcastService {

    public enum BroadcastMode {
        RANDOM, ORDERLY;

        public static BroadcastMode from(String raw) {
            return raw != null && raw.equalsIgnoreCase("orderly") ? ORDERLY : RANDOM;
        }
    }

    private static final String HOVER_TITLE = "§a绳§b之§c于§d法§e！";
    private static final String BUTTON_TEXT = "§f【§b点§c击§d查§e看§f】";
    private static final String BUTTON_HOVER = "§a看看封禁列表§bawa";
    private static final String BUTTON_COMMAND = "/lban list";
    private static final Pattern PLACEHOLDER = Pattern.compile("%([a-z]+)");

    private final Lengbanlist plugin;
    private final AtomicInteger orderlyCursor = new AtomicInteger();
    private volatile boolean warnedNoTemplate;
    private volatile boolean warnedUnknownMode;
    private volatile boolean warnedBadDateFormat;
    private volatile boolean warnedBadTimeFormat;
    private volatile boolean warnedBadSound;

    public BanStatsBroadcaster(Lengbanlist plugin) {
        this.plugin = plugin;
    }

    @Override
    public void run() {
        if (!plugin.isEnabled() || !plugin.isFeatureAvailable("broadcast")) {
            return;
        }
        if (Bukkit.getOnlinePlayers().isEmpty()) {
            return;
        }
        try {
            broadcastOnce(null);
        } catch (Exception e) {
            plugin.getLogger().warning("广播任务执行出错: " + e.getMessage());
        }
    }

    @Override
    public boolean broadcastNow(CommandSender sender) {
        return broadcastOnce(sender);
    }

    @Override
    public boolean isEnabled() {
        return plugin.isAutoBroadcastEnabled();
    }

    @Override
    public void setEnabled(boolean enabled) {
        plugin.setAutoBroadcastEnabled(enabled);
    }

    private boolean broadcastOnce(CommandSender sender) {
        if (!plugin.isFeatureAvailable("broadcast")) {
            if (sender != null) {
                plugin.sendFeatureDisabledMessage(sender);
            }
            return false;
        }
        if (Bukkit.getOnlinePlayers().isEmpty()) {
            if (sender != null) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§e当前没有在线玩家，广播已跳过。");
            }
            return false;
        }

        String template = chooseMessageTemplate();
        if (template == null || template.isEmpty()) {
            if (!warnedNoTemplate) {
                warnedNoTemplate = true;
                plugin.getLogger().warning("广播消息为空：请在 broadcast.yml 配置 messages 或 default-message，定时广播已跳过。");
            }
            if (sender != null) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c广播消息未配置，请在 broadcast.yml 中设置 default-message。");
            }
            return false;
        }
        warnedNoTemplate = false;

        final String rendered = renderMessage(template);
        for (Player player : Bukkit.getOnlinePlayers()) {
            ServerScheduler.runTask(plugin, player, () -> sendToPlayer(player, rendered));
        }
        if (sender != null) {
            MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§a已广播当前封禁人数。");
        }
        return true;
    }

    private String chooseMessageTemplate() {
        FileConfiguration config = plugin.getBroadcastConfig();
        if (config == null) {
            return null;
        }
        List<String> messages = config.getStringList("messages");
        String defaultMessage = config.getString("default-message");
        String rawMode = config.getString("mode", "random");
        BroadcastMode mode = BroadcastMode.from(rawMode);
        if (mode == BroadcastMode.RANDOM && rawMode != null
                && !rawMode.equalsIgnoreCase("random") && !warnedUnknownMode) {
            warnedUnknownMode = true;
            plugin.getLogger().warning("broadcast.yml 的 mode 只支持 random / orderly，已按 random 处理。");
        }
        if (mode == BroadcastMode.ORDERLY) {
            warnedUnknownMode = false;
        }
        return chooseMessageTemplate(messages, defaultMessage, mode, orderlyCursor,
                () -> ThreadLocalRandom.current().nextInt(Math.max(1, messages.size())));
    }

    static String chooseMessageTemplate(List<String> messages, String defaultMessage, BroadcastMode mode,
                                        AtomicInteger cursor, IntSupplier randomIndex) {
        if (messages == null || messages.isEmpty()) {
            return defaultMessage;
        }
        if (mode == BroadcastMode.ORDERLY) {
            int index = Math.floorMod(cursor.getAndIncrement(), messages.size());
            return messages.get(index);
        }
        return messages.get(Math.floorMod(randomIndex.getAsInt(), messages.size()));
    }

    private String renderMessage(String template) {
        FileConfiguration config = plugin.getBroadcastConfig();
        int banCount = plugin.getBanManager().countActiveBans();
        int banIpCount = plugin.getBanManager().countActiveIpBans();
        int online = Bukkit.getOnlinePlayers().size();
        int max = Bukkit.getMaxPlayers();
        String serverName = plugin.getServerName();

        Map<String, String> values = new LinkedHashMap<>();
        values.put("s", String.valueOf(banCount));
        values.put("i", String.valueOf(banIpCount));
        values.put("t", String.valueOf(banCount + banIpCount));
        values.put("online", String.valueOf(online));
        values.put("max", String.valueOf(max));
        values.put("server", serverName.isEmpty() ? "本服" : serverName);
        values.put("date", formatCurrentDateTime(config, "date-format", "yyyy-MM-dd", true));
        values.put("time", formatCurrentDateTime(config, "time-format", "HH:mm", false));
        return replacePlaceholders(template, values);
    }

    /**
     * 替换 {@code %xxx} 形式的占位符。
     *
     * <p>按完整记号匹配，而不是逐个 {@link String#replace(CharSequence, CharSequence)}：
     * 后者会把 {@code %server} 里的 {@code %s} 先替换掉，新增占位符时极易踩雷。
     */
    static String replacePlaceholders(String template, Map<String, String> values) {
        if (template == null || template.isEmpty()) {
            return "";
        }
        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuffer result = new StringBuffer();
        while (matcher.find()) {
            String replacement = values.get(matcher.group(1));
            matcher.appendReplacement(result,
                    Matcher.quoteReplacement(replacement == null ? matcher.group() : replacement));
        }
        matcher.appendTail(result);
        return result.toString();
    }

    private String formatCurrentDateTime(FileConfiguration config, String key, String fallback, boolean date) {
        String pattern = config == null ? fallback : config.getString(key, fallback);
        if (pattern == null || pattern.isEmpty()) {
            pattern = fallback;
        }
        try {
            return LocalDateTime.now().format(DateTimeFormatter.ofPattern(pattern));
        } catch (IllegalArgumentException e) {
            if (date && !warnedBadDateFormat) {
                warnedBadDateFormat = true;
                plugin.getLogger().warning("broadcast.yml 的 " + key + " 不是合法的日期格式，已使用 " + fallback);
            } else if (!date && !warnedBadTimeFormat) {
                warnedBadTimeFormat = true;
                plugin.getLogger().warning("broadcast.yml 的 " + key + " 不是合法的时间格式，已使用 " + fallback);
            }
            return LocalDateTime.now().format(DateTimeFormatter.ofPattern(fallback));
        }
    }

    private void sendToPlayer(Player player, String message) {
        FileConfiguration config = plugin.getBroadcastConfig();
        TextComponent mainMessage = new TextComponent(translateColorCodes(plugin.getMessagePrefix() + " " + message));
        attachHoverText(mainMessage, config == null ? HOVER_TITLE : config.getString("hover-title", HOVER_TITLE));

        String buttonText = config == null ? BUTTON_TEXT : config.getString("button.text", BUTTON_TEXT);
        String buttonHover = config == null ? BUTTON_HOVER : config.getString("button.hover", BUTTON_HOVER);
        String buttonCommand = config == null ? BUTTON_COMMAND : config.getString("button.command", BUTTON_COMMAND);

        if (buttonText != null && !buttonText.isBlank() && buttonCommand != null && !buttonCommand.isBlank()) {
            TextComponent clickable = new TextComponent(translateColorCodes(buttonText));
            clickable.setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, buttonCommand));
            attachHoverText(clickable, buttonHover);
            player.spigot().sendMessage(mainMessage, clickable);
        } else {
            player.spigot().sendMessage(mainMessage);
        }

        playBroadcastSound(player, config == null ? "" : config.getString("sound", ""));
    }

    private void attachHoverText(TextComponent component, String hoverText) {
        if (hoverText != null && !hoverText.isBlank()) {
            component.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                    new ComponentBuilder(translateColorCodes(hoverText)).create()));
        }
    }

    private String translateColorCodes(String text) {
        return ChatColor.translateAlternateColorCodes('&', text == null ? "" : text);
    }

    private void playBroadcastSound(Player player, String sound) {
        if (sound == null || sound.isBlank()) {
            return;
        }
        try {
            player.playSound(player.getLocation(), sound, 1.0f, 1.0f);
        } catch (Exception e) {
            if (!warnedBadSound) {
                warnedBadSound = true;
                plugin.getLogger().warning("broadcast.yml 的 sound 无法播放: " + sound + "（" + e.getMessage() + "）");
            }
        }
    }
}
