package utilstest;

import org.joupen.utils.TimeUtils;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

public class TimeUtilsTest {

    @Test
    void parseDuration_m_d_h_mi_combo() {
        Duration d = TimeUtils.parseDuration("1m2d3h4mi");
        // 1m = 30d
        assertEquals(Duration.ofDays(30).plusDays(2).plusHours(3).plusMinutes(4), d);
    }

    @Test
    void parseDuration_caseInsensitive_andLegacyMonthAlias() {
        assertEquals(Duration.ofDays(60), TimeUtils.parseDuration("2M"));
        assertEquals(Duration.ofDays(60), TimeUtils.parseDuration("2MO"));
        assertEquals(Duration.ofMinutes(45), TimeUtils.parseDuration("45MI"));
    }

    @Test
    void parseDuration_invalid_shouldThrow() {
        assertThrows(IllegalArgumentException.class, () -> TimeUtils.parseDuration("abc"));
        assertThrows(IllegalArgumentException.class, () -> TimeUtils.parseDuration(""));
        assertThrows(IllegalArgumentException.class, () -> TimeUtils.parseDuration("-3d"));
        assertThrows(IllegalArgumentException.class, () -> TimeUtils.parseDuration("3days"));
        assertThrows(IllegalArgumentException.class, () -> TimeUtils.parseDuration("3d-junk"));
    }

    @Test
    void adjustmentsPreserveSign() {
        assertEquals(Duration.ofDays(-3), TimeUtils.parseAdjustment("-3d"));
        assertEquals(Duration.ofHours(12), TimeUtils.parseAdjustment("+12h"));
        assertEquals(Duration.ofDays(30).plusMinutes(15), TimeUtils.parseAdjustment("+1m15mi"));
        assertEquals(Duration.ofMinutes(-30), TimeUtils.parseAdjustment("-30mi"));
        assertEquals("-3d", TimeUtils.formatDuration(Duration.ofDays(-3)));
    }

    @Test
    void overflowingAmountsCannotChangeSign() {
        assertEquals(Duration.ofMinutes(4294967294L), TimeUtils.parseDuration("2147483647mi2147483647mi"));
        assertThrows(ArithmeticException.class, () -> TimeUtils.parseAdjustment("-9223372036854775807d"));
        assertThrows(ArithmeticException.class, () -> TimeUtils.parseAdjustment("9223372036854775807mi1mi"));
    }

    @Test
    void formatDuration_shouldRoundTripTypical() {
        Duration d = Duration.ofDays(61).plusHours(5).plusMinutes(7); // 2m (60d) +1d +5h +7mi
        String s = TimeUtils.formatDuration(d);
        assertTrue(s.contains("2m"));
        assertTrue(s.contains("1d"));
        assertTrue(s.contains("5h"));
        assertTrue(s.contains("7mi"));
    }
}
