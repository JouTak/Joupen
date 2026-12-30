package org.joupen.service;

import org.joupen.domain.OperationException;
import org.joupen.domain.OperationMetadata;
import org.joupen.domain.OperationResult;
import org.joupen.domain.OperationType;
import org.joupen.domain.PlayerEntity;
import org.joupen.domain.PlayerOperation;
import org.joupen.repository.PlayerRepository;
import org.joupen.utils.Utils;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.stream.Collectors;

import static org.joupen.enums.UUIDTypes.INITIAL_UUID;

public class PlayerOperationService {
    private final PlayerRepository repo;
    private final Clock clock;
    private final PlayerPlayedLookup playedLookup;

    public PlayerOperationService(PlayerRepository repo) {
        this(repo, Clock.systemDefaultZone(), PlayerPlayedLookup.bukkit());
    }

    public PlayerOperationService(PlayerRepository repo, Clock clock) {
        this(repo, clock, PlayerPlayedLookup.bukkit());
    }

    public PlayerOperationService(PlayerRepository repo, Clock clock, PlayerPlayedLookup playedLookup) {
        this.repo = repo;
        this.clock = clock;
        this.playedLookup = playedLookup;
    }

    public OperationResult grant(String name, Duration duration, OperationType type, OperationMetadata metadata) {
        return grant(name, duration, type, metadata, null);
    }

    public OperationResult grant(String name, Duration duration, OperationType type, OperationMetadata metadata, UUID uuid) {
        long seconds = durationSeconds(duration);
        if (seconds < 0 || type != OperationType.PURCHASE && type != OperationType.GIFT && type != OperationType.COMPENSATION) {
            throw new OperationException("invalid-duration");
        }
        return apply(name, metadata, type + ":" + seconds + ":" + uuid, (current, history) -> {
            PlayerEntity after = current.map(PlayerOperation::snapshot).orElseGet(() -> newPlayer(name));
            LocalDateTime now = now();
            if (uuid != null) after.setUuid(uuid);
            boolean alreadyJoined = isAlreadyJoined(after);
            boolean hasCurrentPeriod = hasCurrentPass(after, now);
            boolean payment = type == OperationType.PURCHASE;

            if (!hasCurrentPeriod) {
                after.setPaid(payment);
            } else if (payment) {
                after.setPaid(true);
            }

            if (!alreadyJoined && !isPassActive(after, now)) {
                after.setPendingSeconds(Math.addExact(after.pendingSecondsOrZero(), seconds));
                after.setValidUntil(null);
            } else {
                if (alreadyJoined) after.setHasJoined(true);
                LocalDateTime base = after.getValidUntil();
                if (base == null || base.isBefore(now)) base = now;
                after.setValidUntil(base.plusSeconds(seconds));
            }
            if (payment) after.setLastProlongDate(now);
            return operation(current, after, type, seconds);
        });
    }

    public OperationResult adjust(String name, Duration duration, OperationMetadata metadata) {
        long seconds = durationSeconds(duration);
        return apply(name, metadata, "ADJUST:" + seconds, (current, history) -> {
            PlayerEntity after = current.map(PlayerOperation::snapshot).orElseGet(() -> newPlayer(name));
            LocalDateTime now = now();
            boolean alreadyJoined = isAlreadyJoined(after);
            boolean hasCurrentPeriod = hasCurrentPass(after, now);
            long appliedSeconds = seconds;

            if (!alreadyJoined && (after.pendingSecondsOrZero() > 0 || seconds > 0 && !isPassActive(after, now))) {
                if (seconds > 0) {
                    if (!hasCurrentPeriod) after.setPaid(false);
                    after.setPendingSeconds(Math.addExact(after.pendingSecondsOrZero(), seconds));
                    after.setValidUntil(null);
                } else {
                    long pending = after.pendingSecondsOrZero();
                    long updated = Math.max(0L, pending + seconds);
                    appliedSeconds = updated - pending;
                    after.setPendingSeconds(updated);
                    if (updated == 0L && !isPassActive(after, now)) after.setPaid(false);
                }
            } else {
                LocalDateTime base = after.getValidUntil();
                if (seconds < 0 && base == null) throw new OperationException("pass-not-found");
                if (seconds > 0 && !hasCurrentPeriod) after.setPaid(false);
                if (seconds > 0 && (base == null || base.isBefore(now))) base = now;
                after.setValidUntil(base.plusSeconds(seconds));
                if (!hasCurrentPass(after, now)) after.setPaid(false);
            }
            return operation(current, after, OperationType.MANUAL_ADJUSTMENT, appliedSeconds);
        });
    }

