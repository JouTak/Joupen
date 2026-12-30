package org.joupen.events;

import lombok.extern.slf4j.Slf4j;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerLoginEvent;
import org.joupen.domain.PlayerEntity;
import org.joupen.domain.OperationMetadata;
import org.joupen.domain.OperationResult;
import org.joupen.domain.OperationType;
import org.joupen.repository.PlayerRepository;
import org.joupen.service.AccessDecision;
import org.joupen.service.GlobalAccessWindowService;
import org.joupen.service.PlayerAccessService;
import org.joupen.service.PlayerOperationService;
import org.joupen.service.GiftQueueFile;
import org.joupen.utils.JoupenProperties;
import org.joupen.utils.TimeUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.joupen.enums.UUIDTypes.INITIAL_UUID;

@Slf4j
public class PlayerJoinEventHandler implements Listener {

    private final PlayerRepository playerRepository;
    private final PlayerAccessService playerAccessService;
    private final PlayerOperationService operations;
    private final GlobalAccessWindowService globalAccessWindowService;
    private final Path giftsFile;
    private final Clock clock;

    public PlayerJoinEventHandler(PlayerRepository playerRepository) {
        this(playerRepository, Paths.get("plugins/joupen/gifts.txt"));
    }

    public PlayerJoinEventHandler(PlayerRepository playerRepository, Path giftsFile) {
        this(playerRepository, new PlayerAccessService(), new PlayerOperationService(playerRepository),
                null, giftsFile, Clock.systemDefaultZone());
    }

    public PlayerJoinEventHandler(PlayerRepository playerRepository,
                                  PlayerAccessService playerAccessService,
                                  PlayerOperationService operations,
                                  Path giftsFile,
                                  Clock clock) {
        this(playerRepository, playerAccessService, operations, null, giftsFile, clock);
    }

    public PlayerJoinEventHandler(PlayerRepository playerRepository,
                                  PlayerAccessService playerAccessService,
                                  PlayerOperationService operations,
                                  GlobalAccessWindowService globalAccessWindowService,
                                  Path giftsFile,
                                  Clock clock) {
        this.playerRepository = playerRepository;
        this.playerAccessService = playerAccessService;
        this.operations = operations;
        this.globalAccessWindowService = globalAccessWindowService;
        this.giftsFile = giftsFile;
        this.clock = clock;
    }

    @EventHandler
    public void playerJoinEvent(PlayerLoginEvent playerLoginEvent) {
        try {
            handleLogin(playerLoginEvent);
        } catch (RuntimeException e) {
            log.error("Failed to check access for {}", playerLoginEvent.getPlayer().getName(), e);
            playerLoginEvent.disallow(PlayerLoginEvent.Result.KICK_OTHER,
                    Component.text(JoupenProperties.accessCheckFailedMessage, NamedTextColor.RED));
        }
    }

    private void handleLogin(PlayerLoginEvent playerLoginEvent) {
        Player player = playerLoginEvent.getPlayer();

        // Проверяем подарки, но не кикаем при ошибках формата
        checkGiftFile(player);

        // Ищем игрока в репозитории
        Optional<PlayerEntity> optionalEntity = playerRepository.findByUuid(player.getUniqueId());
        if (optionalEntity.isEmpty()) {
            optionalEntity = playerRepository.findByName(player.getName());
        }

        boolean hasPlayedBefore = Bukkit.getOfflinePlayer(player.getUniqueId()).hasPlayedBefore();
        LocalDateTime now = LocalDateTime.now(clock);
        boolean globalWindowActive = globalAccessWindowService != null && globalAccessWindowService.isActive(now);
        AccessDecision decision = playerAccessService.evaluate(optionalEntity, hasPlayedBefore, globalWindowActive, now);

        if (decision == AccessDecision.APPROVAL_REQUIRED) {
            playerLoginEvent.disallow(
                    PlayerLoginEvent.Result.KICK_WHITELIST,
                    Component.text(JoupenProperties.approvalRequiredMessage, NamedTextColor.BLUE)
            );
            return;
        }

        if (decision == AccessDecision.PASS_REQUIRED) {
            playerLoginEvent.disallow(
                    PlayerLoginEvent.Result.KICK_WHITELIST,
                    Component.text(JoupenProperties.passRequiredMessage, NamedTextColor.BLUE)
            );
            return;
        }

        PlayerEntity playerEntity = optionalEntity.orElseThrow();

        // Обновляем UUID и продлеваем подписку, если это первый вход
        UUID uuid = playerEntity.getUuid();
        if (uuid.equals(INITIAL_UUID.getUuid())) {
            try {
                OperationResult bindResult = operations.bindOnLogin(playerEntity.getName(), player.getUniqueId(), hasPlayedBefore);
                playerEntity = bindResult.operation().getAfter();
                log.info("Updated UUID for player {} to {}",
                        playerEntity.getName(), player.getUniqueId());
            } catch (Exception e) {
                log.error("Failed to update player {} in repository: {}", playerEntity.getName(), e.getMessage());
                throw new RuntimeException("Failed to update player data", e);
            }
        }

        playerLoginEvent.allow();
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        try {
            handleActualJoin(event.getPlayer());
        } catch (RuntimeException e) {
            log.error("Failed to grant daily temporary bonus for {}", event.getPlayer().getName(), e);
        }
    }

