package org.joupen.domain;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.joupen.enums.UUIDTypes.INITIAL_UUID;

@Getter
@Setter
@AllArgsConstructor
@NoArgsConstructor
public class PlayerEntity {
    private Long id;
    private UUID uuid;
    private String name;
    private LocalDateTime validUntil;
    private LocalDateTime lastProlongDate;
    private Boolean paid;
    private Boolean approved;
    private LocalDateTime temporaryAccessFrom;
    private LocalDateTime temporaryAccessUntil;
    private Long pendingSeconds;
    private Boolean hasJoined;

    public PlayerEntity(Long id, UUID uuid, String name, LocalDateTime validUntil, LocalDateTime lastProlongDate,
                        Boolean paid, Boolean approved, LocalDateTime temporaryAccessFrom, LocalDateTime temporaryAccessUntil) {
        this(id, uuid, name, validUntil, lastProlongDate, paid, approved, temporaryAccessFrom, temporaryAccessUntil,
                0L, isBoundUuid(uuid));
    }

    public PlayerEntity(Long id, UUID uuid, String name, LocalDateTime validUntil, LocalDateTime lastProlongDate,
                        Boolean paid) {
        this(id, uuid, name, validUntil, lastProlongDate, paid, false, null, null, 0L, isBoundUuid(uuid));
    }

    public PlayerEntity(String name, boolean paid, UUID uuid, LocalDateTime validUntil, LocalDateTime lastProlongDate) {
        this(null, uuid, name, validUntil, lastProlongDate, paid, false, null, null, 0L, isBoundUuid(uuid));
    }

    public long pendingSecondsOrZero() {
        return pendingSeconds == null ? 0L : pendingSeconds;
    }

    public boolean hasJoinedOrBound() {
        if (hasJoined != null) return hasJoined;
        return isBoundUuid(uuid);
    }

    private static boolean isBoundUuid(UUID uuid) {
        return uuid != null && !INITIAL_UUID.getUuid().equals(uuid);
    }
}
