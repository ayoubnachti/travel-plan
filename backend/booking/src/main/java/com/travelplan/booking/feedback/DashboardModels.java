package com.travelplan.booking.feedback;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Answers of the L10 dashboards (TP-108). Every income covers the same 12 UTC
 * months, the current one included.
 */
final class DashboardModels {
    private DashboardModels() {
    }

    /** {@code month} is {@code YYYY-MM}. */
    record MonthIncome(String month, BigDecimal income) {
    }

    record ManagerDashboard(BigDecimal totalIncome, List<MonthIncome> monthlyIncome, long travelCount,
            long travelerCount, List<ManagerTravel> travels) {
    }

    record ManagerTravel(UUID travelId, String title, LocalDate startDate, LocalDate endDate, BigDecimal income,
            Double averageRating, long ratingCount) {
    }

    record AdminDashboard(List<MonthIncome> monthlyIncome, long travelCount, List<ManagerRank> managers,
            List<TopTravel> topTravels, List<RecentTravel> recentTravels) {
    }

    record ManagerRank(UUID managerId, double score, BigDecimal income, long completedTrips, Double averageRating,
            long ratingCount, long reportCount, long travelCount) {
    }

    record TopTravel(UUID travelId, String title, UUID managerId, BigDecimal income, Double averageRating,
            long ratingCount) {
    }

    record RecentTravel(UUID travelId, String title, UUID managerId, LocalDate startDate, LocalDate endDate) {
    }

    /**
     * One manager's raw numbers, before the score. {@code averageRating} is the
     * unrounded average, null without ratings.
     */
    record ManagerFigures(UUID managerId, long travelCount, BigDecimal income, long completedTrips,
            Double averageRating, long ratingCount, long reportCount) {
    }

    /**
     * The 12 months: {@code [from, to)} for bookings, {@code today} for "ended".
     */
    record Window(java.time.Instant from, java.time.Instant to, LocalDate firstDay, LocalDate today) {
    }
}
