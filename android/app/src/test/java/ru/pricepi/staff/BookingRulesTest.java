package ru.pricepi.staff;

import java.time.LocalDate;

public final class BookingRulesTest {
    public static void main(String[] args) {
        LocalDate today = LocalDate.of(2026, 12, 1);
        require(BookingRules.total(today, today, 700) == 700, "Same-day rent bills one day");
        require(BookingRules.total(today, today.plusDays(2), 700) == 2100, "Both dates are included");
        require(BookingRules.total(today, today.minusDays(1), 700) == 0, "Reversed range");
        require(BookingRules.total(today, today, 0) == 0, "Invalid tariff");
        require("past".equals(BookingRules.group("confirmed", today.minusDays(1), today)), "Expired rent");
        require("current".equals(BookingRules.group("issued", today.minusDays(1), today)), "Overdue return");
        require("pending".equals(BookingRules.group("pending", today.minusDays(1), today)), "Open request");
        require("past".equals(BookingRules.group("completed", today.plusDays(1), today)), "Returned early");
        require(BookingRules.kopecks("1 450,25") == 145025, "Tariffs are stored in kopecks");
        require(BookingRules.kopecks("1450.25") == 145025, "Dot decimal");
        require(BookingRules.kopecks("1,001") == 0, "Fractions of a kopeck are invalid");
        require(BookingRules.kopecks("100000,01") == 0, "Server tariff limit");
        require("1450.25".equals(BookingRules.rublesInput(145025)), "Existing tariff in rubles");
        require(today.equals(BookingRules.occupiedFrom(today.plusDays(2), "2026-11-30T22:00:00+00:00")),
            "An early pickup starts occupancy on its Moscow date");
        int[] calendar = {0, 7, 7, 7, 7, 9, 9, 0};
        require(BookingRules.calendarRunEnd(calendar, 1) == 5, "A multi-day booking has one end across viewport boundaries");
        require(BookingRules.calendarRunEnd(calendar, 5) == 7, "Adjacent bookings have separate bounds");
        require(BookingRules.calendarRunEnd(calendar, 7) == 8, "The final day ends at the calendar boundary");
        System.out.println("17 booking rule assertions passed");
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }
}
