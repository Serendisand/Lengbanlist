package org.leng.service;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BanStatsBroadcasterTest {

    @Test
    void orderlyModeFollowsListOrderAndLoops() {
        List<String> messages = List.of("1", "2", "3");
        AtomicInteger cursor = new AtomicInteger();

        assertEquals("1", pick(messages, BanStatsBroadcaster.BroadcastMode.ORDERLY, cursor));
        assertEquals("2", pick(messages, BanStatsBroadcaster.BroadcastMode.ORDERLY, cursor));
        assertEquals("3", pick(messages, BanStatsBroadcaster.BroadcastMode.ORDERLY, cursor));
        assertEquals("1", pick(messages, BanStatsBroadcaster.BroadcastMode.ORDERLY, cursor));
    }

    @Test
    void orderlyModeHandlesMessageListShrink() {
        AtomicInteger cursor = new AtomicInteger();
        List<String> three = List.of("1", "2", "3");
        List<String> two = List.of("1", "2");

        pick(three, BanStatsBroadcaster.BroadcastMode.ORDERLY, cursor);
        pick(three, BanStatsBroadcaster.BroadcastMode.ORDERLY, cursor);

        assertEquals("1", pick(two, BanStatsBroadcaster.BroadcastMode.ORDERLY, cursor));
    }

    @Test
    void randomModeUsesSupplier() {
        List<String> messages = List.of("1", "2", "3");

        assertEquals("2", BanStatsBroadcaster.chooseMessageTemplate(messages, "default",
                BanStatsBroadcaster.BroadcastMode.RANDOM, new AtomicInteger(), () -> 1));
    }

    @Test
    void randomModeHandlesNegativeSupplierIndex() {
        List<String> messages = List.of("1", "2", "3");

        assertEquals("3", BanStatsBroadcaster.chooseMessageTemplate(messages, "default",
                BanStatsBroadcaster.BroadcastMode.RANDOM, new AtomicInteger(), () -> -1));
    }

    @Test
    void emptyMessagesFallBackToDefault() {
        assertEquals("default", BanStatsBroadcaster.chooseMessageTemplate(List.of(), "default",
                BanStatsBroadcaster.BroadcastMode.ORDERLY, new AtomicInteger(), () -> 0));
        assertEquals("default", BanStatsBroadcaster.chooseMessageTemplate(null, "default",
                BanStatsBroadcaster.BroadcastMode.RANDOM, new AtomicInteger(), () -> 0));
    }

    @Test
    void modeParserIsCaseInsensitiveAndFallsBackToRandom() {
        assertEquals(BanStatsBroadcaster.BroadcastMode.ORDERLY,
                BanStatsBroadcaster.BroadcastMode.from("orderly"));
        assertEquals(BanStatsBroadcaster.BroadcastMode.ORDERLY,
                BanStatsBroadcaster.BroadcastMode.from("ORDERLY"));
        assertEquals(BanStatsBroadcaster.BroadcastMode.RANDOM,
                BanStatsBroadcaster.BroadcastMode.from("random"));
        assertEquals(BanStatsBroadcaster.BroadcastMode.RANDOM,
                BanStatsBroadcaster.BroadcastMode.from(null));
        assertEquals(BanStatsBroadcaster.BroadcastMode.RANDOM,
                BanStatsBroadcaster.BroadcastMode.from("unknown"));
    }

    @Test
    void placeholdersMatchWholeTokenOnly() {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("s", "3");
        values.put("t", "8");
        values.put("server", "生存一区");
        values.put("time", "20:30");

        assertEquals("3 个ID / 8 条 / 生存一区 / 20:30",
                BanStatsBroadcaster.replacePlaceholders("%s 个ID / %t 条 / %server / %time", values));
    }

    @Test
    void unknownPlaceholdersAreLeftUntouched() {
        assertEquals("100% 确认 %unknown", BanStatsBroadcaster.replacePlaceholders(
                "100% 确认 %unknown", Map.of("s", "1")));
    }

    @Test
    void placeholderValuesWithDollarSignAreSafe() {
        assertEquals("余额 $5", BanStatsBroadcaster.replacePlaceholders(
                "余额 %server", Map.of("server", "$5")));
    }

    private String pick(List<String> messages, BanStatsBroadcaster.BroadcastMode mode, AtomicInteger cursor) {
        return BanStatsBroadcaster.chooseMessageTemplate(messages, "default", mode, cursor, () -> 0);
    }
}
