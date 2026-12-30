package org.joupen.service;

import org.joupen.domain.PlayerEntity;

import java.time.LocalDateTime;
import java.util.Optional;

public class PlayerAccessService {

    public AccessDecision evaluate(Optional<PlayerEntity> player, boolean hasPlayedBefore, LocalDateTime now) {
        return evaluate(player, hasPlayedBefore, false, now);
    }

    public AccessDecision evaluate(Optional<PlayerEntity> player, boolean hasPlayedBefore,
                                   boolean globalWindowActive, LocalDateTime now) {
        if (player.isEmpty() || !Boolean.TRUE.equals(player.get().getApproved())) {
            return AccessDecision.APPROVAL_REQUIRED;
        }

        PlayerEntity entity = player.get();
        if (isPassActive(entity, now)
                || hasPendingPass(entity)
                || globalWindowActive
                || hasPlayedBefore && isTemporaryAccessActive(entity, now)) {
            return AccessDecision.ALLOWED;
        }

        return AccessDecision.PASS_REQUIRED;
    }

    public boolean hasPendingPass(PlayerEntity player) {
        return player != null && player.pendingSecondsOrZero() > 0;
    }

    public boolean isPaidActive(PlayerEntity player, LocalDateTime now) {
        return player != null && Boolean.TRUE.equals(player.getPaid())
                && (isPassActive(player, now) || hasPendingPass(player));
    }

    private boolean isPassActive(PlayerEntity player, LocalDateTime now) {
        return player.getValidUntil() != null && player.getValidUntil().isAfter(now);
    }

    private boolean isTemporaryAccessActive(PlayerEntity player, LocalDateTime now) {
        LocalDateTime from = player.getTemporaryAccessFrom();
        LocalDateTime until = player.getTemporaryAccessUntil();
        return from != null && until != null && !from.isAfter(now) && until.isAfter(now);
    }

    public boolean shouldGrantTemporaryBonus(PlayerEntity player, LocalDateTime now) {
        return shouldGrantTemporaryBonus(player, false, now);
    }

    public boolean shouldGrantTemporaryBonus(PlayerEntity player, boolean globalWindowActive, LocalDateTime now) {
        return isPassActive(player, now) && (globalWindowActive || isTemporaryAccessActive(player, now));
    }
}
