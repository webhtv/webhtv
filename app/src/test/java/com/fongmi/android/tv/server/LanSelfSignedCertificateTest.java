package com.fongmi.android.tv.server;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Principal;
import java.security.PrivateKey;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.KeyManager;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509KeyManager;
import javax.net.ssl.X509TrustManager;

import static org.junit.Assert.*;

public class LanSelfSignedCertificateTest {

    @Test public void selfSignedCertificateIsValidAndUsableForPinnedTls() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair pair = generator.generateKeyPair();
        final X509Certificate certificate = LanSelfSignedCertificate.create(pair);

        certificate.checkValidity();
        certificate.verify(pair.getPublic());
        assertEquals(certificate.getSubjectX500Principal(), certificate.getIssuerX500Principal());
        assertTrue(certificate.getSubjectX500Principal().getName().contains("WebHTV LAN receiver"));
        assertEquals(pair.getPublic(), certificate.getPublicKey());

        byte[] encoded = certificate.getEncoded();
        X509Certificate reloaded = (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(encoded));
        assertArrayEquals(encoded, reloaded.getEncoded());

        String pin = pinOf(certificate);
        assertEquals(64, pin.length());
        assertEquals(pin, LanTlsIdentity.normalizePin(pin.toUpperCase()));

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try (SSLServerSocket server = (SSLServerSocket) serverContext(pair.getPrivate(), certificate)
                .getServerSocketFactory().createServerSocket(0)) {
            server.setEnabledProtocols(new String[]{"TLSv1.2"});
            server.setSoTimeout(5000);
            int port = server.getLocalPort();
            Future<?> accepted = executor.submit(() -> {
                try (SSLSocket socket = (SSLSocket) server.accept()) {
                    socket.setEnabledProtocols(new String[]{"TLSv1.2"});
                    socket.startHandshake();
                }
                return null;
            });
            try (Socket raw = new Socket()) {
                raw.connect(new InetSocketAddress("127.0.0.1", port), 5000);
                try (SSLSocket socket = (SSLSocket) LanTlsIdentity.clientContext(LanTlsIdentity.pinned(pin))
                        .getSocketFactory().createSocket(raw, "127.0.0.1", port, true)) {
                    socket.setEnabledProtocols(new String[]{"TLSv1.2"});
                    socket.setSoTimeout(5000);
                    socket.startHandshake();
                    X509Certificate peer = (X509Certificate) socket.getSession().getPeerCertificates()[0];
                    assertEquals(pin, pinOf(peer));
                    assertTrue(LanTlsIdentity.matchesHostAndPin("127.0.0.1", "127.0.0.1", pin, socket.getSession()));
                }
            }
            accepted.get(5, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }
    }

    private static SSLContext serverContext(final PrivateKey key, final X509Certificate certificate) throws Exception {
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(new KeyManager[]{new X509KeyManager() {
            @Override public String[] getClientAliases(String type, Principal[] issuers) { return null; }
            @Override public String chooseClientAlias(String[] types, Principal[] issuers, Socket socket) { return null; }
            @Override public String[] getServerAliases(String type, Principal[] issuers) {
                return "RSA".equals(type) ? new String[]{"receiver"} : null;
            }
            @Override public String chooseServerAlias(String type, Principal[] issuers, Socket socket) {
                return "RSA".equals(type) ? "receiver" : null;
            }
            @Override public X509Certificate[] getCertificateChain(String alias) {
                return "receiver".equals(alias) ? new X509Certificate[]{certificate} : null;
            }
            @Override public PrivateKey getPrivateKey(String alias) { return "receiver".equals(alias) ? key : null; }
        }}, new TrustManager[]{new X509TrustManager() {
            @Override public void checkClientTrusted(X509Certificate[] chain, String type) throws CertificateException {}
            @Override public void checkServerTrusted(X509Certificate[] chain, String type) throws CertificateException {}
            @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        }}, null);
        return context;
    }

    private static String pinOf(X509Certificate certificate) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(certificate.getEncoded());
        StringBuilder text = new StringBuilder();
        for (byte value : digest) text.append(String.format("%02x", value));
        return text.toString();
    }
}
