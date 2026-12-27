package com.travelplan.booking.booking;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/**
 * The 3-day rule (docs/contracts.md section 1): a traveler can subscribe or
 * cancel when the start date minus today is 3 days or more. For a travel that
 * starts on January 10, the last day is January 7. Used by subscribe, cancel
 * and (part B) {@code canCancel}.
 */
public final class ThreeDayRule {

    public static final int DAYS = 3;

    private ThreeDayRule() {
    }

    public static boolean allows(LocalDate startDate, LocalDate today) {
        return ChronoUnit.DAYS.between(today, startDate) >= DAYS;
    }
}
