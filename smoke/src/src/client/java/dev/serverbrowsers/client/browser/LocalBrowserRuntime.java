package dev.serverbrowsers.client.browser;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import javax.swing.SwingUtilities;
import org.cef.CefApp;
import org.cef.CefClient;
import org.cef.OS;
import org.cef.CefSettings;
import org.cef.SystemBootstrap;
import org.cef.browser.*;
import org.cef.handler.*;

/** All runtime and page ownership changes run on AWT's event thread, never Minecraft's render thread. */
public final class LocalBrowserRuntime {
    public enum Status { STARTING, LOADING, ACTIVE, FAILED, CLOSING, CLOSED }
    private CefApp app;
    private final Path sessionDirectory;
    private volatile Path rootCache;
    private final Set<Page> pages = new HashSet<>();
    private boolean stopping;
    private final CompletableFuture<Void> terminated = new CompletableFuture<>();

    public LocalBrowserRuntime(Path sessionDirectory) { this.sessionDirectory = sessionDirectory.toAbsolutePath(); }

    public final class Page {
        public final LatestFrame frames = new LatestFrame();
        public final CompletableFuture<Void> closed = new CompletableFuture<>();
        final BrowserAudio audio = new BrowserAudio();
        private volatile Status status = Status.STARTING;
        private volatile String failure;
        private volatile long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(30);
        private MinecraftBrowser browser;
        private String url;
        private boolean ready;
        private volatile long navigation;
        private volatile long failedNavigation;

        private Page(String url, long navigation) { this.url = url; this.navigation = navigation; }
        public Status status() { return status; }
        public String failure() { return failure; }
        public long failedNavigation() { return failedNavigation; }
        public boolean timedOut() { return (status == Status.STARTING || status == Status.LOADING) && System.nanoTime() > deadline; }

        public boolean navigate(String target, long navigation) {
            if (!BrowserPolicy.httpUrl(target)) throw new IllegalArgumentException("Invalid browser URL");
            if (frames.isClosed()) return false;
            SwingUtilities.invokeLater(() -> {
                if (frames.isClosed()) return;
                boolean same = target.equals(url);
                url = target;
                this.navigation = navigation;
                deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(30);
                if (ready) {
                    status = Status.LOADING;
                    if (same) browser.reload(); else browser.loadURL(target);
                }
            });
            return true;
        }

        public CompletableFuture<Void> close() {
            frames.close();
            audio.close();
            if (status != Status.FAILED && status != Status.CLOSED) status = Status.CLOSING;
            SwingUtilities.invokeLater(() -> {
                if (browser == null) finish(this);
                else if (!browser.closed.isDone()) browser.close(true);
            });
            return closed;
        }

        public void fail(String reason) {
            if (frames.isClosed()) return;
            failure = reason;
            failedNavigation = navigation;
            status = Status.FAILED;
            close();
        }
    }

    public Page open(Path natives, String url, long navigation) {
        if (!BrowserPolicy.httpUrl(url)) throw new IllegalArgumentException("Invalid browser URL");
        Page page = new Page(url, navigation);
        SwingUtilities.invokeLater(() -> start(natives, page));
        return page;
    }

    private void initialize(Path natives) throws IOException {
        if (app != null) return;
        SystemBootstrap.setLoader(name -> {
            if (name.equals("jawt")) System.loadLibrary(name);
            else System.load(natives.resolve(System.mapLibraryName(name)).toAbsolutePath().toString());
        });
        boolean linux = OS.isLinux();
        // Linux must not start Chromium's desktop first-run flow in each temporary CEF profile.
        String[] args = linux
                ? new String[]{"--autoplay-policy=no-user-gesture-required", "--no-first-run", "--ozone-platform=x11"}
                : new String[]{"--autoplay-policy=no-user-gesture-required"};
        if (linux) {
            System.loadLibrary("jawt");
            if (!CefApp.startup(args)) throw new IOException("Linux JCEF startup failed");
        }
        CefSettings settings = new CefSettings();
        settings.windowless_rendering_enabled = true;
        settings.cache_path = "";
        Files.createDirectories(sessionDirectory);
        rootCache = Files.createTempDirectory(sessionDirectory, "cef-");
        // CEF 120+ takes a process-singleton lock here even when page contexts are in-memory.
        settings.root_cache_path = rootCache.toString();
        settings.persist_session_cookies = false;
        settings.log_severity = CefSettings.LogSeverity.LOGSEVERITY_DISABLE;
        settings.browser_subprocess_path = natives.resolve(linux ? "jcef_helper" : "jcef_helper.exe").toString();
        settings.resources_dir_path = natives.toString();
        settings.locales_dir_path = natives.resolve("locales").toString();
        CefApp.addAppHandler(new CefAppHandlerAdapter(args) {
            @Override public void stateHasChanged(CefApp.CefAppState state) {
                if (state == CefApp.CefAppState.TERMINATED) terminated.complete(null);
                if (state == CefApp.CefAppState.INITIALIZATION_FAILED)
                    terminated.completeExceptionally(new IllegalStateException("Native browser initialization failed"));
            }
        });
        app = CefApp.getInstance(args, settings);
    }

