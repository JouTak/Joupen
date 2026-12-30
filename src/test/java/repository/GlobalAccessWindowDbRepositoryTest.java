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
import org.joupen.domain.GlobalAccessWindow;
import org.joupen.domain.OperationException;
import org.joupen.repository.impl.GlobalAccessWindowRepositoryDbImpl;
import org.joupen.service.GlobalAccessWindowService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class GlobalAccessWindowDbRepositoryTest {
    private HikariDataSource dataSource;
    private GlobalAccessWindowRepositoryDbImpl repo;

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
        repo = new GlobalAccessWindowRepositoryDbImpl(new TransactionManager(manager));
    }

    @AfterEach
    void tearDown() {
        dataSource.close();
    }

    @Test
    void windowPersistsAcrossServiceRestartAndClosesEarly() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-30T12:00:00Z"), ZoneOffset.UTC);
        LocalDateTime now = LocalDateTime.of(2026, 12, 30, 12, 0);

        GlobalAccessWindowService firstInstance = new GlobalAccessWindowService(repo, clock);
        GlobalAccessWindow opened = firstInstance.open(now, now.plusDays(3), "New Year Event", "Admin");
        assertNotNull(opened.getId());

        // Simulate restart with a brand new service instance over the same DB
        GlobalAccessWindowService restartedInstance = new GlobalAccessWindowService(repo, clock);
        var active = restartedInstance.getActiveWindow(now.plusHours(1));
        assertTrue(active.isPresent());
        assertEquals(opened.getId(), active.get().getId());
        assertEquals("New Year Event", active.get().getReason());

        assertThrows(OperationException.class,
                () -> restartedInstance.open(now, now.plusDays(1), "Second", "Admin"));

        GlobalAccessWindow closed = restartedInstance.close("Finished early", "Admin2");
        assertEquals(opened.getId(), closed.getId());
        assertNotNull(closed.getClosedAt());
        assertEquals("Admin2", closed.getClosedBy());
        assertEquals("Finished early", closed.getCloseReason());

        GlobalAccessWindowService afterClose = new GlobalAccessWindowService(repo, clock);
        assertTrue(afterClose.getCurrentWindow(now.plusMinutes(5)).isEmpty());
        assertTrue(afterClose.getLatestWindow().isPresent());
        assertEquals(GlobalAccessWindow.Status.CLOSED, afterClose.getLatestWindow().get().statusAt(now.plusMinutes(5)));

        // After closing, a new window can be opened
        GlobalAccessWindow reopened = afterClose.open(now.plusHours(2), now.plusDays(1), "Next Event", "Admin");
        assertNotEquals(opened.getId(), reopened.getId());
    }
}
