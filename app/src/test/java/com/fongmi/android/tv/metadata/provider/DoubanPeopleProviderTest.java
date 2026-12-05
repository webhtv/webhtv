package com.fongmi.android.tv.metadata.provider;

import com.fongmi.android.tv.bean.TmdbConfig;
import com.fongmi.android.tv.metadata.DetailMetadata.*;
import com.fongmi.android.tv.metadata.MetadataPeople.*;
import com.fongmi.android.tv.service.PersonalRecommendationService;
import org.junit.Test;
import java.io.IOException;
import java.util.List;
import static org.junit.Assert.*;

public class DoubanPeopleProviderTest {
    private static final Resource RESOURCE = new Resource("config", "site", "vod");
    private static final Identity SUBJECT = new Identity(Source.DOUBAN, MediaType.MOVIE, "123");
    private static final Ref PERSON = new Ref(Source.DOUBAN, "7", EntityKind.PERSON);
    private static class Service extends PersonalRecommendationService {
        String credits = "{'items':[]}", profile = "{'id':'7','name':'Person'}", works = "{'works':[]}", photos = "{'photos':[]}", suggestions = "[]";
        boolean profileIo, worksIo, photosIo;
        int legacy;
        Service() { super(null, new TmdbConfig()); }
        @Override public String loadDoubanPeopleCredits(String id, boolean tv) { return credits; }
        @Override public String loadDoubanCelebrity(String id) throws IOException { if (profileIo) throw new IOException("profile"); return profile; }
        @Override public String loadDoubanCelebrityWorks(String id) throws IOException { if (worksIo) throw new IOException("works"); return works; }
        @Override public String loadDoubanCelebrityPhotos(String id) throws IOException { if (photosIo) throw new IOException("photos"); return photos; }
        @Override public String loadDoubanCommentsSuggestions(String title) { return suggestions; }
        @Override public String loadDoubanMetadataSuggestions(String title) { legacy++; throw new AssertionError("Legacy suggestions"); }
        @Override public void saveDoubanMetadataCandidateSnapshot(String id, String json) { legacy++; throw new AssertionError("Legacy snapshot write"); }
        @Override public String loadDoubanMetadataCandidateSnapshot(String id) { legacy++; throw new AssertionError("Legacy snapshot"); }
    }
    @Test public void creditsUseCelebrityIdentityAndRawRolesAvatar() throws Exception {
        Service s = new Service(); s.credits = "{'subject_id':'123','items':[{'id':'7','type':'celebrity','name':'Person','roles':['演员','配音'],'character':'角色','avatar':{'large':'https://img.example/p.jpg'}}]}";
        List<Credit> rows = new DoubanMetadataProvider(s).people(RESOURCE, SUBJECT, "zh");
        assertEquals(1, rows.size()); Credit c = rows.get(0);
        assertEquals(CreditKind.CAST, c.creditKind());
        assertEquals(PERSON, c.ref()); assertEquals("演员 / 配音 / 角色", c.role()); assertEquals("https://img.example/p.jpg", c.portrait());
    }
    @Test public void sourceProfessionsDetermineKindsWithoutGuessingFromCharacters() throws Exception {
        Service s = new Service(); s.credits = """
                {"subject_id":"123","items":[
                {"id":"7","name":"Actor","roles":["演员"],"character":"The Director"},
                {"id":"8","name":"Crew","roles":["录音","服装","动作指导"]},
                {"id":"9","name":"Mixed","roles":["演员 (饰 小王)","导演"]},
                {"id":"10","name":"Unknown","roles":[],"character":"演员 / 导演"},
                {"id":"11","name":"Voice","roles":"配音（角色）"},
                {"id":"12","name":"Assistant","roles":["演员副导演","配音导演"]},
                {"id":"13","name":"Unspecified","roles":["未知"],"character":"配音"}]}
                """;
        List<Credit> rows = new DoubanMetadataProvider(s).people(RESOURCE, SUBJECT, "zh");
        assertEquals(8, rows.size());
        assertEquals(List.of(CreditKind.CAST, CreditKind.CREW, CreditKind.CAST, CreditKind.CREW,
                CreditKind.UNKNOWN, CreditKind.CAST, CreditKind.CREW, CreditKind.UNKNOWN),
                rows.stream().map(Credit::creditKind).toList());
        assertEquals("演员 / The Director", rows.get(0).role());
        assertEquals(rows.get(2).ref(), rows.get(3).ref());
        assertEquals("演员 (饰 小王) / 导演", rows.get(2).role());
        assertEquals(rows.get(2).role(), rows.get(3).role());
        assertEquals("演员 / 导演", rows.get(4).role());
        assertEquals("配音（角色）", rows.get(5).role());
    }
    @Test public void biographyAbsentIsEmptyAndExtraInfoAttributesPreserved() throws Exception {
        Service s = new Service(); s.profile = "{'id':'7','type':'celebrity','name':'Person','avatar':{'normal':'https://img.example/a.jpg'},'extra':{'info':[['性别','男'],['出生日期','1980-01-01'],['职业',['演员','导演']]]}}";
        Person p = new DoubanMetadataProvider(s).person(RESOURCE, PERSON, "zh");
        assertEquals("", p.biography()); assertEquals(PERSON, p.ref()); assertEquals("https://img.example/a.jpg", p.portrait());
        assertEquals(List.of(new Attribute("性别","男"), new Attribute("出生日期","1980-01-01"),new Attribute("职业","演员 / 导演")),p.attributes());
    }
    @Test public void worksPreserveSourceNativeTypeTitleYearAndRawRoles() throws Exception {
        Service s = new Service(); s.works = "{'celebrity_id':'7','total':1,'works':[{'work':{'id':'456','type':'tv','title':'Series','original_title':'Original','year':'2020','pic':{'large':'https://img.example/w.jpg'}},'roles':['演员 (饰 小王)','导演']}]}";
        Works w = new DoubanMetadataProvider(s).personWorks(RESOURCE, PERSON, "zh");
        assertTrue(w.complete()); assertEquals(1,w.items().size()); Work row=w.items().get(0);
        assertEquals(Source.DOUBAN,row.source()); assertEquals("456",row.id()); assertEquals("tv",row.nativeType());
        assertEquals("Series",row.title()); assertEquals("Original",row.originalTitle()); assertEquals(2020,row.year()); assertEquals("演员 (饰 小王) / 导演",row.role());
    }
    @Test public void previewsAtCapsAndUnknownTotalsNeverClaimAll() throws Exception {
        Service s=new Service(); DoubanMetadataProvider p=new DoubanMetadataProvider(s);
        assertFalse(p.personWorks(RESOURCE, PERSON, "zh").complete()); assertFalse(p.personPhotos(RESOURCE, PERSON, "zh").complete());
        s.works="{'works':[],'total':0}"; s.photos="{'photos':[],'total':0}";
        assertTrue(p.personWorks(RESOURCE, PERSON, "zh").complete()); assertTrue(p.personPhotos(RESOURCE, PERSON, "zh").complete());
        String work="{'work':{'id':'456','type':'movie','title':'Film'},'roles':[]}";
        s.works="{'works':["+String.join(",",java.util.Collections.nCopies(51,work))+"],'total':51}";
        assertEquals(50,p.personWorks(RESOURCE, PERSON, "zh").items().size()); assertFalse(p.personWorks(RESOURCE, PERSON, "zh").complete());
        String photo="{'image':{'large':{'url':'https://img.example/p.jpg'}}}";
        s.photos="{'photos':["+String.join(",",java.util.Collections.nCopies(24,photo))+"],'total':24}";
        assertFalse(p.personPhotos(RESOURCE, PERSON, "zh").complete());
        s.works="{'works':[],'total':0,'has_more':true}"; assertFalse(p.personWorks(RESOURCE, PERSON, "zh").complete());
    }
    @Test public void photosPreferLargeThenNormalAndApplyFirst24() throws Exception {
        Service s=new Service(); s.photos="{'photos':[{'image':{'large':{'url':'https://img.example/l.jpg'},'normal':{'url':'https://img.example/n.jpg'}}},{'image':{'normal':{'url':'https://img.example/only.jpg'}}}],'total':2}";
        Photos p=new DoubanMetadataProvider(s).personPhotos(RESOURCE, PERSON, "zh"); assertTrue(p.complete());
        assertEquals(List.of("https://img.example/l.jpg","https://img.example/only.jpg"),p.items());
    }
    @Test public void strictSubjectSearchDoesNotReadOrWriteLegacySnapshots() throws Exception {
        Service s=new Service(); s.suggestions="[{'id':'7','type':'celebrity','title':'Person'},{'id':'123','type':'movie','title':'Film','year':'2020'}]";
        List<Candidate> result=new DoubanMetadataProvider(s).searchPeople(RESOURCE, new Query("Film",2020,MediaType.MOVIE,"zh"));
        assertEquals(1,result.size()); assertEquals(SUBJECT,result.get(0).identity()); assertEquals(0,s.legacy);
    }
    @Test public void missingErrorAndEmptySectionsStayIndependent() throws Exception {
        Service s=new Service(); DoubanMetadataProvider p=new DoubanMetadataProvider(s); s.profileIo=true;
        assertThrows(IOException.class,()->p.person(RESOURCE, PERSON, "zh")); assertEquals(List.of(),p.personWorks(RESOURCE, PERSON, "zh").items());
        s.profileIo=false; s.worksIo=true; s.photosIo=true; assertNotNull(p.person(RESOURCE, PERSON, "zh"));
        assertThrows(IOException.class,()->p.personWorks(RESOURCE, PERSON, "zh")); assertThrows(IOException.class,()->p.personPhotos(RESOURCE, PERSON, "zh"));
        s.worksIo=false; s.works="{}"; assertThrows(IllegalArgumentException.class,()->p.personWorks(RESOURCE, PERSON, "zh"));
        s.credits="{'items':[{'id':'7','type':'movie','name':'Wrong'}]}"; assertThrows(IllegalArgumentException.class,()->p.people(RESOURCE, SUBJECT, "zh"));
        s.profile="{'id':'999','name':'Wrong'}"; assertThrows(IllegalArgumentException.class,()->p.person(RESOURCE, PERSON, "zh"));
    }
    @Test public void titleOnlyProfileAndSourceBiographyAreSupported() throws Exception {
        Service s=new Service(); s.profile="{'id':'7','title':'Person','intro':'<p>First</p><p>Second</p>'}";
        Person p=new DoubanMetadataProvider(s).person(RESOURCE,PERSON,"zh");
        assertEquals("Person",p.name()); assertEquals("First\nSecond",p.biography());
    }
    @Test public void malformedSuggestionsCannotBecomeUnknownSubjectAndNeverCache() throws Exception {
        Service s=new Service(); DoubanMetadataProvider p=new DoubanMetadataProvider(s);
        for (String body : List.of("{}","[null]","[{'id':'123','type':'book','title':'Book'}]","[{'id':'123','type':'movie','title':'Film','error':'blocked'}]")) {
            s.suggestions=body;
            assertThrows(Exception.class,()->p.searchPeople(RESOURCE,new Query("Film",2020,MediaType.MOVIE,"zh")));
        }
        s.suggestions="[]"; assertTrue(p.searchPeople(RESOURCE,new Query("Film",2020,MediaType.MOVIE,"zh")).isEmpty());
        assertEquals(0,s.legacy);
    }
    @Test public void explicitMoreAndOffsetCannotClaimComplete() throws Exception {
        Service s=new Service(); DoubanMetadataProvider p=new DoubanMetadataProvider(s);
        for (String flags : List.of("'has_more':true", "'next':'https://next.example/'", "'start':50", "'total':2")) {
            s.works="{'works':[],'total':0,"+flags+"}"; assertFalse(p.personWorks(RESOURCE,PERSON,"zh").complete());
        }
        String photo="{'image':{'large':{'url':'javascript:bad'},'normal':{'url':'https://img.example/n.jpg'}}}";
        s.photos="{'photos':["+photo+"],'total':1}";
        assertEquals(List.of("https://img.example/n.jpg"),p.personPhotos(RESOURCE,PERSON,"zh").items());
    }
    @Test public void photosConsumeOnlyFirst24AndMissingSectionsAreErrors() throws Exception {
        Service s=new Service(); DoubanMetadataProvider p=new DoubanMetadataProvider(s);
        java.util.ArrayList<String> rows=new java.util.ArrayList<>();
        for(int i=0;i<25;i++) rows.add("{'image':{'normal':{'url':'https://img.example/"+i+".jpg'}}}");
        s.photos="{'photos':["+String.join(",",rows)+"],'total':25}";
        Photos photos=p.personPhotos(RESOURCE,PERSON,"zh"); assertEquals(24,photos.items().size()); assertFalse(photos.complete());
        s.photos="{}"; assertThrows(IllegalArgumentException.class,()->p.personPhotos(RESOURCE,PERSON,"zh"));
        s.works="{'works':[{'work':{'id':'7','type':'celebrity','title':'Person'}}],'total':1}";
        assertThrows(IllegalArgumentException.class,()->p.personWorks(RESOURCE,PERSON,"zh"));
        s.works="{'works':[{'work':{'id':'7','type':'movie','title':'Film'},'roles':{}}],'total':1}";
        assertThrows(IllegalArgumentException.class,()->p.personWorks(RESOURCE,PERSON,"zh"));
    }
    @Test public void foreignSourceOrWrongEntityCannotUseCelebrityEndpoints() throws Exception {
        DoubanMetadataProvider p=new DoubanMetadataProvider(new Service());
        assertThrows(IllegalArgumentException.class,()->p.person(RESOURCE, new Ref(Source.TMDB,"7",EntityKind.PERSON), "zh"));
        assertThrows(IllegalArgumentException.class,()->p.person(RESOURCE, new Ref(Source.DOUBAN,"7",EntityKind.COMPANY), "zh"));
        assertThrows(IllegalArgumentException.class,()->p.people(RESOURCE, new Identity(Source.TMDB,MediaType.MOVIE,"123"), "zh"));
    }
}
