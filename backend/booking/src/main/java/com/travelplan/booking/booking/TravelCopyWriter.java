package com.travelplan.booking.booking;

import java.sql.Date;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Writes {@code travel_copies} in one SQL statement, inside the caller's
 * transaction. Used when a booking is made, and (after #114) by the
 * {@code travel.saved} reader.
 * <ul>
 * <li>No copy yet: insert it.</li>
 * <li>Same or higher version: replace the whole copy. "Same" matters: a
 * republish sends the same version to repair a wrong copy.</li>
 * <li>Lower version: ignored, the copy is newer.</li>
 * <li>Deleted wins: a copy with {@code deleted_at} is never touched.</li>
 * </ul>
 */
@Component
public class TravelCopyWriter {

    private static final String UPSERT = """
            INSERT INTO travel_copies (travel_id, version, title, start_date, end_date, price, capacity, manager_id)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (travel_id) DO UPDATE SET
                version = EXCLUDED.version, title = EXCLUDED.title, start_date = EXCLUDED.start_date,
                end_date = EXCLUDED.end_date, price = EXCLUDED.price, capacity = EXCLUDED.capacity,
                manager_id = EXCLUDED.manager_id
            WHERE travel_copies.deleted_at IS NULL AND EXCLUDED.version >= travel_copies.version
            """;

    private final JdbcTemplate jdbc;

    TravelCopyWriter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** @return 1 if the copy was inserted or replaced, 0 if it was kept */
    public int save(TravelCopy copy) {
        return jdbc.update(UPSERT, copy.travelId(), copy.version(), copy.title(), Date.valueOf(copy.startDate()),
                Date.valueOf(copy.endDate()), copy.price(), copy.capacity(), copy.managerId());
    }
}
