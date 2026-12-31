package com.travelplan.booking.feedback;

import static com.travelplan.booking.feedback.DashboardStatsService.rank;
import static com.travelplan.booking.feedback.DashboardStatsService.score;
import static org.assertj.core.api.Assertions.assertThat;

import com.travelplan.booking.feedback.DashboardModels.ManagerFigures;
import com.travelplan.booking.feedback.DashboardModels.ManagerRank;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class DashboardScoreTest {
    private static final BigDecimal BEST = new BigDecimal("1000.00");

    @Test
    void fourStarsHalfTheBestIncomeMostTripsAndOneReportGive65() {
        assertThat(score(4.0, new BigDecimal("500.00"), BEST, 3, 3, 1)).isEqualTo(65.0);
    }

    @Test
    void noDataGivesZero() {
        assertThat(score(null, BigDecimal.ZERO, BigDecimal.ZERO, 0, 0, 0)).isEqualTo(0.0);
    }

    @Test
    void sixReportsCostFiftyPoints() {
        assertThat(score(5.0, BEST, BEST, 2, 2, 0)).isEqualTo(100.0);
        assertThat(score(5.0, BEST, BEST, 2, 2, 6)).isEqualTo(50.0);
        assertThat(score(5.0, BEST, BEST, 2, 2, 5)).isEqualTo(50.0);
    }

    @Test
    void neverBelowZero() {
        assertThat(score(1.0, BigDecimal.ZERO, BEST, 0, 4, 3)).isEqualTo(0.0);
    }

    @Test
    void roundsToOneDecimal() {
        // 50 x 3/5 + 30 x 300/350 + 20 x 1 - 20 = 55.714...
        assertThat(score(3.0, new BigDecimal("300.00"), new BigDecimal("350.00"), 1, 1, 2)).isEqualTo(55.7);
    }

    @Test
    void sameScoreRanksHigherIncomeThenId() {
        UUID a = UUID.fromString("00000000-0000-0000-0000-00000000000a");
        UUID b = UUID.fromString("00000000-0000-0000-0000-00000000000b");
        UUID c = UUID.fromString("00000000-0000-0000-0000-00000000000c");
        UUID best = UUID.fromString("00000000-0000-0000-0000-0000000000ff");
        // b and c: 50 x 1 = 50; a: 50 x 0.6 + 30 x 0.666... = 50.0 with more income.
        List<ManagerRank> ranks = rank(List.of(figures(c, "0.00", 5.0), figures(b, "0.00", 5.0),
                figures(a, "200.00", 3.0), figures(best, "300.00", 5.0)));
        assertThat(ranks).extracting(ManagerRank::managerId).containsExactly(best, a, b, c);
        assertThat(ranks).extracting(ManagerRank::score).containsExactly(80.0, 50.0, 50.0, 50.0);
    }

    @Test
    void noManagersGiveAnEmptyRanking() {
        assertThat(rank(List.of())).isEmpty();
    }

    private static ManagerFigures figures(UUID id, String income, double rating) {
        return new ManagerFigures(id, 1, new BigDecimal(income), 0, rating, 1, 0);
    }
}
