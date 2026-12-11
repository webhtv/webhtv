package com.fongmi.android.tv.server;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import com.fongmi.android.tv.App;
import com.github.catvod.crawler.SpiderDebug;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.Principal;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

import javax.net.ssl.KeyManager;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLServerSocketFactory;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509KeyManager;
import javax.net.ssl.X509TrustManager;
import javax.security.auth.x500.X500Principal;

final class LanTlsIdentity {
    static final String PROTOCOL = "TLSv1.2";
    private static final String PROVIDER = "AndroidKeyStore";
    // v2：旧 alias 生成的私钥同时允许 RSA-PSS，Android 8 的 Conscrypt 在 TLS 1.2 握手签名时
    // 会报 "RSA routines:OPENSSL_internal:internal error"，证书发不到对端，发起端读不到指纹。
    // 换 alias 让旧私钥作废，只用 PKCS1 padding 重建。
    private static final String ALIAS = "webhtv_lan_tls_receiver_v2";
    private static final String LOCAL_KEY_FILE = "lan_tls_identity.key";
    private static final String LOCAL_CERTIFICATE_FILE = "lan_tls_identity.crt";
    private static final Pattern PIN = Pattern.compile("[0-9a-f]{64}");
    final SSLServerSocketFactory sockets;
    final String fingerprint;

    private LanTlsIdentity(SSLServerSocketFactory sockets, String fingerprint) {
        this.sockets = sockets;
        this.fingerprint = fingerprint;
    }

    static synchronized LanTlsIdentity load() throws GeneralSecurityException, IOException {
        // 一律优先用文件私钥（软件 RSA）。
        // AndroidKeyStore 的私钥不可导出，而 TLS 握手阶段 Conscrypt 会对私钥直接做 RSA 运算
        // （native_crypto.cc 报 "RSA routines:OPENSSL_internal:internal error"，0x04000044），
        // 这条路走不通 → 服务端握手失败、证书发不出去，发起端只看到 connection closed。
        // 注意：签名自检走的是 keystore 代理签名，能通过，与 TLS 实际那条路不同，不能作为判据。
        try {
            return fromLocal();
        } catch (GeneralSecurityException | IOException | RuntimeException e) {
            SpiderDebug.log("lan", "本地自签身份不可用，改用 AndroidKeyStore：%s", e.toString());
        }
        try {
            return fromKeystore();
        } catch (GeneralSecurityException | IOException | RuntimeException e) {
            // 精简固件（如部分电视）上 AndroidKeyStore 生成不了证书，TLS 接收口就起不来，
            // 发送端探测指纹失败 → 首次配对连输入配对码的机会都没有。
            // 这里退回软件自签证书：指纹核对机制不变，只是指纹改由这张本地证书给出。
            SpiderDebug.log("lan", "AndroidKeyStore 身份不可用，改用本地自签证书：%s", e.toString());
            return fromLocal();
        }
    }

