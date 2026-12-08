package com.jancoo2013.extractorlab;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.junit.Test;
import static org.junit.Assert.*;

public class MediaHttpTest {
    // The terminal application interceptor answers in memory before DNS or socket I/O.
    private Response open(String location, List<Request> seen, int status) throws IOException {
        OkHttpClient client = new OkHttpClient.Builder().followRedirects(false)
            .addInterceptor(MediaHttp.redirectPolicy(true))
            .addInterceptor(chain -> {
                Request r = chain.request();
                seen.add(r);
                Response.Builder response = new Response.Builder().request(r).protocol(Protocol.HTTP_1_1)
                    .code(seen.size() == 1 ? 302 : status).message("fixture")
                    .body(ResponseBody.create(null, "fixture"));
                if (seen.size() == 1) response.header("Location", location);
                return response.build();
            }).build();
        return client.newCall(new Request.Builder().url("https://first.googlevideo.com/video")
            .header("Range", "bytes=100-").build()).execute();
    }

    @Test public void cdnRedirectKeepsRangeAndSignedQuery() throws Exception {
        List<Request> seen = new ArrayList<>();
        try (Response response = open("https://second.googlevideo.com/v?q=a%2Bb", seen, 206)) {
            assertEquals(206, response.code());
            assertEquals(2, seen.size());
            assertEquals("bytes=100-", seen.get(1).header("Range"));
            assertEquals("q=a%2Bb", seen.get(1).url().encodedQuery());
            assertEquals("fixture", response.body().string());
        }
    }

    @Test public void unapprovedHopNeverReachesTransport() {
        for (String location : List.of("https://other.invalid/v", "http://first.googlevideo.com/v",
                "https://first.googlevideo.com:8443/v", "https://user@first.googlevideo.com/v")) {
            List<Request> seen = new ArrayList<>();
            assertThrows(IOException.class, () -> open(location, seen, 200));
            assertEquals(1, seen.size());
        }
    }

    @Test public void relativeHopAndHttpRecoveryStatus() throws Exception {
        List<Request> seen = new ArrayList<>();
        try (Response response = open("?part=2", seen, 403)) {
            assertEquals("/video", seen.get(1).url().encodedPath());
            assertEquals(403, response.code());
            assertEquals(0, response.body().contentLength());
        }
    }
}
