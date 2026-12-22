/*
 * Copyright (C) 2026 WebHTV contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 */
package androidx.media3.ui.danmaku;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;

/** One layout for measurement and drawing. All paths, shaders and paints belong to the view. */
final class RichDanmakuRenderer {
  static final float LINE_HEIGHT = 1.62f;
  private static final float HALF_HEIGHT = 0.73f;
  private static final float ICON_SLOT = 1.13f;
  private static final float COUNT_SCALE = 0.84f;
  private static final float GAP = 0.22f;
  private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Path frame = new Path();
  private final Path icon = new Path();
  private final Matrix matrix = new Matrix();
  private final LinearGradient rose = gradient(0xffae124b, 0xffea417d);
  private final LinearGradient violet = gradient(0xff501f87, 0xff9349ba);
  private final LinearGradient cyan = gradient(0xff032534, 0xff0d606e);
  private final LinearGradient gold = gradient(0xff73280b, 0xffbd541c);
  private final LinearGradient beam = new LinearGradient(0, 0, 1, 0.2f,
      new int[] {0x00ffffff, 0xffffffff, 0x00ffffff}, null, Shader.TileMode.CLAMP);

  private static LinearGradient gradient(int a, int b) {
    return new LinearGradient(0, 0, 1, 0, a, b, Shader.TileMode.MIRROR);
  }

  private static float padding(RichDanmakuStyle style) {
    if (!style.hasFrame()) {
      return 0.12f;
    }
    return style.getStyleType() == RichDanmakuStyle.STYLE_HEX_FRAME ? 1.02f : 0.49f;
  }

  static float measure(Paint paint, RichDanmakuStyle style, float size) {
    float width = paint.measureText(style.getText()) + size * 2 * padding(style);
    if (style.getCount() != null) {
      paint.setTextSize(size * COUNT_SCALE);
      style.countWidth = paint.measureText(style.getCount());
      width += size * (ICON_SLOT + GAP) + style.countWidth;
      paint.setTextSize(size);
    }
    return width;
  }

  void draw(Canvas canvas, RichDanmakuStyle style, DanmakuConfig config, float x, float center,
      float width, float size, int textColor, int alpha, float progress, boolean enhanced) {
    boolean hot = style.getStyleType() == RichDanmakuStyle.STYLE_HOT;
    boolean hex = style.getStyleType() == RichDanmakuStyle.STYLE_HEX_FRAME;
    boolean badge = style.getStyleType() == RichDanmakuStyle.STYLE_HEART_PILL && style.hasFrame();
    float pulse = progress > 0 ? (float) Math.sin(Math.PI * progress) : 0f;
    int save = canvas.save();
    canvas.translate(x, center);
    if (style.hasFrame()) {
      drawFrame(canvas, style, size, width, alpha, hex, hot, progress, pulse, enhanced);
    }
    text.setFakeBoldText(config.textBold);
    text.setTypeface(config.typeface != null ? config.typeface : android.graphics.Typeface.DEFAULT);
    text.setTextSize(size);
    text.setTextAlign(Paint.Align.LEFT);
    text.setColor(style.hasFrame() ? Color.WHITE : hot ? 0xffffdc80 : textColor);
    text.setAlpha(alpha);
    float inset = padding(style) * size;
    float baseline = -(text.ascent() + text.descent()) * 0.5f;
    float bodyStart = inset + (badge ? ICON_SLOT * size : 0);
    if (!style.hasFrame()) {
      drawOutline(canvas, style.getText(), bodyStart, baseline, alpha, size);
    }
    canvas.drawText(style.getText(), bodyStart, baseline, text);
    if (style.getCount() != null) {
      text.setTextAlign(Paint.Align.RIGHT);
      text.setTextSize(size * COUNT_SCALE);
      float end = width - inset;
      float iconX = badge ? inset + size * 0.38f
          : end - style.countWidth - ICON_SLOT * size * 0.5f;
      drawIcon(canvas, iconX, size, hot, badge, alpha, pulse, enhanced);
      if (!style.hasFrame()) {
        drawOutline(canvas, style.getCount(), end, baseline, alpha, size);
      }
      canvas.drawText(style.getCount(), end, baseline, text);
    }
    canvas.restoreToCount(save);
  }

  private void drawOutline(Canvas canvas, String value, float x, float y, int alpha, float size) {
    int color = text.getColor();
    text.setStyle(Paint.Style.STROKE);
    text.setStrokeWidth(size * 0.105f);
    text.setColor(Color.BLACK);
    text.setAlpha(alpha * 3 / 4);
    canvas.drawText(value, x, y, text);
    text.setColor(color);
    text.setStyle(Paint.Style.FILL);
  }

