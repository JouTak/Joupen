package repository;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.joupen.database.DatabaseManager;
import org.joupen.database.TransactionManager;
import org.joupen.domain.OperationMetadata;
import org.joupen.domain.OperationResult;
import org.joupen.domain.OperationType;
import org.joupen.domain.PlayerEntity;
import org.joupen.domain.PlayerOperation;
import org.joupen.repository.impl.PlayerRepositoryDbImpl;
import org.joupen.service.PlayerOperationService;
import org.joupen.service.PlayerPlayedLookup;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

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
import static org.mockito.Mockito.*;

class OperationDbRepositoryTest {
    private HikariDataSource dataSource;
    private PlayerRepositoryDbImpl repo;

    @BeforeEach
    void setUp() throws Exception {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        dataSource = new HikariDataSource(config);
        var database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(dataSource.getConnection()));
        try (Liquibase liquibase = new Liquibase("db/changelog/master.yaml", new ClassLoaderResourceAccessor(), database)) {
            liquibase.update("");
        }
        DatabaseManager manager = mock(DatabaseManager.class);
        when(manager.getDslContext()).thenReturn(DSL.using(dataSource, SQLDialect.H2));
        repo = new PlayerRepositoryDbImpl(new TransactionManager(manager));
    }

    @AfterEach
    void tearDown() {
        dataSource.close();
    }

    @Test
    void duplicateRequest_returnsOriginalOperationWithoutApplyingAgain() {
        OperationResult first = apply("request-1");
        OperationResult duplicate = apply("request-1");

        assertTrue(first.applied());
        assertFalse(duplicate.applied());
        assertEquals(first.operation().getId(), duplicate.operation().getId());
        assertEquals(1, repo.findHistory("player", 10, 0).size());
        assertEquals(first.operation().getAfter().getValidUntil(), repo.findByName("Player").orElseThrow().getValidUntil());
    }

    @Test
    void failureAfterPlayerUpdate_rollsBackBothWrites() {
        apply("request-1");
        PlayerEntity before = repo.findByName("Player").orElseThrow();

        assertThrows(RuntimeException.class, () -> repo.applyOperation("Player", OperationMetadata.system("test"),
                "failure", (current, history) -> {
                    PlayerEntity after = current.orElseThrow();
                    after.setValidUntil(after.getValidUntil().plusDays(10));
                    return PlayerOperation.builder().after(after).build();
                }));

        assertEquals(before.getValidUntil(), repo.findByName("Player").orElseThrow().getValidUntil());
        assertEquals(1, repo.findHistory("Player", 10, 0).size());
    }

    @Test
    void concurrentRequests_doNotLoseUpdatesOrCreateDuplicatePlayers() throws Exception {
        var executor = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            var first = executor.submit(() -> { start.await(); return apply("request-1"); });
            var second = executor.submit(() -> { start.await(); return apply("request-2"); });
            start.countDown();
            assertTrue(first.get(10, TimeUnit.SECONDS).applied());
            assertTrue(second.get(10, TimeUnit.SECONDS).applied());
            assertEquals(1, repo.findAll().size());
            assertEquals(2, repo.findHistory("Player", 10, 0).size());
            assertEquals(LocalDateTime.of(2026, 8, 30, 12, 0), repo.findByName("Player").orElseThrow().getValidUntil());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void concurrentDuplicateRequestsApplyOnlyOnce() throws Exception {
        var executor = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            var first = executor.submit(() -> { start.await(); return apply("request-1"); });
            var second = executor.submit(() -> { start.await(); return apply("request-1"); });
            start.countDown();
            var a = first.get(10, TimeUnit.SECONDS);
            var b = second.get(10, TimeUnit.SECONDS);
            assertNotEquals(a.applied(), b.applied());
            assertEquals(a.operation().getId(), b.operation().getId());
            assertEquals(1, repo.findHistory("Player", 10, 0).size());
            assertEquals(LocalDateTime.of(2026, 8, 29, 12, 0), repo.findByName("Player").orElseThrow().getValidUntil());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void pendingPassAndHasJoinedPersistInSqlAndActivateOnFirstJoin() {
        Clock day1Clock = Clock.fixed(Instant.parse("2026-08-01T12:00:00Z"), ZoneOffset.UTC);
        PlayerOperationService opsDay1 = new PlayerOperationService(repo, day1Clock, PlayerPlayedLookup.never());
        OperationMetadata meta = OperationMetadata.system("test");

        opsDay1.approval("FreshSql", true, meta);
        opsDay1.grant("FreshSql", Duration.ofDays(10), OperationType.GIFT, meta);
        opsDay1.grant("FreshSql", Duration.ofDays(30), OperationType.PURCHASE, meta);

        PlayerEntity pending = repo.findByName("FreshSql").orElseThrow();
        assertNull(pending.getValidUntil());
        assertEquals(Duration.ofDays(40).getSeconds(), pending.pendingSecondsOrZero());
        assertFalse(pending.getHasJoined());
        assertTrue(pending.getPaid());

        UUID uuid = UUID.randomUUID();
        Clock joinClock = Clock.fixed(Instant.parse("2026-10-01T15:00:00Z"), ZoneOffset.UTC);
        PlayerOperationService opsJoin = new PlayerOperationService(repo, joinClock, PlayerPlayedLookup.never());
        opsJoin.bindOnLogin("FreshSql", uuid, false);

        PlayerEntity active = repo.findByUuid(uuid).orElseThrow();
        assertTrue(active.getHasJoined());
        assertEquals(0L, active.pendingSecondsOrZero());
        assertEquals(LocalDateTime.of(2026, 11, 10, 15, 0), active.getValidUntil());
        assertTrue(active.getPaid());
    }

    @Test
    void legacyUnjoinedPurchaseWithInitialUuidMigratesToPendingAndAllowsLateFirstLogin() throws Exception {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        try (HikariDataSource legacyDs = new HikariDataSource(config)) {
            runLiquibase(legacyDs, "db/changelog/changes/001-create-users-table.yaml");
            runLiquibase(legacyDs, "db/changelog/changes/002-add-access-fields.yaml");
            runLiquibase(legacyDs, "db/changelog/changes/003-add-operation-history.yaml");

            try (var conn = legacyDs.getConnection(); var st = conn.createStatement()) {
                st.executeUpdate("""
                        INSERT INTO players (name, uuid, last_prolong_date, valid_until, paid, approved)
                        VALUES ('LegacyBuyer', '00000000-0000-0000-0000-000000000000',
                                '2026-01-01 12:00:00', '2026-01-31 12:00:00', TRUE, TRUE)
                        """);
            }

            runLiquibase(legacyDs, "db/changelog/changes/005-add-pending-pass-fields.yaml");

            DatabaseManager manager = mock(DatabaseManager.class);
            when(manager.getDslContext()).thenReturn(DSL.using(legacyDs, SQLDialect.H2));
            PlayerRepositoryDbImpl migratedRepo = new PlayerRepositoryDbImpl(new TransactionManager(manager));

            PlayerEntity migrated = migratedRepo.findByName("LegacyBuyer").orElseThrow();
            assertFalse(migrated.getHasJoined());
            assertNull(migrated.getValidUntil());
            assertEquals(Duration.ofDays(30).getSeconds(), migrated.pendingSecondsOrZero());
            assertTrue(migrated.getPaid());

            LocalDateTime lateJoin = LocalDateTime.of(2026, 12, 30, 15, 0);
            var access = new org.joupen.service.PlayerAccessService();
            assertEquals(org.joupen.service.AccessDecision.ALLOWED, access.evaluate(java.util.Optional.of(migrated), false, lateJoin));

            UUID realUuid = UUID.randomUUID();
            PlayerOperationService ops = new PlayerOperationService(
                    migratedRepo,
                    Clock.fixed(Instant.parse("2026-12-30T15:00:00Z"), ZoneOffset.UTC),
                    PlayerPlayedLookup.never()
            );
            ops.bindOnLogin("LegacyBuyer", realUuid, false);

            PlayerEntity activated = migratedRepo.findByUuid(realUuid).orElseThrow();
            assertTrue(activated.getHasJoined());
            assertEquals(0L, activated.pendingSecondsOrZero());
            assertEquals(lateJoin.plusDays(30), activated.getValidUntil());
            assertTrue(activated.getPaid());
        }
    }

    @Test
    void findOperationByExternalKey_returnsSavedOperationWithoutLockingMutation() {
        OperationResult saved = apply("request-lookup");
        String externalKey = new OperationMetadata("Test", "test", "Admin", "request-lookup").externalKey();

        var found = repo.findOperationByExternalKey(externalKey);

        assertTrue(found.isPresent());
        assertEquals(saved.operation().getId(), found.get().getId());
        assertTrue(repo.findOperationByExternalKey("missing-key").isEmpty());
    }

    private void runLiquibase(HikariDataSource ds, String changelog) throws Exception {
        var database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(ds.getConnection()));
        try (Liquibase liquibase = new Liquibase(changelog, new ClassLoaderResourceAccessor(), database)) {
            liquibase.update("");
        }
    }

    private OperationResult apply(String externalId) {
        return repo.applyOperation("Player", new OperationMetadata("Test", "test", "Admin", externalId),
                "Player:gift:86400", (current, history) -> {
                    LocalDateTime now = LocalDateTime.of(2026, 8, 28, 12, 0);
                    PlayerEntity before = current.map(PlayerOperation::snapshot).orElse(null);
                    PlayerEntity after = current.orElseGet(() -> new PlayerEntity("Player", false, UUID.randomUUID(), now, now));
                    after.setValidUntil(after.getValidUntil().plusDays(1));
                    return PlayerOperation.builder().type(OperationType.GIFT).durationSeconds(86400)
                            .occurredAt(now).before(before).after(after).build();
                });
    }
}
