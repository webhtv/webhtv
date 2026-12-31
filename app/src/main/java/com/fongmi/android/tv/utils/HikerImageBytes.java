package com.fongmi.android.tv.utils;

/**
 * 海阔规则图片「已经解完密」的字节。
 *
 * <p>为什么不继续交给 Glide 的 {@code InputStream → Bitmap} 通用解码链：
 * 那条链在 8.0 以上会优先走 {@code ImageDecoder}（再把流整段读成直接 ByteBuffer 交给它），
 * 同时还会并跑 {@code Downsampler}、{@code StreamGifDecoder} 以及 {@code VideoDecoder}
 * （内部用 {@code MediaMetadataRetriever}，异常文本就是 {@code setDataSource failed: status = 0x80000000}）。
 * 探色这类规则图在实测里就是这一层整链失败：字节本身是完整合法的 JPEG/PNG（独立复验过），
 * 但界面上一小半封面空着。
 *
 * <p>所以规则图改成自己的数据类型，只给 Glide 一条明确的解码路（{@link HikerImageBitmapDecoder}，
 * 用 {@code BitmapFactory.decodeByteArray}），其余通用解码器不再参与。
 * 缓存、变换、生命周期仍由 Glide 负责。
 */
public final class HikerImageBytes {

    private final byte[] bytes;
    private final String magic;
    private final int downloaded;

    public HikerImageBytes(byte[] bytes, String magic, int downloaded) {
        this.bytes = bytes;
        this.magic = magic == null ? "" : magic;
        this.downloaded = downloaded;
    }

    public byte[] getBytes() {
        return bytes;
    }

    /** 解密后前 4 字节的魔数描述（jpeg/png/…），日志里用来区分「解出来是图」还是「还是密文」。 */
    public String getMagic() {
        return magic;
    }

    /** 解密前的密文长度，只用于日志对照；从磁盘缓存读回来时等于明文长度。 */
    public int getDownloaded() {
        return downloaded;
    }

    /** 前 4 字节的魔数描述（jpeg/png/…）。下载、解密、缓存三条路共用同一套判定。 */
    public static String magicOf(byte[] bytes) {
        if (bytes == null || bytes.length < 4) return "empty";
        String hex = String.format("%02x%02x%02x%02x", bytes[0], bytes[1], bytes[2], bytes[3]);
        if (hex.startsWith("ffd8ff")) return "jpeg " + hex;
        if (hex.startsWith("89504e47")) return "png " + hex;
        if (hex.startsWith("47494638")) return "gif " + hex;
        if (hex.startsWith("52494646")) return "riff " + hex;
        return "unknown " + hex;
    }
}
