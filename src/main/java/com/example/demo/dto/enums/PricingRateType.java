package com.example.demo.dto.enums;

public enum PricingRateType {
    HOURLY("Saatlıq", "/saat"),
    DAILY("Günlük", "/gün"),
    LEASING("Lizinq", "/ay");

    /** Name of the rate as customers read it. */
    private final String label;
    /** Price unit shown after an amount, e.g. "₼90 /gün". */
    private final String unit;

    PricingRateType(String label, String unit) {
        this.label = label;
        this.unit = unit;
    }

    public String getLabel() {
        return label;
    }

    public String getUnit() {
        return unit;
    }

    public static PricingRateType fromParam(String rate) {
        if (rate == null || rate.isBlank()) return DAILY;

        return switch (rate.trim().toLowerCase()) {
            case "hourly", "hour", "h" -> HOURLY;
            case "leasing", "lease", "month", "monthly", "m" -> LEASING;
            default -> DAILY;
        };
    }
}
