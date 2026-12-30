package service;

import org.joupen.domain.OperationException;
import org.joupen.domain.OperationMetadata;
import org.joupen.domain.OperationType;
import org.joupen.domain.PlayerEntity;
import org.joupen.repository.impl.PlayerRepositoryFileImpl;
import org.joupen.service.PlayerOperationService;
import org.joupen.service.PlayerPlayedLookup;
import org.joupen.utils.JoupenProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class PlayerOperationServiceTest {
    @TempDir
    Path directory;
    private PlayerRepositoryFileImpl repo;
    private PlayerOperationService service;
    private final LocalDateTime now = LocalDateTime.of(2026, 8, 1, 12, 0);
    private final OperationMetadata metadata = new OperationMetadata("Correction", "command", "Admin", null);

    @BeforeEach
    void setUp() {
        JoupenProperties.playersFilepath = directory.resolve("player.json").toString();
        repo = new PlayerRepositoryFileImpl();
        service = joinedAt("2026-08-01T12:00:00Z");
    }

    @Test
    void undoSubtractsOriginalDurationWithoutReplayingLaterPurchases() {
        var first = service.grant("Player", Duration.ofDays(30), OperationType.PURCHASE, metadata);
        joinedAt("2026-08-10T12:00:00Z").grant("Player", Duration.ofDays(7), OperationType.PURCHASE, metadata);
        var undo = joinedAt("2026-08-12T12:00:00Z").undo("Player", first.operation().getId(), metadata);

        assertEquals(LocalDateTime.of(2026, 8, 8, 12, 0), undo.operation().getAfter().getValidUntil());
        assertEquals(-Duration.ofDays(30).getSeconds(), undo.operation().getDurationSeconds());
        assertEquals(first.operation().getId(), undo.operation().getReversedOperationId());
        assertEquals(3, service.history("Player", 1).size());
        assertEquals(now.plusDays(30), service.history("Player", 1).get(2).getAfter().getValidUntil());
    }

    @Test
    void adjustmentAndItsUndoAreOppositeChanges() {
        service.grant("Player", Duration.ofDays(10), OperationType.GIFT, metadata);
        var adjustment = service.adjust("Player", Duration.ofDays(-3), metadata);
        assertEquals(now.plusDays(7), adjustment.operation().getAfter().getValidUntil());
        assertEquals(now.plusDays(10), service.undo("Player", adjustment.operation().getId(), metadata).operation().getAfter().getValidUntil());
    }

    @Test
    void expiredPassCanBeReducedWithoutStartingANewPeriod() {
        var grant = service.grant("Player", Duration.ofDays(2), OperationType.GIFT, metadata);
        var undo = joinedAt("2026-08-10T12:00:00Z").undo("Player", grant.operation().getId(), metadata);
        assertEquals(now, undo.operation().getAfter().getValidUntil());
    }

    @Test
    void undoLastSkipsUndoEntriesAndAlreadyReversedOperations() {
        var first = service.grant("Player", Duration.ofDays(10), OperationType.PURCHASE, metadata);
        var second = service.grant("Player", Duration.ofDays(3), OperationType.COMPENSATION, metadata);
        assertEquals(second.operation().getId(), service.undo("Player", null, metadata).operation().getReversedOperationId());
        assertEquals(first.operation().getId(), service.undo("Player", null, metadata).operation().getReversedOperationId());
        assertThrows(OperationException.class, () -> service.undo("Player", null, metadata));
    }

    @Test
    void operationCanOnlyBeUndoneOnceAndOnlyForItsPlayer() {
        var grant = service.grant("Player", Duration.ofDays(3), OperationType.PURCHASE, metadata);
        assertThrows(OperationException.class, () -> service.undo("Other", grant.operation().getId(), metadata));
        service.undo("Player", grant.operation().getId(), metadata);
        assertThrows(OperationException.class, () -> service.undo("Player", grant.operation().getId(), metadata));
        assertEquals(2, service.history("Player", 1).size());
    }

    @Test
    void retryAfterUndoDoesNotApplyTheOriginalRequestAgain() {
        var external = new OperationMetadata("Payment", "shop", "Admin", "payment-123");
        var grant = service.grant("Player", Duration.ofDays(30), OperationType.PURCHASE, external);
        service.undo("Player", grant.operation().getId(), metadata);
        assertFalse(service.grant("Player", Duration.ofDays(30), OperationType.PURCHASE, external).applied());
        assertEquals(now, repo.findByName("Player").orElseThrow().getValidUntil());
        assertThrows(OperationException.class, () -> service.grant("Player", Duration.ofDays(31), OperationType.PURCHASE, external));
    }

    @Test
    void externalIdsAreScopedBySourceButNotPlayer() {
        var first = new OperationMetadata(null, "shop", null, "123");
        var second = new OperationMetadata(null, "event", null, "123");
        service.grant("Player", Duration.ofDays(1), OperationType.PURCHASE, first);
        assertTrue(service.grant("Player", Duration.ofDays(1), OperationType.GIFT, second).applied());
        assertThrows(OperationException.class, () -> service.grant("Other", Duration.ofDays(1), OperationType.PURCHASE, first));
    }

    @Test
    void approvalAndTemporaryAccessHaveIndependentUndo() {
        var approval = service.approval("Player", true, metadata);
        var temporary = service.temporaryAccess("Player", now, now.plusDays(1), metadata);
        service.undo("Player", approval.operation().getId(), metadata);
        PlayerEntity player = repo.findByName("Player").orElseThrow();
        assertFalse(player.getApproved());
        assertEquals(now.plusDays(1), player.getTemporaryAccessUntil());
        service.undo("Player", temporary.operation().getId(), metadata);
        assertNull(repo.findByName("Player").orElseThrow().getTemporaryAccessUntil());
    }

    @Test
    void firstJoinIsRecordedButNotOfferedAsLastUndo() {
        var freshService = at("2026-08-01T12:00:00Z");
        var grant = freshService.grant("Player", Duration.ofDays(30), OperationType.PURCHASE, metadata);
        assertNull(grant.operation().getAfter().getValidUntil());
        assertEquals(Duration.ofDays(30).getSeconds(), grant.operation().getAfter().pendingSecondsOrZero());

        var login = at("2026-08-05T12:00:00Z").bindOnLogin("Player", UUID.randomUUID(), false);
        assertEquals(Duration.ofDays(30).getSeconds(), login.operation().getDurationSeconds());
        assertEquals(LocalDateTime.of(2026, 9, 4, 12, 0), login.operation().getAfter().getValidUntil());
        assertEquals(0L, login.operation().getAfter().pendingSecondsOrZero());
        assertTrue(login.operation().getAfter().getHasJoined());

        assertEquals(grant.operation().getId(), at("2026-08-05T12:00:00Z").undo("Player", null, metadata).operation().getReversedOperationId());
        assertThrows(OperationException.class, () -> at("2026-08-05T12:00:00Z").undo("Player", login.operation().getId(), metadata));
    }

    @Test
    void multipleGrantsBeforeFirstJoinAccumulateIntoSinglePendingPassAndActivateOnLogin() {
        var day1 = at("2026-08-01T12:00:00Z");
        day1.approval("Newbie", true, metadata);
        day1.grant("Newbie", Duration.ofDays(7), OperationType.GIFT, metadata);
        at("2026-08-15T12:00:00Z").grant("Newbie", Duration.ofDays(30), OperationType.PURCHASE, metadata);
        at("2026-09-01T12:00:00Z").grant("Newbie", Duration.ofHours(12), OperationType.COMPENSATION, metadata);
        at("2026-09-02T12:00:00Z").adjust("Newbie", Duration.ofDays(-1), metadata);

        PlayerEntity beforeJoin = repo.findByName("Newbie").orElseThrow();
        assertNull(beforeJoin.getValidUntil());
        assertEquals(Duration.ofDays(36).plusHours(12).getSeconds(), beforeJoin.pendingSecondsOrZero());
        assertTrue(beforeJoin.getPaid());
        assertFalse(beforeJoin.getHasJoined());

        // First login happens months later -> full accumulated pass activates from login moment
        UUID uuid = UUID.randomUUID();
        LocalDateTime joinTime = LocalDateTime.of(2026, 11, 10, 18, 0);
        var login = at("2026-11-10T18:00:00Z").bindOnLogin("Newbie", uuid, false);
        PlayerEntity afterJoin = login.operation().getAfter();

        assertEquals(uuid, afterJoin.getUuid());
        assertTrue(afterJoin.getHasJoined());
        assertEquals(0L, afterJoin.pendingSecondsOrZero());
        assertEquals(joinTime.plusDays(36).plusHours(12), afterJoin.getValidUntil());
        assertTrue(afterJoin.getPaid());
    }

    @Test
    void returningPlayerNotInDatabaseYetActivatesImmediatelyWithoutAdminHint() {
        PlayerOperationService withReturningLookup = new PlayerOperationService(
                repo,
                Clock.fixed(Instant.parse("2026-08-01T12:00:00Z"), ZoneOffset.UTC),
                (name, uuid) -> "Veteran".equalsIgnoreCase(name)
        );

        var result = withReturningLookup.grant("Veteran", Duration.ofDays(30), OperationType.PURCHASE, metadata);
        PlayerEntity veteran = result.operation().getAfter();

        assertEquals(now.plusDays(30), veteran.getValidUntil());
        assertEquals(0L, veteran.pendingSecondsOrZero());
        assertTrue(veteran.getHasJoined());
        assertTrue(veteran.getPaid());
    }

    @Test
    void paidStatusAppliesOnlyToCurrentContinuousPeriod() {
        // 1. no pass + gift -> unpaid
        var step1 = joinedAt("2026-08-01T12:00:00Z").grant("Player", Duration.ofDays(5), OperationType.GIFT, metadata);
        assertFalse(step1.operation().getAfter().getPaid());

        // 2. unpaid + gift -> still unpaid
        var step2 = joinedAt("2026-08-02T12:00:00Z").grant("Player", Duration.ofDays(3), OperationType.GIFT, metadata);
        assertFalse(step2.operation().getAfter().getPaid());

        // 3. unpaid + payment -> paid
        var step3 = joinedAt("2026-08-03T12:00:00Z").grant("Player", Duration.ofDays(10), OperationType.PURCHASE, metadata);
        assertTrue(step3.operation().getAfter().getPaid());

        // 4. paid + gift -> still paid
        var step4 = joinedAt("2026-08-04T12:00:00Z").grant("Player", Duration.ofDays(2), OperationType.GIFT, metadata);
        assertTrue(step4.operation().getAfter().getPaid());

        // 5. paid + payment -> still paid
        var step5 = joinedAt("2026-08-05T12:00:00Z").grant("Player", Duration.ofDays(5), OperationType.PURCHASE, metadata);
        assertTrue(step5.operation().getAfter().getPaid());

        // 6. After full expiration (validUntil is Aug 26) -> old paid does NOT carry over to a new gift period
        var afterExpiryGift = joinedAt("2026-09-01T12:00:00Z").grant("Player", Duration.ofDays(7), OperationType.GIFT, metadata);
        assertFalse(afterExpiryGift.operation().getAfter().getPaid());
        assertEquals(LocalDateTime.of(2026, 9, 8, 12, 0), afterExpiryGift.operation().getAfter().getValidUntil());

        // 7. After full expiration again -> no pass + payment -> paid
        var afterExpiryPay = joinedAt("2026-10-01T12:00:00Z").grant("Player", Duration.ofDays(30), OperationType.PURCHASE, metadata);
        assertTrue(afterExpiryPay.operation().getAfter().getPaid());
    }

    @Test
    void undoOfOnlyPurchaseInPeriodResetsPaidFlag() {
        joinedAt("2026-08-01T12:00:00Z").grant("Player", Duration.ofDays(5), OperationType.GIFT, metadata);
        var purchase = joinedAt("2026-08-02T12:00:00Z").grant("Player", Duration.ofDays(10), OperationType.PURCHASE, metadata);
        assertTrue(purchase.operation().getAfter().getPaid());

        var undone = joinedAt("2026-08-02T13:00:00Z").undo("Player", purchase.operation().getId(), metadata);
        assertFalse(undone.operation().getAfter().getPaid());
        assertEquals(now.plusDays(5), undone.operation().getAfter().getValidUntil());
    }

    @Test
    void clampedPendingAdjustmentRecordsActualDeltaSoUndoRestoresOnlyRemovedDuration() {
        var fresh = at("2026-08-01T12:00:00Z");
        fresh.grant("Newbie", Duration.ofDays(1), OperationType.GIFT, metadata);

        var adjusted = fresh.adjust("Newbie", Duration.ofDays(-30), metadata);
        assertEquals(0L, adjusted.operation().getAfter().pendingSecondsOrZero());
        assertEquals(-Duration.ofDays(1).getSeconds(), adjusted.operation().getDurationSeconds());

        var undone = fresh.undo("Newbie", adjusted.operation().getId(), metadata);
        assertEquals(Duration.ofDays(1).getSeconds(), undone.operation().getAfter().pendingSecondsOrZero());
        assertEquals(Duration.ofDays(1).getSeconds(), undone.operation().getDurationSeconds());
    }

    @Test
    void invalidAmountsAndWindowsDoNotCreateHistory() {
        assertThrows(OperationException.class, () -> service.adjust("Player", Duration.ZERO, metadata));
        assertThrows(OperationException.class, () -> service.adjust("Player", Duration.ofDays(-1), metadata));
        assertThrows(OperationException.class, () -> service.grant("Player", Duration.ofDays(-1), OperationType.GIFT, metadata));
        assertThrows(OperationException.class, () -> service.temporaryAccess("Player", now, now, metadata));
        assertTrue(service.history("Player", 1).isEmpty());
    }

    @Test
    void simultaneousUndoCanOnlyReverseAnOperationOnce() throws Exception {
        var grant = service.grant("Player", Duration.ofDays(3), OperationType.PURCHASE, metadata);
        var executor = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        java.util.concurrent.Callable<Boolean> undo = () -> {
            start.await();
            try {
                return service.undo("Player", grant.operation().getId(), metadata).applied();
            } catch (OperationException e) {
                assertEquals("operation-already-reversed", e.getMessage());
                return false;
            }
        };
        try {
            var first = executor.submit(undo);
            var second = executor.submit(undo);
            start.countDown();
            assertNotEquals(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
            assertEquals(now, repo.findByName("Player").orElseThrow().getValidUntil());
            assertEquals(2, service.history("Player", 1).size());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void migrationRetryDoesNotOverwriteLaterOperations() {
        PlayerEntity legacy = new PlayerEntity("Player", true, UUID.randomUUID(), now.plusDays(2), now);
        OperationMetadata migration = new OperationMetadata("player.json", "migration", null, "snapshot-1");
        var first = service.migratePlayer(legacy, migration);
        service.adjust("Player", Duration.ofDays(3), metadata);
        assertFalse(service.migratePlayer(legacy, migration).applied());
        assertEquals(now.plusDays(5), repo.findByName("Player").orElseThrow().getValidUntil());
        assertEquals(2, service.history("Player", 1).size());
        assertThrows(OperationException.class, () -> service.undo("Player", first.operation().getId(), metadata));
    }

    @Test
    void importWithoutPreviousProlongDateRecordsTheRemainingTime() {
        PlayerEntity legacy = new PlayerEntity("Player", true, UUID.randomUUID(), now.plusDays(2), null);
        var result = service.importPlayer(legacy, metadata);
        assertEquals(Duration.ofDays(2).getSeconds(), result.operation().getDurationSeconds());
        assertEquals(now, service.undo("Player", result.operation().getId(), metadata).operation().getAfter().getValidUntil());
    }

    @Test
    void migrationMatchesExistingUuidAfterANameChange() {
        UUID uuid = UUID.randomUUID();
        service.grant("OldName", Duration.ofDays(1), OperationType.GIFT, metadata, uuid);
        PlayerEntity imported = new PlayerEntity("NewName", true, uuid, now.plusDays(2), now);
        OperationMetadata migration = new OperationMetadata("player.json", "migration", null, "snapshot-2");
        service.migratePlayer(imported, migration);
        assertEquals(1, repo.findAll().size());
        assertEquals(2, service.history("NewName", 1).size());
        assertFalse(service.migratePlayer(imported, migration).applied());
        assertEquals(now.plusDays(2), repo.findByUuid(uuid).orElseThrow().getValidUntil());
    }

    @Test
    void temporaryBonusExtendsActivePassOncePerDayWithoutMutatingWindow() {
        UUID uuid = UUID.randomUUID();
        service.grant("Player", Duration.ofDays(10), OperationType.PURCHASE, metadata, uuid);
        service.temporaryAccess("Player", now.minusHours(1), now.plusDays(3), metadata);

        var day1First = service.bindOnTemporaryAccess("Player", uuid, now);
        var day1Second = at("2026-08-01T23:00:00Z").bindOnTemporaryAccess("Player", uuid, LocalDateTime.of(2026, 8, 1, 23, 0));
        var day2 = at("2026-08-02T00:05:00Z").bindOnTemporaryAccess("Player", uuid, LocalDateTime.of(2026, 8, 2, 0, 5));

        assertTrue(day1First.applied());
        assertFalse(day1Second.applied());
        assertEquals(day1First.operation().getId(), day1Second.operation().getId());
        assertTrue(day2.applied());

        PlayerEntity player = repo.findByName("Player").orElseThrow();
        assertEquals(now.plusDays(12), player.getValidUntil());
        assertEquals(now.minusHours(1), player.getTemporaryAccessFrom());
        assertEquals(now.plusDays(3), player.getTemporaryAccessUntil());
        assertThrows(OperationException.class, () -> service.undo("Player", day1First.operation().getId(), metadata));
    }

    @Test
    void temporaryBonusStartsFromNowWhenPassIsMissingOrExpired() {
        UUID newPlayerUuid = UUID.randomUUID();
        service.approval("NewPlayer", true, metadata);
        var newResult = service.bindOnTemporaryAccess("NewPlayer", newPlayerUuid, now);
        assertTrue(newResult.applied());
        assertEquals(now.plusDays(1), repo.findByName("NewPlayer").orElseThrow().getValidUntil());
        assertNull(repo.findByName("NewPlayer").orElseThrow().getTemporaryAccessFrom());

        UUID expiredUuid = UUID.randomUUID();
        service.grant("ExpiredPlayer", Duration.ofDays(2), OperationType.GIFT, metadata, expiredUuid);
        LocalDateTime later = LocalDateTime.of(2026, 8, 10, 15, 30);
        var expiredResult = at("2026-08-10T15:30:00Z").bindOnTemporaryAccess("ExpiredPlayer", expiredUuid, later);
        assertTrue(expiredResult.applied());
        assertEquals(later.plusDays(1), repo.findByName("ExpiredPlayer").orElseThrow().getValidUntil());
    }

    @Test
    void temporaryBonusDeduplicatesLegacyRequestAndNameChangeOnSameDay() {
        UUID uuid = UUID.randomUUID();
        service.grant("OldName", Duration.ofDays(5), OperationType.PURCHASE, metadata, uuid);
        String externalId = uuid + ":" + now.toLocalDate();
        OperationMetadata legacyMetadata = new OperationMetadata(null, "temporary-login", "OldName", externalId);
        var legacy = repo.applyOperation("OldName", legacyMetadata, "oldname:WINDOW_JOIN:" + externalId,
                (current, history) -> {
                    PlayerEntity after = current.map(org.joupen.domain.PlayerOperation::snapshot).orElseThrow();
                    after.setValidUntil(after.getValidUntil().plusDays(1));
                    return org.joupen.domain.PlayerOperation.builder()
                            .type(OperationType.TEMPORARY_BONUS)
                            .durationSeconds(86400)
                            .occurredAt(now)
                            .before(current.orElse(null))
                            .after(after)
                            .build();
                });

        var repeat = service.bindOnTemporaryAccess("NewName", uuid, now.plusHours(2));
        assertFalse(repeat.applied());
        assertEquals(legacy.operation().getId(), repeat.operation().getId());
        assertEquals(now.plusDays(6), repo.findByName("OldName").orElseThrow().getValidUntil());
    }

    private PlayerOperationService at(String instant) {
        return new PlayerOperationService(repo, Clock.fixed(Instant.parse(instant), ZoneOffset.UTC), PlayerPlayedLookup.never());
    }

    private PlayerOperationService joinedAt(String instant) {
        return new PlayerOperationService(repo, Clock.fixed(Instant.parse(instant), ZoneOffset.UTC), (name, uuid) -> true);
    }
}
