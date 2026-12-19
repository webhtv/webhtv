package com.fongmi.android.tv.ui.helper;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Source-order manual episode anchors, independent of playback and display order. */
public final class TmdbEpisodeManualMatch {
    private TmdbEpisodeManualMatch() {}

    public record Source(int index, String name) {
        public Source { name = name == null ? "" : name; }
    }
    public record Group(List<Source> versions) {
        public Group { versions = List.copyOf(versions); }
    }
    public record Anchor(int sourceIndex, String sourceName, int seasonNumber, int episodeNumber, boolean spread) {
        public Anchor { sourceName = sourceName == null ? "" : sourceName; }
    }
    public record Target(int seasonNumber, int episodeNumber) {}
    public record Relocation(List<Anchor> anchors, Set<Integer> droppedIndexes) {
        public Relocation { anchors = List.copyOf(anchors); droppedIndexes = Set.copyOf(droppedIndexes); }
    }

    public static List<Group> groups(List<String> names) {
        if (names == null || names.isEmpty()) return List.of();
        List<Group> groups = new ArrayList<>(names.size());
        for (int i = 0; i < names.size(); i++) groups.add(new Group(List.of(new Source(i, names.get(i)))));
        return groups;
    }

    public static Map<Integer, Target> resolve(List<Group> groups, List<Anchor> anchors, Map<Integer, Integer> seasonEpisodeCounts) {
        Map<Integer, Target> targets = new LinkedHashMap<>();
        if (groups == null || groups.isEmpty() || anchors == null || anchors.isEmpty()) return targets;
        Map<Integer, Integer> counts = seasonEpisodeCounts == null ? Map.of() : seasonEpisodeCounts;
        GroupIndex index = new GroupIndex(groups);
        TreeMap<Integer, Anchor> byPosition = new TreeMap<>();
        for (Anchor anchor : anchors) {
            if (!valid(anchor)) continue;
            Integer position = index.position(anchor);
            int count = counts.getOrDefault(anchor.seasonNumber(), 0);
            if (position != null && (count <= 0 || anchor.episodeNumber() <= count)) byPosition.put(position, anchor);
        }
        List<Integer> positions = new ArrayList<>(byPosition.keySet());
        for (int a = 0; a < positions.size(); a++) {
            int start = positions.get(a);
            int limit = a + 1 < positions.size() ? positions.get(a + 1) : groups.size();
            Anchor anchor = byPosition.get(start);
            Target target = new Target(anchor.seasonNumber(), anchor.episodeNumber());
            for (int position = start; position < limit; position++) {
                if (position > start) {
                    if (!anchor.spread()) break;
                    target = advance(target, counts);
                    if (target == null) break;
                }
                for (Source source : groups.get(position).versions()) targets.put(source.index(), target);
            }
        }
        return targets;
    }

    public static Relocation relocate(List<Group> groups, List<Anchor> anchors) {
        if (anchors == null || anchors.isEmpty()) return new Relocation(List.of(), Set.of());
        GroupIndex index = new GroupIndex(groups == null ? List.of() : groups);
        Map<Integer, Anchor> moved = new TreeMap<>();
        Set<Integer> dropped = new HashSet<>();
        for (Anchor anchor : anchors) {
            if (anchor == null) continue;
            Integer position = valid(anchor) ? index.position(anchor) : null;
            if (position == null) {
                dropped.add(anchor.sourceIndex());
                continue;
            }
            Source source = groups.get(position).versions().stream()
                    .filter(item -> item.index() == anchor.sourceIndex() && item.name().equals(anchor.sourceName()))
                    .findFirst().orElseGet(() -> groups.get(position).versions().stream()
                            .filter(item -> item.name().equals(anchor.sourceName())).findFirst().orElseThrow());
            moved.put(position, new Anchor(source.index(), source.name(), anchor.seasonNumber(), anchor.episodeNumber(), anchor.spread()));
        }
        return new Relocation(new ArrayList<>(moved.values()), dropped);
    }

    public static Set<Integer> duplicateIndexes(Map<Integer, Target> targets) {
        Map<Target, List<Integer>> indexes = new HashMap<>();
        targets.forEach((index, target) -> indexes.computeIfAbsent(target, key -> new ArrayList<>()).add(index));
        Set<Integer> duplicates = new HashSet<>();
        for (List<Integer> group : indexes.values()) if (group.size() > 1) duplicates.addAll(group);
        return duplicates;
    }

    public static boolean isVariety(List<String> genres) {
        if (genres == null) return false;
        Set<String> variety = Set.of("真人秀", "脱口秀", "脫口秀", "reality", "talk");
        return genres.stream().anyMatch(genre -> genre != null && variety.contains(genre.trim().toLowerCase(Locale.ROOT)));
    }

    public static boolean valid(Anchor anchor) {
        return anchor != null && anchor.sourceIndex() >= 0 && !anchor.sourceName().isEmpty()
                && anchor.seasonNumber() >= 0 && anchor.episodeNumber() > 0;
    }

    private static Target advance(Target target, Map<Integer, Integer> counts) {
        int count = counts.getOrDefault(target.seasonNumber(), 0);
        if (count <= 0) return null;
        if (target.episodeNumber() < count) return new Target(target.seasonNumber(), target.episodeNumber() + 1);
        Integer next = counts.entrySet().stream()
                .filter(entry -> entry.getKey() > target.seasonNumber() && entry.getValue() != null && entry.getValue() > 0)
                .map(Map.Entry::getKey).min(Comparator.naturalOrder()).orElse(null);
        return next == null ? null : new Target(next, 1);
    }

    private static final class GroupIndex {
        private final List<Group> groups;
        private final Map<Integer, Integer> byIndex = new HashMap<>();
        private final Map<String, Set<Integer>> byName = new HashMap<>();
        GroupIndex(List<Group> groups) {
            this.groups = groups;
            for (int i = 0; i < groups.size(); i++) {
                for (Source source : groups.get(i).versions()) {
                    byIndex.put(source.index(), i);
                    byName.computeIfAbsent(source.name(), key -> new HashSet<>()).add(i);
                }
            }
        }
        Integer position(Anchor anchor) {
            Integer position = byIndex.get(anchor.sourceIndex());
            if (position != null && groups.get(position).versions().stream()
                    .anyMatch(source -> source.index() == anchor.sourceIndex() && source.name().equals(anchor.sourceName()))) return position;
            Set<Integer> positions = byName.get(anchor.sourceName());
            return positions != null && positions.size() == 1 ? positions.iterator().next() : null;
        }
    }
}
