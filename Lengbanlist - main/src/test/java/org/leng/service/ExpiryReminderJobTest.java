package org.leng.service;

import org.bukkit.configuration.file.FileConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.leng.Lengbanlist;
import org.leng.integration.ModelManager;
import org.leng.models.Model;
import org.leng.object.BanEntry;
import org.leng.storage.DatabaseManager;
import org.leng.util.ServerScheduler;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ExpiryReminderJobTest {

    private static final long NOW = 1_000_000L;
    private static final long LEAD = 600_000L;

    @Mock Lengbanlist plugin;
    @Mock FileConfiguration config;
    @Mock DatabaseManager database;
    @Mock Model model;

    @Test
    void isDue_withinLeadTime_returnsTrue() {
        assertTrue(ExpiryReminderJob.isDue(NOW, NOW + 1L, LEAD));
        assertTrue(ExpiryReminderJob.isDue(NOW, NOW + LEAD, LEAD));
    }

    @Test
    void isDue_alreadyExpired_returnsFalse() {
        assertFalse(ExpiryReminderJob.isDue(NOW, NOW, LEAD));
        assertFalse(ExpiryReminderJob.isDue(NOW, NOW - 1L, LEAD));
        assertFalse(ExpiryReminderJob.isDue(NOW, NOW - 86_400_000L, LEAD));
    }

    @Test
    void isDue_beyondLeadTime_returnsFalse() {
        assertFalse(ExpiryReminderJob.isDue(NOW, NOW + LEAD + 1L, LEAD));
    }

    @Test
    void isDue_permanentBan_returnsFalse() {
        assertFalse(ExpiryReminderJob.isDue(NOW, Long.MAX_VALUE, LEAD));
    }

    @Test
    void formatRemaining_lessThanOneSecond_showsOneSecond() {
        assertEquals("1秒", ExpiryReminderJob.formatRemaining(NOW, NOW + 500L, false));
        assertEquals("1 second", ExpiryReminderJob.formatRemaining(NOW, NOW + 500L, true));
    }

    @Test
    void run_expiredBanStillActive_sendsNothing() {
        BanEntry expired = new BanEntry("PP1", "console",
                System.currentTimeMillis() - 86_400_000L, "spam", false);
        stubSources(List.of(expired));

        try (MockedStatic<ModelManager> models = mockStatic(ModelManager.class)) {
            models.when(ModelManager::getCurrentModel).thenReturn(model);
            ExpiryReminderJob job = new ExpiryReminderJob(plugin);
            job.run();
            job.run();
            job.run();
            verify(model, never()).getExpiryReminder(any(), any(), any());
        }
    }

    @Test
    void run_banWithinLeadTime_formatsRemainingAsDuration() {
        BanEntry soon = new BanEntry("PP1", "console", System.currentTimeMillis() + 400_000L, "spam", false);
        stubSources(List.of(soon));

        try (MockedStatic<ModelManager> models = mockStatic(ModelManager.class);
             MockedStatic<ServerScheduler> scheduler = mockStatic(ServerScheduler.class)) {
            models.when(ModelManager::getCurrentModel).thenReturn(model);
            new ExpiryReminderJob(plugin).run();
            ArgumentCaptor<String> remaining = ArgumentCaptor.forClass(String.class);
            verify(model).getExpiryReminder(eq("封禁"), eq("PP1"), remaining.capture());
            assertNotEquals("已到期", remaining.getValue());
            assertTrue(remaining.getValue().endsWith("分钟"));
        }
    }

    @Test
    void run_sameBan_announcesOnlyOnce() {
        BanEntry soon = new BanEntry("PP1", "console", System.currentTimeMillis() + 400_000L, "spam", false);
        stubSources(List.of(soon));

        try (MockedStatic<ModelManager> models = mockStatic(ModelManager.class);
             MockedStatic<ServerScheduler> scheduler = mockStatic(ServerScheduler.class)) {
            models.when(ModelManager::getCurrentModel).thenReturn(model);
            ExpiryReminderJob job = new ExpiryReminderJob(plugin);
            job.run();
            job.run();
            verify(model, times(1)).getExpiryReminder(any(), any(), any());
        }
    }

    private void stubSources(List<BanEntry> bans) {
        when(config.getInt("expiry-reminder.lead-time", 600)).thenReturn(600);
        when(plugin.getConfig()).thenReturn(config);
        when(plugin.getDatabaseManager()).thenReturn(database);
        when(database.getBansExpiringBetween(anyLong(), anyLong())).thenReturn(bans);
        when(database.getMutesExpiringBetween(anyLong(), anyLong())).thenReturn(List.of());
    }
}
