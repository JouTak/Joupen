package service;

import org.joupen.domain.GlobalAccessWindow;
import org.joupen.domain.OperationException;
import org.joupen.repository.impl.GlobalAccessWindowRepositoryInMemoryImpl;
import org.joupen.service.GlobalAccessWindowService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.*;

class GlobalAccessWindowServiceTest {
    private GlobalAccessWindowRepositoryInMemoryImpl repo;
    private LocalDateTime now;

    @BeforeEach
    void setUp() {
        repo = new GlobalAccessWindowRepositoryInMemoryImpl();
        now = LocalDateTime.of(2026, 12, 30, 12, 0);
    }

    @Test
    void scheduledWindowBecomesActiveAndThenExpires() {
        GlobalAccessWindowService service = at("2026-12-30T12:00:00Z");
        GlobalAccessWindow window = service.open(now.plusHours(2), now.plusDays(1), "Event", "Admin");

        assertEquals(GlobalAccessWindow.Status.SCHEDULED, window.statusAt(now));
        assertFalse(service.isActive(now));
        assertTrue(service.getCurrentWindow(now).isPresent());

        assertTrue(service.isActive(now.plusHours(2)));
        assertTrue(service.isActive(now.plusHours(10)));
        assertFalse(service.isActive(now.plusDays(1)));
        assertTrue(service.getCurrentWindow(now.plusDays(1)).isEmpty());
    }

    @Test
    void rejectsInvalidBoundsAndConcurrentWindows() {
        GlobalAccessWindowService service = at("2026-12-30T12:00:00Z");

        assertThrows(OperationException.class, () -> service.open(now, now, null, "Admin"));
        assertThrows(OperationException.class, () -> service.open(now.plusHours(1), now, null, "Admin"));
        assertThrows(OperationException.class, () -> service.open(now.minusDays(2), now.minusDays(1), null, "Admin"));

        service.open(now, now.plusDays(1), "First", "Admin");
        assertThrows(OperationException.class, () -> service.open(now, now.plusDays(2), "Second", "Admin"));
    }

    @Test
    void closeWhenNoWindowThrowsNotOpen() {
        GlobalAccessWindowService service = at("2026-12-30T12:00:00Z");
        assertThrows(OperationException.class, () -> service.close(null, "Admin"));

        service.open(now, now.plusDays(1), "Event", "Admin");
        service.close("Done", "Admin");
        assertFalse(service.isActive(now));
        assertThrows(OperationException.class, () -> service.close(null, "Admin"));
    }

    private GlobalAccessWindowService at(String instant) {
        return new GlobalAccessWindowService(repo, Clock.fixed(Instant.parse(instant), ZoneOffset.UTC));
    }
}