    private void start(Path natives, Page page) {
        pages.add(page);
        if (stopping || page.frames.isClosed()) { finish(page); return; }
        CefClient client = null;
        CefRequestContext context = null;
        try {
            initialize(natives);
            client = app.createClient();
            if (CefApp.getState() != CefApp.CefAppState.INITIALIZED) throw new IllegalStateException("Native initialization failed");
            context = CefRequestContext.createContext(new CefRequestContextHandlerAdapter() {});
            BrowserPolicy.install(client);
            page.audio.install(client);
            client.addLifeSpanHandler(new CefLifeSpanHandlerAdapter() {
                @Override public boolean onBeforePopup(CefBrowser b, CefFrame f, String target, String name) { return true; }
                @Override public void onAfterCreated(CefBrowser b) {
                    ((MinecraftBrowser) b).nativeCreated();
                    SwingUtilities.invokeLater(() -> {
                        if (page.frames.isClosed()) { b.close(true); return; }
                        CefRequestContext c = b.getRequestContext();
                        if (c.setPreference("profile.default_content_setting_values.media_stream_mic", 2) != null
                                || c.setPreference("profile.default_content_setting_values.media_stream_camera", 2) != null) {
                            page.fail("Browser permissions failed");
                            return;
                        }
                        page.ready = true;
                        page.status = Status.LOADING;
                        b.setWindowlessFrameRate(30);
                        b.loadURL(page.url);
                    });
                }
                @Override public boolean doClose(CefBrowser b) { return false; }
            });
            client.addLoadHandler(new CefLoadHandlerAdapter() {
                @Override public void onLoadEnd(CefBrowser b, CefFrame f, int code) {
                    if (!f.isMain() || "about:blank".equals(f.getURL())) return;
                    long navigation = page.navigation;
                    SwingUtilities.invokeLater(() -> {
                        if (page.frames.isClosed() || page.navigation != navigation) return;
                        if (code >= 400) page.fail("Page returned HTTP " + code);
                        else page.status = Status.ACTIVE;
                    });
                }
                @Override public void onLoadError(CefBrowser b, CefFrame f, ErrorCode code, String text, String failedUrl) {
                    long navigation = page.navigation;
                    if (f.isMain() && code != ErrorCode.ERR_ABORTED)
                        SwingUtilities.invokeLater(() -> {
                            if (page.navigation == navigation) page.fail("Page load failed (" + code.name() + ")");
                        });
                }
            });
            page.browser = new MinecraftBrowser(client, context, page.frames);
            page.browser.closed.thenRun(() -> finish(page));
            page.browser.createImmediately();
        } catch (IOException | RuntimeException | LinkageError e) {
            page.fail("Browser startup failed (" + e.getClass().getSimpleName() + ")");
            if (page.browser == null) {
                if (context != null) context.dispose();
                if (client != null) client.dispose();
                finish(page);
            }
        }
    }

    private void finish(Page page) {
        page.frames.close();
        page.audio.close();
        pages.remove(page);
        if (page.status != Status.FAILED) page.status = Status.CLOSED;
        page.closed.complete(null);
    }

    public CompletableFuture<Void> shutdown() {
        CompletableFuture<Void> result = new CompletableFuture<>();
        SwingUtilities.invokeLater(() -> {
            stopping = true;
            var closures = pages.stream().map(Page::close).toArray(CompletableFuture[]::new);
            CompletableFuture.allOf(closures).thenRun(() -> SwingUtilities.invokeLater(() -> {
                if (app == null) terminated.complete(null); else app.dispose();
                terminated.whenComplete((ignored, error) -> SwingUtilities.invokeLater(() -> {
                    if (error != null) { result.completeExceptionally(error); return; }
                    try {
                        if (rootCache != null) try (var paths = Files.walk(rootCache)) {
                            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
                        }
                        result.complete(null);
                    } catch (IOException e) { result.completeExceptionally(e); }
                }));
            }));
        });
        return result;
    }

    Path rootCacheDirectory() { return rootCache; }
}
