package com.xgimi.dynamicengine;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** The files of the web page (folder web/ui), packed into the APK as Java resources. */
final class WebAssets {
    /** Every file that is served, with its URL, resource and type. Nothing else is reachable. */
    private static final String[][] FILES = {
        { "/", "/ui/index.html", "text/html; charset=utf-8" },
        { "/calibrate", "/ui/index.html", "text/html; charset=utf-8" },
        { "/messen", "/ui/messen.html", "text/html; charset=utf-8" },
        { "/ui/app.css", "/ui/app.css", "text/css; charset=utf-8" },
        { "/ui/language.js", "/ui/language.js", "text/javascript; charset=utf-8" },
        { "/ui/app.js", "/ui/app.js", "text/javascript; charset=utf-8" },
        { "/ui/dm-sans-latin.woff2", "/ui/dm-sans-latin.woff2", "font/woff2" },
        { "/ui/jost-latin.woff2", "/ui/jost-latin.woff2", "font/woff2" },
        { "/icon.svg", "/ui/icon.svg", "image/svg+xml; charset=utf-8" },
        { "/manifest.webmanifest", "/ui/manifest.webmanifest", "application/manifest+json; charset=utf-8" },
    };

    final byte[] body;
    final String contentType;

    private WebAssets(byte[] body, String contentType) {
        this.body = body;
        this.contentType = contentType;
    }

    /** The file for a URL path, or null if there is none. */
    static WebAssets find(String path) throws IOException {
        for (String[] f : FILES) {
            if (f[0].equals(path)) return new WebAssets(read(f[1]), f[2]);
        }
        return null;
    }

    private static byte[] read(String resource) throws IOException {
        try (InputStream in = WebAssets.class.getResourceAsStream(resource)) {
            if (in == null) throw new IOException("Missing in this build: " + resource);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }
}
