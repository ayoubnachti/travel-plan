package com.travelplan.booking.booking;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Writes {@code travel_copies} in one SQL statement, inside the caller's
 * transaction. Used when a booking is made, by the {@code travel.deleted}
 * consumer, and by the {@code travel.saved} reader (TravelSavedListener). Also
 * the two small reads the writers and consumers need under the seats lock.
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

    /**
     * No copy: a row with only the id and the date. A copy: keep its details.
     * Already deleted: keep the first date.
     */
    private static final String MARK_DELETED = """
            INSERT INTO travel_copies (travel_id, deleted_at) VALUES (?, ?)
            ON CONFLICT (travel_id) DO UPDATE SET
                deleted_at = COALESCE(travel_copies.deleted_at, EXCLUDED.deleted_at)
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

    /**
     * {@code travel.deleted}: remember the deleted travel ("deleted wins",
     * contracts section 7). Nothing is deleted.
     */
    public void markDeleted(UUID travelId, Instant deletedAt) {
        jdbc.update(MARK_DELETED, travelId, Timestamp.from(deletedAt));
    }

    /**
     * True when {@code travel.deleted} was handled for this travel. Read fresh from
     * the database: call it with the seats row locked, so a {@code travel.deleted}
     * running at the same time is either fully seen or not at all.
     */
    public boolean isDeleted(UUID travelId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM travel_copies WHERE travel_id = ? AND deleted_at IS NOT NULL)",
                Boolean.class, travelId));
    }

    /** The copy's start date. Empty with no copy, or a copy without details. */
    public Optional<LocalDate> startDate(UUID travelId) {
        return jdbc
                .query("SELECT start_date FROM travel_copies WHERE travel_id = ?",
                        (rs, rowNum) -> rs.getObject("start_date", LocalDate.class), travelId)
                .stream().filter(Objects::nonNull).findFirst();
    }
}
