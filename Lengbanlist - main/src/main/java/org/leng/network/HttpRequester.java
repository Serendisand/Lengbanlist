package org.leng.network;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.function.Consumer;
import java.util.function.LongConsumer;

final class HttpRequester implements AutoCloseable {

    /** JSON / YAML 等文本响应的上限；超过就中断，避免恶意镜像用超大响应打爆内存。 */
    private static final int MAX_TEXT_BYTES = 8 * 1024 * 1024;

    private final HttpClient client;
    private final Duration connectTimeout;
    private final Duration readTimeout;

    HttpRequester(Duration connectTimeout, Duration readTimeout, boolean insecureSsl) {
        this.connectTimeout = connectTimeout;
        this.readTimeout = readTimeout;
        HttpClient.Builder builder = HttpClient.newBuilder()
                .connectTimeout(connectTimeout)
                .followRedirects(HttpClient.Redirect.NORMAL);
        if (insecureSsl) {
            builder.sslContext(trustAllContext());
        }
        this.client = builder.build();
    }

    String get(String url, String userAgent) throws IOException, InterruptedException {
        return get(url, userAgent, "application/json");
    }

    String get(String url, String userAgent, String accept) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(readTimeout)
                .header("User-Agent", userAgent)
                .header("Accept", accept)
                .GET()
                .build();
        HttpResponse<InputStream> resp = client.send(req, HttpResponse.BodyHandlers.ofInputStream());
        if (resp.statusCode() >= 400) {
            resp.body().close();
            throw new IOException("HTTP " + resp.statusCode() + ": " + url);
        }
        return readText(resp.body(), url);
    }

    int postJson(String url, String jsonBody, String userAgent) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(readTimeout)
                .header("User-Agent", userAgent)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8))
                .build();
        HttpResponse<Void> resp = client.send(req, HttpResponse.BodyHandlers.discarding());
        return resp.statusCode();
    }

    HttpResponse<String> postJsonForResponse(String url, String jsonBody, String userAgent) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(readTimeout)
                .header("User-Agent", userAgent)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8))
                .build();
        HttpResponse<InputStream> resp = client.send(req, HttpResponse.BodyHandlers.ofInputStream());
        String body = readText(resp.body(), url);
        return new LimitedResponse(resp, body);
    }

    private static String readText(InputStream in, String url) throws IOException {
        try (InputStream body = in) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int total = 0;
            int read;
            while ((read = body.read(buffer)) > 0) {
                total += read;
                if (total > MAX_TEXT_BYTES) {
                    throw new IOException("响应体超过 " + MAX_TEXT_BYTES + " 字节上限: " + url);
                }
                out.write(buffer, 0, read);
            }
            return out.toString(StandardCharsets.UTF_8);
        }
    }

    /** 让调用方仍拿到标准 HttpResponse 的头部/状态码，正文用限长读取后的字符串。 */
    private static final class LimitedResponse implements HttpResponse<String> {
        private final HttpResponse<InputStream> raw;
        private final String body;

        private LimitedResponse(HttpResponse<InputStream> raw, String body) {
            this.raw = raw;
            this.body = body;
        }

        @Override public int statusCode() { return raw.statusCode(); }
        @Override public HttpRequest request() { return raw.request(); }
        @Override public java.util.Optional<HttpResponse<String>> previousResponse() {
            return java.util.Optional.empty();
        }
        @Override public java.net.http.HttpHeaders headers() { return raw.headers(); }
        @Override public String body() { return body; }
        @Override public java.util.Optional<javax.net.ssl.SSLSession> sslSession() { return raw.sslSession(); }
        @Override public URI uri() { return raw.uri(); }
        @Override public HttpClient.Version version() { return raw.version(); }
    }

    void download(String url, String userAgent,
                  Consumer<byte[]> chunkConsumer,
                  LongConsumer byteCounter) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(readTimeout)
                .header("User-Agent", userAgent)
                .GET()
                .build();
        HttpResponse<InputStream> resp = client.send(req, HttpResponse.BodyHandlers.ofInputStream());
        if (resp.statusCode() >= 400) {
            throw new IOException("HTTP " + resp.statusCode() + ": " + url);
        }
        try (InputStream in = resp.body()) {
            byte[] buf = new byte[8192];
            int n;
            long total = 0;
            while ((n = in.read(buf)) > 0) {
                byte[] chunk = new byte[n];
                System.arraycopy(buf, 0, chunk, 0, n);
                chunkConsumer.accept(chunk);
                total += n;
            }
            if (byteCounter != null) byteCounter.accept(total);
        }
    }

    private static SSLContext trustAllContext() {
        try {
            TrustManager[] trustAll = new TrustManager[]{
                    new X509TrustManager() {
                        public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
                        public void checkClientTrusted(X509Certificate[] c, String a) {}
                        public void checkServerTrusted(X509Certificate[] c, String a) {}
                    }
            };
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, trustAll, new SecureRandom());
            return ctx;
        } catch (Exception e) {
            throw new RuntimeException("Failed to init insecure SSL context", e);
        }
    }

    @Override
    public void close() {

    }
}
