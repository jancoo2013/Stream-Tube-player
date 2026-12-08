package com.jancoo2013.videoplayer;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;

public final class NativeCoreHostTest {
    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
        System.out.println("PASS: " + label);
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 1 && args[0].equals("missing")) {
            check(!NativeCore.probe(), "missing native library fails safely");
            return;
        }
        check(NativeCore.probe(), "version, duration and Unicode across real JNI");
        String metadata = NativeCore.exchange("{\"op\":\"video_metadata\",\"id\":\"abcdefghijk\",\"value\":{\"kind\":\"youtube#videoListResponse\",\"items\":[{\"id\":\"abcdefghijk\",\"snippet\":{\"title\":\"Видео\",\"channelTitle\":\"Канал\"},\"contentDetails\":{\"duration\":\"PT3M\"}}]}}");
        check(metadata != null && metadata.contains("\"ok\":true") && metadata.contains("\"duration_seconds\":180") && metadata.contains("Видео"), "video metadata across real JNI");
        String search = NativeCore.exchange("{\"op\":\"search_page\",\"value\":{\"kind\":\"youtube#searchListResponse\",\"items\":[{\"id\":{\"videoId\":\"abcdefghijk\"},\"snippet\":{\"title\":\"Видео\",\"channelTitle\":\"Канал\"}}]}}");
        check(search != null && search.contains("\"ok\":true") && search.contains("\"id\":\"abcdefghijk\"") && search.contains("Видео"), "search response across real JNI");
        check("{\"error\":\"INVALID_JSON\",\"ok\":false}".equals(NativeCore.exchange("{")), "invalid JSON");
        check("{\"error\":\"UNKNOWN_OPERATION\",\"ok\":false}".equals(NativeCore.exchange("{\"op\":\"other\"}")), "unknown operation");
        check(NativeCore.exchange("x".repeat(65_537)) == null, "Java size limit");
        Method raw = NativeCore.class.getDeclaredMethod("exchangeNative", byte[].class);
        raw.setAccessible(true);
        check("{\"error\":\"NULL_REQUEST\",\"ok\":false}".equals(call(raw, null)), "null JNI input");
        check("{\"error\":\"INVALID_UTF8\",\"ok\":false}".equals(call(raw, new byte[]{(byte)255})), "invalid UTF-8");
        check("{\"error\":\"REQUEST_TOO_LARGE\",\"ok\":false}".equals(call(raw, new byte[65_537])), "native size limit");
        check("{\"ok\":true,\"value\":\"a\\u0000b\"}".equals(NativeCore.exchange("{\"op\":\"text\",\"value\":\"a\\u0000b\"}")), "embedded NUL");
    }

    private static String call(Method method, byte[] value) throws Exception {
        return new String((byte[])method.invoke(null, (Object)value), StandardCharsets.UTF_8);
    }
}
