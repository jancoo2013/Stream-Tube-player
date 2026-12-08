// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.SocketTimeoutException;
import java.util.List;
import okhttp3.Call;
import okhttp3.Connection;
import okhttp3.EventListener;
import okhttp3.Handshake;
import okhttp3.Protocol;
import okhttp3.Response;
import static com.jancoo2013.extractorlab.PlaybackTrace.Event.*;

final class MediaRequestTrace extends EventListener {
    private final PlaybackTrace.Session trace;
    private final int id;
    private final int source;
    private final int kind;
    private int attempts;
    private int exchanges;
    // 0 = unknown, 1 = DNS, 2 = connect, 3 = TLS, 4 = HTTP headers, 5 = response body.
    private int phase;

    MediaRequestTrace(PlaybackTrace.Session trace, int source, int kind) {
        this.trace = trace;
        id = trace.requestId();
        this.source = source;
        this.kind = kind;
    }

    static boolean timeout(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof SocketTimeoutException) return true;
        }
        return false;
    }

    @Override public void callStart(Call call) { trace.add(MEDIA_CALL_START, id, source, kind); }
    @Override public void dnsStart(Call call, String host) { phase = 1; trace.add(MEDIA_DNS_START, id); }
    @Override public void dnsEnd(Call call, String host, List<InetAddress> addresses) { trace.add(MEDIA_DNS_END, id); }
    @Override public void connectStart(Call call, InetSocketAddress address, Proxy proxy) {
        phase = 2;
        trace.add(MEDIA_CONNECT_START, id, ++attempts);
    }
    @Override public void secureConnectStart(Call call) { phase = 3; trace.add(MEDIA_TLS_START, id); }
    @Override public void secureConnectEnd(Call call, Handshake handshake) { trace.add(MEDIA_TLS_END, id); }
    @Override public void connectEnd(Call call, InetSocketAddress address, Proxy proxy, Protocol protocol) {
        trace.add(MEDIA_CONNECT_END, id);
    }
    @Override public void connectFailed(Call call, InetSocketAddress address, Proxy proxy, Protocol protocol, IOException error) {
        trace.add(MEDIA_CONNECT_ERROR, id, timeout(error) ? 1 : 0);
    }
    @Override public void connectionAcquired(Call call, Connection connection) {
        phase = 0;
        trace.add(MEDIA_CONNECTION_ACQUIRED, id);
    }
    @Override public void requestHeadersStart(Call call) {
        phase = 4;
        trace.add(MEDIA_HTTP_START, id, ++exchanges);
    }
    @Override public void responseHeadersEnd(Call call, Response response) {
        phase = 5;
        trace.add(MEDIA_HTTP_HEADERS, id, response.code());
    }
    @Override public void responseFailed(Call call, IOException error) {
        trace.add(MEDIA_EXCHANGE_ERROR, id, timeout(error) ? 1 : 0, phase);
    }
    @Override public void callEnd(Call call) { trace.add(MEDIA_CALL_END, id); }
    @Override public void callFailed(Call call, IOException error) {
        trace.add(MEDIA_CALL_ERROR, id, timeout(error) ? 1 : 0, phase);
    }
}
