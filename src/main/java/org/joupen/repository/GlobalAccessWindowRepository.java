package org.joupen.repository;

import org.joupen.domain.GlobalAccessWindow;

import java.time.LocalDateTime;
import java.util.Optional;

public interface GlobalAccessWindowRepository {
    Optional<GlobalAccessWindow> findCurrent(LocalDateTime now);

    Optional<GlobalAccessWindow> findLatest();

    GlobalAccessWindow create(GlobalAccessWindow window, LocalDateTime now);

    Optional<GlobalAccessWindow> closeCurrent(LocalDateTime closedAt, String closedBy, String closeReason);
}
