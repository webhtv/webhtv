package com.fongmi.android.tv.tts;

import java.io.ByteArrayOutputStream;

/**
 * 微软 Edge 朗读的 Sec-MS-GEC 令牌（v2 格式）。
 *
 * 2026 年 10 月微软换了校验逻辑：v1 令牌（纯 SHA-256 十六进制）一律 403，必须换成
 * {@code <16 位 CS64>-<64 位 SHA256>} 的 v2 令牌，且 {@code Sec-MS-GEC-Version} 前缀由
 * {@code 1-} 改成 {@code 2-}、握手要带 MUID Cookie。这里按上游 edge-tts 7.4.x 的
 * {@code drm.py} 逐位移植（含它自定义的 SHA-256 初始状态与 CS64 校验），
 * 不追新协议细节、只保证与上游输出逐字节一致。
 */
final class EdgeDrm {

    private static final String TRUSTED_CLIENT_TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4";
    private static final long WIN_EPOCH_SECONDS = 11644473600L;
    private static final int CS64_FACTOR = 0x82893933;
    private static final int CS64_ADJUSTMENT0 = 0xF2F90B1A;
    private static final int CS64_ADJUSTMENT1 = 0x0B1A0000;
    private static final int SHA256_ADJUSTMENT = 0xC9DC06A7;
    private static final int SHA256_SIGMA0_ADJUSTMENT = 0x059C0B80;
    private static final int SHA256_SIGMA1_ADJUSTMENT = 0x000B92C0;

    private static final int[] ROUND_CONSTANTS = {
            0x428A2F98, 0x71374491, 0xB5C0FBCF, 0xE9B5DBA5,
            0x3956C25B, 0x59F111F1, 0x923F82A4, 0xAB1C5ED5,
            0xD807AA98, 0x12835B01, 0x243185BE, 0x550C7DC3,
            0x72BE5D74, 0x80DEB1FE, 0x9BDC06A7, 0xC19BF174,
            0xE49B69C1, 0xEFBE4786, 0x0FC19DC6, 0x240CA1CC,
            0x2DE92C6F, 0x4A7484AA, 0x5CB0A9DC, 0x76F988DA,
            0x983E5152, 0xA831C66D, 0xB00327C8, 0xBF597FC7,
            0xC6E00BF3, 0xD5A79147, 0x06CA6351, 0x14292967,
            0x27B70A85, 0x2E1B2138, 0x4D2C6DFC, 0x53380D13,
            0x650A7354, 0x766A0ABB, 0x81C2C92E, 0x92722C85,
            0xA2BFE8A1, 0xA81A664B, 0xC24B8B70, 0xC76C51A3,
            0xD192E819, 0xD6990624, 0xF40E3585, 0x106AA070,
            0x19A4C116, 0x1E376C08, 0x2748774C, 0x34B0BCB5,
            0x391C0CB3, 0x4ED8AA4A, 0x5B9CCA4F, 0x682E6FF3,
            0x748F82EE, 0x78A5636F, 0x84C87814, 0x8CC70208,
            0x90BEFFFA, 0xA4506CEB, 0xBEF9A3F7, 0xC67178F2
    };

    private static final int[] INITIAL = {
            0x6A09E667, 0xBB67AE85, 0x3C6EF372, 0xA54FF53A,
            0x510E527F, 0x9B05688C, 0x1F83D9AB, 0x5BE0CD19
    };

    private static final int[] STATE = {
            0xFD9FBEA2, 0x91243CE7, 0xBE499094, 0xCD2E1E0A,
            0x6C006F49, 0x04BD35AB, 0xFEB0A7E4, 0x03EFFBD2
    };

    private static final int[] SCHEDULE = {
            0xEB24BF9E, 0x1558691F, 0xA0C09EE2, 0x0CFA32BA,
            0xA622EE8C, 0xD1DD9491, 0xC0DD25A0, 0xF9E70AB6,
            0xF0C31573, 0x7058CE4E, 0x7188E606, 0x00E5AB33,
            0xD258B060, 0x72766564
    };


    private static final int[] CS64_COEFFICIENTS = {
            0xE82E91B1, 0x44DE24C6, 0x3BEB65BC, 0xC89C5933,
            0x8D1EC211, 0x314EF5D5, 0xE92491B1, 0xF0A5B9D5,
            0x06064CF3, 0xDA79FA60, 0xBED20560, 0x89F9C9F8,
            0x35FA38C6, 0xCB49E3C6
    };

    private static final int[] CS64_COEFFICIENTS_OFFSET = {
            0xB32700D0, 0x88DFF51D, 0x29514038, 0xB328CBDF,
            0xD405B4D5, 0x26E55F3C, 0x607801C6, 0x82B2C1FB,
            0xFA51A3DA, 0x207CC464, 0x3C3C74F3, 0xD2D14B61,
            0xBB04A2C1, 0xC5626167
    };

