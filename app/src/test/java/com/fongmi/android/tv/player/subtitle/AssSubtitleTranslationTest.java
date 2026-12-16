package com.fongmi.android.tv.player.subtitle;

import com.fongmi.android.tv.setting.SubtitleTranslationSetting.Config;
import com.fongmi.android.tv.setting.SubtitleTranslationSetting.Service;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class AssSubtitleTranslationTest {

    @Test
    public void translatesDialogueTextAndPreservesUtf16BomTagsBreaksAndDrawing() throws Exception {
        String ass = "[Script Info]\r\nTitle: Keep Me\r\n[V4+ Styles]\r\n"
                + "Style: Default,Arial,20,&H00FFFFFF\r\n[Events]\r\n"
                + "Format: Layer, Start, End, Style, Text\r\n"
                + "Comment: 0,0:00:00.00,0:00:01.00,Default,comment\r\n"
                + "Dialogue: 0,0:00:01.00,0:00:02.00,Default,{\\i1}Hello\\Nworld\\h{\\b1}again{\\b0}\\nend\r\n"
                + "Dialogue: 0,0:00:02.00,0:00:03.00,Default,{\\pos(10,20)\\p1}m 0 0 l 1 1{\\p0} Done\r\n";
        byte[] body = ass.getBytes(StandardCharsets.UTF_16LE);
        byte[] bom = new byte[body.length + 2];
        bom[0] = (byte) 0xff;
        bom[1] = (byte) 0xfe;
        System.arraycopy(body, 0, bom, 2, body.length);
        Config config = new Config(Service.OPENAI, "https://api.openai.com/v1", "secret", "gpt-4o-mini");

        List<String> extracted = AssSubtitleTranslation.extractTranslatableText(bom);
        assertEquals(List.of("Hello", "world", "again", "end", "Done"), extracted);

        Map<String, String> dict = Map.of("Hello", "你好", "world", "世界", "again", "再次", "end", "结束", "Done", "完成");
        byte[] translated = AssSubtitleTranslation.translate(bom,
                (texts, cancellation) -> texts.stream().map(dict::get).toList(),
                config, "zh-CN", new TranslationCancellation());
        String rendered = new String(translated, StandardCharsets.UTF_8);

        assertTrue(rendered.startsWith("[Script Info]\r\nTitle: Keep Me\r\n[V4+ Styles]\r\nStyle: Default,Arial,20,&H00FFFFFF\r\n"));
        assertTrue(rendered.contains("Comment: 0,0:00:00.00,0:00:01.00,Default,comment\r\n"));
        assertTrue(rendered.contains("Dialogue: 0,0:00:01.00,0:00:02.00,Default,{\\i1}你好\\N世界\\h{\\b1}再次{\\b0}\\n结束\r\n"));
        assertTrue(rendered.contains("Dialogue: 0,0:00:02.00,0:00:03.00,Default,{\\pos(10,20)\\p1}m 0 0 l 1 1{\\p0} 完成\r\n"));
    }

    @Test
    public void decodesUtf16BeAndUtf8BomAndSanitizesNewlinesOrBracesFromProvider() throws Exception {
        String ass = "[Events]\nFormat: Start, End, Text\nDialogue: 0:00:00.00,0:00:01.00,Line one\n";
        byte[] beBody = ass.getBytes(StandardCharsets.UTF_16BE);
        byte[] beBom = new byte[beBody.length + 2];
        beBom[0] = (byte) 0xfe;
        beBom[1] = (byte) 0xff;
        System.arraycopy(beBody, 0, beBom, 2, beBody.length);

        byte[] out = AssSubtitleTranslation.translate(beBom,
                (texts, cancellation) -> List.of("第一行\n{第二行}"),
                null, "zh-CN", new TranslationCancellation());
        String rendered = new String(out, StandardCharsets.UTF_8);
        assertTrue(rendered.contains("Dialogue: 0:00:00.00,0:00:01.00,第一行\\N(第二行)\n"));
    }

    @Test
    public void rejectsAssWithoutDialogueEvents() {
        byte[] headerOnly = "[Script Info]\nTitle: Empty\n[Events]\nFormat: Start, End, Text\n".getBytes(StandardCharsets.UTF_8);
        assertThrows(java.io.IOException.class, () -> AssSubtitleTranslation.translate(
                headerOnly, (texts, c) -> texts, null, "zh-CN", new TranslationCancellation()));
    }

    @Test
    public void protectsFieldsAfterTextAndKeepsDialogueCommas() throws Exception {
        String ass = "[Events]\nFormat: Start, Text, Style, End\nDialogue: 0,Hello, friend,Default,1\n";
        byte[] bytes = ("\ufeff" + ass).getBytes(StandardCharsets.UTF_8);
        assertEquals(List.of("Hello, friend"), AssSubtitleTranslation.extractTranslatableText(bytes));
        byte[] out = AssSubtitleTranslation.translate(bytes, (texts, ignored) -> List.of("你好"),
                null, "zh-CN", new TranslationCancellation());
        assertEquals(ass.replace("Hello, friend", "你好"), new String(out, StandardCharsets.UTF_8));
    }
}