    public OperationResult approval(String name, boolean approved, OperationMetadata metadata) {
        return apply(name, metadata, "APPROVAL:" + approved, (current, history) -> {
            PlayerEntity after = current.map(PlayerOperation::snapshot).orElseGet(() -> newPlayer(name));
            after.setApproved(approved);
            return operation(current, after, OperationType.APPROVAL, 0);
        });
    }

    public OperationResult temporaryAccess(String name, LocalDateTime from, LocalDateTime until, OperationMetadata metadata) {
        if (from == null ^ until == null || from != null && !from.isBefore(until)) {
            throw new OperationException("invalid-window");
        }
        return apply(name, metadata, "TEMPORARY_ACCESS:" + from + ":" + until, (current, history) -> {
            PlayerEntity after = current.map(PlayerOperation::snapshot).orElseGet(() -> newPlayer(name));
            after.setTemporaryAccessFrom(from);
            after.setTemporaryAccessUntil(until);
            return operation(current, after, OperationType.TEMPORARY_ACCESS, 0);
        });
    }

    public OperationResult undo(String name, Long operationId, OperationMetadata metadata) {
        return apply(name, metadata, "UNDO:" + operationId, (current, history) -> {
            Set<Long> reversed = history.stream().map(PlayerOperation::getReversedOperationId)
                    .filter(java.util.Objects::nonNull).collect(Collectors.toSet());
            PlayerOperation original = history.stream()
                    .filter(op -> operationId != null ? operationId.equals(op.getId()) : reversible(op) && !reversed.contains(op.getId()))
                    .max(Comparator.comparing(PlayerOperation::getId))
                    .orElseThrow(() -> new OperationException("operation-not-found"));
            if (!reversible(original)) throw new OperationException("operation-not-reversible");
            if (reversed.contains(original.getId())) throw new OperationException("operation-already-reversed");
            PlayerEntity after = current.map(PlayerOperation::snapshot).orElseThrow(() -> new OperationException("player-not-found"));
            long seconds = Math.negateExact(original.getDurationSeconds());
            switch (original.getType()) {
                case APPROVAL -> after.setApproved(original.getBefore() != null && Boolean.TRUE.equals(original.getBefore().getApproved()));
                case TEMPORARY_ACCESS -> {
                    after.setTemporaryAccessFrom(original.getBefore() == null ? null : original.getBefore().getTemporaryAccessFrom());
                    after.setTemporaryAccessUntil(original.getBefore() == null ? null : original.getBefore().getTemporaryAccessUntil());
                }
                default -> {
                    LocalDateTime now = now();
                    if (after.pendingSecondsOrZero() > 0
                            || seconds > 0 && !Boolean.TRUE.equals(after.getHasJoined()) && after.getValidUntil() == null) {
                        if (seconds < 0) {
                            long pending = after.pendingSecondsOrZero();
                            long subtract = Math.abs(seconds);
                            if (pending >= subtract) {
                                after.setPendingSeconds(pending - subtract);
                            } else {
                                after.setPendingSeconds(0L);
                                long remaining = subtract - pending;
                                if (after.getValidUntil() != null) {
                                    after.setValidUntil(after.getValidUntil().minusSeconds(remaining));
                                }
                            }
                        } else {
                            after.setPendingSeconds(Math.addExact(after.pendingSecondsOrZero(), seconds));
                        }
                    } else {
                        if (after.getValidUntil() == null) throw new OperationException("pass-not-found");
                        after.setValidUntil(after.getValidUntil().plusSeconds(seconds));
                    }
                    if (!hasCurrentPass(after, now)) {
                        after.setPaid(false);
                    } else if (original.getType() == OperationType.PURCHASE && !hasOtherActivePurchase(history, reversed, original.getId())) {
                        after.setPaid(false);
                    }
                }
            }
            PlayerOperation undo = operation(current, after, OperationType.UNDO, seconds);
            undo.setReversedOperationId(original.getId());
            return undo;
        });
    }