    private EdgeDrm() {
    }

    /** 当前时间的 v2 令牌；unixSeconds 仅供测试固定时间。 */
    static String secMsGec(long unixSeconds) {
        long ticks = unixSeconds + WIN_EPOCH_SECONDS;
        ticks -= ticks % 300L;
        ticks *= 10_000_000L;
        byte[] data = (ticks + TRUSTED_CLIENT_TOKEN).getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        byte[] digest = sha256Digest(data);
        int[] cs64 = cs64Digest(data, digest);
        return hexLe(cs64[0]) + hexLe(cs64[1]) + "-" + hexBe(digest);
    }

    static String secMsGec() {
        return secMsGec(System.currentTimeMillis() / 1000L);
    }

    /** 与 Python struct.pack("<II") 再 hex() 一致：低字节在前。 */
    private static String hexLe(int value) {
        StringBuilder sb = new StringBuilder(8);
        for (int i = 0; i < 4; i++) sb.append(String.format(java.util.Locale.US, "%02X", (value >>> (8 * i)) & 0xFF));
        return sb.toString();
    }

    private static String hexBe(byte[] digest) {
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) sb.append(String.format(java.util.Locale.US, "%02X", b & 0xFF));
        return sb.toString();
    }

    private static int sigma0(int value) {
        return Integer.rotateRight(value, 7) ^ Integer.rotateRight(value, 18) ^ (value >>> 3);
    }

    private static int sigma1(int value) {
        return Integer.rotateRight(value, 17) ^ Integer.rotateRight(value, 19) ^ (value >>> 10);
    }

    private static void expandSchedule(int[] words, int firstWord) {
        for (int index = firstWord; index < 64; index++) {
            words[index] = sigma1(words[index - 2]) + words[index - 7] + sigma0(words[index - 15]) + words[index - 16];
        }
    }

    /** 标准 SHA-256 压缩；firstRound=14 时沿用上游的“从第 14 轮接着算”技巧与替换过的常量。 */
    private static int[] rounds(int[] state, int[] words, int firstRound) {
        int a = state[0], b = state[1], c = state[2], d = state[3];
        int e = state[4], f = state[5], g = state[6], h = state[7];
        for (int index = firstRound; index < 64; index++) {
            int constant = (index == 14 && firstRound == 14) ? SHA256_ADJUSTMENT : ROUND_CONSTANTS[index];
            int s1 = Integer.rotateRight(e, 6) ^ Integer.rotateRight(e, 11) ^ Integer.rotateRight(e, 25);
            int ch = (e & f) ^ (~e & g);
            int t1 = h + s1 + ch + constant + words[index];
            int s0 = Integer.rotateRight(a, 2) ^ Integer.rotateRight(a, 13) ^ Integer.rotateRight(a, 22);
            int maj = (a & b) ^ (a & c) ^ (b & c);
            int t2 = s0 + maj;
            h = g; g = f; f = e; e = d + t1;
            d = c; c = b; b = a; a = t1 + t2;
        }
        return new int[]{a, b, c, d, e, f, g, h};
    }

    /** 上游的“首块部分状态”预处理：把前 7 字节直接算成 SHA-256 中间状态。 */
    private static int[] sha256Init(byte[] first7) {
        int[] words = new int[64];
        int prefix3 = (first7[0] << 16) | (first7[1] << 8) | first7[2];
        int next4 = (first7[3] << 24) | (first7[4] << 16) | (first7[5] << 8) | first7[6];
        words[14] = prefix3;
        words[15] = next4;
        for (int index = 16; index <= 29; index++) {
            int value = SCHEDULE[index - 16];
            if (index == 16) value += sigma1(words[index - 2]) ^ SHA256_SIGMA1_ADJUSTMENT;
            else value += sigma1(words[index - 2]);
            if (index >= 21) value += words[index - 7];
            if (index == 29) value += sigma0(words[index - 15]) ^ SHA256_SIGMA0_ADJUSTMENT;
            else if (index >= 29) value += sigma0(words[index - 15]);
            words[index] = value;
        }
        words[30] = sigma1(words[28]) + words[23] + sigma0(words[15]) + words[14]
                + SHA256_ADJUSTMENT - ROUND_CONSTANTS[14];
        expandSchedule(words, 31);
        int[] working = rounds(STATE, words, 14);
        int[] state = new int[8];
        for (int i = 0; i < 8; i++) state[i] = INITIAL[i] + working[i];
        return state;
    }

    private static byte[] sha256Digest(byte[] data) {
        int length = 57 + data.length;
        // 上游把 (55-length) 按 64 取模补零，再补 8 字节大端长度
        int zeros = ((55 - length) % 64 + 64) % 64;
        byte[] padded = new byte[data.length - 7 + 1 + zeros + 8];
        int offset = 0;
        for (int i = 7; i < data.length; i++) padded[offset++] = data[i];
        padded[offset++] = (byte) 0x80;
        offset += zeros;
        // 块尾 8 字节大端长度
        long bits = (long) length * 8L;
        int tail = padded.length - 8;
        for (int i = 0; i < 8; i++) padded[tail + i] = (byte) (bits >>> (56 - 8 * i));
        int[] state = sha256Init(data);
        for (int base = 0; base < padded.length; base += 64) {
            int[] words = new int[64];
            for (int i = 0; i < 16; i++) {
                int p = base + i * 4;
                words[i] = ((padded[p] & 0xFF) << 24) | ((padded[p + 1] & 0xFF) << 16)
                        | ((padded[p + 2] & 0xFF) << 8) | (padded[p + 3] & 0xFF);
            }
            expandSchedule(words, 16);
            int[] working = rounds(state, words, 0);
            for (int i = 0; i < 8; i++) state[i] += working[i];
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(32);
        for (int word : state) {
            out.write(word >>> 24);
            out.write(word >>> 16);
            out.write(word >>> 8);
            out.write(word);
        }
        return out.toByteArray();
    }

    private static int[] wordsLe4Even(byte[] data) {
        int count = (data.length + 3) / 4;
        int[] words = new int[count % 2 == 0 ? count : count + 1];
        for (int i = 0; i < count; i++) {
            int p = i * 4;
            int b0 = p < data.length ? data[p] & 0xFF : 0;
            int b1 = p + 1 < data.length ? data[p + 1] & 0xFF : 0;
            int b2 = p + 2 < data.length ? data[p + 2] & 0xFF : 0;
            int b3 = p + 3 < data.length ? data[p + 3] & 0xFF : 0;
            words[i] = b0 | (b1 << 8) | (b2 << 16) | (b3 << 24);
        }
        return words;
    }

    private static int[] cs64Digest(byte[] data, byte[] digest) {
        int keyA = (digest[0] & 0xFF) | ((digest[1] & 0xFF) << 8) | ((digest[2] & 0xFF) << 16) | ((digest[3] & 0xFF) << 24);
        int keyB = (digest[4] & 0xFF) | ((digest[5] & 0xFF) << 8) | ((digest[6] & 0xFF) << 16) | ((digest[7] & 0xFF) << 24);
        keyA |= 1;
        keyB |= 1;
        int[] factors = {keyA * CS64_FACTOR, keyB * CS64_FACTOR};
        int[] terms = new int[CS64_COEFFICIENTS.length + 64];
        int[] offsets = new int[terms.length];
        int used = 0;
        for (int i = 0; i < CS64_COEFFICIENTS.length; i++) {
            terms[used] = CS64_COEFFICIENTS[i] * factors[i % 2];
            offsets[used] = CS64_COEFFICIENTS_OFFSET[i];
            used++;
        }
        byte[] prefixed = new byte[data.length + 1];
        System.arraycopy(data, 0, prefixed, 1, data.length);
        int[] words = wordsLe4Even(prefixed);
        for (int index = 0; index < words.length; index++) {
            int word = words[index];
            int term = word * (index % 2 == 0 ? keyA : keyB);
            int offset = Integer.rotateLeft(word, 16) * (index % 2 == 0 ? 0xEF0569FB : 0xC31713DB);
            if (index == 0) {
                term += CS64_ADJUSTMENT0 * factors[0];
                offset += CS64_ADJUSTMENT1;
            }
            terms[used] = term;
            offsets[used] = offset;
            used++;
        }
        int swapAcc = 0, swapLast = 0, state = 0, acc = 0;
        for (int index = 0; index + 1 < used; index += 2) {
            int x = terms[index], y = terms[index + 1];
            int t = Integer.rotateLeft(offsets[index] + x, 16);
            int q = t * 0x76F50F34;
            swapAcc += Integer.rotateLeft(q, 16) * 0xC3EFEA97 + q;
            t = Integer.rotateLeft(offsets[index + 1] + y, 16);
            q = t * 0x1881CE3C;
            swapLast = Integer.rotateLeft(q, 16) * 0x35BD1EC9 + q;
            swapAcc += swapLast;
            state = state * keyA + x;
            state = Integer.rotateLeft(state, 16) * 0xCF98B111;
            state = Integer.rotateLeft(state, 16) * 0x87085B9F;
            state = Integer.rotateLeft(state, 16) * 0x12CEB96D;
            state = Integer.rotateLeft(state, 16) * 0x257E1D83;
            acc += state;
            t = state * keyB + y;
            t = Integer.rotateLeft(t, 16) * 0xA27416F5;
            t = Integer.rotateLeft(t, 16) * 0xD38396FF;
            state = Integer.rotateLeft(Integer.rotateLeft(t, 16) * 0x7C932B89, 16) * 0xBFA49F69;
            acc += state;
        }
        return new int[]{swapLast ^ state, swapAcc ^ acc};
    }
}
