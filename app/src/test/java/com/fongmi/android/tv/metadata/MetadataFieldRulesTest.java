package com.fongmi.android.tv.metadata;

import com.fongmi.android.tv.metadata.MetadataFieldRules.Field;
import com.fongmi.android.tv.metadata.MetadataFieldRules.Mode;
import com.fongmi.android.tv.metadata.MetadataFieldRules.Origin;
import com.fongmi.android.tv.metadata.MetadataFieldRules.Rule;
import org.junit.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.Assert.*;

public class MetadataFieldRulesTest {
    @Test public void peopleAreSourceOnlyPriorityAndRoundTripOff() {
        Field people = java.util.Arrays.stream(Field.values()).filter(f -> f.name().equals("PEOPLE")).findFirst().orElse(null);
        assertNotNull("People field must be configurable", people);
        var defaults = MetadataFieldRules.defaults();
        assertEquals(List.of(Origin.TMDB, Origin.DOUBAN, Origin.BANGUMI), defaults.rule(people).order());
        assertFalse(MetadataFieldRules.supports(people, Origin.SOURCE));
        var rules = defaults.withRule(people, new Rule(Mode.AGGREGATE, List.of(Origin.SOURCE, Origin.BANGUMI, Origin.BANGUMI)));
        assertEquals(new Rule(Mode.PRIORITY, List.of(Origin.BANGUMI)), rules.rule(people));
        rules = rules.withRule(people, new Rule(Mode.AGGREGATE, List.of()));
        assertEquals(rules, MetadataFieldRules.fromJson(rules.toJson()));
        assertTrue(rules.rule(people).order().isEmpty());
    }

    @Test public void defaultsKeepOriginalTextPriorityAndAggregateRatings() {
        var rules = MetadataFieldRules.defaults();
        assertEquals(List.of(Origin.TMDB, Origin.DOUBAN, Origin.BANGUMI, Origin.SOURCE), rules.rule(Field.TITLE).order());
        assertEquals(Mode.PRIORITY, rules.rule(Field.TITLE).mode());
        assertEquals(Mode.AGGREGATE, rules.rule(Field.RATING).mode());
        assertEquals(List.of(Origin.TMDB, Origin.DOUBAN, Origin.BANGUMI, Origin.IMDB), rules.rule(Field.RATING).order());
        assertFalse(MetadataFieldRules.supports(Field.RATING, Origin.SOURCE));
    }
    @Test public void fieldOrdersAreIndependentAndImmutable() {
        var order = new ArrayList<>(List.of(Origin.BANGUMI, Origin.SOURCE));
        var original = MetadataFieldRules.defaults();
        var changed = original.withRule(Field.OVERVIEW, new Rule(Mode.PRIORITY, order));
        order.clear();
        assertEquals(List.of(Origin.BANGUMI, Origin.SOURCE), changed.rule(Field.OVERVIEW).order());
        assertEquals(original.rule(Field.TITLE), changed.rule(Field.TITLE));
        assertNotEquals(original.rule(Field.OVERVIEW), changed.rule(Field.OVERVIEW));
        assertThrows(UnsupportedOperationException.class, () -> changed.rule(Field.OVERVIEW).order().clear());
    }
    @Test public void malformedUnknownAndDuplicateRulesAreHandledWithoutWipingValidEmpty() {
        String json = "{\"version\":1,\"rules\":{\"TITLE\":{\"mode\":\"PRIORITY\",\"order\":[]},"
                + "\"OVERVIEW\":{\"mode\":\"AGGREGATE\",\"order\":[\"BANGUMI\",\"BANGUMI\",\"bad\",\"SOURCE\"]},"
                + "\"RATING\":{\"mode\":\"PRIORITY\",\"order\":[\"SOURCE\",\"DOUBAN\"]},\"unknown\":42}}";
        var rules = MetadataFieldRules.fromJson(json);
        assertTrue(rules.rule(Field.TITLE).order().isEmpty());
        assertEquals(Mode.PRIORITY, rules.rule(Field.OVERVIEW).mode());
        assertEquals(List.of(Origin.BANGUMI, Origin.SOURCE), rules.rule(Field.OVERVIEW).order());
        assertEquals(List.of(Origin.DOUBAN), rules.rule(Field.RATING).order());
        assertEquals(MetadataFieldRules.defaults(), MetadataFieldRules.fromJson("not json"));
        assertEquals(MetadataFieldRules.defaults(), MetadataFieldRules.fromJson("{\"version\":99}"));
    }
    @Test public void storedRoundTripKeepsSelectionAndExplicitEmptyRule() {
        var rules = MetadataFieldRules.defaults().withRule(Field.POSTER, new Rule(Mode.PRIORITY, List.of(Origin.SOURCE)))
                .withRule(Field.RATING, new Rule(Mode.AGGREGATE, List.of()));
        assertEquals(rules, MetadataFieldRules.fromJson(rules.toJson()));
        assertEquals(Mode.PRIORITY, MetadataFieldRules.defaults().withRule(Field.TITLE,
                new Rule(Mode.AGGREGATE, List.of(Origin.SOURCE))).rule(Field.TITLE).mode());
    }
}
