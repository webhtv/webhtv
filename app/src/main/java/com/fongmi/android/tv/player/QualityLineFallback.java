package com.fongmi.android.tv.player;

import android.text.TextUtils;

import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Flag;
import com.github.catvod.utils.Prefers;

import java.util.List;
import java.util.Locale;

/**
 * 音质档位线路（无损／高品／标准／流畅）解码失败后的降档与站点记忆。
 *
 * <p>为什么必须降档：酷我源「无损」档给的是 {@code .mflac} 加密封装——文件头是随机密文、整段没有
 * {@code fLaC} 魔数（实测取回前 1MB 也搜不到），所以 mpv 报 {@code unknown_format(-17)}
 * （{@code MPV_INVALID_MEDIA_DATA}），Exo 报容器不支持（{@code ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED}），
 * 两个引擎都解不开；同一首歌的「高品」档是普通 {@code .flac}／{@code .mp3}，能播。
 * 也就是说取址本身成功（HTTP 200/206、Content-Length 正常），失败发生在格式识别，
 * 换个引擎、加重试都救不回来，只有换档位。
 *
 * <p>判据只认「结构信号」，不猜站点：档位名按音质词表排名，其余线路名一律 rank=-1 不参与，
 * 所以片源的多线路（如「线路一/线路二」）和字幕线路不会被这套逻辑碰到。
 *
 * <p>记忆：降过一档就按站点记住「最高可用档位」，下次进这个站的音乐直接按该档起播，
 * 不再每次都先撞一遍解不开的无损；用户自己在详情页点别的音质档时清掉记忆（手动选择以用户为准）。
 */
public final class QualityLineFallback {

    /** 一次播放里最多降两档（无损→高品→标准）；再多就不是音质问题，别把整排档位都撞一遍。 */
    public static final int MAX_STEPS = 2;

    private static final int RANK_LOSSLESS = 100;
    private static final int RANK_HIGH = 80;
    private static final int RANK_STANDARD = 60;
    private static final int RANK_LOW = 40;

    private QualityLineFallback() {
    }

    /**
     * 音质档位名 → 高低。不是音质档位（片源线路名、字幕线路名等）返回 -1，永不参与降档。
     *
     * <p>刻意不收「高清／标清」：那是影视档位名，降它们等于顺手改了视频行为，超出音质降档的边界。
     */
    public static int rank(String name) {
        if (TextUtils.isEmpty(name)) return -1;
        String text = name.trim().toLowerCase(Locale.ROOT).replace(" ", "");
        if (hit(text, "无损", "無損", "母带", "母帶", "hi-res", "hires", "ultra")) return RANK_LOSSLESS;
        if (hit(text, "高品", "高品质", "高品質", "320k", "hq")) return RANK_HIGH;
        if (hit(text, "标准", "標準", "普通", "normal")) return RANK_STANDARD;
        if (hit(text, "流畅", "流暢", "低质", "低質", "省流", "128k", "lq")) return RANK_LOW;
        return -1;
    }

    /** 当前这条音质线路下面紧挨着的一档；当前不是音质线路或下面没有档位时返回 null。 */
    public static Flag lower(List<Flag> flags, String currentName) {
        int current = rank(currentName);
        if (current <= 0 || flags == null || flags.isEmpty()) return null;
        Flag best = null;
        int bestRank = -1;
        for (Flag flag : flags) {
            if (flag == null) continue;
            int rank = rank(flag.getFlag());
            if (rank <= 0 || rank >= current) continue;
            if (rank > bestRank) {
                bestRank = rank;
                best = flag;
            }
        }
        return best;
    }

    /**
     * 按站点记住的「最高可用档位」把起播线路压下来：只在解析出的线路高于记忆档位时生效，
     * 且只在目标线路与它有同一套集（同名同数量）时才换——避免把「另一条片源线路」当成低档顶上。
     */
    public static Flag applyCap(String siteKey, List<Flag> flags, Flag resolved) {
        if (resolved == null || flags == null || flags.isEmpty()) return resolved;
        int cap = capRank(siteKey);
        if (cap <= 0) return resolved;
        int current = rank(resolved.getFlag());
        if (current <= 0 || current <= cap) return resolved;
        Flag best = null;
        int bestRank = -1;
        for (Flag flag : flags) {
            if (flag == null) continue;
            int rank = rank(flag.getFlag());
            if (rank <= 0 || rank > cap || rank > current) continue;
            if (!sameEpisodes(resolved, flag)) continue;
            if (rank > bestRank) {
                bestRank = rank;
                best = flag;
            }
        }
        return best == null ? resolved : best;
    }

    /**
     * 在目标档位线路里定位「同一首歌」——按<b>歌名</b>核对，不按下标硬对。
     *
     * <p>为什么不按下标：档位线路之间虽然顺序通常一致，但换档时页面是重跑规则重抽的，
     * 一旦有增删/排序差异，按下标会把用户点的那首换成另一首（听着像串歌）。
     * 这里按名字定位、同名多首时按「同名第几处」对齐；定位不到就返回 null，
     * 调用方据此放弃降档（宁可报错也不换歌）。
     */
    public static Episode locate(Flag source, Episode current, Flag target) {
        if (current == null || target == null) return null;
        String name = current.getName() == null ? "" : current.getName().trim();
        if (TextUtils.isEmpty(name)) return null;
        int occurrence = 0;
        boolean found = false;
        if (source != null) {
            for (Episode item : source.getEpisodes()) {
                if (item == current) {
                    found = true;
                    break;
                }
                if (sameTitle(item, name)) occurrence++;
            }
        }
        if (!found) occurrence = 0;
        int seen = 0;
        for (Episode item : target.getEpisodes()) {
            if (!sameTitle(item, name)) continue;
            if (seen == occurrence) return item;
            seen++;
        }
        // 同名第几处对不上（例如目标档位少了其中一首同名歌）：退回第一处，仍以歌名为准。
        for (Episode item : target.getEpisodes()) if (sameTitle(item, name)) return item;
        return null;
    }

    public static int capRank(String siteKey) {
        if (TextUtils.isEmpty(siteKey)) return 0;
        return Prefers.getInt(capKey(siteKey), 0);
    }

    public static void capTo(String siteKey, int rank) {
        if (TextUtils.isEmpty(siteKey) || rank <= 0) return;
        Prefers.put(capKey(siteKey), rank);
    }

    /** 用户手动选了音质档：记忆作废，下次按用户这次的选择起播。 */
    public static void clearCap(String siteKey) {
        if (TextUtils.isEmpty(siteKey)) return;
        Prefers.remove(capKey(siteKey));
    }

    private static String capKey(String siteKey) {
        return "audio_quality_cap_" + (siteKey == null ? "" : siteKey);
    }

    /** 档位线路的本体是「同一批集，只有取流档位不同」，所以按集名与数量比对。 */
    private static boolean sameEpisodes(Flag source, Flag target) {
        List<Episode> left = source.getEpisodes();
        List<Episode> right = target.getEpisodes();
        if (left == null || right == null || left.isEmpty() || left.size() != right.size()) return false;
        for (int i = 0; i < left.size(); i++) {
            if (!TextUtils.equals(left.get(i).getName(), right.get(i).getName())) return false;
        }
        return true;
    }

    private static boolean sameTitle(Episode episode, String name) {
        if (episode == null) return false;
        String title = episode.getName() == null ? "" : episode.getName().trim();
        return title.equals(name);
    }

    private static boolean hit(String text, String... words) {
        for (String word : words) if (text.contains(word)) return true;
        return false;
    }
}
