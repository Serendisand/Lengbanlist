package org.leng.listener;

import org.junit.jupiter.api.Test;

import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ChatListenerEscalationTest {

    @Test
    void triggerDurationsEscalate() {
        assertEquals(TimeUnit.HOURS.toMillis(1), ChatListener.muteDurationForTrigger(1));
        assertEquals(TimeUnit.HOURS.toMillis(12), ChatListener.muteDurationForTrigger(2));
        assertEquals(TimeUnit.DAYS.toMillis(1), ChatListener.muteDurationForTrigger(3));
        assertEquals(TimeUnit.DAYS.toMillis(7), ChatListener.muteDurationForTrigger(4));
        assertEquals(TimeUnit.DAYS.toMillis(7), ChatListener.muteDurationForTrigger(99));
    }
}
