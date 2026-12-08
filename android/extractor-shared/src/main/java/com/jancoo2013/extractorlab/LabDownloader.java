// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab;

import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;
import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.net.ssl.HttpsURLConnection;
import static com.jancoo2013.extractorlab.PlaybackTrace.Event.*;

final class LabDownloader extends Downloader {
    private static final int MAX_BODY = 12 * 1024 * 1024;
    // A single serialized provider operation owns the current scope.
    static volatile LabDiagnostics scope;

    @Override public Response execute(Request request) throws IOException {
        LabDiagnostics diagnostic = scope;
        if (diagnostic == null) throw new IOException("NO_OPERATION");
        if (Thread.currentThread().isInterrupted()) {
            diagnostic.stop("CANCELLED"); throw new IOException("CANCELLED");
        }
        diagnostic.before(System.nanoTime());
        if (!NetworkPolicy.extractionUrl(request.url())) {
            diagnostic.stop("HOST_NOT_ALLOWED"); throw new IOException("HOST_NOT_ALLOWED");
        }
        String method = request.httpMethod();
        if (!Set.of("GET","POST","HEAD").contains(method)) {
            diagnostic.stop("METHOD_NOT_ALLOWED"); throw new IOException("METHOD_NOT_ALLOWED");
        }
        HttpsURLConnection connection = (HttpsURLConnection) new URL(request.url()).openConnection();
        PlaybackTrace.Session trace = diagnostic.playbackTrace;
        if (trace != null && !trace.recording()) trace = null;
        int requestId = trace == null ? 0 : trace.requestId();
        // HttpURLConnection combines DNS, TCP, TLS and request writing inside blocking calls.
        int phase = 4;
        boolean deadlineExceeded = false;
        try {
            diagnostic.attach(connection);
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setConnectTimeout(10000);
            connection.setReadTimeout(10000);
            connection.setRequestMethod(method);
            for (Map.Entry<String,List<String>> header : request.headers().entrySet()) {
                String name = header.getKey();
                if (name == null || Set.of("cookie","authorization","proxy-authorization","host",
                    "content-length","transfer-encoding","accept-encoding").contains(name.toLowerCase(Locale.ROOT))) continue;
                for (String value : header.getValue()) connection.addRequestProperty(name,value);
            }
            byte[] data = request.dataToSend();
            if (data != null && method.equals("POST")) {
                if (data.length > 1024*1024) { diagnostic.stop("BODY_LIMIT"); throw new IOException("BODY_LIMIT"); }
                connection.setDoOutput(true);
                connection.setFixedLengthStreamingMode(data.length);
                if (trace != null) trace.add(EXTRACTOR_HTTP_START, requestId);
                try (OutputStream out = connection.getOutputStream()) { out.write(data); }
            } else if (trace != null) {
                trace.add(EXTRACTOR_HTTP_START, requestId);
            }
            int code = connection.getResponseCode();
            if (trace != null) trace.add(EXTRACTOR_HTTP_HEADERS, requestId, code);
            phase = 5;
            // Do not retry denied, rate-limited or redirected requests.
            diagnostic.response(code);
            String body = "";
            if (!method.equals("HEAD")) {
                InputStream in = code >= 400 ? connection.getErrorStream() : connection.getInputStream();
                if (in != null) try (InputStream stream = in) {
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    byte[] buffer = new byte[16384];
                    long deadline = System.nanoTime() + 20_000_000_000L;
                    boolean firstPayload = true;
                    for (;;) {
                        if (Thread.currentThread().isInterrupted() || diagnostic.halted()) throw new IOException("CANCELLED");
                        if (System.nanoTime() > deadline) {
                            deadlineExceeded = true;
                            diagnostic.stop("TIMEOUT"); throw new IOException("TIMEOUT");
                        }
                        int n = stream.read(buffer);
                        if (n == -1) break;
                        if (trace != null && firstPayload && n > 0) {
                            trace.add(EXTRACTOR_FIRST_PAYLOAD, requestId, n);
                            firstPayload = false;
                        }
                        if (out.size() + n > MAX_BODY) { diagnostic.stop("RESPONSE_LIMIT"); throw new IOException("RESPONSE_LIMIT"); }
                        out.write(buffer,0,n);
                    }
                    body = new String(out.toByteArray(),StandardCharsets.UTF_8);
                }
            }
            Map<String,List<String>> headers = new HashMap<>();
            for (Map.Entry<String,List<String>> h : connection.getHeaderFields().entrySet()) {
                if (h.getKey() != null && !h.getKey().equalsIgnoreCase("Set-Cookie")) headers.put(h.getKey(),h.getValue());
            }
            Response response = new Response(code, connection.getResponseMessage(), headers, body, request.url());
            if (trace != null) trace.add(EXTRACTOR_HTTP_END, requestId);
            return response;
        } catch (IOException e) {
            if (trace != null) trace.add(EXTRACTOR_HTTP_ERROR, requestId, (deadlineExceeded || MediaRequestTrace.timeout(e)) ? 1 : 0, phase);
            diagnostic.stop(e instanceof java.net.SocketTimeoutException ? "TIMEOUT" : "NETWORK_IO");
            throw e;
        } finally { diagnostic.detach(); connection.disconnect(); }
    }
}
