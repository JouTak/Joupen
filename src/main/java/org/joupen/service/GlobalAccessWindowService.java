package org.joupen.service;

import org.joupen.domain.GlobalAccessWindow;
import org.joupen.domain.OperationException;
import org.joupen.repository.GlobalAccessWindowRepository;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Optional;

public class GlobalAccessWindowService {
    private final GlobalAccessWindowRepository repo;
    private final Clock clock;
    private boolean loaded;
    private GlobalAccessWindow cachedCurrent;

    public GlobalAccessWindowService(GlobalAccessWindowRepository repo) {
        this(repo, Clock.systemDefaultZone());
    }

    public GlobalAccessWindowService(GlobalAccessWindowRepository repo, Clock clock) {
        this.repo = repo;
        this.clock = clock;
    }

    public synchronized GlobalAccessWindow open(LocalDateTime startsAt, LocalDateTime endsAt, String reason, String initiator) {
        if (startsAt == null || endsAt == null) {
            throw new OperationException("invalid-window");
        }
        LocalDateTime now = now();
        LocalDateTime start = startsAt.withNano(0);
        LocalDateTime end = endsAt.withNano(0);
        if (!start.isBefore(end)) {
            throw new OperationException("invalid-window");
        }
        if (!end.isAfter(now)) {
            throw new OperationException("event-end-in-past");
        }
        String normalizedReason = normalizeText(reason, 1000);
        String normalizedInitiator = normalizeText(initiator, 128);

        GlobalAccessWindow window = GlobalAccessWindow.builder()
                .startsAt(start)
                .endsAt(end)
                .reason(normalizedReason)
                .createdBy(normalizedInitiator)
                .createdAt(now)
                .build();
        GlobalAccessWindow created = repo.create(window, now);
        cachedCurrent = GlobalAccessWindow.snapshot(created);
        loaded = true;
        return created;
    }

    public synchronized GlobalAccessWindow close(String reason, String initiator) {
        LocalDateTime now = now();
        String normalizedReason = normalizeText(reason, 1000);
        String normalizedInitiator = normalizeText(initiator, 128);

        GlobalAccessWindow closed = repo.closeCurrent(now, normalizedInitiator, normalizedReason)
                .orElseThrow(() -> new OperationException("event-not-open"));
        cachedCurrent = null;
        loaded = true;
        return closed;
    }

    public Optional<GlobalAccessWindow> getActiveWindow() {
        return getActiveWindow(now());
    }

    public synchronized Optional<GlobalAccessWindow> getActiveWindow(LocalDateTime now) {
        Optional<GlobalAccessWindow> current = getCurrentWindow(now);
        return current.filter(window -> window.isActiveAt(now));
    }

    public boolean isActive(LocalDateTime now) {
        return getActiveWindow(now).isPresent();
    }

    public synchronized Optional<GlobalAccessWindow> getCurrentWindow(LocalDateTime now) {
        if (!loaded) {
            cachedCurrent = repo.findCurrent(now).map(GlobalAccessWindow::snapshot).orElse(null);
            loaded = true;
        } else if (cachedCurrent != null && !cachedCurrent.isOpenAt(now)) {
            cachedCurrent = null;
        }
        return Optional.ofNullable(GlobalAccessWindow.snapshot(cachedCurrent));
    }

    public Optional<GlobalAccessWindow> getLatestWindow() {
        return repo.findLatest();
    }

    public LocalDateTime now() {
        return LocalDateTime.now(clock).withNano(0);
    }

    private String normalizeText(String value, int maxLength) {
        if (value == null || value.isBlank()) return null;
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw new OperationException("invalid-metadata");
        }
        return trimmed;
    }
}
