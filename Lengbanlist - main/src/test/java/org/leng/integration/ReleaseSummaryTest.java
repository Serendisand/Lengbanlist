package org.leng.integration;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReleaseSummaryTest {

    @Test
    void countsBulletsBySectionHeading() {
        String body = """
                ## What's Changed
                * fix: 修复玩家退出时任务未取消 by @a in #1
                * feat: 新增封禁提示屏 by @b in #2
                * docs: 更新文档 by @c in #3

                ## Bug Fixes
                - 修复 IP 匹配误判
                - 修复并发写缓存

                ## Features
                - 新增 update-screen.yml
                - 优化调度器
                """;
        int[] counts = GitHubReleaseClient.countReleaseItems(body);
        // What's Changed 是泛标题，条目逐条分类：fix 归修复、feat 归新功能、docs 归其他；
        // 后面 Bug Fixes 2 条按标题归修复，Features 段里的“优化调度器”按关键词归优化。
        assertEquals(2, counts[0]);
        assertEquals(3, counts[1]);
        assertEquals(1, counts[2]);
        assertEquals(1, counts[3]);
    }

    @Test
    void headingsWithoutBulletsCountZero() {
        String body = "## Bug Fixes\n\n一些说明文字不算条目。\n\n## Features\n\n也是说明。";
        int[] counts = GitHubReleaseClient.countReleaseItems(body);
        assertEquals(0, counts[0]);
        assertEquals(0, counts[1]);
        assertEquals(0, counts[2]);
        assertEquals(0, counts[3]);
    }

    @Test
    void unicodeBulletsFromReleaseBodyAreCounted() {
        String body = """
                ## 📝 更新日志

                ### 🔧 问题修复
                • fix: 同步子模块 parent 版本至 2.2.3
                • fix: 补充测试作用域 guava 依赖
                • fix: 排除 spigot-api 传递的 guava 依赖
                • fix: 为 Maven 步骤增加限流重试


                ### ⚡ 优化改进
                • refactor: 核心统一改用新 API 名称
                """;
        int[] counts = GitHubReleaseClient.countReleaseItems(body);
        assertEquals(0, counts[0]);
        assertEquals(4, counts[1]);
        assertEquals(1, counts[2]);
        assertEquals(0, counts[3]);
    }

    @Test
    void nullBodyIsZero() {
        int[] counts = GitHubReleaseClient.countReleaseItems(null);
        assertEquals(0, counts[0]);
        assertEquals(0, counts[1]);
        assertEquals(0, counts[2]);
        assertEquals(0, counts[3]);
    }

    @Test
    void conventionalCommitPrefixesAreClassified() {
        String body = """
                * feat: 新增封禁提示屏 by @a in #1
                * fix: 修复玩家退出时任务未取消 by @b in #2
                * refactor: 拆分配置加载逻辑 by @c in #3
                * docs: 更新文档 by @d in #4
                * chore: 升级依赖 by @e in #5
                """;
        int[] counts = GitHubReleaseClient.countReleaseItems(body);
        assertEquals(1, counts[0]);
        assertEquals(1, counts[1]);
        assertEquals(1, counts[2]);
        assertEquals(2, counts[3]);
    }

    @Test
    void keywordMatchingAvoidsSubstringFalsePositives() {
        assertEquals(3, GitHubReleaseClient.classify("address book support"));
        assertEquals(1, GitHubReleaseClient.classify("fixed crash"));
        assertEquals(0, GitHubReleaseClient.classify("feature: add things"));
    }

    @Test
    void headlineSkipsMarkdownNoise() {
        assertEquals("修好了", GitHubReleaseClient.headlineOf("修好了", "body"));
        assertEquals("修好了 bug", GitHubReleaseClient.headlineOf(null, "# 标题\n\n修好了 **bug**\n"));
        assertTrue(GitHubReleaseClient.headlineOf(null, "").isEmpty());
    }
}
