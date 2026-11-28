package com.tagkit.kit;

import java.util.Locale;

/** The text of the built-in API's answers, in the form the Termux:API commands give. */
final class ApiFormat {

    private ApiFormat() {}

    /**
     * What termux-battery-status prints. The numbers are Android's: BatteryManager's
     * EXTRA_HEALTH, EXTRA_PLUGGED and EXTRA_STATUS, the temperature in tenths of a degree
     * Celsius, the current in microamperes.
     */
    static String battery(int health, int percentage, int plugged, int status, int temperatureTenths, long currentMicroamperes) {
        return "{\n"
            + "  \"health\": \"" + health(health) + "\",\n"
            + "  \"percentage\": " + percentage + ",\n"
            + "  \"plugged\": \"" + plugged(plugged) + "\",\n"
            + "  \"status\": \"" + status(status) + "\",\n"
            + "  \"temperature\": " + String.format(Locale.ROOT, "%.1f", temperatureTenths / 10.0) + ",\n"
            + "  \"current\": " + currentMicroamperes + "\n"
            + "}\n";
    }

    private static String health(int health) {
        switch (health) {
            case 2: return "GOOD";
            case 3: return "OVERHEAT";
            case 4: return "DEAD";
            case 5: return "OVER_VOLTAGE";
            case 6: return "UNSPECIFIED_FAILURE";
            case 7: return "COLD";
            default: return "UNKNOWN";
        }
    }

    private static String plugged(int plugged) {
        switch (plugged) {
            case 0: return "UNPLUGGED";
            case 1: return "PLUGGED_AC";
            case 2: return "PLUGGED_USB";
            case 4: return "PLUGGED_WIRELESS";
            default: return "PLUGGED_" + plugged;
        }
    }

    private static String status(int status) {
        switch (status) {
            case 2: return "CHARGING";
            case 3: return "DISCHARGING";
            case 4: return "NOT_CHARGING";
            case 5: return "FULL";
            default: return "UNKNOWN";
        }
    }

}
