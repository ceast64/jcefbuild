package dev.serverbrowsers.screen;

import java.net.URI;
import java.nio.charset.StandardCharsets;

public final class ScreenLimits {
    public static final int MAX_SIDE = 64;
    public static final int MAX_SCREENS = 1024;
    public static final int MAX_DIMENSION_LENGTH = 256;
    public static final int MAX_URL_LENGTH = 8192;
    public static final int MAX_PAYLOAD_BYTES = 32768;
    public static final int MAX_STORAGE_BYTES = 16 * 1024 * 1024;
    public static final int MAX_HORIZONTAL = 30_000_000;
    public static final int MAX_VERTICAL = 2048;

    private ScreenLimits() {}

    public static boolean httpUrl(String value) {
        if (value == null || value.length() > MAX_URL_LENGTH
                || value.getBytes(StandardCharsets.UTF_8).length > MAX_URL_LENGTH) return false;
        try {
            URI uri = URI.create(value);
            return ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null && uri.getRawUserInfo() == null
                    && (uri.getPort() == -1 || uri.getPort() <= 65535);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    public static void dimension(String value) {
        if (value == null || value.length() > MAX_DIMENSION_LENGTH
                || !value.matches("[a-z0-9_.-]+:[a-z0-9/._-]+")) {
            throw new IllegalArgumentException("Invalid dimension identifier");
        }
    }
}
