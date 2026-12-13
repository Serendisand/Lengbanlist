package org.leng.service;

import org.bukkit.command.CommandSender;
import org.leng.util.MessageUtils;

public final class BanResultFeedback {

    private BanResultFeedback() {
    }

    public static void sendFailure(CommandSender sender, BanManager.BanMutationResult result,
                                   String target, boolean ipTarget) {
        String label = ipTarget ? "IP " : "玩家 ";
        switch (result) {
            case NOT_ACTIVE:
                MessageUtils.sendMessage(sender, "§c" + label + target + " 未被封禁或封禁已过期，操作未完成。");
                break;
            case STATE_CHANGED:
                MessageUtils.sendMessage(sender, "§c数据状态已变化，请刷新后重试。");
                break;
            case REJECTED_PRIVATE_OR_RESERVED_IP:
                MessageUtils.sendMessage(sender, "§c操作被安全策略拒绝：不能封禁私有或保留 IP。");
                break;
            case DATABASE_ERROR:
                MessageUtils.sendMessage(sender, "§c数据库故障，操作未完成。");
                break;
            default:
                break;
        }
    }

}
