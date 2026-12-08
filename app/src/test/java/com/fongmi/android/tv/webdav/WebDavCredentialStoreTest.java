package com.fongmi.android.tv.webdav;
import org.junit.Test;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import static org.junit.Assert.*;
public class WebDavCredentialStoreTest {
    private SecretKey key() throws Exception { KeyGenerator generator=KeyGenerator.getInstance("AES"); generator.init(256); return generator.generateKey(); }
    @Test public void encryptsRoundTripsAndRandomizesIv() throws Exception {
        SecretKey key=key(); byte[] plain="url username password shared-passphrase".getBytes(StandardCharsets.UTF_8);
        byte[] first=WebDavCredentialStore.seal(plain,key), second=WebDavCredentialStore.seal(plain,key);
        assertArrayEquals(plain,WebDavCredentialStore.open(first,key)); assertFalse(Arrays.equals(first,second));
        assertFalse(new String(first,StandardCharsets.ISO_8859_1).contains("shared-passphrase"));
    }
    @Test public void wrongKeyAndTamperingFailClosed() throws Exception {
        byte[] wrongKey=WebDavCredentialStore.seal(new byte[]{1,2,3},key());
        assertThrows(Exception.class,()->WebDavCredentialStore.open(wrongKey,key()));
        SecretKey key=key(); byte[] encrypted=WebDavCredentialStore.seal(new byte[]{1,2,3},key); encrypted[encrypted.length-1]^=1;
        byte[] tampered=encrypted; assertThrows(Exception.class,()->WebDavCredentialStore.open(tampered,key));
    }
    @Test public void plaintextAndShortEnvelopeHaveNoFallback() throws Exception {
        SecretKey key=key(); assertThrows(Exception.class,()->WebDavCredentialStore.open(new byte[3],key));
        assertThrows(Exception.class,()->WebDavCredentialStore.open("plaintext old preferences are not supported".getBytes(StandardCharsets.UTF_8),key));
    }
}
