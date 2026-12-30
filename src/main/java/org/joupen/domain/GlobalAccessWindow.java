package org.joupen.domain;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class GlobalAccessWindow {
    private Long id;
    private LocalDateTime startsAt;
    private LocalDateTime endsAt;
    private LocalDateTime closedAt;
    private String reason;
    private String createdBy;
    private LocalDateTime createdAt;
    private String closedBy;
    private String closeReason;

    public Status statusAt(LocalDateTime now) {
        if (closedAt != null) return Status.CLOSED;
        if (now.isBefore(startsAt)) return Status.SCHEDULED;
        if (now.isBefore(endsAt)) return Status.ACTIVE;
        return Status.EXPIRED;
    }

    public boolean isActiveAt(LocalDateTime now) {
        return statusAt(now) == Status.ACTIVE;
    }

    public boolean isOpenAt(LocalDateTime now) {
        return closedAt == null && now.isBefore(endsAt);
    }

    public static GlobalAccessWindow snapshot(GlobalAccessWindow window) {
        if (window == null) return null;
        return GlobalAccessWindow.builder()
                .id(window.getId())
                .startsAt(window.getStartsAt())
                .endsAt(window.getEndsAt())
                .closedAt(window.getClosedAt())
                .reason(window.getReason())
                .createdBy(window.getCreatedBy())
                .createdAt(window.getCreatedAt())
                .closedBy(window.getClosedBy())
                .closeReason(window.getCloseReason())
                .build();
    }

    public enum Status {
        SCHEDULED,
        ACTIVE,
        EXPIRED,
        CLOSED
    }
}
