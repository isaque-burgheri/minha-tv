package br.isaque.fotostv;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** The phone's page, on the home network only. Every address starts with the one-time code from the QR. */
final class PhotoServer {
    interface Listener {
        void onRequest();
        void onChanged(boolean added);
    }

    private static final int MAX_BODY = 3 * 1024 * 1024;
    private static final int MAX_HEAD = 16 * 1024;

    private final String prefix;
    private final byte[] page;
    private final Store store;
    private final Listener listener;
    private final ServerSocket socket = new ServerSocket();
    private final ExecutorService workers = Executors.newFixedThreadPool(4);

    PhotoServer(String token, byte[] page, Store store, Listener listener) throws IOException {
        prefix = "/" + token + "/";
        this.page = page;
        this.store = store;
        this.listener = listener;
        socket.setReuseAddress(true);
        socket.bind(new InetSocketAddress(8090));
        new Thread(this::accept, "fotos-server").start();
    }

    int port() {
        return socket.getLocalPort();
    }

    /** Takes no new connections; a photo already on its way may still finish (15 s at most between bytes). */
    void close() {
        try {
            socket.close();
        } catch (IOException ignored) {
            // closed either way
        }
        workers.shutdown();
    }

    private void accept() {
        while (!socket.isClosed()) {
            try {
                Socket client = socket.accept();
                workers.execute(() -> serve(client));
            } catch (IOException | RuntimeException e) {
                if (socket.isClosed()) return;
            }
        }
    }

    private void serve(Socket client) {
        try (Socket c = client) {
            c.setSoTimeout(15_000);
            handle(new BufferedInputStream(c.getInputStream()), c.getOutputStream());
        } catch (IOException | RuntimeException ignored) {
            // the phone went away
        }
    }

    private void handle(InputStream in, OutputStream out) throws IOException {
        String[] head = head(in).split("\r\n");
        String[] request = head[0].split(" ");
        if (request.length < 2 || !request[1].startsWith(prefix)) {
            reply(out, "404 Not Found", "text/plain", text("Aponte a câmera para o código na TV de novo."));
            return;
        }
        int length = 0;
        for (String line : head) {
            if (line.toLowerCase(Locale.ROOT).startsWith("content-length:")) {
                try {
                    length = Integer.parseInt(line.substring(15).trim());
                } catch (NumberFormatException e) {
                    length = -1;
                }
            }
        }
        if (length < 0 || length > MAX_BODY) {
            reply(out, "413 Payload Too Large", "text/plain", text("Foto grande demais."));
            return;
        }
        byte[] body = body(in, length);
        listener.onRequest();
        String path = request[1].substring(prefix.length());
        boolean post = "POST".equals(request[0]);
        try {
            if (!post && path.isEmpty()) {
                reply(out, "200 OK", "text/html", page);
            } else if (!post && path.equals("list")) {
                reply(out, "200 OK", "application/json", text(list()));
            } else if (!post && path.startsWith("img/")) {
                byte[] photo = photo(path.substring(4));
                if (photo == null) reply(out, "404 Not Found", "text/plain", new byte[0]);
                else reply(out, "200 OK", "image/jpeg", photo);
            } else if (post && path.equals("upload")) {
                store.add(body);
                listener.onChanged(true);
                reply(out, "200 OK", "application/json", text(list()));
            } else if (post && path.startsWith("delete/")) {
                store.delete(path.substring(7));
                listener.onChanged(false);
                reply(out, "200 OK", "application/json", text(list()));
            } else if (post && path.startsWith("limit/")) {
                store.setLimit(Integer.parseInt(path.substring(6)));
                listener.onChanged(false);
                reply(out, "200 OK", "application/json", text(list()));
            } else {
                reply(out, "404 Not Found", "text/plain", new byte[0]);
            }
        } catch (IOException | IllegalArgumentException e) {
            reply(out, "500 Error", "text/plain", text(String.valueOf(e.getMessage())));
        }
    }

    private byte[] photo(String name) {
        try (InputStream in = store.open(name)) {
            return in == null ? null : all(in);
        } catch (IOException gone) {
            return null;
        }
    }

    private String list() {
        List<String> names = store.names();
        // Names are only ever "foto-<digits>.jpg": nothing to escape.
        return "{\"limit\":" + store.limit() + ",\"names\":["
                + (names.isEmpty() ? "" : "\"" + String.join("\",\"", names) + "\"") + "]}";
    }

    private static String head(InputStream in) throws IOException {
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        int last4 = 0;
        while (last4 != 0x0D0A0D0A) {
            int b = in.read();
            if (b < 0 || head.size() > MAX_HEAD) throw new IOException("bad request");
            head.write(b);
            last4 = last4 << 8 | b;
        }
        return new String(head.toByteArray(), StandardCharsets.ISO_8859_1);
    }

    private static byte[] body(InputStream in, int length) throws IOException {
        byte[] body = new byte[length];
        for (int n = 0; n < length; ) {
            int r = in.read(body, n, length - n);
            if (r < 0) throw new IOException("short body");
            n += r;
        }
        return body;
    }

    static byte[] all(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[16 * 1024];
        for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
        return out.toByteArray();
    }

    private static byte[] text(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static void reply(OutputStream out, String status, String type, byte[] body) throws IOException {
        if (type.startsWith("text/")) type += "; charset=utf-8";
        out.write(text("HTTP/1.1 " + status + "\r\nContent-Type: " + type + "\r\nContent-Length: " + body.length
                + "\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nX-Content-Type-Options: nosniff"
                + "\r\nConnection: close\r\n\r\n"));
        out.write(body);
        out.flush();
    }
}