    public OperationResult bindOnLogin(String name, UUID uuid, boolean hasPlayedBefore) {
        OperationMetadata metadata = new OperationMetadata(null, "login", name, uuid.toString());
        return apply(name, metadata, "FIRST_JOIN:" + uuid, (current, history) -> {
            PlayerEntity after = current.map(PlayerOperation::snapshot).orElseThrow(() -> new OperationException("player-not-found"));
            LocalDateTime now = now();
            long seconds = 0;
            long pending = after.pendingSecondsOrZero();
            if (pending > 0) {
                LocalDateTime base = after.getValidUntil();
                if (base == null || base.isBefore(now)) base = now;
                after.setValidUntil(base.plusSeconds(pending));
                after.setPendingSeconds(0L);
                after.setLastProlongDate(now);
                seconds = pending;
            } else if (INITIAL_UUID.getUuid().equals(after.getUuid()) && !hasPlayedBefore
                    && after.getValidUntil() != null && after.getLastProlongDate() != null) {
                seconds = Duration.ofDays(ChronoUnit.DAYS.between(after.getLastProlongDate(), now)).getSeconds();
                after.setValidUntil(after.getValidUntil().plusSeconds(seconds));
                after.setLastProlongDate(now);
            }
            after.setUuid(uuid);
            after.setHasJoined(true);
            return operation(current, after, OperationType.FIRST_JOIN, seconds);
        });
    }

    public OperationResult bindOnTemporaryAccess(String name, UUID uuid) {
        return bindOnTemporaryAccess(name, uuid, now());
    }

    public OperationResult bindOnTemporaryAccess(String name, UUID uuid, LocalDateTime now) {
        validateName(name);
        if (uuid == null || now == null) throw new OperationException("invalid-arguments");
        LocalDateTime effectiveNow = now.withNano(0);
        String externalId = uuid + ":" + effectiveNow.toLocalDate();
        OperationMetadata metadata = new OperationMetadata(null, "temporary-login", name, externalId);
        String request = "WINDOW_JOIN:" + externalId;

        Optional<PlayerOperation> existing = repo.findOperationByExternalKey(metadata.externalKey());
        if (existing.isPresent()) {
            PlayerOperation operation = existing.get();
            if (operation.getType() == OperationType.TEMPORARY_BONUS) {
                return new OperationResult(operation, false);
            }
            return OperationResult.duplicate(operation, request);
        }

        return repo.applyOperation(name, metadata, request, (current, history) -> {
            PlayerEntity after = current.map(PlayerOperation::snapshot)
                    .orElseThrow(() -> new OperationException("player-not-found"));
            LocalDateTime base = after.getValidUntil();
            if (base == null || base.isBefore(effectiveNow)) {
                base = effectiveNow;
            }
            after.setValidUntil(base.plusDays(1));
            return operation(current, after, OperationType.TEMPORARY_BONUS, 86400);
        });
    }

    public OperationResult importPlayer(PlayerEntity player, OperationMetadata metadata) {
        return apply(player.getName(), metadata, "IMPORT:" + Utils.toJson(player), (current, history) -> {
            if (current.isPresent()) throw new OperationException("player-already-exists");
            LocalDateTime from = player.getLastProlongDate() == null ? now() : player.getLastProlongDate();
            long seconds = player.pendingSecondsOrZero() > 0
                    ? player.pendingSecondsOrZero()
                    : (player.getValidUntil() == null ? 0 : Duration.between(from, player.getValidUntil()).getSeconds());
            return operation(current, PlayerOperation.snapshot(player), OperationType.IMPORT, seconds);
        });
    }

