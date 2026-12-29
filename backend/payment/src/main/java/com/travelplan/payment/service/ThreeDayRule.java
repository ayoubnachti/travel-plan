package com.travelplan.payment.service;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/**
 * The 3-day rule (docs/contracts.md section 1): days left is the start date
 * minus today (UTC), and paying needs 3 or more. For a travel that starts on
 * January 10, the last day is January 7. Same rule as booking's ThreeDayRule:
 * services share no code.
 */
public final class ThreeDayRule {

    public static final int DAYS = 3;

    private ThreeDayRule() {
    }

    public static boolean allows(LocalDate startDate, LocalDate today) {
        return ChronoUnit.DAYS.between(today, startDate) >= DAYS;
    }
}
