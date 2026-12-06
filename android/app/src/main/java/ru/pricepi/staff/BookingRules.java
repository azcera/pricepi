package ru.pricepi.staff;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

final class BookingRules {
    private BookingRules() {}

    static LocalDate today() {
        return LocalDate.now(ZoneId.of("Europe/Moscow"));
    }

    static long total(LocalDate start, LocalDate end, int rate) {
        if (start == null || end == null || end.isBefore(start) || rate <= 0) return 0;
        return (ChronoUnit.DAYS.between(start, end) + 1) * rate;
    }

    static int kopecks(String rubles) {
        String clean = rubles.trim().replaceAll("[ \\u00a0\\u202f]", "").replace(',', '.');
        if (!clean.matches("[0-9]{1,6}(\\.[0-9]{1,2})?")) return 0;
        int cents = new BigDecimal(clean).movePointRight(2).intValueExact();
        return cents <= 10_000_000 ? cents : 0;
    }

    static String rublesInput(int cents) {
        return BigDecimal.valueOf(cents, 2).stripTrailingZeros().toPlainString();
    }

    static LocalDate occupiedFrom(LocalDate planned, String issuedAt) {
        if (issuedAt.isEmpty()) return planned;
        LocalDate issued = java.time.OffsetDateTime.parse(issuedAt)
            .atZoneSameInstant(ZoneId.of("Europe/Moscow")).toLocalDate();
        return issued.isBefore(planned) ? issued : planned;
    }

    static int calendarRunEnd(int[] bookings, int first) {
        int end = first + 1;
        while (end < bookings.length && bookings[end] == bookings[first]) end++;
        return end;
    }

    static String group(String status, LocalDate end, LocalDate today) {
        return switch (status) {
            case "pending" -> "pending";
            case "issued" -> "current";
            case "confirmed" -> end.isBefore(today) ? "past" : "current";
            default -> "past";
        };
    }
}
