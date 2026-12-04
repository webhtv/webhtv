package com.fongmi.android.tv.ui.helper;

import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.TmdbEpisode;
import com.fongmi.android.tv.playback.vod.EpisodeLabel;
import com.fongmi.android.tv.playback.vod.EpisodeLabelParser;

public final class TmdbEpisodeMatcher {

    private TmdbEpisodeMatcher() {
    }

    /**
     * 严格按源集号匹配；只有已经经过安全跨季映射的 Episode 才允许源集号与 TMDB 本季集号不同。
     */
    public static boolean shouldApply(Episode episode, TmdbEpisode tmdbEpisode) {
        if (isManualTarget(episode, tmdbEpisode)) return true;
        if (episode == null || tmdbEpisode == null || episode.getNumber() <= 0 || tmdbEpisode.getNumber() <= 0) return false;
        if (!compatibleLabel(episode, tmdbEpisode.getTitle())) return false;
        if (episode.getNumber() == tmdbEpisode.getNumber()) return true;
        return episode.isTmdbEpisodeMapped()
                && episode.getAutomaticTmdbEpisode() == tmdbEpisode
                && tmdbEpisode.getSeasonNumber() >= 0;
    }

    /**
     * 保留旧调用的严格语义；mappedNumber 不能绕过源集号校验。
     */
    public static boolean shouldApply(Episode episode, TmdbEpisode tmdbEpisode, int mappedNumber) {
        if (isManualTarget(episode, tmdbEpisode)) return true;
        if (episode == null || tmdbEpisode == null || episode.getNumber() <= 0 || mappedNumber <= 0) return false;
        if (!compatibleLabel(episode, tmdbEpisode.getTitle())) return false;
        if (episode.getNumber() == tmdbEpisode.getNumber()) return tmdbEpisode.getNumber() == mappedNumber;
        return episode.isTmdbEpisodeMapped()
                && episode.getAutomaticTmdbEpisode() == tmdbEpisode
                && tmdbEpisode.getNumber() == mappedNumber
                && tmdbEpisode.getSeasonNumber() >= 0;
    }

    /**
     * 验证由源集号主键推导出的 TMDB 本季集号。调用方必须先通过
     * EpisodeSeasonPolicy.mapFlatEpisodeNumber 取得明确映射，不能按列表位置猜测。
     */
    public static boolean shouldApplyMapped(Episode episode, TmdbEpisode tmdbEpisode, int mappedSeason, int mappedNumber) {
        return episode != null
                && tmdbEpisode != null
                && episode.getNumber() > 0
                && mappedSeason >= 0
                && mappedNumber > 0
                && tmdbEpisode.getSeasonNumber() == mappedSeason
                && tmdbEpisode.getNumber() == mappedNumber
                && tmdbEpisode.getSeasonNumber() >= 0
                && compatibleLabel(episode, tmdbEpisode.getTitle());
    }

    public static void clearManualMetadata(java.util.List<Episode> episodes) {
        if(episodes!=null) for(Episode episode:episodes) if(episode!=null)episode.setManualTmdbEpisode(null,false);
    }

    public static boolean isVariety(com.google.gson.JsonObject detail) {
        if(detail==null || !detail.has("genres") || !detail.get("genres").isJsonArray())return false;
        java.util.List<String> names=new java.util.ArrayList<>();
        for(var value:detail.getAsJsonArray("genres")) if(value.isJsonObject()) {
            var genre=value.getAsJsonObject();
            if(genre.has("id") && !genre.get("id").isJsonNull()) {
                int id=genre.get("id").getAsInt(); if(id==10764 || id==10767)return true;
            }
            if(genre.has("name") && !genre.get("name").isJsonNull())names.add(genre.get("name").getAsString());
        }
        return TmdbEpisodeManualMatch.isVariety(names);
    }

    public static boolean shouldApplyAutomatic(Episode episode, TmdbEpisode target, int number) {
        if (episode == null || target == null || episode.getNumber() <= 0 || number <= 0) return false;
        if (!compatibleLabel(episode, target.getTitle())) return false;
        if (episode.getNumber() == target.getNumber()) return target.getNumber() == number;
        return episode.isTmdbEpisodeMapped() && episode.getAutomaticTmdbEpisode() == target
                && target.getNumber() == number && target.getSeasonNumber() >= 0;
    }

    private static boolean isManualTarget(Episode episode, TmdbEpisode target) {
        return episode != null && episode.isManualTmdbEpisode() && episode.getTmdbEpisode() == target
                && target != null && target.getNumber() > 0 && target.getSeasonNumber() >= 0;
    }

    public static boolean shouldApply(Episode episode, int number, String tmdbTitle) {
        return episode != null && compatibleLabel(episode, tmdbTitle);
    }

    private static boolean compatibleLabel(Episode episode, String tmdbTitle) {
        EpisodeLabel source = metadataLabel(episode.getName());
        EpisodeLabel target = metadataLabel(tmdbTitle);
        boolean hasVarietyCue = source.isVariety() || target.isVariety()
                || !source.part().isEmpty() && !target.part().isEmpty();
        if (!hasVarietyCue) return true;
        if (source.isAmbiguous() || target.isAmbiguous()) return false;
        if ((source.isIssue() || target.isIssue()) && source.number() != null && target.number() != null
                && !source.number().equals(target.number())) return false;
        return source.part().equals(target.part())
                && source.variant().equals(target.variant())
                && source.isPreview() == target.isPreview()
                && source.isSpecial() == target.isSpecial();
    }

    private static EpisodeLabel metadataLabel(String title) {
        String label = title == null ? "" : title;
        int colon = label.indexOf(':');
        int fullWidthColon = label.indexOf('：');
        if (fullWidthColon >= 0 && (colon < 0 || fullWidthColon < colon)) colon = fullWidthColon;
        // 冒号后的剧情文案不是期数、上下期或版本证据。
        return EpisodeLabelParser.parse(colon < 0 ? label : label.substring(0, colon));
    }
}
