package com.fongmi.android.tv.setting;

import android.app.Application;

import com.fongmi.android.tv.bean.Style;
import com.github.catvod.Init;
import com.github.catvod.utils.Prefers;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = 28, application = Application.class)
public class SiteViewSettingTest {

    private static final String KEY = "site_view_choice";

    @Before
    public void resetPreferences() {
        Init.set(RuntimeEnvironment.getApplication());
        Prefers.getPrefers().edit().clear().commit();
    }

    @Test
    public void defaultIsFollowSourceAndKeepsTheSiteRatio() {
        assertEquals(SiteViewSetting.FOLLOW_SOURCE, SiteViewSetting.get("siteA"));
        assertFalse(Prefers.getPrefers().contains(KEY));
        assertEquals(Style.rect().getRatio(),
                SiteViewSetting.apply("siteA", Style.rect()).getRatio(), 0.0001f);
    }

    @Test
    public void switchingBackToFollowSourceDropsTheRecord() {
        SiteViewSetting.put("siteA", SiteViewSetting.LANDSCAPE);
        assertTrue(Prefers.getPrefers().contains(KEY));
        assertEquals(SiteViewSetting.LANDSCAPE, SiteViewSetting.get("siteA"));
        SiteViewSetting.put("siteA", SiteViewSetting.FOLLOW_SOURCE);
        assertEquals(SiteViewSetting.FOLLOW_SOURCE, SiteViewSetting.get("siteA"));
        assertFalse(Prefers.getPrefers().contains(KEY));
    }

    @Test
    public void onlyTheChangedSiteIsKept() {
        SiteViewSetting.put("siteA", SiteViewSetting.PORTRAIT);
        SiteViewSetting.put("siteB", SiteViewSetting.SQUARE);
        assertEquals(SiteViewSetting.PORTRAIT, SiteViewSetting.get("siteA"));
        assertEquals(SiteViewSetting.SQUARE, SiteViewSetting.get("siteB"));
        SiteViewSetting.put("siteA", SiteViewSetting.FOLLOW_SOURCE);
        assertEquals(SiteViewSetting.FOLLOW_SOURCE, SiteViewSetting.get("siteA"));
        assertEquals(SiteViewSetting.SQUARE, SiteViewSetting.get("siteB"));
        assertTrue(Prefers.getPrefers().contains(KEY));
    }

    @Test
    public void ratiosMatchTheSelectedShape() {
        SiteViewSetting.put("siteA", SiteViewSetting.PORTRAIT);
        assertEquals(Style.rect().getRatio(), SiteViewSetting.apply("siteA", Style.rect()).getRatio(), 0.0001f);
        SiteViewSetting.put("siteA", SiteViewSetting.LANDSCAPE);
        assertEquals(1.5f, SiteViewSetting.apply("siteA", Style.rect()).getRatio(), 0.0001f);
        SiteViewSetting.put("siteA", SiteViewSetting.SQUARE);
        assertEquals(1f, SiteViewSetting.apply("siteA", Style.rect()).getRatio(), 0.0001f);
    }

    @Test
    public void listAndOvalStylesAreNeverRewritten() {
        SiteViewSetting.put("siteA", SiteViewSetting.SQUARE);
        assertTrue(SiteViewSetting.apply("siteA", Style.list()).isList());
        assertTrue(SiteViewSetting.apply("siteA", new Style("oval", 1f)).isOval());
    }

    @Test
    public void staleFollowSourceValueFromDiskIsIgnored() {
        // 旧版本的存储是纯数字：Gson 读成字符串后仍要落进同一套编码。
        Prefers.put(KEY, "{\"siteA\":0,\"siteB\":2}");
        assertEquals(SiteViewSetting.FOLLOW_SOURCE, SiteViewSetting.get("siteA"));
        assertEquals(SiteViewSetting.LANDSCAPE, SiteViewSetting.get("siteB"));
    }

    @Test
    public void customRatioIsStoredAndApplied() {
        SiteViewSetting.putCustom("siteA", 2.35f);
        assertEquals(SiteViewSetting.CUSTOM, SiteViewSetting.get("siteA"));
        assertEquals(2.35f, SiteViewSetting.getRatio("siteA"), 0.001f);
        assertEquals(2.35f, SiteViewSetting.apply("siteA", Style.rect()).getRatio(), 0.001f);
        assertEquals("2.35", SiteViewSetting.getCustomText("siteA"));
        SiteViewSetting.put("siteA", SiteViewSetting.FOLLOW_SOURCE);
        assertFalse(Prefers.getPrefers().contains(KEY));
    }

    @Test
    public void customRatioSurvivesThePlainChoiceWrite() {
        SiteViewSetting.putCustom("siteA", 1.6f);
        // 只选档不填值，不该抹掉已存的自定义比例。
        SiteViewSetting.put("siteA", SiteViewSetting.CUSTOM);
        assertEquals(1.6f, SiteViewSetting.getRatio("siteA"), 0.001f);
    }

