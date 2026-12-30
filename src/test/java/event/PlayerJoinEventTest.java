package event;

import org.bukkit.event.player.PlayerLoginEvent;
import org.joupen.database.TransactionManager;
import org.joupen.domain.PlayerEntity;
import org.joupen.events.PlayerJoinEventHandler;
import org.joupen.repository.PlayerRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import static org.joupen.enums.UUIDTypes.INITIAL_UUID;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class PlayerJoinEventTest extends BaseTest {

    private PlayerJoinEventHandler playerJoinEventHandler;
    @Mock
    private PlayerRepository playerRepository;
    @Mock
    private TransactionManager transactionManager;

    @BeforeEach
    void setUp() {
        testsupport.OperationRepositoryMockSupport.enable(playerRepository);
        playerJoinEventHandler = new PlayerJoinEventHandler(playerRepository);
    }

    @Test
    void playerNotInDatabaseOrFile_shouldRequireApproval() {
        String newUnknownName = "UnknownPlayer";
        player.setName(newUnknownName);
        UUID playerUuid = player.getUniqueId();

        when(playerRepository.findByUuid(playerUuid)).thenReturn(Optional.empty());
        when(playerRepository.findByName(newUnknownName)).thenReturn(Optional.empty());

        PlayerLoginEvent event = new PlayerLoginEvent(player, "localhost", Objects.requireNonNull(player.getAddress()).getAddress());
        playerJoinEventHandler.playerJoinEvent(event);

        assertEquals(PlayerLoginEvent.Result.KICK_WHITELIST, event.getResult());
        assertTrue(event.getKickMessage().contains("пройди тест"));

        verify(playerRepository).findByUuid(playerUuid);
        verify(playerRepository).findByName(newUnknownName);
        verifyNoInteractions(transactionManager);
        verifyNoMoreInteractions(playerRepository);
    }

    @Test
    void approvedPlayerWithExpiredSubscription_shouldRequirePass() {
        UUID playerUuid = player.getUniqueId();
        PlayerEntity playerEntity = new PlayerEntity();
        playerEntity.setUuid(playerUuid);
        playerEntity.setName(TEST_NAME);
        playerEntity.setValidUntil(LocalDateTime.now().minusDays(1));
        playerEntity.setLastProlongDate(LocalDateTime.now().minusDays(30));
        playerEntity.setPaid(true);
        playerEntity.setApproved(true);

        when(playerRepository.findByUuid(playerUuid)).thenReturn(Optional.of(playerEntity));

        PlayerLoginEvent event = new PlayerLoginEvent(player, "localhost", Objects.requireNonNull(player.getAddress()).getAddress());
        playerJoinEventHandler.playerJoinEvent(event);

        assertEquals(PlayerLoginEvent.Result.KICK_WHITELIST, event.getResult());
        assertTrue(event.getKickMessage().contains("нет активной проходки"));

        verify(playerRepository).findByUuid(playerUuid);
        verifyNoInteractions(transactionManager);
        verifyNoMoreInteractions(playerRepository);
    }

    @Test
    void firstLoginFromDatabase_ShouldUpdateUuidAndSubscription() {
        UUID playerUuid = player.getUniqueId();
        PlayerEntity playerEntity = new PlayerEntity();
        playerEntity.setUuid(INITIAL_UUID.getUuid());
        playerEntity.setName(TEST_NAME);

        LocalDateTime lastProlongDate = LocalDateTime.now().minusDays(20).withSecond(0).withNano(0);
        LocalDateTime validUntil = LocalDateTime.now().plusDays(10).withSecond(0).withNano(0);
        playerEntity.setValidUntil(validUntil);
        playerEntity.setLastProlongDate(lastProlongDate);
        playerEntity.setPaid(true);
        playerEntity.setApproved(true);

        when(playerRepository.findByUuid(playerUuid)).thenReturn(Optional.empty());
        when(playerRepository.findByName(TEST_NAME)).thenReturn(Optional.of(playerEntity));

        PlayerLoginEvent event = new PlayerLoginEvent(player, "localhost", Objects.requireNonNull(player.getAddress()).getAddress());
        playerJoinEventHandler.playerJoinEvent(event);

        // Захват аргументов для updateByName
        ArgumentCaptor<PlayerEntity> playerDtoCaptor = ArgumentCaptor.forClass(PlayerEntity.class);
        ArgumentCaptor<String> nameCaptor = ArgumentCaptor.forClass(String.class);
        verify(playerRepository).updateByName(playerDtoCaptor.capture(), nameCaptor.capture());

        // Проверка захваченных значений
        PlayerEntity updatedDto = playerDtoCaptor.getValue();
        String updatedName = nameCaptor.getValue();

        // Проверки
        assertEquals(playerUuid, updatedDto.getUuid());
        assertEquals(TEST_NAME, updatedName);
        long daysBetween = java.time.temporal.ChronoUnit.DAYS.between(lastProlongDate, LocalDateTime.now());
        assertEquals(validUntil.plusDays(daysBetween).withSecond(0).withNano(0),
                updatedDto.getValidUntil().withSecond(0).withNano(0));
        assertEquals(LocalDateTime.now().withSecond(0).withNano(0),
                updatedDto.getLastProlongDate().withSecond(0).withNano(0));

        assertEquals(PlayerLoginEvent.Result.ALLOWED, event.getResult());

        verify(playerRepository).findByUuid(playerUuid);
        verify(playerRepository, times(2)).findByName(TEST_NAME);
        verify(playerRepository).applyOperation(eq(TEST_NAME), any(), anyString(), any());
        verifyNoMoreInteractions(playerRepository, transactionManager);
    }

    @Test
    void validPlayerInDatabase_ShouldAllowLogin() {
        UUID playerUuid = player.getUniqueId();
        PlayerEntity playerEntity = new PlayerEntity();
        playerEntity.setUuid(playerUuid);
        playerEntity.setName(TEST_NAME);
        playerEntity.setValidUntil(LocalDateTime.now().plusDays(10));
        playerEntity.setLastProlongDate(LocalDateTime.now().minusDays(20));
        playerEntity.setPaid(true);
        playerEntity.setApproved(true);

        when(playerRepository.findByUuid(playerUuid)).thenReturn(Optional.of(playerEntity));

        PlayerLoginEvent event = new PlayerLoginEvent(player, "localhost", Objects.requireNonNull(player.getAddress()).getAddress());
        playerJoinEventHandler.playerJoinEvent(event);

        assertEquals(PlayerLoginEvent.Result.ALLOWED, event.getResult());

        verify(playerRepository).findByUuid(playerUuid);
        verifyNoInteractions(transactionManager);
        verifyNoMoreInteractions(playerRepository);
    }

    @Test
    void unapprovedPlayerWithActivePass_shouldRequireApproval() {
        UUID playerUuid = player.getUniqueId();
        PlayerEntity playerEntity = new PlayerEntity();
        playerEntity.setUuid(playerUuid);
        playerEntity.setName(TEST_NAME);
        playerEntity.setValidUntil(LocalDateTime.now().plusDays(10));
        playerEntity.setApproved(false);

        when(playerRepository.findByUuid(playerUuid)).thenReturn(Optional.of(playerEntity));

        PlayerLoginEvent event = new PlayerLoginEvent(player, "localhost", Objects.requireNonNull(player.getAddress()).getAddress());
        playerJoinEventHandler.playerJoinEvent(event);

        assertEquals(PlayerLoginEvent.Result.KICK_WHITELIST, event.getResult());
        assertTrue(event.getKickMessage().contains("пройди тест"));
    }

    @Test
    void returningPlayerWithTemporaryAccess_shouldAllowLogin() {
        UUID playerUuid = player.getUniqueId();
        player.disconnect();
        player.reconnect();

        PlayerEntity playerEntity = new PlayerEntity();
        playerEntity.setUuid(playerUuid);
        playerEntity.setName(TEST_NAME);
        playerEntity.setApproved(true);
        playerEntity.setValidUntil(LocalDateTime.now().minusDays(1));
        playerEntity.setTemporaryAccessFrom(LocalDateTime.now().minusHours(1));
        playerEntity.setTemporaryAccessUntil(LocalDateTime.now().plusHours(1));

        when(playerRepository.findByUuid(playerUuid)).thenReturn(Optional.of(playerEntity));

        PlayerLoginEvent event = new PlayerLoginEvent(player, "localhost", Objects.requireNonNull(player.getAddress()).getAddress());
        playerJoinEventHandler.playerJoinEvent(event);

        assertTrue(player.hasPlayedBefore());
        assertEquals(PlayerLoginEvent.Result.ALLOWED, event.getResult());
    }

    @Test
    void newPlayerWithTemporaryAccess_shouldRequirePass() {
        UUID playerUuid = player.getUniqueId();
        PlayerEntity playerEntity = new PlayerEntity();
        playerEntity.setUuid(playerUuid);
        playerEntity.setName(TEST_NAME);
        playerEntity.setApproved(true);
        playerEntity.setValidUntil(LocalDateTime.now().minusDays(1));
        playerEntity.setTemporaryAccessFrom(LocalDateTime.now().minusHours(1));
        playerEntity.setTemporaryAccessUntil(LocalDateTime.now().plusHours(1));

        when(playerRepository.findByUuid(playerUuid)).thenReturn(Optional.of(playerEntity));

        PlayerLoginEvent event = new PlayerLoginEvent(player, "localhost", Objects.requireNonNull(player.getAddress()).getAddress());
        playerJoinEventHandler.playerJoinEvent(event);

        assertEquals(PlayerLoginEvent.Result.KICK_WHITELIST, event.getResult());
        assertTrue(event.getKickMessage().contains("нет активной проходки"));
    }

    @Test
    void returningPlayerWithTemporaryAccess_shouldNotExtendExpiredPass() {
        UUID playerUuid = player.getUniqueId();
        player.disconnect();
        player.reconnect();

        LocalDateTime validUntil = LocalDateTime.now().minusDays(10);
        LocalDateTime lastProlongDate = LocalDateTime.now().minusDays(40);
        PlayerEntity playerEntity = new PlayerEntity();
        playerEntity.setUuid(INITIAL_UUID.getUuid());
        playerEntity.setName(TEST_NAME);
        playerEntity.setApproved(true);
        playerEntity.setValidUntil(validUntil);
        playerEntity.setLastProlongDate(lastProlongDate);
        playerEntity.setTemporaryAccessFrom(LocalDateTime.now().minusHours(1));
        playerEntity.setTemporaryAccessUntil(LocalDateTime.now().plusHours(1));

        when(playerRepository.findByUuid(playerUuid)).thenReturn(Optional.empty());
        when(playerRepository.findByName(TEST_NAME)).thenReturn(Optional.of(playerEntity));

        PlayerLoginEvent event = new PlayerLoginEvent(player, "localhost", Objects.requireNonNull(player.getAddress()).getAddress());
        playerJoinEventHandler.playerJoinEvent(event);

        ArgumentCaptor<PlayerEntity> playerCaptor = ArgumentCaptor.forClass(PlayerEntity.class);
        verify(playerRepository).updateByName(playerCaptor.capture(), eq(TEST_NAME));
        PlayerEntity updatedPlayer = playerCaptor.getValue();

        assertEquals(PlayerLoginEvent.Result.ALLOWED, event.getResult());
        assertEquals(playerUuid, updatedPlayer.getUuid());
        assertEquals(validUntil, updatedPlayer.getValidUntil());
        assertEquals(lastProlongDate, updatedPlayer.getLastProlongDate());
    }

    @Test
    void activePassWithTemporaryWindow_shouldGrantBonusOncePerDayWithoutMovingWindow() {
        UUID playerUuid = player.getUniqueId();
        LocalDateTime now = LocalDateTime.now().withNano(0);
        LocalDateTime validUntil = now.plusDays(5);
        LocalDateTime windowFrom = now.minusHours(1);
        LocalDateTime windowUntil = now.plusDays(2);

        PlayerEntity playerEntity = new PlayerEntity();
        playerEntity.setUuid(playerUuid);
        playerEntity.setName(TEST_NAME);
        playerEntity.setApproved(true);
        playerEntity.setValidUntil(validUntil);
        playerEntity.setLastProlongDate(now.minusDays(5));
        playerEntity.setTemporaryAccessFrom(windowFrom);
        playerEntity.setTemporaryAccessUntil(windowUntil);

        when(playerRepository.findByUuid(playerUuid)).thenReturn(Optional.of(playerEntity));
        when(playerRepository.findByName(TEST_NAME)).thenReturn(Optional.of(playerEntity));

        PlayerLoginEvent firstEvent = new PlayerLoginEvent(player, "localhost", Objects.requireNonNull(player.getAddress()).getAddress());
        playerJoinEventHandler.playerJoinEvent(firstEvent);

        PlayerLoginEvent secondEvent = new PlayerLoginEvent(player, "localhost", Objects.requireNonNull(player.getAddress()).getAddress());
        playerJoinEventHandler.playerJoinEvent(secondEvent);

        assertEquals(PlayerLoginEvent.Result.ALLOWED, firstEvent.getResult());
        assertEquals(PlayerLoginEvent.Result.ALLOWED, secondEvent.getResult());

        ArgumentCaptor<PlayerEntity> playerCaptor = ArgumentCaptor.forClass(PlayerEntity.class);
        verify(playerRepository, times(1)).updateByName(playerCaptor.capture(), eq(TEST_NAME));
        PlayerEntity updated = playerCaptor.getValue();
        assertEquals(validUntil.plusDays(1), updated.getValidUntil());
        assertEquals(windowFrom, updated.getTemporaryAccessFrom());
        assertEquals(windowUntil, updated.getTemporaryAccessUntil());
    }
}
