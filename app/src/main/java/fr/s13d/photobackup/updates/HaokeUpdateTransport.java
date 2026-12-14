/*
 * Copyright (C) 2026 Haoke Community Optimization
 * Licensed under the Apache License, Version 2.0
 */

package fr.s13d.photobackup.updates;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.net.ssl.HttpsURLConnection;

/**
 * Single-domain HTTPS-only envelope fetcher for Haoke v2 feeds.
 * Rejects redirects, oversized envelopes (>64 KiB), non-200 statuses, and invalid UTF-8.
 */
public final class HaokeUpdateTransport
{
    public interface Fetcher
    {
        String fetch(String url, int timeoutMs, AtomicBoolean cancelled);
    }

    public static final int DEFAULT_TIMEOUT_MS = 12_000;

    private HaokeUpdateTransport()
    {
    }

    public static void validateFeedUrl(String url)
    {
        if (url == null)
        {
            throw new HaokeUpdateError("UNTRUSTED_URL");
        }
        URI uri;
        try
        {
            uri = new URI(url);
        }
        catch (URISyntaxException e)
        {
            throw new HaokeUpdateError("UNTRUSTED_URL");
        }
        String scheme = uri.getScheme();
        String host = uri.getHost();
        String path = uri.getRawPath();
        if (!"https".equals(scheme)
                || !"haoke.org".equals(host)
                || uri.getPort() != -1
                || uri.getRawUserInfo() != null
                || uri.getRawQuery() != null
                || uri.getRawFragment() != null
                || path == null
                || !path.startsWith("/api/client-updates/v2/")
                || path.contains(".."))
        {
            throw new HaokeUpdateError("UNTRUSTED_URL");
        }
    }

    public static Fetcher defaultHttpsFetcher()
    {
        return (url, timeoutMs, cancelled) -> {
            validateFeedUrl(url);
            if (timeoutMs < 1 || timeoutMs > DEFAULT_TIMEOUT_MS)
            {
                throw new HaokeUpdateError("INVALID_TRANSPORT");
            }
            if (cancelled != null && cancelled.get())
            {
                throw new HaokeUpdateError("CANCELLED");
            }
            HttpsURLConnection conn = null;
            try
            {
                URL target = new URL(url);
                HttpURLConnection rawConn = (HttpURLConnection) target.openConnection();
                if (!(rawConn instanceof HttpsURLConnection))
                {
                    throw new HaokeUpdateError("UNTRUSTED_URL");
                }
                conn = (HttpsURLConnection) rawConn;
                conn.setRequestMethod("GET");
                conn.setInstanceFollowRedirects(false);
                conn.setUseCaches(false);
                conn.setDefaultUseCaches(false);
                conn.setDoInput(true);
                conn.setConnectTimeout(timeoutMs);
                conn.setReadTimeout(timeoutMs);
                conn.setRequestProperty("Accept", "application/json");
                conn.setRequestProperty("Cache-Control", "no-store");

                int status = conn.getResponseCode();
                if (cancelled != null && cancelled.get())
                {
                    throw new HaokeUpdateError("CANCELLED");
                }
                if (status != 200 || !url.equals(conn.getURL().toString()))
                {
                    throw new HaokeUpdateError("HTTP_REJECTED");
                }
                String contentLen = conn.getHeaderField("Content-Length");
                if (contentLen != null)
                {
                    try
                    {
                        long declared = Long.parseLong(contentLen.trim());
                        if (declared < 0 || declared > HaokeUpdateValidator.MAX_ENVELOPE_BYTES)
                        {
                            throw new HaokeUpdateError("ENVELOPE_TOO_LARGE");
                        }
                    }
                    catch (NumberFormatException e)
                    {
                        throw new HaokeUpdateError("ENVELOPE_TOO_LARGE");
                    }
                }
                try (InputStream in = conn.getInputStream())
                {
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    byte[] buf = new byte[4096];
                    int total = 0;
                    int n;
                    while ((n = in.read(buf)) != -1)
                    {
                        if (cancelled != null && cancelled.get())
                        {
                            throw new HaokeUpdateError("CANCELLED");
                        }
                        total += n;
                        if (total > HaokeUpdateValidator.MAX_ENVELOPE_BYTES)
                        {
                            throw new HaokeUpdateError("ENVELOPE_TOO_LARGE");
                        }
                        out.write(buf, 0, n);
                    }
                    return HaokeUpdateValidator.decodeUtf8Strict(out.toByteArray());
                }
            }
            catch (HaokeUpdateError e)
            {
                throw e;
            }
            catch (java.net.SocketTimeoutException e)
            {
                throw new HaokeUpdateError("TIMEOUT");
            }
            catch (IOException e)
            {
                if (cancelled != null && cancelled.get())
                {
                    throw new HaokeUpdateError("CANCELLED");
                }
                throw new HaokeUpdateError("UNAVAILABLE");
            }
            finally
            {
                if (conn != null)
                {
                    conn.disconnect();
                }
            }
        };
    }
}
