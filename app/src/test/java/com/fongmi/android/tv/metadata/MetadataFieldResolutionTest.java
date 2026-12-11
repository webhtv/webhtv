package com.fongmi.android.tv.metadata;

import com.fongmi.android.tv.metadata.DetailMetadata.*;
import com.fongmi.android.tv.metadata.MetadataFieldRules.*;
import org.junit.Test;
import java.time.Clock;
import java.util.*;
import static org.junit.Assert.*;

public class MetadataFieldResolutionTest {
    private static final Resource RESOURCE = new Resource("config", "site", "7");
    private static final Query QUERY = new Query("Title", 2020, MediaType.TV, "zh-CN");
    private static final DetailMetadata RAW = data("Raw", "Raw summary", null);
    private static final DetailMetadata TMDB = data("Tmdb", "Tmdb summary", new Rating(Source.TMDB, 7.1, 10));
    private final Fixture douban = new Fixture(Source.DOUBAN, 8.2);
    private final Fixture bangumi = new Fixture(Source.BANGUMI, 6.3);
    private MetadataFieldRules rules = MetadataFieldRules.defaults();
    private Identity pin;
    private final MetadataRepository repo = new MetadataRepository(List.of(douban, bangumi), new MetadataRepository.Bindings() {
        public Identity get(Resource resource) { return pin; }
        public void put(Resource resource, Identity identity) { pin = identity; }
        public void clear(Resource resource) { pin = null; }
    }, ignored -> true, Clock.systemUTC(), () -> rules);

    @Test public void differentFieldsUseDifferentRulesWithoutRepeatedProviderReads() {
        rules = rules.withRule(Field.TITLE, rule(Origin.SOURCE, Origin.TMDB))
                .withRule(Field.OVERVIEW, rule(Origin.BANGUMI, Origin.DOUBAN))
                .withRule(Field.POSTER, rule(Origin.DOUBAN, Origin.SOURCE));
        var value = repo.resolve(RESOURCE, QUERY, RAW, TMDB);
        assertEquals("Raw", value.title());
        assertEquals("BANGUMI summary", value.overview());
        assertEquals("DOUBAN.png", value.poster());
        assertEquals(1, douban.searches); assertEquals(1, douban.details);
        assertEquals(1, bangumi.searches); assertEquals(1, bangumi.details);
    }
    @Test public void ratingsAggregateBySourceAndKeepOriginalScalesWithoutAverage() {
        var result = repo.resolve(RESOURCE, QUERY, RAW, TMDB);
        assertEquals(List.of(new Rating(Source.TMDB,7.1,10),new Rating(Source.DOUBAN,8.2,10),
                new Rating(Source.BANGUMI,6.3,10)), result.ratings());
        assertEquals(result.ratings().get(0),result.rating());
        assertThrows(UnsupportedOperationException.class, () -> result.ratings().clear());
    }
    @Test public void ratingPriorityLoadsOnlyNecessarySource() {
        rules = rawOnly().withRule(Field.RATING, new Rule(Mode.PRIORITY, List.of(Origin.BANGUMI,Origin.DOUBAN)));
        var result = repo.resolve(RESOURCE,QUERY,RAW,TMDB);
        assertEquals(List.of(new Rating(Source.BANGUMI,6.3,10)),result.ratings());
        assertEquals(0,douban.searches); assertEquals(0,douban.details);
        assertEquals(1,bangumi.details);
    }
    @Test public void explicitEmptyRulesKeepRawAndDoNotReenablePinnedSource() {
        rules = rawOnly();
        for(Field f:Field.values()) rules=rules.withRule(f,new Rule(Mode.PRIORITY,List.of()));
        pin=new Identity(Source.DOUBAN,MediaType.TV,"1");
        assertEquals(RAW,repo.resolve(RESOURCE,QUERY,RAW,TMDB));
        assertEquals(0,douban.searches+douban.details+bangumi.searches+bangumi.details);
    }
    @Test public void manualChoiceStillWinsNonemptyFieldsAndDoesNotAutoRematchThatSource() {
        pin=new Identity(Source.BANGUMI,MediaType.TV,"2");
        rules=rules.withRule(Field.TITLE,rule(Origin.SOURCE,Origin.TMDB));
        var value=repo.resolve(RESOURCE,QUERY,RAW,TMDB);
        assertEquals("BANGUMI",value.title());
        assertEquals(0,bangumi.searches); assertEquals(1,bangumi.details);
    }
    @Test public void compatibleConstructorAndRatingListNormalizeDuplicates() {
        assertEquals(List.of(TMDB.rating()),TMDB.ratings());
        var first=new Rating(Source.DOUBAN,8.0,10);
        var other=new Rating(Source.BANGUMI,75,100);
        var mutable=new ArrayList<>(List.of(first,new Rating(Source.DOUBAN,9,10),other));
        var data=new DetailMetadata("","","","",0,"","","","",null,mutable);
        mutable.clear();
        assertEquals(List.of(first,other),data.ratings());
        assertEquals(first,data.rating());
    }
    private static MetadataFieldRules rawOnly() {
        var policy=MetadataFieldRules.defaults();
        for(Field field:Field.values()) policy=policy.withRule(field,
                new Rule(Mode.PRIORITY,field==Field.RATING?List.of():List.of(Origin.SOURCE)));
        return policy;
    }
    private static Rule rule(Origin... values) { return new Rule(Mode.PRIORITY,List.of(values)); }
    private static DetailMetadata data(String title,String summary,Rating rating) {
        return new DetailMetadata(title,summary,title+".png","",2020,"genre","region","actor","director",rating);
    }
    private static final class Fixture implements MetadataProvider {
        private final Source source;
        private final double score;
        private int searches,details;
        Fixture(Source source,double score) { this.source=source; this.score=score; }
        public Source source() {return source;}
        public List<Candidate> search(Resource resource,Query query) {
            searches++; return List.of(new Candidate(new Identity(source,MediaType.TV,"1"),"Title",2020,""));
        }
        public DetailMetadata detail(Resource resource,Identity identity,String language) {
            details++; return data(source.name(),source.name()+" summary",new Rating(source,score,10));
        }
    }
}
