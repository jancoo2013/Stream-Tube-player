// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab;

import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.okhttp.OkHttpDataSource;
import java.io.IOException;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import okhttp3.EventListener;
import okhttp3.HttpUrl;
import okhttp3.Interceptor;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Validate before each network request, including redirect hops. Preserve Range for seeking. */
@UnstableApi
public final class MediaHttp {
    private MediaHttp() {}
    private static final Set<Integer> REDIRECTS = Set.of(300, 301, 302, 303, 307, 308);
    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
        .followRedirects(false).followSslRedirects(false)
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).build();

    public static OkHttpDataSource.Factory factory(boolean youtubeOnly) {
        return factory(youtubeOnly, null);
    }

    static OkHttpDataSource.Factory diagnosticFactory(PlaybackTrace.Session trace, int source, int kind) {
        return factory(true, call -> trace.recording()
            ? new MediaRequestTrace(trace, source, kind) : EventListener.NONE);
    }

    private static OkHttpDataSource.Factory factory(boolean youtubeOnly, EventListener.Factory listener) {
        var builder = CLIENT.newBuilder().addInterceptor(redirectPolicy(youtubeOnly));
        if (listener != null) builder.eventListenerFactory(listener);
        return new OkHttpDataSource.Factory(builder.build()).setUserAgent(System.getProperty("http.agent"));
    }

    static Interceptor redirectPolicy(boolean youtubeOnly) {
        return chain -> {
            Request request = chain.request();
            if (!Set.of("GET", "HEAD").contains(request.method())) throw new IOException("Unsupported media method");
            for (int hops = 0; hops <= 10; hops++) {
                HttpUrl url = request.url();
                if (!url.isHttps() || !url.username().isEmpty() || !url.password().isEmpty()
                        || (youtubeOnly && !NetworkPolicy.mediaUrl(url.toString()))) {
                    throw new IOException("Media destination rejected");
                }
                Response response = chain.proceed(request);
                if (response.isSuccessful()) return response;
                if (!REDIRECTS.contains(response.code())) {
                    // Media3 buffers error bodies. Recovery needs the status and Content-Range only.
                    response.close();
                    return response.newBuilder().body(ResponseBody.create(null, new byte[0])).build();
                }
                String location = response.header("Location");
                response.close();
                if (location == null) throw new IOException("Missing media redirect");
                HttpUrl next = url.resolve(location);
                if (next == null || !next.isHttps() || !next.username().isEmpty() || !next.password().isEmpty()
                        || (youtubeOnly && !NetworkPolicy.mediaUrl(next.toString())))
                    throw new IOException("Media redirect rejected");
                request = request.newBuilder().url(next).build();
            }
            throw new IOException("Media redirect limit");
        };
    }
}
