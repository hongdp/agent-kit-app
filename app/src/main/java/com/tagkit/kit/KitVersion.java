package com.tagkit.kit;

/** Compares versions of the form major.minor.patch, as in "0.3.1" or the release tag "v0.3.1". */
final class KitVersion {

    private KitVersion() {}

    /**
     * Whether {@code candidate} is a later version than {@code current}. Something that is
     * not a version is never newer.
     */
    static boolean isNewer(String candidate, String current) {
        int[] a = parse(candidate), b = parse(current);
        if (a == null || b == null) return false;
        for (int i = 0; i < 3; i++) {
            if (a[i] != b[i]) return a[i] > b[i];
        }
        return false;
    }

    /** The three numbers, or null if the text is not a version. A leading "v" is allowed. */
    static int[] parse(String version) {
        if (version == null) return null;
        String[] parts = (version.startsWith("v") ? version.substring(1) : version).split("\\.");
        if (parts.length != 3) return null;
        int[] numbers = new int[3];
        try {
            for (int i = 0; i < 3; i++) {
                if (parts[i].isEmpty() || parts[i].length() > 4) return null;
                numbers[i] = Integer.parseInt(parts[i]);
                if (numbers[i] < 0) return null;
            }
        } catch (NumberFormatException e) {
            return null;
        }
        return numbers;
    }

}
