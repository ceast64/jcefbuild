package dev.serverbrowsers.client.browser;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.AccessDeniedException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.cef.CefClient;

/** Standalone JNI receiver for the exact bundle. No Minecraft or audio device playback. */
public final class BrowserAudio {
    private final CountDownLatch decoded = new CountDownLatch(1);
    private final CountDownLatch stopped = new CountDownLatch(1);
    private volatile boolean started;
    private static boolean capture;

    void install(CefClient client) { if (capture) installCapture(client, this); }
    private static native void installCapture(CefClient client, BrowserAudio sink);
    private void start() { started = true; }
    private void stop() { stopped.countDown(); }
    void close() { /* The actual native stop callback is checked separately. */ }

    private void packet(ByteBuffer left, ByteBuffer right) {
        left.order(ByteOrder.nativeOrder());
        right.order(ByteOrder.nativeOrder());
        for (int at = 0; at < left.limit(); at += Float.BYTES) {
            if (Math.abs(left.getFloat(at)) > 0.01f && Math.abs(right.getFloat(at)) > 0.01f) {
                decoded.countDown();
                return;
            }
        }
    }

    public static void main(String[] args) throws Exception {
        capture = args[2].equals("capture");
        var http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        byte[] page = """
                <!doctype html><body>Audio capture smoke test<script>
                const audio = new AudioContext();
                const tone = audio.createOscillator();
                const gain = audio.createGain();
                gain.gain.value = 0.1;
                tone.connect(gain).connect(audio.destination);
                tone.start();
                </script>
                """.getBytes(StandardCharsets.UTF_8);
        http.createContext("/", exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "text/html");
            exchange.sendResponseHeaders(200, page.length);
            try (var out = exchange.getResponseBody()) { out.write(page); }
        });
        http.start();
        var runtime = new LocalBrowserRuntime(Files.createDirectories(Path.of(args[1])));
        try (AutoCloseable shutdown = () -> finish(runtime)) {
            var browser = runtime.open(Path.of(args[0]).toAbsolutePath(), "http://127.0.0.1:" + http.getAddress().getPort() + "/", 1);
            if (capture) {
                if (!browser.audio.decoded.await(30, TimeUnit.SECONDS)) {
                    throw new AssertionError("No decoded stereo tone; status=" + browser.status() + ", error=" + browser.failure() + ", audio started=" + browser.audio.started);
                }
                if (!browser.audio.started) throw new AssertionError("PCM arrived before stream start");
            } else {
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
                while (browser.frames.take() == null) {
                    if (System.nanoTime() >= deadline) throw new AssertionError("Stock browser did not paint: " + browser.failure());
                    Thread.sleep(20);
                }
            }
            browser.close().get(15, TimeUnit.SECONDS);
            if (capture && !browser.audio.stopped.await(5, TimeUnit.SECONDS)) throw new AssertionError("Missing native audio stop callback");
            System.out.println(capture ? "Decoded stereo PCM and native stop reached Java" : "Stock browser painted and closed");
        } finally {
            http.stop(0);
        }
    }

    private static void finish(LocalBrowserRuntime runtime) throws Exception {
        try {
            runtime.shutdown().get(20, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            if (!(e.getCause() instanceof AccessDeniedException denied)
                    || !Path.of(denied.getFile()).getFileName().toString().matches("BrowserMetrics-.*\\.pma")) throw e;
            // The workflow separately checks that Windows releases this mapping when Java exits.
            System.out.println("Windows held an open BrowserMetrics mapping at CEF termination");
        }
    }
}
