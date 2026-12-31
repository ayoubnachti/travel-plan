package com.travelplan.booking.feedback;

import static com.travelplan.booking.feedback.DashboardModels.AdminDashboard;
import static com.travelplan.booking.feedback.DashboardModels.ManagerDashboard;
import static com.travelplan.booking.feedback.DashboardModels.ManagerFigures;
import static com.travelplan.booking.feedback.DashboardModels.ManagerRank;
import static com.travelplan.booking.feedback.DashboardModels.ManagerTravel;
import static com.travelplan.booking.feedback.DashboardModels.MonthIncome;
import static com.travelplan.booking.feedback.DashboardModels.TopTravel;
import static com.travelplan.booking.feedback.DashboardModels.Window;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * The manager and admin dashboards (L10, TP-108). Income covers the last 12 UTC
 * months, the current one included, from the {@link Clock}.
 */
@Service
class DashboardStatsService {
    static final int MONTHS = 12;
    private static final int TOP_TRAVELS = 5;
    private static final int RECENT_TRAVELS = 10;

    private final DashboardStatsRepository stats;
    private final Clock clock;

    DashboardStatsService(DashboardStatsRepository stats, Clock clock) {
        this.stats = stats;
        this.clock = clock;
    }

    ManagerDashboard manager(UUID managerId) {
        Window window = window();
        List<MonthIncome> months = months(window, stats.monthlyIncome(window, managerId));
        BigDecimal total = months.stream().map(MonthIncome::income).reduce(money(BigDecimal.ZERO), BigDecimal::add);
        List<ManagerTravel> travels = stats
                .managerTravels(window, managerId).stream().map(t -> new ManagerTravel(t.travelId(), t.title(),
                        t.startDate(), t.endDate(), money(t.income()), rounded(t.averageRating()), t.ratingCount()))
                .toList();
        return new ManagerDashboard(total, months, travels.size(), stats.travelerCount(managerId), travels);
    }

    AdminDashboard admin() {
        Window window = window();
        List<TopTravel> top = stats.topTravels(window, TOP_TRAVELS).stream().map(t -> new TopTravel(t.travelId(),
                t.title(), t.managerId(), money(t.income()), rounded(t.averageRating()), t.ratingCount())).toList();
        return new AdminDashboard(months(window, stats.monthlyIncome(window, null)), stats.travelCount(),
                rank(stats.managerFigures(window)), top, stats.recentTravels(RECENT_TRAVELS));
    }

    /** Scores every manager against the best ones, best score first. */
    static List<ManagerRank> rank(List<ManagerFigures> figures) {
        BigDecimal bestIncome = figures.stream().map(ManagerFigures::income).max(Comparator.naturalOrder())
                .orElse(BigDecimal.ZERO);
        long mostTrips = figures.stream().mapToLong(ManagerFigures::completedTrips).max().orElse(0);
        List<ManagerRank> ranks = new ArrayList<>();
        for (ManagerFigures f : figures) {
            ranks.add(
                    new ManagerRank(f.managerId(),
                            score(f.averageRating(), f.income(), bestIncome, f.completedTrips(), mostTrips,
                                    f.reportCount()),
                            money(f.income()), f.completedTrips(), rounded(f.averageRating()), f.ratingCount(),
                            f.reportCount(), f.travelCount()));
        }
        // Same score: higher income, then the id as text.
        ranks.sort(Comparator.comparingDouble(ManagerRank::score).reversed()
                .thenComparing(ManagerRank::income, Comparator.reverseOrder())
                .thenComparing(rank -> rank.managerId().toString()));
        return ranks;
    }

    /**
     * Manager score, 0 to 100 with one decimal:
     * {@code 50R + 30I + 20T - 10 x min(C, 5)}.
     * <ul>
     * <li>R: average rating / 5 (0 without ratings)</li>
     * <li>I: income / the best manager's income (0 when nobody earned)</li>
     * <li>T: completed trips / the most completed trips (0 when nobody completed
     * one)</li>
     * <li>C: reports with target MANAGER on this person; at most 5 count, so at
     * most 50 points are lost</li>
     * </ul>
     */
    static double score(Double averageRating, BigDecimal income, BigDecimal bestIncome, long completedTrips,
            long mostCompletedTrips, long reports) {
        double r = averageRating == null ? 0 : averageRating / 5;
        double i = bestIncome.signum() <= 0 ? 0 : income.doubleValue() / bestIncome.doubleValue();
        double t = mostCompletedTrips <= 0 ? 0 : (double) completedTrips / mostCompletedTrips;
        double raw = 50 * r + 30 * i + 20 * t - 10 * Math.min(reports, 5);
        double bounded = Math.max(0, Math.min(100, raw));
        return BigDecimal.valueOf(bounded).setScale(1, RoundingMode.HALF_UP).doubleValue();
    }

    private Window window() {
        YearMonth current = YearMonth.now(clock.withZone(ZoneOffset.UTC));
        LocalDate firstDay = current.minusMonths(MONTHS - 1L).atDay(1);
        return new Window(firstDay.atStartOfDay(ZoneOffset.UTC).toInstant(),
                current.plusMonths(1).atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant(), firstDay,
                LocalDate.now(clock.withZone(ZoneOffset.UTC)));
    }

    /** The 12 months oldest first, 0 where nothing was paid. */
    private static List<MonthIncome> months(Window window, Map<String, BigDecimal> income) {
        YearMonth first = YearMonth.from(window.firstDay());
        List<MonthIncome> months = new ArrayList<>(MONTHS);
        for (int n = 0; n < MONTHS; n++) {
            String month = first.plusMonths(n).toString();
            months.add(new MonthIncome(month, money(income.getOrDefault(month, BigDecimal.ZERO))));
        }
        return months;
    }

    private static BigDecimal money(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.HALF_UP);
    }

    /** Two decimals for display; null stays null (no ratings). */
    private static Double rounded(Double average) {
        return average == null ? null : BigDecimal.valueOf(average).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }
}