    private static LanTlsIdentity fromKeystore() throws GeneralSecurityException, IOException {
        KeyStore store = KeyStore.getInstance(PROVIDER);
        store.load(null);
        if (!store.containsAlias(ALIAS)) {
            KeyPairGenerator generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, PROVIDER);
            generator.initialize(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                    .setKeySize(2048)
                    // API 24–28 Conscrypt submits an already hashed TLS signature to NONEwithRSA.
                    .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256,
                            KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512)
                    .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
                    .setCertificateSubject(new X500Principal("CN=WebHTV LAN receiver"))
                    .build());
            generator.generateKeyPair();
        }
        if (!(store.getKey(ALIAS, null) instanceof PrivateKey) || !(store.getCertificate(ALIAS) instanceof X509Certificate)) {
            throw new GeneralSecurityException("LAN identity unavailable");
        }
        final PrivateKey key = (PrivateKey) store.getKey(ALIAS, null);
        final X509Certificate certificate = (X509Certificate) store.getCertificate(ALIAS);
        SpiderDebug.log("lan", "keystore 身份就绪 sig=%s key=%s", certificate.getSigAlgName(), key.getAlgorithm());
        selfCheck(key);
        return new LanTlsIdentity(socketsFor(key, certificate), fingerprint(certificate));
    }

    /** 软件证书兜底：密钥与证书落在应用私有目录，重启后指纹保持不变，已配对设备不会失效。 */
    private static LanTlsIdentity fromLocal() throws GeneralSecurityException, IOException {
        App app = App.get();
        if (app == null) throw new IOException("local lan certificate needs application context");
        File dir = app.getNoBackupFilesDir();
        File keyFile = new File(dir, LOCAL_KEY_FILE);
        File certificateFile = new File(dir, LOCAL_CERTIFICATE_FILE);
        PrivateKey key = null;
        X509Certificate certificate = null;
        if (keyFile.isFile() && certificateFile.isFile()) {
            try {
                byte[] keyBytes = Base64.decode(readText(keyFile), Base64.NO_WRAP);
                byte[] certificateBytes = Base64.decode(readText(certificateFile), Base64.NO_WRAP);
                key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(keyBytes));
                certificate = (X509Certificate) CertificateFactory.getInstance("X.509")
                        .generateCertificate(new ByteArrayInputStream(certificateBytes));
                certificate.checkValidity();
            } catch (Exception e) {
                SpiderDebug.log("lan", "本地自签证书不可用，重新生成：%s", e.toString());
                key = null;
                certificate = null;
            }
        }
        if (key == null || certificate == null) {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            KeyPair pair = generator.generateKeyPair();
            certificate = LanSelfSignedCertificate.create(pair);
            key = pair.getPrivate();
            writeText(keyFile, Base64.encodeToString(pair.getPrivate().getEncoded(), Base64.NO_WRAP));
            writeText(certificateFile, Base64.encodeToString(certificate.getEncoded(), Base64.NO_WRAP));
            if (!keyFile.isFile() || !certificateFile.isFile()) {
                throw new IOException("local lan certificate not persisted");
            }
        }
        SpiderDebug.log("lan", "本地自签身份就绪 sig=%s", certificate.getSigAlgName());
        selfCheck(key);
        return new LanTlsIdentity(socketsFor(key, certificate), fingerprint(certificate));
    }

    private static SSLServerSocketFactory socketsFor(final PrivateKey key, final X509Certificate certificate) throws GeneralSecurityException {
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(new KeyManager[]{new X509KeyManager() {
            @Override public String[] getClientAliases(String type, Principal[] issuers) { return null; }
            @Override public String chooseClientAlias(String[] types, Principal[] issuers, Socket socket) { return null; }
            @Override public String[] getServerAliases(String type, Principal[] issuers) {
                return "RSA".equals(type) ? new String[]{ALIAS} : null;
            }
            @Override public String chooseServerAlias(String type, Principal[] issuers, Socket socket) {
                return "RSA".equals(type) ? ALIAS : null;
            }
            @Override public X509Certificate[] getCertificateChain(String alias) {
                return ALIAS.equals(alias) ? new X509Certificate[]{certificate} : null;
            }
            @Override public PrivateKey getPrivateKey(String alias) { return ALIAS.equals(alias) ? key : null; }
        }}, null, null);
        return context.getServerSocketFactory();
    }

    private static String readText(File file) throws IOException {
        try (FileInputStream in = new FileInputStream(file)) {
            StringBuilder text = new StringBuilder();
            int value;
            while ((value = in.read()) != -1) text.append((char) value);
            return text.toString().trim();
        }
    }

    private static void writeText(File file, String text) throws IOException {
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(text.getBytes(StandardCharsets.US_ASCII));
        }
    }

    static String normalizePin(String value) {
        String pin = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        return PIN.matcher(pin).matches() ? pin : "";
    }

    static X509TrustManager pinned(String expected) throws IOException {
        String pin = normalizePin(expected);
        if (pin.isEmpty()) throw new IOException("Receiver fingerprint verification required");
        return new ReceiverTrustManager() {
            @Override public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
                if (chain == null || chain.length == 0 || !pin.equals(fingerprint(chain[0]))) {
                    throw new CertificateException("Receiver certificate mismatch");
                }
            }
        };
    }

    static SSLContext clientContext(X509TrustManager trust) throws GeneralSecurityException {
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, new TrustManager[]{trust}, null);
        return context;
    }

    static boolean matchesHostAndPin(String expectedHost, String actualHost, String pin, SSLSession session) {
        if (!expectedHost.equalsIgnoreCase(actualHost)) return false;
        try {
            java.security.cert.Certificate[] chain = session.getPeerCertificates();
            return chain.length > 0 && chain[0] instanceof X509Certificate
                    && pin.equals(fingerprint((X509Certificate) chain[0]));
        } catch (SSLPeerUnverifiedException | CertificateException e) {
            return false;
        }
    }

    /**
     * 握手失败排查用：本机私钥到底能不能完成 TLS 需要的签名，由日志直接给结论，不靠推断。
     * 只有失败才值得一条警告级日志，通过时记 info 即可。
     */
    private static void selfCheck(PrivateKey key) {
        checkSignature(key, "PKCS1(SHA256withRSA)", "SHA256withRSA");
        checkSignature(key, "prehashed(NONEwithRSA)", "NONEwithRSA");
    }

    private static void checkSignature(PrivateKey key, String label, String algorithm) {
        try {
            Signature signature = Signature.getInstance(algorithm);
            signature.initSign(key);
            signature.update("webhtv-lan".getBytes(StandardCharsets.US_ASCII));
            signature.sign();
            SpiderDebug.log("lan", "签名自检 %s 通过", label);
        } catch (Throwable e) {
            SpiderDebug.log("lan", "签名自检 %s 失败：%s", label, e.toString());
        }
    }

    static String probe(String host, int port) throws IOException {
        AtomicReference<String> observed = new AtomicReference<>();
        X509TrustManager probe = new ReceiverTrustManager() {
            @Override public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
                if (chain != null && chain.length > 0) observed.set(fingerprint(chain[0]));
                throw new CertificateException("Unverified receiver certificate");
            }
        };
        SpiderDebug.log("lan", "读取接收端指纹 host=%s port=%d", host, port);
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), LanTlsPolicy.HEADER_TIMEOUT_MS);
            try (SSLSocket tls = (SSLSocket) clientContext(probe).getSocketFactory().createSocket(socket, host, port, true)) {
                tls.setEnabledProtocols(new String[]{PROTOCOL});
                tls.setSoTimeout(LanTlsPolicy.HEADER_TIMEOUT_MS);
                tls.startHandshake();
            }
        } catch (GeneralSecurityException | IOException e) {
            String pin = observed.get();
            // 自签证书按设计不会被信任：这里主动抛 CertificateException 只是为了在握手时抓到证书，
            // 抓到 pin 就是成功。旧文案写"读取接收端指纹失败"，每次都误导排查。
            if (pin != null) SpiderDebug.log("lan", "接收端指纹已读取（自签证书未建立信任）host=%s port=%d pin=%s",
                    host, port, pin);
            else SpiderDebug.log("lan", "读取接收端指纹失败 host=%s port=%d error=%s", host, port, e.toString());
            if (pin != null) return pin;
        }
        throw new IOException("Could not read receiver fingerprint");
    }

    private static String fingerprint(X509Certificate certificate) throws CertificateException {
        String pin = LanSecureChannel.pinOf(certificate.getEncoded());
        if (pin == null) throw new CertificateException("Receiver fingerprint unavailable");
        return pin;
    }

    private abstract static class ReceiverTrustManager implements X509TrustManager {
        @Override public final void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            throw new CertificateException("Client certificates not used");
        }
        @Override public final X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
    }
}