    private void handleActualJoin(Player player) {
        Optional<PlayerEntity> optionalEntity = playerRepository.findByUuid(player.getUniqueId());
        if (optionalEntity.isEmpty()) {
            optionalEntity = playerRepository.findByName(player.getName());
        }
        if (optionalEntity.isEmpty()) {
            return;
        }
        PlayerEntity playerEntity = optionalEntity.get();
        LocalDateTime now = LocalDateTime.now(clock);
        boolean globalWindowActive = globalAccessWindowService != null && globalAccessWindowService.isActive(now);
        if (playerAccessService.shouldGrantTemporaryBonus(playerEntity, globalWindowActive, now)) {
            operations.bindOnTemporaryAccess(playerEntity.getName(), player.getUniqueId(), now);
        }
    }

    /**
     * Проверяет файл gifts.txt. Если игрок найден — создаётся или обновляется запись в базе и начисляется проходка.
     * Если формат подарка некорректный — игроку выводится сообщение, но он не кикается.
     */
    private void checkGiftFile(Player player) {
        if (!Files.exists(giftsFile)) return;

        List<String> updatedLines = new ArrayList<>();
        boolean rewarded = false;

        try {
            for (String line : GiftQueueFile.read(giftsFile, 2)) {
                String[] parts = line.trim().split("\\s+");
                if (parts.length != 3) {
                    updatedLines.add(line);
                    continue;
                }

                String nick = parts[0];
                String reward = parts[1];

                if (nick.equalsIgnoreCase(player.getName())) {
                    Duration duration;
                    try {
                        duration = TimeUtils.parseDuration(reward);
                    } catch (IllegalArgumentException | ArithmeticException e) {
                        log.error("Invalid gift '{}' for player {}", reward, nick);
                        player.sendMessage(Component.text(
                                JoupenProperties.invalidGiftMessage.replace("{reward}", reward),
                                NamedTextColor.RED
                        ));
                        updatedLines.add(line); // оставляем строку
                        continue;
                    }

                    OperationResult result;
                    try {
                        result = operations.grant(nick, duration, OperationType.GIFT,
                                new OperationMetadata(null, "gift-file", null, parts[2]), player.getUniqueId());
                    } catch (RuntimeException e) {
                        log.error("Failed to apply gift for {}", nick, e);
                        updatedLines.add(line);
                        continue;
                    }

                    if (result.applied()) player.sendMessage(Component.text(
                            JoupenProperties.giftAppliedMessage.replace(
                                    "{duration}",
                                    TimeUtils.formatDuration(duration)
                            ),
                            NamedTextColor.GOLD
                    ));
                    log.info("Player {} got a reward {}", nick, reward);

                    rewarded = true;
                } else {
                    updatedLines.add(line);
                }
            }
        } catch (IOException e) {
            log.error("Error reading gifts.txt: {}", e.getMessage());
        }

        if (rewarded) {
            try {
                GiftQueueFile.write(giftsFile, updatedLines);
            } catch (IOException e) {
                log.error("Error writing gifts.txt: {}", e.getMessage());
            }
        }
    }
}