    public List<PlayerOperation> history(String name, int page) {
        if (page < 1 || page > Integer.MAX_VALUE / 10) throw new OperationException("invalid-page");
        return repo.findHistory(name, 10, (page - 1) * 10);
    }

    public OperationResult migratePlayer(PlayerEntity player, OperationMetadata metadata) {
        validateName(player.getName());
        String target = player.getUuid() == null || INITIAL_UUID.getUuid().equals(player.getUuid()) ? player.getName()
                : repo.findByUuid(player.getUuid()).map(PlayerEntity::getName).orElse(player.getName());
        String request = player.getName().toLowerCase(Locale.ROOT) + ":MIGRATION:" + Utils.toJson(player);
        return repo.applyOperation(target, metadata, request, (current, history) -> {
            LocalDateTime before = current.map(PlayerEntity::getValidUntil).orElse(now());
            long seconds = player.getValidUntil() == null ? 0 : Duration.between(before, player.getValidUntil()).getSeconds();
            return operation(current, PlayerOperation.snapshot(player), OperationType.MIGRATION, seconds);
        });
    }

    private boolean reversible(PlayerOperation operation) {
        return operation.getType() != OperationType.UNDO && operation.getType() != OperationType.FIRST_JOIN
                && operation.getType() != OperationType.MIGRATION
                && operation.getType() != OperationType.TEMPORARY_BONUS;

    }

    private OperationResult apply(String name, OperationMetadata metadata, String request,
                                  BiFunction<Optional<PlayerEntity>, List<PlayerOperation>, PlayerOperation> action) {
        validateName(name);
        return repo.applyOperation(name, metadata, name.toLowerCase(Locale.ROOT) + ":" + request, action);
    }

    private void validateName(String name) {
        if (name == null || name.isBlank() || name.length() > 16) throw new OperationException("invalid-player");
    }

    private PlayerOperation operation(Optional<PlayerEntity> before, PlayerEntity after, OperationType type, long seconds) {
        return PlayerOperation.builder().type(type).durationSeconds(seconds).occurredAt(now())
                .before(before.map(PlayerOperation::snapshot).orElse(null)).after(after).build();
    }

    private boolean isAlreadyJoined(PlayerEntity entity) {
        if (entity.hasJoinedOrBound()) return true;
        return playedLookup.hasPlayedBefore(entity.getName(), entity.getUuid());
    }

    private boolean isPassActive(PlayerEntity entity, LocalDateTime now) {
        return entity != null && entity.getValidUntil() != null && entity.getValidUntil().isAfter(now);
    }

    private boolean hasCurrentPass(PlayerEntity entity, LocalDateTime now) {
        return entity != null && (isPassActive(entity, now) || entity.pendingSecondsOrZero() > 0);
    }

    private boolean hasOtherActivePurchase(List<PlayerOperation> history, Set<Long> reversed, Long excludedId) {
        for (int i = history.size() - 1; i >= 0; i--) {
            PlayerOperation op = history.get(i);
            if (op.getType() == OperationType.PURCHASE
                    && !op.getId().equals(excludedId)
                    && !reversed.contains(op.getId())) {
                return true;
            }
            if (op.getType() != OperationType.APPROVAL && op.getType() != OperationType.TEMPORARY_ACCESS
                    && (op.getBefore() == null || !hasCurrentPass(op.getBefore(), op.getOccurredAt()))) {
                break;
            }
        }
        return false;
    }

    private PlayerEntity newPlayer(String name) {
        return new PlayerEntity(name, false, INITIAL_UUID.getUuid(), null, now());
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock).withNano(0);
    }

    private long durationSeconds(Duration duration) {
        if (duration == null || duration.isZero() || duration.getNano() != 0) throw new OperationException("invalid-duration");
        return duration.getSeconds();
    }
}
