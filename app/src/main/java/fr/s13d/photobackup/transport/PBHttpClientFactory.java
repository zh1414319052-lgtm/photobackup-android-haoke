package fr.s13d.photobackup.transport;

import android.annotation.SuppressLint;

import androidx.annotation.NonNull;

import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

import fr.s13d.photobackup.Log;
import okhttp3.OkHttpClient;

/**
 * Provides cached OkHttpClients supporting strict TLS, optional self-signed LAN HTTPS,
 * and fast-fail primary LAN connection timeouts when a fallback remote URL is configured.
 */
public final class PBHttpClientFactory {

    private static final String LOG_TAG = "PBHttpClientFactory";
    private static final int DEFAULT_CONNECT_SECONDS = 30;
    private static final int FAST_LAN_CONNECT_SECONDS = 8;
    private static final int IO_TIMEOUT_SECONDS = 60;

    private static volatile OkHttpClient standardClient;
    private static volatile OkHttpClient standardFastClient;
    private static volatile OkHttpClient selfSignedClient;
    private static volatile OkHttpClient selfSignedFastClient;

    private PBHttpClientFactory() {
    }

    @NonNull
    public static OkHttpClient getClient(final boolean trustSelfSigned, final boolean fastConnect) {
        if (!trustSelfSigned) {
            if (fastConnect) {
                if (standardFastClient == null) {
                    synchronized (PBHttpClientFactory.class) {
                        if (standardFastClient == null) {
                            standardFastClient = buildBase(FAST_LAN_CONNECT_SECONDS).build();
                        }
                    }
                }
                return standardFastClient;
            }
            if (standardClient == null) {
                synchronized (PBHttpClientFactory.class) {
                    if (standardClient == null) {
                        standardClient = buildBase(DEFAULT_CONNECT_SECONDS).build();
                    }
                }
            }
            return standardClient;
        }

        if (fastConnect) {
            if (selfSignedFastClient == null) {
                synchronized (PBHttpClientFactory.class) {
                    if (selfSignedFastClient == null) {
                        selfSignedFastClient = applySelfSigned(buildBase(FAST_LAN_CONNECT_SECONDS)).build();
                    }
                }
            }
            return selfSignedFastClient;
        }
        if (selfSignedClient == null) {
            synchronized (PBHttpClientFactory.class) {
                if (selfSignedClient == null) {
                    selfSignedClient = applySelfSigned(buildBase(DEFAULT_CONNECT_SECONDS)).build();
                }
            }
        }
        return selfSignedClient;
    }

    @NonNull
    private static OkHttpClient.Builder buildBase(final int connectTimeoutSec) {
        return new OkHttpClient.Builder()
                .connectTimeout(connectTimeoutSec, TimeUnit.SECONDS)
                .readTimeout(IO_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .writeTimeout(IO_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .followRedirects(false)
                .followSslRedirects(false);
    }

    @SuppressLint({"CustomX509TrustManager", "TrustAllX509TrustManager"})
    @NonNull
    private static OkHttpClient.Builder applySelfSigned(@NonNull final OkHttpClient.Builder builder) {
        try {
            final X509TrustManager trustAll = new X509TrustManager() {
                @Override
                public void checkClientTrusted(final X509Certificate[] chain, final String authType) {
                }

                @Override
                public void checkServerTrusted(final X509Certificate[] chain, final String authType) {
                }

                @Override
                public X509Certificate[] getAcceptedIssuers() {
                    return new X509Certificate[0];
                }
            };
            final SSLContext sslContext = SSLContext.getInstance("TLS");
            sslContext.init(null, new TrustManager[]{trustAll}, new SecureRandom());
            builder.sslSocketFactory(sslContext.getSocketFactory(), trustAll);
            builder.hostnameVerifier((hostname, session) -> true);
        } catch (Exception e) {
            Log.w(LOG_TAG, e);
        }
        return builder;
    }
}