  private void drawFrame(Canvas canvas, RichDanmakuStyle style, float size, float width, int alpha,
      boolean hex, boolean hot, float progress, float pulse, boolean enhanced) {
    float h = size * HALF_HEIGHT;
    float line = Math.max(1f, size * (enhanced ? 0.064f : 0.045f));
    frame.rewind();
    if (hex) {
      float cut = size * 0.51f;
      frame.moveTo(line, 0);
      frame.lineTo(cut, -h);
      frame.lineTo(width - cut, -h);
      frame.lineTo(width - line, 0);
      frame.lineTo(width - cut, h);
      frame.lineTo(cut, h);
      frame.close();
    } else {
      frame.addRoundRect(line, -h, width - line, h, h, h, Path.Direction.CW);
    }
    LinearGradient fill = hot ? gold : hex ? cyan : style.accent() == 0xffc69afa ? violet : rose;
    matrix.setScale(width * 0.58f, 1);
    fill.setLocalMatrix(matrix);
    paint.setShader(fill);
    paint.setAlpha(alpha * 4 / 5);
    canvas.drawPath(frame, paint);
    paint.setShader(null);
    paint.setColor(style.accent());
    paint.setAlpha(alpha);
    paint.setStyle(Paint.Style.STROKE);
    paint.setStrokeWidth(line);
    canvas.drawPath(frame, paint);
    paint.setStyle(Paint.Style.FILL);
    if (hex) {
      paint.setColor(0xffffd488);
      paint.setAlpha(alpha);
      float tick = size * 0.75f;
      canvas.drawLine(tick, -h * 0.68f, tick, h * 0.68f, paint);
      canvas.drawLine(width - tick, -h * 0.68f, width - tick, h * 0.68f, paint);
    }
    if (progress > 0) {
      int save = canvas.save();
      float band = size * 1.85f;
      matrix.setScale(band, band);
      matrix.postTranslate(progress * (width + band) - band, 0);
      beam.setLocalMatrix(matrix);
      paint.setShader(beam);
      paint.setAlpha((int) (alpha * pulse * (enhanced ? 0.78f : 0.42f)));
      canvas.drawPath(frame, paint);
      paint.setShader(null);
      if (enhanced) {
        paint.setColor(0xfffff8cd);
        paint.setAlpha((int) (alpha * pulse));
        float cx = size * 0.6f + progress * (width - size * 1.2f);
        float cy = -h * 0.65f;
        float r = size * 0.30f;
        icon.rewind();
        icon.moveTo(cx, cy - r);
        icon.quadTo(cx, cy, cx + r, cy);
        icon.quadTo(cx, cy, cx, cy + r);
        icon.quadTo(cx, cy, cx - r, cy);
        icon.quadTo(cx, cy, cx, cy - r);
        canvas.drawPath(icon, paint);
      }
      canvas.restoreToCount(save);
    }
  }

  private void drawIcon(Canvas canvas, float x, float size, boolean hot, boolean badge, int alpha,
      float pulse, boolean enhanced) {
    int save = canvas.save();
    canvas.translate(x, 0);
    float scale = size * (1f + pulse * (enhanced ? 0.14f : 0.075f));
    canvas.scale(scale, scale);
    icon.rewind();
    if (hot) {
      icon.moveTo(-0.08f, -0.55f);
      icon.cubicTo(0.28f, -0.35f, 0.05f, -0.05f, 0.29f, -0.24f);
      icon.cubicTo(0.65f, 0.64f, -0.58f, 0.67f, -0.37f, -0.09f);
      icon.cubicTo(-0.22f, 0.09f, -0.27f, -0.25f, -0.08f, -0.55f);
      paint.setColor(0xffff641c);
      paint.setAlpha(alpha);
      canvas.drawPath(icon, paint);
      paint.setColor(Color.rgb(255, 213 + (int) (42 * pulse), 117 + (int) (80 * pulse)));
      paint.setAlpha(alpha);
      canvas.translate(0, 0.20f);
      canvas.scale(0.54f, 0.56f);
    } else {
      if (badge) {
        paint.setColor(Color.WHITE);
        paint.setAlpha(alpha);
        canvas.drawCircle(0, 0, 0.49f, paint);
        canvas.scale(0.75f, 0.75f);
      }
      icon.moveTo(0, 0.38f);
      icon.cubicTo(-0.89f, -0.27f, -0.29f, -0.58f, 0, -0.22f);
      icon.cubicTo(0.29f, -0.58f, 0.89f, -0.27f, 0, 0.38f);
      paint.setColor(badge ? 0xffe83269 : 0xffffa2c6);
      paint.setAlpha(alpha);
    }
    canvas.drawPath(icon, paint);
    canvas.restoreToCount(save);
  }
}
