package org.leng.listener;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.leng.Lengbanlist;
import org.leng.object.MuteEntry;
import org.leng.util.CommandTextUtils;
import org.leng.util.MessageUtils;
import org.leng.util.ServerScheduler;
import org.leng.util.TimeFormats;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ChatListener implements Listener {
    private static final long PENDING_CHAT_TTL_MS = 5 * 60 * 1000L;
    private static final int PENDING_CHAT_LIMIT = 256;

    private final Lengbanlist plugin;
    private final Map<String, Integer> badWordCount = new ConcurrentHashMap<>();
    private final Map<String, PendingChat> pendingChats = new ConcurrentHashMap<>();
    private final AtomicLong pendingChatSequence = new AtomicLong();

    private record PendingChat(String id, String message, long at) {}

    private record FilterConfig(Pattern badWordPattern, int muteThreshold) {}

    private volatile FilterConfig filterConfig;

    public ChatListener(Lengbanlist plugin) {
        this.plugin = plugin;
    }

    public void invalidateFilterCache() {
        filterConfig = null;
    }

    private FilterConfig filterConfig() {
        FilterConfig cached = filterConfig;
        if (cached == null) {
            // 把所有违禁词合成一条正则：每条聊天只跑一次匹配，
            // 而不是逐词 contains/replace（词多时是 O(词数 × 消息长度)）。
            StringBuilder alternation = new StringBuilder();
            for (String badWord : plugin.getChatConfig().getStringList("bad-words")) {
                if (badWord == null || badWord.isEmpty()) {
                    continue;
                }
                if (alternation.length() > 0) {
                    alternation.append('|');
                }
                alternation.append(Pattern.quote(badWord));
            }
            cached = new FilterConfig(
                    alternation.length() == 0 ? null : Pattern.compile(alternation.toString()),
                    Math.max(1, plugin.getChatConfig().getInt("mute-threshold", 3)));
            filterConfig = cached;
        }
        return cached;
    }

    @EventHandler
    public void onPlayerChat(AsyncPlayerChatEvent event) {
        Player player = event.getPlayer();

        if (player.hasMetadata("lengbanlist-action")) {
            event.setCancelled(true);
            String wizardMessage = event.getMessage();
            ServerScheduler.runTask(plugin, player, () -> plugin.getChatWizardManager().handleChatInput(player, wizardMessage));
            return;
        }

        String message = event.getMessage();

        if (plugin.isFeatureAvailable("mute") && plugin.getMuteManager().isPlayerMuted(player)) {
            event.setCancelled(true);
            MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c你不准说话喵！");
            return;
        }

        if (!plugin.isFeatureSwitchOn("chat-filter")) {
            return;
        }

        FilterConfig filter = filterConfig();
        Pattern badWordPattern = filter.badWordPattern();
        int muteThreshold = filter.muteThreshold();

        boolean containsBadWord = false;
        if (badWordPattern != null) {
            Matcher matcher = badWordPattern.matcher(message);
            StringBuilder replaced = null;
            while (matcher.find()) {
                containsBadWord = true;
                if (replaced == null) {
                    replaced = new StringBuilder(message.length());
                }
                matcher.appendReplacement(replaced,
                        Matcher.quoteReplacement("喵".repeat(matcher.group().length())));
            }
            if (replaced != null) {
                matcher.appendTail(replaced);
                message = replaced.toString();
            }
        }

        if (containsBadWord) {
            int violations = badWordCount.merge(player.getName(), 1, Integer::sum);
            final boolean triggerMute = violations >= muteThreshold;
            final long muteDurationMillis;
            final String muteReason;
            if (triggerMute) {
                // 不重置次数：第 1 次触发 1 小时，之后逐级加长到 7 天
                int triggerCount = violations - muteThreshold + 1;
                muteDurationMillis = muteDurationForTrigger(triggerCount);
                muteReason = "多次使用违禁词（第 " + triggerCount + " 次触发）";
            } else {
                muteDurationMillis = 0L;
                muteReason = null;
            }

            MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c警告：你的消息中包含违禁词，已被替换为「喵」。");
            // 禁言写入、警告写入和自动封禁检查都要在主线程做；聊天事件本身是异步的。
            ServerScheduler.runTask(plugin, player, () -> {
                if (triggerMute) {
                    long muteEnd = TimeFormats.calculateEndTime(muteDurationMillis);
                    Long existingEnd = plugin.getMuteManager().getActiveMuteEndTime(player.getName());
                    // 自动禁言只能加长，不能把管理员已经设置的更长禁言（含永久）缩短。
                    if (existingEnd == null
                            || (existingEnd != Long.MAX_VALUE && muteEnd > existingEnd)) {
                        plugin.getMuteManager().mutePlayer(new MuteEntry(player.getName(), "System",
                                muteEnd, muteReason));
                        MessageUtils.sendMessage(player, plugin.getMessagePrefix() + "§c你因多次使用违禁词被自动禁言 "
                                + TimeFormats.formatDuration(muteDurationMillis) + "！");
                    }
                }
                plugin.getWarnManager().warnPlayer(player.getName(), "System", "使用违禁词");
            });
        }

        if (!containsBadWord && hasRepeatedMeow(message)) {
            String pendingId = rememberPendingChat(player.getName(), message);
            ServerScheduler.runTask(plugin, () -> {
                for (Player admin : Bukkit.getOnlinePlayers()) {
                    if (admin.isOp()) {
                        MessageUtils.sendMessage(admin,
                                CommandTextUtils.createCommandButton("【正常】", "/allowmsg " + player.getName() + " " + pendingId),
                                CommandTextUtils.createCommandButton("【违规】", "/warnmsg " + player.getName() + " " + pendingId)
                        );
                    }
                }
            });
            event.setCancelled(true);
            return;
        }

        event.setMessage(message);
    }

    /** 第 N 次触发自动禁言的时长：1 小时 → 12 小时 → 1 天 → 7 天。 */
    static long muteDurationForTrigger(int triggerCount) {
        switch (triggerCount) {
            case 1: return TimeFormats.hoursToMillis(1);
            case 2: return TimeFormats.hoursToMillis(12);
            case 3: return TimeFormats.daysToMillis(1);
            default: return TimeFormats.daysToMillis(7);
        }
    }

    /** 等价于原来的 {@code .*喵.*喵.*}：同一行内出现至少两次“喵”，不用启动正则引擎。 */
    private static boolean hasRepeatedMeow(String message) {
        boolean seen = false;
        for (int i = 0, len = message.length(); i < len; i++) {
            char c = message.charAt(i);
            if (c == '\n' || c == '\r' || c == 0x85 || c == 0x2028 || c == 0x2029) {
                seen = false;
                continue;
            }
            if (c == '喵') {
                if (seen) {
                    return true;
                }
                seen = true;
            }
        }
        return false;
    }

    /**
     * 暂存被拦截的聊天消息，等管理员点【正常】时原样放行。
     *
     * @return 这条待放行消息的 id；管理员按钮会带上它，避免多条消息互相覆盖
     */
    public String rememberPendingChat(String playerName, String message) {
        if (playerName == null || message == null || message.isBlank()) {
            return null;
        }
        long now = System.currentTimeMillis();
        if (pendingChats.size() >= PENDING_CHAT_LIMIT) {
            pendingChats.entrySet().removeIf(entry -> now - entry.getValue().at() > PENDING_CHAT_TTL_MS);
            if (pendingChats.size() >= PENDING_CHAT_LIMIT) {
                pendingChats.clear();
            }
        }
        String id = Long.toString(pendingChatSequence.incrementAndGet(), 36);
        pendingChats.put(pendingKey(playerName, id), new PendingChat(id, message, now));
        return id;
    }

    /**
     * 按 id 取走并清除待放行消息。
     *
     * @return 消息正文；id 为空时退化为取该玩家最早的一条待放行消息；
     *         不存在或超过 5 分钟返回 {@code null}
     */
    public String takePendingChat(String playerName, String id) {
        if (playerName == null) {
            return null;
        }
        if (id == null || id.isEmpty()) {
            return takePendingChat(playerName);
        }
        PendingChat pending = pendingChats.remove(pendingKey(playerName, id));
        if (pending == null || System.currentTimeMillis() - pending.at() > PENDING_CHAT_TTL_MS) {
            return null;
        }
        return pending.message();
    }

    /**
     * 取走该玩家最早的一条待放行消息（兼容不带 id 的旧按钮）。
     */
    public String takePendingChat(String playerName) {
        if (playerName == null) {
            return null;
        }
        String prefix = playerName.toLowerCase(Locale.ROOT) + "\u0000";
        PendingChat oldest = null;
        for (Map.Entry<String, PendingChat> entry : pendingChats.entrySet()) {
            if (!entry.getKey().startsWith(prefix)) {
                continue;
            }
            PendingChat candidate = entry.getValue();
            if (oldest == null || candidate.at() < oldest.at()) {
                oldest = candidate;
            }
        }
        if (oldest == null) {
            return null;
        }
        return takePendingChat(playerName, oldest.id());
    }

    private static String pendingKey(String playerName, String id) {
        return playerName.toLowerCase(Locale.ROOT) + "\u0000" + id;
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        badWordCount.remove(event.getPlayer().getName());
        String prefix = event.getPlayer().getName().toLowerCase(Locale.ROOT) + "\u0000";
        pendingChats.keySet().removeIf(key -> key.startsWith(prefix));
    }
}
