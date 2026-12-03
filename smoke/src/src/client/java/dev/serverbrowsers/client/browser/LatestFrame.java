package dev.serverbrowsers.client.browser;

import java.nio.ByteBuffer;

/** One pending frame; the native callback's buffer never escapes its callback. */
public final class LatestFrame {
    public static final int WIDTH = 1280;
    public static final int HEIGHT = 720;
    private byte[] pending;
    private boolean closed;

    public synchronized void offer(ByteBuffer bgra, int width, int height) {
        if (closed || width != WIDTH || height != HEIGHT || bgra.remaining() != WIDTH * HEIGHT * 4) return;
        if (pending == null) pending = new byte[WIDTH * HEIGHT * 4];
        bgra.duplicate().get(pending);
    }

    public synchronized byte[] take() {
        byte[] frame = pending;
        pending = null;
        return frame;
    }

    public synchronized void close() {
        closed = true;
        pending = null;
    }

    public synchronized boolean isClosed() { return closed; }

    public static void copyRgba(byte[] bgra, ByteBuffer rgba) {
        for (int i = 0; i < bgra.length; i += 4) {
            rgba.put(bgra[i + 2]).put(bgra[i + 1]).put(bgra[i]).put((byte) 255);
        }
    }
}
