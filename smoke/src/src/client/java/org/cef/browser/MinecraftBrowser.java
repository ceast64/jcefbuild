package org.cef.browser;

import dev.serverbrowsers.client.browser.LatestFrame;
import java.awt.Component;
import java.awt.Canvas;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import javax.swing.SwingUtilities;
import org.cef.CefBrowserSettings;
import org.cef.CefClient;
import org.cef.handler.CefRenderHandler;
import org.cef.handler.CefScreenInfo;
import org.cef.callback.CefDragData;

/** Package placement is required by the pinned binding's package-private native browser base. */
public final class MinecraftBrowser extends CefBrowser_N implements CefRenderHandler {
    private final LatestFrame frames;
    public final CompletableFuture<Void> closed = new CompletableFuture<>();
    private boolean created;
    private boolean closeRequested;
    private boolean closeScheduled;
    private final Canvas component = new Canvas();

    public MinecraftBrowser(CefClient client, CefRequestContext context, LatestFrame frames) {
        super(client, "about:blank", context, null, null, new CefBrowserSettings());
        this.frames = frames;
    }

    @Override public CefRenderHandler getRenderHandler() { return this; }
    @Override public Rectangle getViewRect(CefBrowser browser) {
        return new Rectangle(0, 0, LatestFrame.WIDTH, LatestFrame.HEIGHT);
    }
    @Override public boolean getScreenInfo(CefBrowser browser, CefScreenInfo info) {
        return false;
    }
    @Override public Point getScreenPoint(CefBrowser browser, Point point) { return new Point(point); }
    @Override public void onPaint(CefBrowser browser, boolean popup, Rectangle[] dirty,
            ByteBuffer buffer, int width, int height) {
        if (!popup) frames.offer(buffer, width, height);
    }
    @Override public void onPopupShow(CefBrowser browser, boolean show) {}
    @Override public void onPopupSize(CefBrowser browser, Rectangle size) {}
    @Override public void addOnPaintListener(Consumer<CefPaintEvent> listener) {}
    @Override public void setOnPaintListener(Consumer<CefPaintEvent> listener) {}
    @Override public void removeOnPaintListener(Consumer<CefPaintEvent> listener) {}
    @Override public boolean onCursorChange(CefBrowser browser, int cursor) { return true; }
    @Override public boolean startDragging(CefBrowser browser, CefDragData data, int mask, int x, int y) { return false; }
    @Override public void updateDragCursor(CefBrowser browser, int operation) {}
    @Override public Component getUIComponent() { return component; }
    // No interactive host window: the stock client's focus callback would re-enter Chromium focus.
    @Override public void setFocus(boolean enable) {}
    @Override public void createImmediately() {
        createBrowser(getClient(), 0, getUrl(), true, false, null, getRequestContext());
    }
    public synchronized void nativeCreated() {
        created = true;
        if (closeRequested) close(true);
    }
    @Override public synchronized void close(boolean force) {
        frames.close();
        if (!created) closeRequested = true;
        else if (!closeScheduled) {
            closeScheduled = true;
            // Closing inside onAfterCreated races Chromium's unfinished native initialization.
            SwingUtilities.invokeLater(() -> super.close(force));
        }
    }
    @Override public boolean doClose() { return false; }
    @Override public void onBeforeClose() {
        frames.close();
        CefClient client = getClient();
        super.onBeforeClose(); // The binding disposes this browser's request context here.
        SwingUtilities.invokeLater(() -> {
            client.dispose();
            closed.complete(null);
        });
    }
    @Override protected CefBrowser_N createDevToolsBrowser(CefClient client, String url,
            CefRequestContext context, CefBrowser_N parent, Point inspectAt) {
        throw new UnsupportedOperationException("Development tools are disabled");
    }
    @Override public CompletableFuture<BufferedImage> createScreenshot(boolean nativeResolution) {
        return CompletableFuture.failedFuture(new UnsupportedOperationException("Use Minecraft screenshots"));
    }
}
