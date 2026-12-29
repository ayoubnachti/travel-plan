package com.travelplan.booking.messaging.outbox;

import com.travelplan.booking.booking.Booking;
import com.travelplan.booking.booking.BookingRepository;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Rebuilds current booking and feedback events and requeues retained
 * cancellation history.
 */
@Service
public class BookingEventRepublisher {
    private final BookingRepository bookings;
    private final JdbcTemplate jdbc;
    private final BookingOutboxService outbox;

    public BookingEventRepublisher(BookingRepository bookings, JdbcTemplate jdbc, BookingOutboxService outbox) {
        this.bookings = bookings;
        this.jdbc = jdbc;
        this.outbox = outbox;
    }

    @Transactional
    public int republish() {
        List<Booking> confirmed = bookings
                .findAllByStatusAndUserIdIsNotNull(com.travelplan.booking.booking.BookingStatus.CONFIRMED);
        confirmed.forEach(outbox::confirmed);
        List<FeedbackReplay> feedback = jdbc.query("select id, travel_id, user_id, rating from feedback "
                + "where user_id is not null order by created_at, id", this::feedbackRow);
        feedback.forEach(row -> outbox.feedbackSaved(row.id(), row.travelId(), row.userId(), row.rating()));
        int cancellations = jdbc
                .update("update outbox_events set published_at=null, claimed_by=null, locked_until=null "
                        + "where event_type=?", BookingOutboxService.BOOKING_CANCELLED);
        return confirmed.size() + feedback.size() + cancellations;
    }

    private FeedbackReplay feedbackRow(ResultSet rs, int row) throws SQLException {
        return new FeedbackReplay(rs.getObject("id", UUID.class), rs.getObject("travel_id", UUID.class),
                rs.getObject("user_id", UUID.class), rs.getInt("rating"));
    }

    private record FeedbackReplay(UUID id, UUID travelId, UUID userId, int rating) {
    }
}
