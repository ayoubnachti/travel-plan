package com.travelplan.booking.feedback;

import static com.travelplan.booking.feedback.FeedbackModels.Trip;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class TravelerStatsRepository {
    private final JdbcTemplate jdbc;

    TravelerStatsRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    long managerTravelCount(UUID managerId) {
        return required("select count(*) from travel_copies where manager_id=? and deleted_at is null", managerId);
    }

    long managerTravelerCount(UUID managerId) {
        return required("""
                select count(distinct b.user_id) from bookings b join travel_copies c on c.travel_id=b.travel_id
                where c.manager_id=? and b.user_id is not null and b.status='CONFIRMED'
                """, managerId);
    }

    double averageRating(UUID managerId) {
        Double rating = Objects.requireNonNull(jdbc.queryForObject("""
                select coalesce(avg(f.rating),0) from feedback f join travel_copies c on c.travel_id=f.travel_id
                where c.manager_id=?
                """, Double.class, managerId), "Expected a non-null average rating.");
        return rating;
    }

    long ratingCount(UUID managerId) {
        return required(
                "select count(f.id) from feedback f join travel_copies c on c.travel_id=f.travel_id where c.manager_id=?",
                managerId);
    }

    boolean managerHasTraveler(UUID travelerId, UUID managerId) {
        Boolean found = jdbc.queryForObject("""
                select exists(select 1 from bookings b join travel_copies c on c.travel_id=b.travel_id
                where b.user_id=? and c.manager_id=? and b.status in ('PENDING','CONFIRMED'))
                """, Boolean.class, travelerId, managerId);
        return Boolean.TRUE.equals(found);
    }

    List<Trip> pastTrips(UUID userId) {
        return jdbc.query("""
                select b.travel_id,c.title,c.start_date,c.end_date from bookings b
                join travel_copies c on c.travel_id=b.travel_id
                where b.user_id=? and b.status='CONFIRMED' and c.end_date < (now() at time zone 'UTC')::date
                order by c.end_date desc
                """, (rs, row) -> new Trip(rs.getObject(1, UUID.class), rs.getString(2), rs.getDate(3).toString(),
                rs.getDate(4).toString()), userId);
    }

    long cancellations(UUID userId) {
        return required("select count(*) from bookings where user_id=? and status='CANCELLED'", userId);
    }

    String preferredPaymentMethod(UUID userId) {
        return jdbc.query("""
                select paid_with from bookings where user_id=? and paid_with is not null
                group by paid_with order by count(*) desc limit 1
                """, rs -> rs.next() ? rs.getString(1) : null, userId);
    }

    private long required(String sql, UUID id) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class, id),
                "Expected a non-null statistics count.");
    }
}
