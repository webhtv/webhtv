package com.github.catvod;

import com.github.catvod.utils.Util;

public class Proxy {

    private static volatile int port = -1;
    private static volatile String leaseQuery = "";

    public static void set(int port) {
        Proxy.port = port;
    }

    public static void setLoopbackLease(int port, String lease) {
        leaseQuery = "&lease=" + lease;
        set(port);
    }

    public static String getLeaseQuery() { return leaseQuery; }

    public static int getPort() {
        return port;
    }

    public static String getUrl(boolean local) {
        return "http://" + (local || !leaseQuery.isEmpty() ? "127.0.0.1" : Util.getIp()) + ":" + getPort() + "/proxy";
    }
}
