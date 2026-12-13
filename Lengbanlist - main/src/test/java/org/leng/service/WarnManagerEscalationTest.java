package org.leng.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.leng.Lengbanlist;
import org.leng.util.TimeFormats;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.lenient;
import org.leng.storage.DatabaseManager;

@ExtendWith(MockitoExtension.class)
class WarnManagerEscalationTest {

    @Mock Lengbanlist plugin;
    @Mock DatabaseManager db;
    WarnManager manager;

    @BeforeEach
    void setUp() {
        lenient().when(plugin.getDatabaseManager()).thenReturn(db);
        manager = new WarnManager(plugin);
    }

    @Test
    void calculateBanDuration_firstOffense_isOneDay() {
        assertEquals(TimeFormats.daysToMillis(1), manager.calculateBanDuration(1));
    }

    @Test
    void calculateBanDuration_progressionEscalates() {
        assertEquals(TimeFormats.daysToMillis(7), manager.calculateBanDuration(2));
        assertEquals(TimeFormats.daysToMillis(30), manager.calculateBanDuration(3));
        assertEquals(TimeFormats.daysToMillis(90), manager.calculateBanDuration(4));
        assertEquals(TimeFormats.daysToMillis(180), manager.calculateBanDuration(5));
    }

    @Test
    void calculateBanDuration_afterFiveOffenses_capsAtOneYear() {
        assertEquals(TimeFormats.daysToMillis(365), manager.calculateBanDuration(6));
        assertEquals(TimeFormats.daysToMillis(365), manager.calculateBanDuration(100));
    }

    @Test
    void calculateBanDuration_zeroOrNegative_isOneYear() {
        assertEquals(TimeFormats.daysToMillis(365), manager.calculateBanDuration(0));
        assertEquals(TimeFormats.daysToMillis(365), manager.calculateBanDuration(-1));
    }
}