    @Test
    public void parseAcceptsRatioOrPlainNumber() {
        assertEquals(2f, SiteViewSetting.parseRatio("2"), 0.0001f);
        assertEquals(2f, SiteViewSetting.parseRatio("2:1"), 0.0001f);
        assertEquals(16f / 9f, SiteViewSetting.parseRatio("16:9"), 0.0001f);
        assertEquals(1.85f, SiteViewSetting.parseRatio("1.85"), 0.0001f);
        assertEquals(1.33f, SiteViewSetting.parseRatio(" 1.33 "), 0.0001f);
        assertEquals(0.1f, SiteViewSetting.parseRatio("1:10"), 0.0001f);
        assertEquals(4f, SiteViewSetting.parseRatio("4"), 0.0001f);
    }

    @Test
    public void parseRejectsMalformedOrOutOfRangeInput() {
        assertEquals(0f, SiteViewSetting.parseRatio(""), 0.0001f);
        assertEquals(0f, SiteViewSetting.parseRatio(null), 0.0001f);
        assertEquals(0f, SiteViewSetting.parseRatio("abc"), 0.0001f);
        assertEquals(0f, SiteViewSetting.parseRatio("2:3:4"), 0.0001f);
        assertEquals(0f, SiteViewSetting.parseRatio("0"), 0.0001f);
        assertEquals(0f, SiteViewSetting.parseRatio("2:0"), 0.0001f);
        assertEquals(0f, SiteViewSetting.parseRatio("-2"), 0.0001f);
        assertEquals(0f, SiteViewSetting.parseRatio("1.2.3"), 0.0001f);
        // 超出 0.1~4 的取值按非法处理，不静默截到边界。
        assertEquals(0f, SiteViewSetting.parseRatio("8:1"), 0.0001f);
        assertEquals(0f, SiteViewSetting.parseRatio("1:20"), 0.0001f);
    }
    @Test
    public void categoryFollowsSourceUntilItHasItsOwnChoice() {
        SiteViewSetting.put("siteA", SiteViewSetting.LANDSCAPE);
        assertEquals(SiteViewSetting.INHERIT, SiteViewSetting.getCategory("siteA", "电影"));
        assertEquals(1.5f, SiteViewSetting.getRatio("siteA", "电影"), 0.0001f);

        SiteViewSetting.putCategory("siteA", "电影", SiteViewSetting.SQUARE);
        assertEquals(SiteViewSetting.SQUARE, SiteViewSetting.getCategory("siteA", "电影"));
        assertEquals(1f, SiteViewSetting.getRatio("siteA", "电影"), 0.0001f);
        // 没单独设过的分类仍旧跟随源默认。
        assertEquals(1.5f, SiteViewSetting.getRatio("siteA", "剧集"), 0.0001f);

        // 取消单独设置：记录被删，回到跟随默认。
        SiteViewSetting.putCategory("siteA", "电影", SiteViewSetting.INHERIT);
        assertEquals(SiteViewSetting.INHERIT, SiteViewSetting.getCategory("siteA", "电影"));
        assertEquals(1.5f, SiteViewSetting.getRatio("siteA", "电影"), 0.0001f);
    }

    @Test
    public void customCategoryKeepsItsRatio() {
        SiteViewSetting.put("siteA", SiteViewSetting.SQUARE);
        SiteViewSetting.putCustomCategory("siteA", "电影", 2.35f);
        assertEquals(SiteViewSetting.CUSTOM, SiteViewSetting.getCategory("siteA", "电影"));
        assertEquals(2.35f, SiteViewSetting.getRatio("siteA", "电影"), 0.001f);
        assertEquals("2.35", SiteViewSetting.getCategoryCustomText("siteA", "电影"));
        // 只切档不覆盖已存的自定义值。
        SiteViewSetting.putCategory("siteA", "电影", SiteViewSetting.CUSTOM);
        assertEquals(2.35f, SiteViewSetting.getRatio("siteA", "电影"), 0.001f);
    }

    @Test
    public void switchingSourceToFollowSourceDropsEveryCategoryRecord() {
        SiteViewSetting.put("siteA", SiteViewSetting.LANDSCAPE);
        SiteViewSetting.putCategory("siteA", "电影", SiteViewSetting.SQUARE);
        SiteViewSetting.putCategory("siteA", "剧集", SiteViewSetting.PORTRAIT);
        SiteViewSetting.put("siteB", SiteViewSetting.SQUARE);

        SiteViewSetting.put("siteA", SiteViewSetting.FOLLOW_SOURCE);
        assertEquals(SiteViewSetting.FOLLOW_SOURCE, SiteViewSetting.get("siteA"));
        assertEquals(SiteViewSetting.INHERIT, SiteViewSetting.getCategory("siteA", "电影"));
        assertEquals(0f, SiteViewSetting.getRatio("siteA", "电影"), 0.0001f);
        // 别的源的记录不受影响。
        assertEquals(SiteViewSetting.SQUARE, SiteViewSetting.get("siteB"));
        assertTrue(Prefers.getPrefers().contains(KEY));
    }

    @Test
    public void categoryWritesAreIgnoredWhileSourceFollows() {
        SiteViewSetting.putCategory("siteA", "电影", SiteViewSetting.SQUARE);
        SiteViewSetting.putCustomCategory("siteA", "电影", 2f);
        assertEquals(SiteViewSetting.INHERIT, SiteViewSetting.getCategory("siteA", "电影"));
        assertFalse(Prefers.getPrefers().contains(KEY));
    }

}