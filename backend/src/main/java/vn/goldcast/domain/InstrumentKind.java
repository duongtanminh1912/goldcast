package vn.goldcast.domain;

/** What a series actually measures — this drives calendars, formatting and conversion. */
public enum InstrumentKind {

    /** World spot gold, quoted in USD per troy ounce, trading on business days. */
    SPOT_GOLD,

    /**
     * A Vietnamese dealer's bullion quote in VND per lượng. Dealers also quote on Saturday,
     * but the PNJ history has no Sunday and the series keeps weekdays only, like the others,
     * so freshness, forecast dates and synthetic seeding share one calendar.
     */
    VN_GOLD,

    /** A foreign-exchange rate, business days only. */
    FX;

    /** True when the series only has observations on weekdays (currently every kind). */
    public boolean businessDaysOnly() {
        return true;
    }
}
