package com.jancoo2013.videoplayer;

import java.nio.charset.StandardCharsets;

/** Small stateless JNI transport shared by Android and the host JVM test. */
public final class NativeCore {
    private NativeCore() {}
    private static final int MAX_BYTES = 65_536;

    private static final class Loader {
        static final boolean AVAILABLE = load();
        private static boolean load() {
            try {
                System.loadLibrary("videoplayer_bridge");
                return true;
            } catch (LinkageError | SecurityException ignored) {
                return false;
            }
        }
    }

    private static native byte[] exchangeNative(byte[] request);

    // Call from a worker thread. No callbacks, retained JNI references or I/O.
    static String exchange(String request) {
        if (request == null || request.length() > MAX_BYTES) return null;
        byte[] bytes = request.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BYTES || !Loader.AVAILABLE) return null;
        try {
            byte[] response = exchangeNative(bytes);
            if (response == null || response.length > MAX_BYTES) return null;
            return new String(response, StandardCharsets.UTF_8);
        } catch (LinkageError | RuntimeException ignored) {
            return null;
        }
    }

    /** Actual native calls, not merely a successful library load. */
    public static boolean probe() {
        return "{\"ok\":true,\"value\":\"0.1.0\"}".equals(exchange("{\"op\":\"version\"}"))
            && "{\"ok\":true,\"value\":3723}".equals(exchange("{\"op\":\"duration\",\"text\":\"1:02:03\"}"))
            && "{\"ok\":true,\"value\":\"Привет שלום 🦀\"}".equals(
                exchange("{\"op\":\"text\",\"value\":{\"runs\":[{\"text\":\"Привет שלום 🦀\"}]}}"));
    }
}
