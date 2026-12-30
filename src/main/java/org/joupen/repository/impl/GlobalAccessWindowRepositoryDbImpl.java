package org.joupen.repository.impl;

import org.joupen.database.TransactionManager;
import org.joupen.domain.GlobalAccessWindow;
import org.joupen.domain.OperationException;
import org.joupen.jooq.generated.tables.records.GlobalAccessWindowsRecord;
import org.joupen.repository.GlobalAccessWindowRepository;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.joupen.jooq.generated.tables.GlobalAccessWindows.GLOBAL_ACCESS_WINDOWS;
import static org.joupen.jooq.generated.tables.OperationLock.OPERATION_LOCK;

public class GlobalAccessWindowRepositoryDbImpl implements GlobalAccessWindowRepository {
    private final TransactionManager transactionManager;

    public GlobalAccessWindowRepositoryDbImpl(TransactionManager transactionManager) {
        this.transactionManager = transactionManager;
    }

    @Override
    public Optional<GlobalAccessWindow> findCurrent(LocalDateTime now) {
        return transactionManager.executeInTransactionWithResult(txDsl ->
                txDsl.selectFrom(GLOBAL_ACCESS_WINDOWS)
                        .where(GLOBAL_ACCESS_WINDOWS.CLOSED_AT.isNull())
                        .and(GLOBAL_ACCESS_WINDOWS.ENDS_AT.gt(now))
                        .orderBy(GLOBAL_ACCESS_WINDOWS.ID.desc())
                        .limit(1)
                        .fetchOptional(this::map)
        );
    }

    @Override
    public Optional<GlobalAccessWindow> findLatest() {
        return transactionManager.executeInTransactionWithResult(txDsl ->
                txDsl.selectFrom(GLOBAL_ACCESS_WINDOWS)
                        .orderBy(GLOBAL_ACCESS_WINDOWS.ID.desc())
                        .limit(1)
                        .fetchOptional(this::map)
        );
    }

    @Override
    public GlobalAccessWindow create(GlobalAccessWindow window, LocalDateTime now) {
        return transactionManager.executeInTransactionWithResult(txDsl -> {
            txDsl.selectFrom(OPERATION_LOCK).where(OPERATION_LOCK.ID.eq(1)).forUpdate().fetchSingle();
            boolean hasOpen = txDsl.fetchExists(
                    GLOBAL_ACCESS_WINDOWS,
                    GLOBAL_ACCESS_WINDOWS.CLOSED_AT.isNull().and(GLOBAL_ACCESS_WINDOWS.ENDS_AT.gt(now))
            );
            if (hasOpen) {
                throw new OperationException("event-already-open");
            }
            GlobalAccessWindowsRecord record = txDsl.newRecord(GLOBAL_ACCESS_WINDOWS);
            record.setStartsAt(window.getStartsAt());
            record.setEndsAt(window.getEndsAt());
            record.setClosedAt(window.getClosedAt());
            record.setReason(window.getReason());
            record.setCreatedBy(window.getCreatedBy());
            record.setCreatedAt(window.getCreatedAt());
            record.setClosedBy(window.getClosedBy());
            record.setCloseReason(window.getCloseReason());
            record.insert();
            return map(record);
        });
    }

    @Override
    public Optional<GlobalAccessWindow> closeCurrent(LocalDateTime closedAt, String closedBy, String closeReason) {
        return transactionManager.executeInTransactionWithResult(txDsl -> {
            txDsl.selectFrom(OPERATION_LOCK).where(OPERATION_LOCK.ID.eq(1)).forUpdate().fetchSingle();
            Optional<GlobalAccessWindowsRecord> current = txDsl.selectFrom(GLOBAL_ACCESS_WINDOWS)
                    .where(GLOBAL_ACCESS_WINDOWS.CLOSED_AT.isNull())
                    .and(GLOBAL_ACCESS_WINDOWS.ENDS_AT.gt(closedAt))
                    .orderBy(GLOBAL_ACCESS_WINDOWS.ID.desc())
                    .limit(1)
                    .fetchOptional();
            if (current.isEmpty()) {
                return Optional.empty();
            }
            GlobalAccessWindowsRecord record = current.get();
            record.setClosedAt(closedAt);
            record.setClosedBy(closedBy);
            record.setCloseReason(closeReason);
            record.update();
            return Optional.of(map(record));
        });
    }

    private GlobalAccessWindow map(GlobalAccessWindowsRecord record) {
        return GlobalAccessWindow.builder()
                .id(record.getId())
                .startsAt(record.getStartsAt())
                .endsAt(record.getEndsAt())
                .closedAt(record.getClosedAt())
                .reason(record.getReason())
                .createdBy(record.getCreatedBy())
                .createdAt(record.getCreatedAt())
                .closedBy(record.getClosedBy())
                .closeReason(record.getCloseReason())
                .build();
    }
}
