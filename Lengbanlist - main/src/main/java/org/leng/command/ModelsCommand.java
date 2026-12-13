package org.leng.command;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.leng.Lengbanlist;
import org.leng.integration.ModelMarketClient;
import org.leng.integration.ModelManager;
import org.leng.util.MessageUtils;
import org.leng.util.ServerScheduler;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.Locale;

public class ModelsCommand implements CommandExecutor, TabCompleter {

    private final Lengbanlist plugin;
    private final ModelMarketClient cloud;

    public ModelsCommand(Lengbanlist plugin) {
        this.plugin = plugin;
        this.cloud = plugin.getModelMarketClient();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length < 1) {
            sendHelp(sender);
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "refresh":
                cmdRefresh(sender);
                break;
            case "list":
                cmdList(sender);
                break;
            case "install":
                cmdInstall(sender, args);
                break;
            case "pin":
                cmdPin(sender, args, true);
                break;
            case "unpin":
                cmdPin(sender, args, false);
                break;
            case "featured":
                cmdFeatured(sender);
                break;
            case "stats":
                cmdStats(sender);
                break;
            default:
                sendHelp(sender);
                break;
        }
        return true;
    }

    private <T> void runOffThread(CommandSender sender, Supplier<T> task, Consumer<T> onDone) {
        CompletableFuture.supplyAsync(task)
                // 回调里会重载模型列表，必须落在全局调度器；消息由 MessageUtils 切回玩家线程。
                .thenAccept(result -> ServerScheduler.runTask(plugin, () -> onDone.accept(result)))
                .exceptionally(throwable -> {
                    org.leng.util.ErrorReporter.record(plugin, "[models] 异步任务执行失败", throwable);
                    ServerScheduler.runTask(plugin, () ->
                            MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c内部错误，请查看控制台日志"));
                    return null;
                });
    }

    private boolean requireCloudEnabled(CommandSender sender) {
        if (cloud.isEnabled()) {
            return true;
        }
        MessageUtils.sendMessage(sender, plugin.getMessagePrefix()
                + "§c云端模型市场已在 config.yml 里关闭（models-cloud.enabled）");
        return false;
    }

    private void cmdRefresh(CommandSender sender) {
        if (!requireCloudEnabled(sender)) {
            return;
        }
        MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§e正在从云端拉取模型索引喵…");
        runOffThread(sender, cloud::fetchIndex, result -> {
            if (result.isPresent()) {
                ModelMarketClient.ModelIndex idx = result.get();
                long ready = idx.models().stream().filter(m -> !"0.0.0".equals(m.version())).count();
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§a索引已更新：共 " + idx.models().size() + " 个云端模型" + (idx.updated() == null ? "" : "（更新于 " + idx.updated() + "）"));
                if (ready > 0) {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§7已上架 " + ready + " 个，输入 §f/lban models list §7查看，§f/lban models install <ID> §7按需下载");
                } else {
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§7暂无可下载的模型（均在迁移中）");
                }
            } else {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c云端索引拉取失败，请检查网络或稍后重试。");
            }
        });
    }

    private void cmdList(CommandSender sender) {
        if (!requireCloudEnabled(sender)) {
            return;
        }
        MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§e正在读取模型列表喵…");
        runOffThread(sender, cloud::getIndex, result -> {
            if (result.isEmpty()) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c云端索引不可用，请先执行 §f/lban models refresh");
                return;
            }
            MessageUtils.sendMessage(sender, "§7--§b Lengbanlist 模型列表 §7--");
            for (ModelMarketClient.ModelInfo info : result.get().models()) {
                boolean placeholder = "0.0.0".equals(info.version());
                String localMark;
                if (placeholder) {
                    localMark = "§7[未上架]";
                } else {
                    localMark = cloud.isInstalled(info.id()) ? "§a[已安装]" : "§7[未安装]";
                }
                String pinMark = cloud.isPinned(info.id()) ? "§e[已锁定]" : "";
                String featuredMark = isFeatured(result.get(), info) ? " §6★本月精选" : "";
                MessageUtils.sendMessage(sender, localMark + pinMark + " §f" + info.name()
                        + " §7(" + info.id() + " v" + info.version() + ")" + featuredMark);
            }
        });
    }

    private void cmdInstall(CommandSender sender, String[] args) {
        if (!requireCloudEnabled(sender)) {
            return;
        }
        if (args.length < 2) {
            MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c用法喵: /lban models install <模型ID|all>");
            return;
        }
        String id = args[1].toLowerCase(Locale.ROOT);
        if (id.equals("all")) {
            cmdInstallAll(sender);
            return;
        }
        MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§e正在下载模型 " + id + " 喵…");
        runOffThread(sender, () -> cloud.installModel(id), result -> {
            switch (result) {
                case INSTALLED:
                    ModelManager.getInstance().reloadModel();
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§a模型 " + id + " 安装成功！输入 §f/lban model " + id + " §a即可使用");
                    break;
                case ALREADY_INSTALLED:
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§e模型 " + id + " 已是最新版本");
                    break;
                case PINNED_SKIPPED:
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§e模型 " + id + " 已锁定，不会覆盖本地版本。如需更新先 §f/lban models unpin " + id);
                    break;
                case NOT_FOUND:
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c云端没有找到模型 " + id + "（或尚未上架），试试 §f/lban models list");
                    break;
                default:
                    MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c模型 " + id + " 下载失败，请稍后重试");
                    break;
            }
        });
    }

    private void cmdInstallAll(CommandSender sender) {
        MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§e正在按需下载全部已上架模型（已 pin/已最新会跳过）喵…");
        runOffThread(sender, cloud::syncAll, installed -> {
            if (installed > 0) {
                ModelManager.getInstance().reloadModel();
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§a已安装 " + installed + " 个模型，输入 §f/lban model <名称> §a切换使用");
            } else {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§7没有需要下载的模型（均已是最新或被锁定）");
            }
        });
    }

    private void cmdPin(CommandSender sender, String[] args, boolean pin) {
        if (!requireCloudEnabled(sender)) {
            return;
        }
        if (args.length < 2) {
            MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c用法喵: /lban models " + (pin ? "pin" : "unpin") + " <模型ID>");
            return;
        }
        String id = args[1].toLowerCase(Locale.ROOT);
        if (pin) {

            if (!cloud.isInstalled(id)) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§e模型 " + id + " 尚未下载，正在下载后锁定喵…");
                runOffThread(sender, () -> cloud.installModel(id), result -> {
                    if (result == ModelMarketClient.InstallResult.INSTALLED) {
                        ModelManager.getInstance().reloadModel();
                        finishPin(sender, id);
                    } else if (result == ModelMarketClient.InstallResult.NOT_FOUND) {
                        MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c云端没有找到模型 " + id + "（或尚未上架）");
                    } else if (result == ModelMarketClient.InstallResult.FAILED) {
                        MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c模型 " + id + " 下载失败，无法锁定");
                    } else {

                        finishPin(sender, id);
                    }
                });
            } else {
                finishPin(sender, id);
            }
        } else {
            if (cloud.unpin(id)) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§a模型 " + id + " 已解除锁定，将跟随云端更新");
            } else {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c解除锁定失败，请查看控制台日志");
            }
        }
    }

    private void finishPin(CommandSender sender, String id) {
        if (cloud.pin(id)) {
            MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§a模型 " + id + " 已下载到本地并锁定，云端更新不会覆盖");
        } else {
            MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§c锁定失败，请查看控制台日志");
        }
    }

    private void cmdFeatured(CommandSender sender) {
        if (!requireCloudEnabled(sender)) {
            return;
        }
        runOffThread(sender, cloud::currentFeatured, featured -> {
            if (featured.isEmpty()) {
                MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§7本月没有精选模型");
                return;
            }
            ModelMarketClient.FeaturedModel f = featured.get();
            MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§6★ " + f.title());
            if (f.description() != null && !f.description().isEmpty()) {
                MessageUtils.sendMessage(sender, "§7" + f.description());
            }
            if (cloud.isInstalled(f.modelId())) {
                MessageUtils.sendMessage(sender, "§a该模型已安装，输入 §f/lban model " + f.modelId() + " §a切换");
            } else {
                MessageUtils.sendMessage(sender, "§e未安装，输入 §f/lban models install " + f.modelId() + " §e安装");
            }
        });
    }

    private void cmdStats(CommandSender sender) {
        List<String[]> stats = cloud.downloadStats();
        if (stats.isEmpty()) {
            MessageUtils.sendMessage(sender, plugin.getMessagePrefix() + "§7本服还没有安装过云端模型（使用 /lban models install 或 pin 后会产生统计）");
            return;
        }
        MessageUtils.sendMessage(sender, "§7--§b 本服模型安装统计 §7--");
        int rank = 1;
        for (String[] s : stats) {
            MessageUtils.sendMessage(sender, "§f#" + rank + " §e" + s[0] + " §7安装 " + s[1] + " 次");
            rank++;
        }
        MessageUtils.sendMessage(sender, "§7（统计存于本服 models/.cache/stats.json,自动上报开启时同步参与月度精选评选）");
    }

    private boolean isFeatured(ModelMarketClient.ModelIndex idx, ModelMarketClient.ModelInfo info) {
        ModelMarketClient.FeaturedModel featured = idx.featured();
        return featured != null && featured.modelId() != null && featured.modelId().equalsIgnoreCase(info.id());
    }

    private void sendHelp(CommandSender sender) {
        MessageUtils.sendMessage(sender, "§7--§b Lengbanlist 模型管理 §7--");
        MessageUtils.sendMessage(sender, "§6/lban models refresh §7- §3拉取云端模型索引");
        MessageUtils.sendMessage(sender, "§6/lban models list §7- §3列出本地 + 云端模型");
        MessageUtils.sendMessage(sender, "§6/lban models install <ID|all> §7- §3下载安装指定/全部模型");
        MessageUtils.sendMessage(sender, "§6/lban models pin <ID> §7- §3下载到本地并锁定（不随云端更新）");
        MessageUtils.sendMessage(sender, "§6/lban models unpin <ID> §7- §3解除锁定");
        MessageUtils.sendMessage(sender, "§6/lban models featured §7- §3查看本月精选");
        MessageUtils.sendMessage(sender, "§6/lban models stats §7- §3查看本服模型安装统计");
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> completions = new ArrayList<>();
        if (args.length <= 1) {
            String prefix = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
            for (String sub : new String[]{"refresh", "list", "install", "pin", "unpin", "featured", "stats"}) {
                if (sub.startsWith(prefix)) completions.add(sub);
            }
        } else if (args.length == 2) {
            String sub = args[0].toLowerCase(Locale.ROOT);
            String prefix = args[1].toLowerCase(Locale.ROOT);
            if (sub.equals("pin") || sub.equals("unpin") || sub.equals("install")) {

                if ("all".startsWith(prefix)) {
                    completions.add("all");
                }

                Optional<ModelMarketClient.ModelIndex> idx = cloud.getCachedIndex();
                if (idx.isPresent()) {
                    for (ModelMarketClient.ModelInfo info : idx.get().models()) {

                        boolean up = !"0.0.0".equals(info.version());
                        if (sub.equals("unpin")) {
                            if (cloud.isInstalled(info.id()) && info.id().startsWith(prefix)) {
                                completions.add(info.id());
                            }
                        } else if (up && info.id().toLowerCase(Locale.ROOT).startsWith(prefix)) {
                            completions.add(info.id());
                        }
                    }
                }
            }
        }
        return completions;
    }
}
