package ru.pricepi.staff;

final class ReleaseVersionTest {
    public static void main(String[] args) {
        check("v1.0.0", 1_000_000);
        check("v1.10.3", 1_010_003);
        check("v0.9.9", 9_009);
        check("v1.0.0-beta.1", -1);
        check("v01.0.0", -1);
        check("v1.1000.0", -1);
        check("1.0.0", -1);
    }

    private static void check(String tag, int expected) {
        int actual = ReleaseVersion.code(tag);
        if (actual != expected) throw new AssertionError(tag + ": expected " + expected + ", got " + actual);
    }
}
