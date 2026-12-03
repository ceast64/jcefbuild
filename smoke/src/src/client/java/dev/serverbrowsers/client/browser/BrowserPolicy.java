package dev.serverbrowsers.client.browser;

import java.net.URI;
import dev.serverbrowsers.screen.ScreenLimits;
import org.cef.CefClient;
import org.cef.CefSettings;
import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.callback.CefBeforeDownloadCallback;
import org.cef.callback.CefDownloadItem;
import org.cef.callback.CefDownloadItemCallback;
import org.cef.handler.*;
import org.cef.misc.BoolRef;
import org.cef.network.CefRequest;

public final class BrowserPolicy {
    private BrowserPolicy() {}

    public static boolean httpUrl(String value) {
        return ScreenLimits.httpUrl(value);
    }

    public static void install(CefClient client) {
        client.addRequestHandler(new CefRequestHandlerAdapter() {
            @Override public boolean onBeforeBrowse(CefBrowser browser, CefFrame frame, CefRequest request,
                    boolean gesture, boolean redirect) {
                return !httpUrl(request.getURL());
            }
            @Override public boolean onOpenURLFromTab(CefBrowser browser, CefFrame frame, String url, boolean gesture) {
                return true;
            }
            @Override public CefResourceRequestHandler getResourceRequestHandler(CefBrowser browser, CefFrame frame,
                    CefRequest request, boolean navigation, boolean download, String initiator, BoolRef disable) {
                return new CefResourceRequestHandlerAdapter() {
                    @Override public boolean onBeforeResourceLoad(CefBrowser b, CefFrame f, CefRequest r) {
                        String scheme;
                        try { scheme = URI.create(r.getURL()).getScheme(); }
                        catch (IllegalArgumentException e) { return true; }
                        return download || (navigation && !httpUrl(r.getURL()))
                                || "file".equalsIgnoreCase(scheme);
                    }
                    @Override public void onProtocolExecution(CefBrowser b, CefFrame f, CefRequest r, BoolRef allow) {
                        allow.set(false);
                    }
                };
            }
        });
        client.addDownloadHandler(new CefDownloadHandlerAdapter() {
            @Override public boolean onBeforeDownload(CefBrowser browser, CefDownloadItem item,
                    String suggested, CefBeforeDownloadCallback callback) { return true; }
            @Override public void onDownloadUpdated(CefBrowser browser, CefDownloadItem item,
                    CefDownloadItemCallback callback) { callback.cancel(); }
        });
        client.addDisplayHandler(new CefDisplayHandlerAdapter() {
            @Override public boolean onConsoleMessage(CefBrowser browser, CefSettings.LogSeverity level,
                    String message, String source, int line) { return true; }
        });
        client.addDialogHandler(new CefDialogHandler() {
            @Override public boolean onFileDialog(CefBrowser browser, CefDialogHandler.FileDialogMode mode,
                    String title, String path, java.util.Vector<String> filters,
                    java.util.Vector<String> extensions, java.util.Vector<String> descriptions,
                    org.cef.callback.CefFileDialogCallback callback) {
                callback.Cancel();
                return true;
            }
        });
    }
}
