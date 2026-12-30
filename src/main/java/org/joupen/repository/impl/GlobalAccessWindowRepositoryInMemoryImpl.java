package org.joupen.repository.impl;

import org.joupen.domain.GlobalAccessWindow;
import org.joupen.domain.OperationException;
import org.joupen.repository.GlobalAccessWindowRepository;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class GlobalAccessWindowRepositoryInMemoryImpl implements GlobalAccessWindowRepository {
    private final List<GlobalAccessWindow> windows = new ArrayList<>();
    private long nextId = 1;

    @Override
    public synchronized Optional<GlobalAccessWindow> findCurrent(LocalDateTime now) {
        for (int i = windows.size() - 1; i >= 0; i--) {
            GlobalAccessWindow window = windows.get(i);
            if (window.isOpenAt(now)) {
                return Optional.of(GlobalAccessWindow.snapshot(window));
            }
        }
        return Optional.empty();
    }

    @Override
    public synchronized Optional<GlobalAccessWindow> findLatest() {
        if (windows.isEmpty()) return Optional.empty();
        return Optional.of(GlobalAccessWindow.snapshot(windows.get(windows.size() - 1)));
    }

    @Override
    public synchronized GlobalAccessWindow create(GlobalAccessWindow window, LocalDateTime now) {
        if (findCurrent(now).isPresent()) {
            throw new OperationException("event-already-open");
        }
        GlobalAccessWindow stored = GlobalAccessWindow.snapshot(window);
        stored.setId(nextId++);
        windows.add(stored);
        return GlobalAccessWindow.snapshot(stored);
    }

    @Override
    public synchronized Optional<GlobalAccessWindow> closeCurrent(LocalDateTime closedAt, String closedBy, String closeReason) {
        for (int i = windows.size() - 1; i >= 0; i--) {
            GlobalAccessWindow window = windows.get(i);
            if (window.isOpenAt(closedAt)) {
                window.setClosedAt(closedAt);
                window.setClosedBy(closedBy);
                window.setCloseReason(closeReason);
                return Optional.of(GlobalAccessWindow.snapshot(window));
            }
        }
        return Optional.empty();
    }
}
