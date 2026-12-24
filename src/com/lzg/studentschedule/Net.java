package com.lzg.studentschedule;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import okhttp3.Dns;
import okhttp3.OkHttpClient;

/**
 * Shared HTTP client (v1.22).
 *
 * Why not HttpURLConnection: on the author's campus network the
 * stats ping died with SocketTimeoutException connecting to
 * *.workers.dev while the phone browser opened the same host fine.
 * Classic IPv6 route blackhole — DNS returns AAAA first, the IPv6
 * path silently drops packets, and HttpURLConnection waits on that
 * address until the connect timeout instead of falling back.
 * Browsers use Happy Eyeballs (race v4/v6); OkHttp tries resolved
 * addresses in order and retries the next route on failure.
 *
 * Our Dns sorts IPv4 addresses first (IPv6 kept as fallback), so a
 * broken IPv6 path is never tried before a working IPv4 one, and
 * OkHttp's route retry covers the reverse case. Used by both the
 * anonymous-stats ping and the self-updater (check + download).
 */
final class Net {
    private Net() {}

    /** IPv4-first DNS: stable partition of the system resolver result. */
    static final Dns IPV4_FIRST_DNS = new Dns() {
        @Override public List<InetAddress> lookup(String hostname)
                throws UnknownHostException {
            List<InetAddress> all = Dns.SYSTEM.lookup(hostname);
            List<InetAddress> sorted = new ArrayList<>(all.size());
            for (InetAddress a : all) {
                if (a instanceof Inet4Address) sorted.add(a);
            }
            for (InetAddress a : all) {
                if (!(a instanceof Inet4Address)) sorted.add(a);
            }
            return sorted;
        }
    };

    private static volatile OkHttpClient client;

    static OkHttpClient client() {
        OkHttpClient c = client;
        if (c == null) {
            synchronized (Net.class) {
                c = client;
                if (c == null) {
                    c = new OkHttpClient.Builder()
                            .dns(IPV4_FIRST_DNS)
                            .connectTimeout(15, TimeUnit.SECONDS)
                            .readTimeout(30, TimeUnit.SECONDS)
                            .writeTimeout(15, TimeUnit.SECONDS)
                            .retryOnConnectionFailure(true)
                            .build();
                    client = c;
                }
            }
        }
        return c;
    }
}
