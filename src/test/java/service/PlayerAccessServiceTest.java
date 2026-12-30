package service;

import org.joupen.domain.PlayerEntity;
import org.joupen.service.AccessDecision;
import org.joupen.service.PlayerAccessService;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlayerAccessServiceTest {
    private final PlayerAccessService service = new PlayerAccessService();
    private final LocalDateTime now = LocalDateTime.of(2026, 8, 27, 12, 0);

    @Test
    void missingPlayer_shouldRequireApproval() {
        assertEquals(AccessDecision.APPROVAL_REQUIRED, service.evaluate(Optional.empty(), false, now));
    }

    @Test
    void unapprovedPlayerWithActivePass_shouldRequireApproval() {
        PlayerEntity player = approvedPlayer();
        player.setApproved(false);
        player.setValidUntil(now.plusDays(1));

        assertEquals(AccessDecision.APPROVAL_REQUIRED, service.evaluate(Optional.of(player), true, now));
    }

    @Test
    void approvedPlayerWithActivePass_shouldBeAllowed() {
        PlayerEntity player = approvedPlayer();
        player.setValidUntil(now.plusDays(1));

        assertEquals(AccessDecision.ALLOWED, service.evaluate(Optional.of(player), false, now));
    }

    @Test
    void returningPlayerWithTemporaryAccess_shouldBeAllowed() {
        PlayerEntity player = approvedPlayer();
        player.setTemporaryAccessFrom(now.minusHours(1));
        player.setTemporaryAccessUntil(now.plusHours(1));

        assertEquals(AccessDecision.ALLOWED, service.evaluate(Optional.of(player), true, now));
    }

    @Test
    void newPlayerWithTemporaryAccess_shouldRequirePass() {
        PlayerEntity player = approvedPlayer();
        player.setTemporaryAccessFrom(now.minusHours(1));
        player.setTemporaryAccessUntil(now.plusHours(1));

        assertEquals(AccessDecision.PASS_REQUIRED, service.evaluate(Optional.of(player), false, now));
    }

    @Test
    void temporaryAccessBeforeWindow_shouldRequirePass() {
        PlayerEntity player = approvedPlayer();
        player.setTemporaryAccessFrom(now.plusMinutes(1));
        player.setTemporaryAccessUntil(now.plusHours(1));

        assertEquals(AccessDecision.PASS_REQUIRED, service.evaluate(Optional.of(player), true, now));
    }

    @Test
    void temporaryAccessAfterWindow_shouldRequirePass() {
        PlayerEntity player = approvedPlayer();
        player.setTemporaryAccessFrom(now.minusHours(2));
        player.setTemporaryAccessUntil(now);

        assertEquals(AccessDecision.PASS_REQUIRED, service.evaluate(Optional.of(player), true, now));
    }

    @Test
    void approvedPlayerWithPendingPass_shouldBeAllowedAndCountAsPaidIfPurchased() {
        PlayerEntity player = approvedPlayer();
        player.setPendingSeconds(86400L * 30);
        player.setPaid(true);

        assertEquals(AccessDecision.ALLOWED, service.evaluate(Optional.of(player), false, now));
        assertTrue(service.hasPendingPass(player));
        assertTrue(service.isPaidActive(player, now));
    }

    @Test
    void expiredPaidPass_isNotPaidActive() {
        PlayerEntity player = approvedPlayer();
        player.setValidUntil(now.minusMinutes(1));
        player.setPaid(true);

        assertFalse(service.isPaidActive(player, now));
    }

    @Test
    void globalWindowAllowsApprovedNewAndExpiredPlayersWithoutBonus() {
        PlayerEntity newPlayer = approvedPlayer();
        assertEquals(AccessDecision.ALLOWED, service.evaluate(Optional.of(newPlayer), false, true, now));
        assertFalse(service.shouldGrantTemporaryBonus(newPlayer, true, now));

        PlayerEntity expiredPlayer = approvedPlayer();
        expiredPlayer.setValidUntil(now.minusDays(1));
        assertEquals(AccessDecision.ALLOWED, service.evaluate(Optional.of(expiredPlayer), true, true, now));
        assertFalse(service.shouldGrantTemporaryBonus(expiredPlayer, true, now));
    }

    @Test
    void globalWindowStillRequiresApproval() {
        assertEquals(AccessDecision.APPROVAL_REQUIRED, service.evaluate(Optional.empty(), false, true, now));

        PlayerEntity unapproved = approvedPlayer();
        unapproved.setApproved(false);
        assertEquals(AccessDecision.APPROVAL_REQUIRED, service.evaluate(Optional.of(unapproved), true, true, now));
    }

    @Test
    void globalWindowGrantsBonusOnlyToPlayersWithActivePass() {
        PlayerEntity activePassPlayer = approvedPlayer();
        activePassPlayer.setValidUntil(now.plusDays(5));

        assertEquals(AccessDecision.ALLOWED, service.evaluate(Optional.of(activePassPlayer), false, true, now));
        assertTrue(service.shouldGrantTemporaryBonus(activePassPlayer, true, now));
    }

    private PlayerEntity approvedPlayer() {
        PlayerEntity player = new PlayerEntity();
        player.setApproved(true);
        return player;
    }
}
