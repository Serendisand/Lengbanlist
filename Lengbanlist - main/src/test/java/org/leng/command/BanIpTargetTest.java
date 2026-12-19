package org.leng.command;

import org.bukkit.Server;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.leng.Lengbanlist;
import org.leng.extension.PunishmentAccessGate;
import org.leng.object.BanIpEntry;
import org.leng.service.BanManager;
import org.leng.storage.DatabaseManager;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.net.InetSocketAddress;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BanIpTargetTest {

    private static final String PLAYER = "YunLv_L";
    private static final String IP = "183.220.175.33";

    @Mock Lengbanlist plugin;
    @Mock CommandSender sender;
    @Mock Server server;
    @Mock Player player;
    @Mock BanManager banManager;
    @Mock PunishmentAccessGate gate;
    @Mock FileConfiguration config;
    @Mock DatabaseManager database;

    private BanCommands.BanIp command;

    @BeforeEach
    void setUp() {
        lenient().when(plugin.isFeatureSwitchOn("ban-ip")).thenReturn(true);
        lenient().when(plugin.getServer()).thenReturn(server);
        lenient().when(plugin.getBanManager()).thenReturn(banManager);
        lenient().when(plugin.getPunishmentGate()).thenReturn(gate);
        lenient().when(plugin.getConfig()).thenReturn(config);
        lenient().when(plugin.getDatabaseManager()).thenReturn(database);
        lenient().when(gate.getStaffPriority(any())).thenReturn(100);
        lenient().when(gate.canPunishIpTarget(anyInt(), anyString())).thenReturn(true);
        lenient().when(config.isConfigurationSection("preset-reasons")).thenReturn(false);
        lenient().when(sender.getName()).thenReturn("Console");
        command = new BanCommands.BanIp(plugin);
    }

    @Test
    void banIp_onlinePlayer_resolvesSocketAddress() {
        when(server.getPlayerExact(PLAYER)).thenReturn(player);
        when(player.getAddress()).thenReturn(new InetSocketAddress(IP, 25565));
        when(banManager.isIpBanned(IP)).thenReturn(false);
        when(banManager.tryBanIp(any(BanIpEntry.class), eq(false)))
                .thenReturn(BanManager.BanMutationResult.APPLIED);

        assertTrue(command.execute(sender, "ban-ip", new String[]{PLAYER, "1d", "chat-ad"}));

        ArgumentCaptor<BanIpEntry> captor = ArgumentCaptor.forClass(BanIpEntry.class);
        verify(banManager).tryBanIp(captor.capture(), eq(false));
        assertEquals(IP, captor.getValue().getIp());
    }

    @Test
    void banIp_offlinePlayer_usesLatestHistoryIp() {
        when(server.getPlayerExact(PLAYER)).thenReturn(null);
        when(database.getPlayerIp(PLAYER)).thenReturn(IP);
        when(banManager.isIpBanned(IP)).thenReturn(false);
        when(banManager.tryBanIp(any(BanIpEntry.class), eq(false)))
                .thenReturn(BanManager.BanMutationResult.APPLIED);

        assertTrue(command.execute(sender, "ban-ip", new String[]{PLAYER, "1d", "chat-ad"}));

        ArgumentCaptor<BanIpEntry> captor = ArgumentCaptor.forClass(BanIpEntry.class);
        verify(banManager).tryBanIp(captor.capture(), eq(false));
        assertEquals(IP, captor.getValue().getIp());
    }

    @Test
    void banIp_unknownTarget_doesNotWrite() {
        when(server.getPlayerExact(PLAYER)).thenReturn(null);
        when(database.getPlayerIp(PLAYER)).thenReturn(null);

        assertFalse(command.execute(sender, "ban-ip", new String[]{PLAYER, "1d", "chat-ad"}));

        verify(banManager, never()).tryBanIp(any(BanIpEntry.class), eq(false));
        verify(sender).sendMessage(org.mockito.ArgumentMatchers.contains("没有查到该玩家的登录 IP"));
    }

    @Test
    void banIp_malformedIp_reportsFormatErrorWithoutPlayerLookup() {
        assertFalse(command.execute(sender, "ban-ip", new String[]{"999.999.999.999", "1d", "chat-ad"}));

        verify(database, never()).getPlayerIp(anyString());
        verify(banManager, never()).tryBanIp(any(BanIpEntry.class), eq(false));
        verify(sender).sendMessage(org.mockito.ArgumentMatchers.contains("无效的IP地址"));
    }

    @Test
    void banIp_sharedPlayerNameTarget_rejectedAsProxyAddress() {
        when(server.getPlayerExact(PLAYER)).thenReturn(player);
        when(player.getAddress()).thenReturn(new InetSocketAddress(IP, 25565));
        when(database.getPlayersByIp(IP)).thenReturn(java.util.List.of(PLAYER, "OtherPlayer"));

        assertFalse(command.execute(sender, "ban-ip", new String[]{PLAYER, "1d", "chat-ad"}));

        verify(banManager, never()).tryBanIp(any(BanIpEntry.class), eq(false));
        verify(sender).sendMessage(org.mockito.ArgumentMatchers.contains("共用"));
    }

    @Test
    void looksLikeIpSyntax_distinguishesMalformedIpFromPlayerName() {
        assertTrue(BanCommands.BanIp.looksLikeIpSyntax("999.999.999.999"));
        assertTrue(BanCommands.BanIp.looksLikeIpSyntax("x.1.2.3"));
        assertTrue(BanCommands.BanIp.looksLikeIpSyntax("2001:db8::zz"));
        assertFalse(BanCommands.BanIp.looksLikeIpSyntax(".Steve"));
        assertFalse(BanCommands.BanIp.looksLikeIpSyntax(PLAYER));
    }
}
