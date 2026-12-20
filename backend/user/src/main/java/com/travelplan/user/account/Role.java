package com.travelplan.user.account;

/**
 * The three roles of ADR-013. ADMIN includes TRAVEL_MANAGER, which includes
 * TRAVELER (SecurityConfig).
 */
public enum Role {
    ADMIN, TRAVEL_MANAGER, TRAVELER
}
