package com.travelplan.booking.feedback;

import static com.travelplan.booking.feedback.DashboardModels.ManagerFigures;
import static com.travelplan.booking.feedback.DashboardModels.ManagerTravel;
import static com.travelplan.booking.feedback.DashboardModels.RecentTravel;
import static com.travelplan.booking.feedback.DashboardModels.TopTravel;
import static com.travelplan.booking.feedback.DashboardModels.Window;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * Plain SQL for the L10 dashboards (TP-108). Each method is one query, whatever
 * the number of managers or travels. Deleted travels (deleted_at set) are left
 * out everywhere; income is amount_paid of CONFIRMED bookings created inside
 * the window.
 */
@Repository
class DashboardStatsRepository {
    /**
     * Every travel that is not deleted, with its income in the window and its
     * ratings. Parameters: window start, window end. MANAGER_TRAVELS and
     * TOP_TRAVELS build on it.
     */
    private static final String TRAVELS = """
            select c.travel_id, c.title, c.start_date, c.end_date, c.manager_id,
                   coalesce(i.income, 0) income, r.average, coalesce(r.ratings, 0) ratings
            from travel_copies c
            left join lateral (select sum(b.amount_paid) income from bookings b
                               where b.travel_id = c.travel_id and b.status = 'CONFIRMED'
                                 and b.created_at >= ? and b.created_at < ?) i on true
            left join lateral (select avg(f.rating)::float8 average, count(*) ratings from feedback f
                               where f.travel_id = c.travel_id) r on true
            where c.deleted_at is null
            """;

    /** {@link #TRAVELS} of one manager, latest start first. Then: manager id. */
    private static final String MANAGER_TRAVELS = TRAVELS
            + " and c.manager_id = ? order by c.start_date desc, c.travel_id";

    /** {@link #TRAVELS} with income, best first. Then: limit. */
    private static final String TOP_TRAVELS = "select * from (" + TRAVELS + ") x where x.income > 0 "
            + "order by x.income desc, x.start_date desc, x.travel_id limit ?";

    /**
     * CONFIRMED income per UTC month of travels that are not deleted. Parameters:
     * window start, window end.
     */
    private static final String MONTHLY_INCOME = """
            select to_char(b.created_at at time zone 'UTC', 'YYYY-MM') year_month, sum(b.amount_paid) income
            from bookings b join travel_copies c on c.travel_id = b.travel_id
            where b.status = 'CONFIRMED' and c.deleted_at is null and b.created_at >= ? and b.created_at < ?
            group by 1
            """;

    /**
     * {@link #MONTHLY_INCOME} for one manager. Parameters: window start, window
     * end, manager id.
     */
    private static final String MANAGER_MONTHLY_INCOME = """
            select to_char(b.created_at at time zone 'UTC', 'YYYY-MM') year_month, sum(b.amount_paid) income
            from bookings b join travel_copies c on c.travel_id = b.travel_id
            where b.status = 'CONFIRMED' and c.deleted_at is null and b.created_at >= ? and b.created_at < ?
              and c.manager_id = ?
            group by 1
            """;

    private final JdbcTemplate jdbc;

    DashboardStatsRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Income per {@code YYYY-MM} (UTC), of every manager when {@code managerId} is
     * null; months without income are missing.
     */
    Map<String, BigDecimal> monthlyIncome(Window window, UUID managerId) {
        RowMapper<Map.Entry<String, BigDecimal>> month = (rs, row) -> Map.entry(rs.getString("year_month"), income(rs));
        List<Map.Entry<String, BigDecimal>> rows = managerId == null
                ? jdbc.query(MONTHLY_INCOME, month, from(window), to(window))
                : jdbc.query(MANAGER_MONTHLY_INCOME, month, from(window), to(window), managerId);
        return rows.stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    /** The manager's travels, latest start first. */
    List<ManagerTravel> managerTravels(Window window, UUID managerId) {
        return jdbc.query(MANAGER_TRAVELS, (rs, row) -> new ManagerTravel(id(rs), title(rs), startDate(rs), endDate(rs),
                income(rs), average(rs), ratings(rs)), from(window), to(window), managerId);
    }

    /** Distinct travelers with a CONFIRMED booking on the manager's travels. */
    long travelerCount(UUID managerId) {
        return Objects.requireNonNull(jdbc.queryForObject("""
                select count(distinct b.user_id) from bookings b join travel_copies c on c.travel_id = b.travel_id
                where c.manager_id = ? and c.deleted_at is null and b.user_id is not null and b.status = 'CONFIRMED'
                """, Long.class, managerId), "Expected a non-null traveler count.");
    }

    long travelCount() {
        return Objects.requireNonNull(
                jdbc.queryForObject("select count(*) from travel_copies where deleted_at is null", Long.class),
                "Expected a non-null travel count.");
    }

    /**
     * One row per manager with at least one travel that is not deleted. A completed
     * trip ended inside the window, before today, and has a CONFIRMED booking.
     * Reports count those with target MANAGER on this person.
     */
    List<ManagerFigures> managerFigures(Window window) {
        return jdbc.query("""
                with t as (select travel_id, manager_id, end_date from travel_copies where deleted_at is null),
                counts as (select manager_id, count(*) travels from t group by manager_id),
                income as (select t.manager_id, sum(b.amount_paid) income from bookings b join t using (travel_id)
                           where b.status = 'CONFIRMED' and b.created_at >= ? and b.created_at < ?
                           group by t.manager_id),
                ratings as (select t.manager_id, avg(f.rating)::float8 average, count(*) ratings
                            from feedback f join t using (travel_id) group by t.manager_id),
                completed as (select t.manager_id, count(*) trips from t
                              where t.end_date >= ? and t.end_date < ?
                                and exists (select 1 from bookings b
                                            where b.travel_id = t.travel_id and b.status = 'CONFIRMED')
                              group by t.manager_id),
                reported as (select target_id manager_id, count(*) reports from reports
                             where target_type = 'MANAGER' group by target_id)
                select counts.manager_id, counts.travels, coalesce(income.income, 0) income,
                       coalesce(completed.trips, 0) trips, ratings.average, coalesce(ratings.ratings, 0) ratings,
                       coalesce(reported.reports, 0) reports
                from counts
                left join income using (manager_id)
                left join ratings using (manager_id)
                left join completed using (manager_id)
                left join reported using (manager_id)
                """,
                (rs, row) -> new ManagerFigures(managerId(rs), rs.getLong("travels"), income(rs), rs.getLong("trips"),
                        average(rs), ratings(rs), rs.getLong("reports")),
                from(window), to(window), window.firstDay(), window.today());
    }

    /**
     * The {@code limit} travels with the best income; travels without income are
     * left out.
     */
    List<TopTravel> topTravels(Window window, int limit) {
        return jdbc.query(TOP_TRAVELS,
                (rs, row) -> new TopTravel(id(rs), title(rs), managerId(rs), income(rs), average(rs), ratings(rs)),
                from(window), to(window), limit);
    }

    /** The {@code limit} travels with the latest start date. */
    List<RecentTravel> recentTravels(int limit) {
        return jdbc.query("""
                select travel_id, title, manager_id, start_date, end_date from travel_copies
                where deleted_at is null order by start_date desc, travel_id limit ?
                """, (rs, row) -> new RecentTravel(id(rs), title(rs), managerId(rs), startDate(rs), endDate(rs)),
                limit);
    }

    private static UUID id(ResultSet rs) throws SQLException {
        return rs.getObject("travel_id", UUID.class);
    }

    private static String title(ResultSet rs) throws SQLException {
        return rs.getString("title");
    }

    private static UUID managerId(ResultSet rs) throws SQLException {
        return rs.getObject("manager_id", UUID.class);
    }

    private static LocalDate startDate(ResultSet rs) throws SQLException {
        return rs.getObject("start_date", LocalDate.class);
    }

    private static LocalDate endDate(ResultSet rs) throws SQLException {
        return rs.getObject("end_date", LocalDate.class);
    }

    private static BigDecimal income(ResultSet rs) throws SQLException {
        return rs.getBigDecimal("income");
    }

    private static long ratings(ResultSet rs) throws SQLException {
        return rs.getLong("ratings");
    }

    private static Double average(ResultSet rs) throws SQLException {
        double value = rs.getDouble("average");
        return rs.wasNull() ? null : value;
    }

    private static Timestamp from(Window window) {
        return Timestamp.from(window.from());
    }

    private static Timestamp to(Window window) {
        return Timestamp.from(window.to());
    }
}
