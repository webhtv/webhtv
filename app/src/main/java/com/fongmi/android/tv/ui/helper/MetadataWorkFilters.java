package com.fongmi.android.tv.ui.helper;

import com.fongmi.android.tv.metadata.DetailMetadata.Source;
import com.fongmi.android.tv.metadata.MetadataPeople.Work;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

public final class MetadataWorkFilters {
    private static final Set<String> CAST = Set.of("演员", "演員", "主演", "出演", "配音", "声优", "聲優", "声優", "キャスト", "actor", "actress", "voice actor", "voice actress", "cast");
    private static final Set<String> DIRECTOR = Set.of("导演", "導演", "監督", "director");
    private static final Set<String> ORIGINAL_CREATOR = Set.of("原作", "original creator", "original work");
    private static final Set<String> CREW = Set.of("制作", "製作", "制片人", "製片人", "编剧", "編劇", "脚本", "作者", "编曲", "編曲", "音乐", "音樂", "音楽", "摄影", "攝影", "撮影", "副导演", "副導演", "副監督", "producer", "writer", "screenwriter", "composer", "cinematographer", "assistant director");
    private static final Pattern ANNOTATION = Pattern.compile("\\([^)]*\\)|（[^）]*）");
    private static final Pattern SEPARATOR = Pattern.compile("[/／、，,;；\\n]+");

    private MetadataWorkFilters() {}

    public static List<String> keys(Source source) {
        return switch (source) {
            case DOUBAN -> List.of("cast", "crew", "director", "movie", "tv");
            case BANGUMI -> List.of("cast", "crew", "director", "original_creator", "book", "anime", "music", "game", "live_action");
            default -> List.of();
        };
    }

    public static boolean matches(Work work, String filter) {
        if ("all".equals(filter)) return true;
        if (work.source() != Source.DOUBAN && work.source() != Source.BANGUMI) return false;
        if (filter.equals("cast") || filter.equals("crew") || filter.equals("director")
                || filter.equals("original_creator") && work.source() == Source.BANGUMI) {
            String roles = ANNOTATION.matcher(work.participation().toLowerCase(Locale.ROOT)).replaceAll("");
            for (String label : SEPARATOR.split(roles)) {
                String role = label.trim();
                if (switch (filter) {
                    case "cast" -> CAST.contains(role);
                    case "director" -> DIRECTOR.contains(role);
                    case "original_creator" -> ORIGINAL_CREATOR.contains(role);
                    default -> DIRECTOR.contains(role) || ORIGINAL_CREATOR.contains(role) || CREW.contains(role);
                }) return true;
            }
            return false;
        }
        String type = work.nativeType().toLowerCase(Locale.ROOT);
        if (work.source() == Source.DOUBAN) return switch (type) {
            case "movie", "film" -> "movie".equals(filter);
            case "tv", "tv_show" -> "tv".equals(filter);
            default -> false;
        };
        return switch (type) {
            case "1" -> "book".equals(filter);
            case "2" -> "anime".equals(filter);
            case "3" -> "music".equals(filter);
            case "4" -> "game".equals(filter);
            case "6" -> "live_action".equals(filter);
            default -> false;
        };
    }

    public static int count(List<Work> works, String filter) {
        if ("all".equals(filter)) return works.size();
        int count = 0;
        for (Work work : works) if (matches(work, filter)) count++;
        return count;
    }

    public static List<Work> filter(List<Work> works, String filter) {
        if ("all".equals(filter)) return works;
        List<Work> result = new ArrayList<>();
        for (Work work : works) if (matches(work, filter)) result.add(work);
        return result;
    }
}
