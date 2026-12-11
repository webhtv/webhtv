package com.fongmi.android.tv.player.cenc;

import java.security.GeneralSecurityException;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;

/**
 * CENC AES-CTR 解密。
 * <p>
 * CTR 的密钥流按位置可寻址：第 n 个块的密钥流 = AES(counter)，counter = IV + n，
 * 所以任意切片都能单独解密，不需要从样本开头算。
 * <p>
 * 这里刻意不用 {@code AES/CTR/NoPadding}：那意味着每个样本都要 getInstance + init 一次 Cipher，
 * 一次 4MB 的 Range 里有几千个样本，光 Cipher 初始化就能吃掉几秒。
 * 改成只用一个 ECB 实例、按请求 init 一次，自己拼 counter 块做密钥流再异或；
 * 剩下的耗时才是 AES 本身。
 */
public final class CencCipher {

    private final Cipher ecb;

    public CencCipher(byte[] key) throws GeneralSecurityException {
        ecb = Cipher.getInstance("AES/ECB/NoPadding");
        ecb.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"));
    }

    /**
     * 原地解密 {@code buffer[offset, offset+length)}，{@code keystreamOffset} 是这段数据在样本内的偏移。
     */
    public void decrypt(byte[] iv, int ivSize, long keystreamOffset, byte[] buffer, int offset, int length) throws GeneralSecurityException {
        if (length <= 0 || iv == null) return;
        int skip = (int) (keystreamOffset % 16);
        int blocks = (skip + length + 15) / 16;
        byte[] counters = new byte[blocks * 16];
        byte[] counter = new byte[16];
        System.arraycopy(iv, 0, counter, 0, Math.min(ivSize, 16));
        add(counter, ivSize >= 16 ? 0 : 8, keystreamOffset / 16);
        for (int i = 0; i < blocks; i++) {
            System.arraycopy(counter, 0, counters, i * 16, 16);
            increment(counter);
        }
        byte[] keystream = ecb.doFinal(counters);
        for (int i = 0; i < length; i++) buffer[offset + i] ^= keystream[skip + i];
    }

    /**
     * 给 counter 加一个整数。8 字节 IV 时只有后 8 字节参与计数（前 8 字节是固定 IV），
     * 16 字节 IV 时整个 counter 一起进位。
     */
    private static void add(byte[] counter, int start, long value) {
        long carry = value;
        for (int i = 15; i >= start && carry != 0; i--) {
            long sum = (counter[i] & 0xffL) + (carry & 0xff);
            counter[i] = (byte) sum;
            carry = (carry >>> 8) + (sum >>> 8);
        }
    }

    private static void increment(byte[] counter) {
        for (int i = 15; i >= 0; i--) if (++counter[i] != 0) return;
    }
}
