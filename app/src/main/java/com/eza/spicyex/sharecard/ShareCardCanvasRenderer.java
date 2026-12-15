package com.eza.spicyex.sharecard;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Build;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;

import com.eza.spicyex.sharecard.LyricsShareCardController.Backdrop;
import com.eza.spicyex.sharecard.LyricsShareCardController.Design;

import java.util.ArrayList;
import java.util.List;

import static com.eza.spicyex.lyrics.LyricUtils.isBlank;

/**
 * Stateless fixed-coordinate (1080x1350) share-card Canvas renderer, typography fitter, credit
 * layout calculator, and backdrop blur/gradient builder.
 *
 * <p>Owns: card geometry, design template painting (Glass, Classic, Minimal, Polaroid, Poster,
 * Vinyl, Ticket, Spotlight), lyric text fitting and per-line piece slicing, response credit
 * reservation, and cached artwork backdrop blur. Does not own: sheet UI, gestures/animations,
 * selection state, Spotify Code network fetches, or system share/gallery I/O.
 */
final class ShareCardCanvasRenderer {
    static final int W = 1080;
    static final int H = 1350;
    /** Spotify Code width on the card. At ~300px (a quarter of the card) it was too small to read
     *  at a glance or to scan from a screenshot; these keep the title beside it readable. */
    private static final int CODE_W = 430;
    private static final int CODE_W_POLAROID = 410;
    private static final int CODE_W_CLASSIC = 380;
    // A short quote is set large enough to fill the card instead of floating in empty space.
    static final float MAX_TEXT = 128f;
    static final float MIN_TEXT = 34f;

    private ShareCardCanvasRenderer() {
    }

    /** The wrapped lines of a layout drawn {@code dy} down the piece's image. */
    private static void addLines(List<float[]> out, StaticLayout layout, float dy) {
        for (int l = 0; l < layout.getLineCount(); l++) {
            out.add(new float[]{layout.getLineLeft(l), layout.getLineRight(l),
                    dy + layout.getLineTop(l), dy + layout.getLineBottom(l)});
        }
    }

    /**
     * The quote as the card sets it, split per lyric line: same box, size and positions as
     * {@link #drawQuoteText}, each line (with its translation) on its own transparent image.
     */
    static List<Piece> quotePieces(Design design, TextStyle style, List<String> quotes,
                                           List<String> translations, boolean withCode,
                                           List<Integer> ids, String credit) {
        List<Piece> out = new ArrayList<>();
        if (quotes == null || quotes.isEmpty()) return out;
        TextBox box = lyricBox(design, style, withCode, credit);
        Fitted f = layoutLyrics(quotes, translations, box, false);
        float top = quoteTop(design, style, box, f.height);
        int width = Math.max(1, (int) Math.ceil(box.width));
        if (f.main.size() != quotes.size()) {
            // Squeezed into one block (lastResort): a single piece.
            Bitmap bitmap = Bitmap.createBitmap(width, Math.max(1, (int) Math.ceil(f.height) + 4),
                    Bitmap.Config.ARGB_8888);
            drawFitted(new Canvas(bitmap), f, box.moved(0, 0, box.height), 0f);
            List<float[]> lines = new ArrayList<>();
            addLines(lines, f.main.get(0), 0f);
            out.add(new Piece(-1, bitmap, box.left, top, f.main.get(0).getPaint().getTextSize(), lines));
            return out;
        }
        float y = top;
        for (int i = 0; i < f.main.size(); i++) {
            StaticLayout main = f.main.get(i);
            StaticLayout sub = f.sub.get(i);
            float size = main.getPaint().getTextSize();
            float height = main.getHeight() + (sub == null ? 0f : size * 0.18f + sub.getHeight());
            Bitmap bitmap = Bitmap.createBitmap(width, Math.max(1, (int) Math.ceil(height) + 4),
                    Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            main.draw(canvas);
            if (sub != null) {
                canvas.save();
                canvas.translate(0f, main.getHeight() + size * 0.18f);
                sub.draw(canvas);
                canvas.restore();
            }
            int id = ids != null && i < ids.size() ? ids.get(i) : i;
            List<float[]> lines = new ArrayList<>();
            addLines(lines, main, 0f);
            if (sub != null) addLines(lines, sub, main.getHeight() + size * 0.18f);
            out.add(new Piece(id, bitmap, box.left, y, size, lines));
            y += height;
            if (i < f.main.size() - 1) y += size * 0.5f;
        }
        return out;
    }


    // ---------------------------------------------------------------- card drawing

    /** The box the lyric is set in: the design's, with the user's alignment. */
    static TextBox lyricBox(Design design, TextStyle style, boolean withCode, String credit) {
        TextBox box = textBox(design, true);
        // Glass without the code: the lyric also takes the panel's footer.
        if (design == Design.GLASS && !withCode) box = box.moved(box.left, box.top, box.height + 170);
        box = reserveCredit(design, box, withCode, credit);
        switch (style.align) {
            case START:
                return box.aligned(Layout.Alignment.ALIGN_NORMAL);
            case CENTER:
                return box.aligned(Layout.Alignment.ALIGN_CENTER);
            case END:
                return box.aligned(Layout.Alignment.ALIGN_OPPOSITE);
            default:
                return box;
        }
    }

    /** Where the lyric block starts in its box: the user's position, else the design's own
     *  (centred, bottom-anchored or a little above centre). */
    static float quoteTop(Design design, TextStyle style, TextBox box, float textHeight) {
        float free = Math.max(0f, box.height - textHeight);
        switch (style.pos) {
            case TOP:
                return box.top;
            case MIDDLE:
                return box.top + free / 2f;
            case BOTTOM:
                return box.top + free;
            default:
                break;
        }
        switch (design) {
            case MINIMAL:
            case SPOTLIGHT:
                return box.top + free / 2f;
            case POSTER:
                return box.top + free;
            default:
                return box.top + free * 0.45f;
        }
    }

    /** Designs printed on paper take the Spotify Code with dark bars. */
    static boolean onPaper(Design design) {
        return design == Design.POLAROID || design == Design.TICKET;
    }

    static boolean fits(Design design, List<String> quotes, List<String> translations, String credit) {
        TextBox box = reserveCredit(design, textBox(design, !quotes.isEmpty()), true, credit);
        return layoutLyrics(quotes, translations, box, true) != null;
    }

    static TextBox textBox(Design design, boolean hasQuotes) {
        switch (design) {
            case POLAROID:
                // The print's caption: under the photo with room to breathe, never poster-sized.
                return new TextBox(POLAROID_IN, POLAROID_PHOTO_BOTTOM + 52, W - 2 * POLAROID_IN, 288,
                        Color.rgb(28, 28, 30), Color.rgb(112, 110, 116), false).capped(96);
            case MINIMAL:
                return new TextBox(90, 110, W - 180, 920, Color.WHITE, Color.argb(170, 255, 255, 255), false);
            case CLASSIC:
                return new TextBox(90, 250, W - 180, 740, Color.WHITE, Color.argb(180, 255, 255, 255), false);
            case POSTER:
                return new TextBox(90, 540, W - 180, 600, Color.WHITE, Color.argb(190, 255, 255, 255), false);
            case VINYL:
                return new TextBox(110, 640, W - 220, 470, Color.WHITE, Color.argb(180, 255, 255, 255), true);
            case TICKET:
                return new TextBox(170, 280, W - 340, 670, Color.rgb(30, 30, 34), Color.rgb(112, 108, 100),
                        false, Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
            case SPOTLIGHT:
                return new TextBox(100, 530, W - 200, 580, Color.WHITE, Color.argb(180, 255, 255, 255), true);
            default:
                // Glass: under the header row and its rule, down to the code's footer.
                return new TextBox(GLASS_IN, GLASS_RULE_Y + 46, W - 2 * GLASS_IN, 560, Color.WHITE,
                        Color.argb(185, 255, 255, 255), false);
        }
    }

    // Glass: the frosted panel, its inner margin, and the rule under the header row.
    private static final int GLASS_PANEL = 80;
    private static final int GLASS_IN = 140;
    private static final int GLASS_RULE_Y = 392;
    private static final int GLASS_FOOTER_Y = 1102;
    private static final int CODE_W_GLASS = 460;
    // Polaroid: the paper, the photo's border on it, and the caption's footer row.
    private static final int POLAROID_PAPER_X = 100;
    private static final int POLAROID_PAPER_Y = 80;
    private static final int POLAROID_IN = 160;
    private static final int POLAROID_PHOTO_TOP = 150;
    private static final int POLAROID_PHOTO_BOTTOM = 750;
    private static final int POLAROID_FOOTER_Y = 1180;

    /** The code's slot, risen by {@code lift} with the bottom band when the card carries a credit. */
    static CodeSlot codeSlot(Design design, boolean hasQuotes, float lift) {
        CodeSlot slot = uncreditedCodeSlot(design, hasQuotes);
        return lift == 0f ? slot : new CodeSlot(slot.right, slot.centreY - lift, slot.width, slot.paper);
    }

    private static CodeSlot uncreditedCodeSlot(Design design, boolean hasQuotes) {
        switch (design) {
            case POLAROID:
                return new CodeSlot(W - POLAROID_IN, hasQuotes ? POLAROID_FOOTER_Y : POLAROID_FOOTER_Y - 20,
                        CODE_W_POLAROID, true);
            case MINIMAL:
                return new CodeSlot(W - 90, hasQuotes ? H - 125 : H - 140, CODE_W, false);
            case CLASSIC:
                return new CodeSlot(W - 90, H - 175, CODE_W_CLASSIC, false);
            case POSTER:
                return new CodeSlot(W - 90, hasQuotes ? H - 120 : H - 190, CODE_W, false);
            case VINYL:
                return new CodeSlot(W - 110, hasQuotes ? H - 130 : H - 170, CODE_W_CLASSIC, false);
            case TICKET:
                // The stub, between the perforation and the paper's foot.
                return new CodeSlot(W - 170, H - 225, 360, true);
            case SPOTLIGHT:
                return new CodeSlot(W / 2f + 200, H - 120, 400, false);
            default:
                // Glass: centred in the panel's footer under the lyric; beside the title without.
                return hasQuotes
                        ? new CodeSlot(W / 2f + CODE_W_GLASS / 2f, GLASS_FOOTER_Y, CODE_W_GLASS, false)
                        : new CodeSlot(W - GLASS_IN, GLASS_FOOTER_Y, CODE_W_POLAROID, false);
        }
    }

    /**
     * Largest size (down to the floor, in steps of 2) at which the whole selection fits the box,
     * or null. Binary search: a card used to try up to 48 sizes per render, and every render
     * (card, neighbours, eight thumbnails) paid for it.
     */
    static Fitted layoutLyrics(List<String> quotes, List<String> translations, TextBox box,
                                       boolean strict) {
        int steps = (int) ((box.maxSize - MIN_TEXT) / 2f);
        Fitted best = null;
        int lo = 0;
        int hi = steps;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            Fitted f = fittedAt(quotes, translations, box, box.maxSize - mid * 2f);
            if (f.height <= box.height) {
                best = f;
                hi = mid - 1;
            } else {
                lo = mid + 1;
            }
        }
        if (best != null || strict) return best;
        TextPaint paint = lyricPaint(box, MIN_TEXT);
        return lastResort(quotes, paint, box);
    }

    private static TextPaint lyricPaint(TextBox box, float size) {
        TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(box.color);
        paint.setTypeface(box.face != null ? box.face : Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        paint.setTextSize(size);
        return paint;
    }

    /** The selection laid out at one size (fresh paints: a layout keeps drawing with its paint). */
    private static Fitted fittedAt(List<String> quotes, List<String> translations, TextBox box, float size) {
        TextPaint paint = lyricPaint(box, size);
        TextPaint sub = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        sub.setColor(box.subColor);
        if (box.face != null) sub.setTypeface(Typeface.create(box.face, Typeface.NORMAL));
        sub.setTextSize(Math.max(26f, size * 0.52f));
        Fitted f = new Fitted();
        float gap = size * 0.5f;
        for (int i = 0; i < quotes.size(); i++) {
            StaticLayout l = layout(quotes.get(i), paint, (int) box.width, box.align);
            f.main.add(l);
            f.height += l.getHeight();
            String t = translations != null && i < translations.size()
                    ? com.eza.spicyex.lyrics.SecondaryDisplayText.translation(quotes.get(i), translations.get(i)) : "";
            if (!isBlank(t)) {
                StaticLayout sl = layout(t, sub, (int) box.width, box.align);
                f.sub.add(sl);
                f.height += size * 0.18f + sl.getHeight();
            } else {
                f.sub.add(null);
            }
            if (i < quotes.size() - 1) f.height += gap;
        }
        return f;
    }

    /** A single oversized line: the floor size, ellipsized to the box. Never overflows. */
    private static Fitted lastResort(List<String> quotes, TextPaint paint, TextBox box) {
        paint.setTextSize(MIN_TEXT);
        String joined = TextUtils.join("\n", quotes);
        int maxLines = Math.max(1, (int) (box.height / (MIN_TEXT * 1.2f)));
        StaticLayout l = StaticLayout.Builder.obtain(joined, 0, joined.length(), paint, (int) box.width)
                .setLineSpacing(0f, 1.08f)
                .setMaxLines(maxLines)
                .setEllipsize(TextUtils.TruncateAt.END)
                .build();
        Fitted f = new Fitted();
        f.main.add(l);
        f.sub.add(null);
        f.height = l.getHeight();
        return f;
    }

    private static StaticLayout layout(String text, TextPaint paint, int width, Layout.Alignment align) {
        StaticLayout.Builder builder = StaticLayout.Builder.obtain(text, 0, text.length(), paint, width)
                .setAlignment(align)
                .setLineSpacing(0f, 1.08f)
                .setBreakStrategy(Layout.BREAK_STRATEGY_BALANCED);
        if (Build.VERSION.SDK_INT >= 33) {
            // Korean wraps between words and Japanese between phrases, as they are read, rather
            // than between any two characters - a word split across the card's lines reads badly.
            builder.setLineBreakConfig(new android.graphics.text.LineBreakConfig.Builder()
                    .setLineBreakWordStyle(android.graphics.text.LineBreakConfig.LINE_BREAK_WORD_STYLE_PHRASE)
                    .build());
        }
        return builder.build();
    }

    static Bitmap renderCard(Design design, TextStyle style, Backdrop backdrop, Bitmap code,
                                     Bitmap art, Bitmap artist, Bitmap lyricsBg, List<String> quotes,
                                     List<String> translations,
                                     String title, String artistName, String credit) {
        return renderCard(design, style, backdrop, code, art, artist, lyricsBg, quotes, translations,
                title, artistName, credit, true);
    }

    /** The whole card drawn at {@code scale} of its size - thumbnails without a full-size pass. */
    static Bitmap renderCardScaled(Design design, TextStyle style, Backdrop backdrop,
                                           Bitmap art, Bitmap artist, Bitmap lyricsBg,
                                           List<String> quotes, List<String> translations,
                                           String title, String artistName, String credit, float scale) {
        Bitmap bitmap = Bitmap.createBitmap(Math.max(1, Math.round(W * scale)),
                Math.max(1, Math.round(H * scale)), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.scale(scale, scale);
        drawCard(canvas, design, style, backdrop, null, art, artist, lyricsBg, quotes, translations,
                title, artistName, credit, true, false, true);
        return bitmap;
    }

    /**
     * The lyric text a design sets on the card, drawn on its own so the preview can animate it
     * separately from the card (see swapText). Same boxes and sizes as the full card.
     */
    static void drawQuoteText(Canvas canvas, Design design, TextStyle style, List<String> quotes,
                                      List<String> translations, boolean withCode, String credit) {
        if (quotes == null || quotes.isEmpty()) return;
        TextBox box = lyricBox(design, style, withCode, credit);
        Fitted f = layoutLyrics(quotes, translations, box, false);
        drawFitted(canvas, f, box, quoteTop(design, style, box, f.height));
    }

    static Bitmap renderCard(Design design, TextStyle style, Backdrop backdrop, Bitmap code,
                                     Bitmap art, Bitmap artist, Bitmap lyricsBg, List<String> quotes,
                                     List<String> translations,
                                     String title, String artistName, String credit, boolean withQuoteText) {
        return renderCard(design, style, backdrop, code, art, artist, lyricsBg, quotes, translations,
                title, artistName, credit, withQuoteText, true);
    }

    /**
     * {@code drawCode} false lays the card out for the code but leaves its slot empty: the
     * preview draws the code itself, animated (see {@link CodeView}).
     */
    static Bitmap renderCard(Design design, TextStyle style, Backdrop backdrop, Bitmap code,
                                     Bitmap art, Bitmap artist, Bitmap lyricsBg, List<String> quotes,
                                     List<String> translations, String title, String artistName, String credit,
                                     boolean withQuoteText, boolean drawCode) {
        return renderCard(design, style, backdrop, code, art, artist, lyricsBg, quotes, translations,
                title, artistName, credit, withQuoteText, drawCode, true);
    }

    /**
     * {@code rounded} cuts the card's corners away (transparent) - the card's shape on screen and
     * as a story sticker; a shared or saved image keeps them, square, since chat apps and the
     * gallery show cut corners as odd blank (or black) wedges.
     */
    static Bitmap renderCard(Design design, TextStyle style, Backdrop backdrop, Bitmap code,
                                     Bitmap art, Bitmap artist, Bitmap lyricsBg, List<String> quotes,
                                     List<String> translations, String title, String artistName, String credit,
                                     boolean withQuoteText, boolean drawCode, boolean rounded) {
        Bitmap bitmap = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        drawCard(new Canvas(bitmap), design, style, backdrop, code, art, artist, lyricsBg, quotes,
                translations, title, artistName, credit, withQuoteText, drawCode, rounded);
        return bitmap;
    }

    private static void drawCard(Canvas canvas, Design design, TextStyle style, Backdrop backdrop,
                                 Bitmap code, Bitmap art, Bitmap artist, Bitmap lyricsBg,
                                 List<String> quotes, List<String> translations,
                                 String title, String artistName, String credit, boolean withQuoteText,
                                 boolean drawCode, boolean rounded) {
        boolean withCode = code != null;
        Bitmap codeInk = drawCode ? code : null;
        // The credit belongs to the lyric it attributes; a card without one carries no response text.
        // Checked before anything is drawn: an overlong credit makes no image, never a clipped one.
        CreditBlock creditBlock = quotes == null || quotes.isEmpty() ? null
                : creditBlock(design, lyricBox(design, style, withCode, ""), withCode, credit);
        if (creditBlock != null && !creditBlock.fits) throw new CreditOverflowException();
        // The bottom band (title, code, dividers) rises by this much; 0 leaves every design as it was.
        float lift = creditBlock == null ? 0f : creditBlock.lift;
        if (rounded) {
            Path clip = new Path();
            clip.addRoundRect(new RectF(0, 0, W, H), 64, 64, Path.Direction.CW);
            canvas.clipPath(clip);
        }
        // Poster paints its own full-bleed ground; the rest sit on the chosen backdrop.
        if (design != Design.POSTER) {
            drawBackdrop(canvas, backdrop, art, artist, lyricsBg,
                    design == Design.MINIMAL || design == Design.SPOTLIGHT ? 0.55f : 0.72f);
        }

        boolean hasQuotes = quotes != null && !quotes.isEmpty();
        TextBox box = textBox(design, hasQuotes);
        switch (design) {
            case POLAROID: {
                // An instant print: even borders round the photo, the deep bottom margin holding
                // the caption and the song, on slightly warm paper that lifts off the backdrop.
                RectF paper = new RectF(POLAROID_PAPER_X, POLAROID_PAPER_Y, W - POLAROID_PAPER_X,
                        H - POLAROID_PAPER_Y);
                Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
                shadow.setColor(Color.argb(110, 0, 0, 0));
                shadow.setMaskFilter(new android.graphics.BlurMaskFilter(40, android.graphics.BlurMaskFilter.Blur.NORMAL));
                canvas.drawRoundRect(new RectF(paper.left + 6, paper.top + 22, paper.right - 6, paper.bottom + 24),
                        18, 18, shadow);
                Paint paperPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                paperPaint.setShader(new LinearGradient(0, paper.top, 0, paper.bottom,
                        Color.rgb(251, 250, 246), Color.rgb(241, 238, 231), Shader.TileMode.CLAMP));
                canvas.drawRoundRect(paper, 14, 14, paperPaint);
                RectF photo = new RectF(POLAROID_IN, POLAROID_PHOTO_TOP, W - POLAROID_IN, POLAROID_PHOTO_BOTTOM);
                Paint well = new Paint(Paint.ANTI_ALIAS_FLAG);
                well.setColor(Color.rgb(34, 34, 36));
                canvas.drawRect(photo, well);
                drawCover(canvas, art, photo, 4);
                // A faint gloss across the print, and its edge pressed into the paper.
                Paint gloss = new Paint(Paint.ANTI_ALIAS_FLAG);
                gloss.setShader(new LinearGradient(photo.left, photo.top, photo.left + photo.width() * 0.6f,
                        photo.top + photo.height() * 0.6f, Color.argb(34, 255, 255, 255), Color.TRANSPARENT,
                        Shader.TileMode.CLAMP));
                canvas.drawRect(photo, gloss);
                Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
                rim.setStyle(Paint.Style.STROKE);
                rim.setStrokeWidth(2f);
                rim.setColor(Color.argb(40, 0, 0, 0));
                canvas.drawRect(photo, rim);
                float footerWidth = W - 2 * POLAROID_IN - (withCode ? CODE_W_POLAROID + 36 : 0);
                if (hasQuotes) {
                    if (withQuoteText) drawQuoteText(canvas, design, style, quotes, translations, withCode, credit);
                    drawTitleBlock(canvas, title, artistName, POLAROID_IN, POLAROID_FOOTER_Y - lift, footerWidth,
                            Color.rgb(40, 40, 44), Color.rgb(122, 120, 126), 34, 28);
                } else {
                    // No quote: the caption is the song itself, set large in the print's margin.
                    drawTitleBlock(canvas, title, artistName, POLAROID_IN, POLAROID_PHOTO_BOTTOM + 150,
                            W - 2 * POLAROID_IN, Color.rgb(34, 34, 38), Color.rgb(110, 110, 116), 56, 36);
                }
                drawCodeAt(canvas, codeInk, codeSlot(design, hasQuotes, lift));
                break;
            }
            case MINIMAL: {
                if (hasQuotes) {
                    if (withQuoteText) drawQuoteText(canvas, design, style, quotes, translations, withCode, credit);
                    drawTitleBlock(canvas, title, artistName, 90, H - 125 - lift, W - 180 - (withCode ? CODE_W + 40 : 0),
                            Color.WHITE, Color.argb(170, 255, 255, 255), 34, 28);
                } else {
                    // No quote: the cover fills the card, the song name under it.
                    drawCover(canvas, art, new RectF(110, 110, W - 110, 110 + W - 220), 36);
                    drawTitleBlock(canvas, title, artistName, 110, H - 140, W - 220 - (withCode ? CODE_W + 30 : 0),
                            Color.WHITE, Color.argb(170, 255, 255, 255), 44, 32);
                }
                drawCodeAt(canvas, codeInk, codeSlot(design, hasQuotes, lift));
                break;
            }
            case CLASSIC: {
                Paint mark = new Paint(Paint.ANTI_ALIAS_FLAG);
                mark.setColor(Color.argb(60, 255, 255, 255));
                mark.setTextSize(300);
                mark.setTypeface(Typeface.create(Typeface.SERIF, Typeface.BOLD));
                Paint line = new Paint();
                line.setColor(Color.argb(50, 255, 255, 255));
                canvas.drawRect(90, H - 290 - lift, W - 90, H - 288 - lift, line);
                if (hasQuotes) {
                    canvas.drawText("“", 70, 330, mark);
                    if (withQuoteText) drawQuoteText(canvas, design, style, quotes, translations, withCode, credit);
                    RectF thumb = new RectF(90, H - 250 - lift, 90 + 150, H - 100 - lift);
                    drawCover(canvas, art, thumb, 20);
                    drawTitleBlock(canvas, title, artistName, 90 + 180, H - 175 - lift,
                            W - 90 - 180 - 90 - (withCode ? CODE_W_CLASSIC + 40 : 0),
                            Color.WHITE, Color.argb(180, 255, 255, 255), 40, 32);
                } else {
                    // No quote: a large cover above the rule; no second thumbnail of the same art.
                    float side = H - 290 - 90 - 90;
                    drawCover(canvas, art, new RectF((W - side) / 2f, 90, (W + side) / 2f, 90 + side), 32);
                    drawTitleBlock(canvas, title, artistName, 90, H - 175,
                            W - 180 - (withCode ? CODE_W_CLASSIC + 40 : 0),
                            Color.WHITE, Color.argb(180, 255, 255, 255), 44, 32);
                }
                drawCodeAt(canvas, codeInk, codeSlot(design, hasQuotes, lift));
                break;
            }
            case POSTER: {
                // Poster: the artwork full-bleed across the top, melting into
                // a solid colour taken from it; the lyric sits on the join, anchored to the title.
                Bitmap hero = art;
                int ground = extractGradient(art)[1];
                Paint fill = new Paint();
                fill.setColor(ground);
                canvas.drawRect(0, 0, W, H, fill);
                if (hero != null) {
                    canvas.drawBitmap(hero, centreCrop(hero, 1f), new RectF(0, 0, W, W),
                            new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG));
                }
                Paint melt = new Paint();
                melt.setShader(new LinearGradient(0, 0, 0, W,
                        new int[]{Color.argb(80, 0, 0, 0), Color.TRANSPARENT, withAlpha(ground, 160),
                                ground, ground},
                        new float[]{0f, 0.28f, 0.55f, 0.88f, 1f}, Shader.TileMode.CLAMP));
                canvas.drawRect(0, 0, W, W + 2, melt);
                float rowY = (hasQuotes ? H - 120 : H - 190) - lift;
                if (hasQuotes) {
                    if (withQuoteText) drawQuoteText(canvas, design, style, quotes, translations, withCode, credit);
                    drawTitleBlock(canvas, title, artistName, 90, rowY, W - 180 - (withCode ? CODE_W + 40 : 0),
                            Color.WHITE, Color.argb(180, 255, 255, 255), 36, 29);
                } else {
                    drawTitleBlock(canvas, title, artistName, 90, rowY, W - 180 - (withCode ? CODE_W + 40 : 0),
                            Color.WHITE, Color.argb(180, 255, 255, 255), 62, 38);
                }
                drawCodeAt(canvas, codeInk, codeSlot(design, hasQuotes, lift));
                break;
            }
            case VINYL: {
                // Vinyl: a record with the artwork as its label, the lyric set centred beneath it.
                float cx = W / 2f;
                drawRecord(canvas, art, cx, hasQuotes ? 330 : 560, hasQuotes ? 250 : 400);
                if (hasQuotes && withQuoteText) drawQuoteText(canvas, design, style, quotes, translations, withCode, credit);
                float rowY = (hasQuotes ? H - 130 : H - 170) - lift;
                float titleSize = hasQuotes ? 36 : 50;
                float artistSize = hasQuotes ? 29 : 34;
                if (withCode) {
                    drawTitleBlock(canvas, title, artistName, 110, rowY, W - 220 - CODE_W_CLASSIC - 40,
                            Color.WHITE, Color.argb(180, 255, 255, 255), titleSize, artistSize);
                    drawCodeAt(canvas, codeInk, codeSlot(design, hasQuotes, lift));
                } else {
                    drawTitleBlock(canvas, title, artistName, 110, rowY, W - 220,
                            Color.WHITE, Color.argb(180, 255, 255, 255), titleSize, artistSize, true);
                }
                break;
            }
            case TICKET: {
                // Ticket: a paper stub with notches at the perforation, the lyric typed on it.
                RectF paper = new RectF(110, 110, W - 110, H - 110);
                float perforation = H - 340 - lift;
                Path shape = new Path();
                shape.addRoundRect(paper, 24, 24, Path.Direction.CW);
                Path notches = new Path();
                notches.addCircle(paper.left, perforation, 34, Path.Direction.CW);
                notches.addCircle(paper.right, perforation, 34, Path.Direction.CW);
                shape.op(notches, Path.Op.DIFFERENCE);
                Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
                shadow.setColor(Color.argb(90, 0, 0, 0));
                shadow.setMaskFilter(new android.graphics.BlurMaskFilter(36, android.graphics.BlurMaskFilter.Blur.NORMAL));
                canvas.save();
                canvas.translate(0, 16);
                canvas.drawPath(shape, shadow);
                canvas.restore();
                Paint paperPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                paperPaint.setColor(Color.rgb(250, 247, 240));
                canvas.drawPath(shape, paperPaint);
                Paint dash = new Paint(Paint.ANTI_ALIAS_FLAG);
                dash.setStyle(Paint.Style.STROKE);
                dash.setStrokeWidth(3);
                dash.setColor(Color.argb(90, 60, 56, 50));
                dash.setPathEffect(new android.graphics.DashPathEffect(new float[]{14, 12}, 0));
                canvas.drawLine(paper.left + 50, perforation, paper.right - 50, perforation, dash);
                dash.setStrokeWidth(2);
                canvas.drawLine(170, 236, W - 170, 236, dash);
                TextPaint head = new TextPaint(Paint.ANTI_ALIAS_FLAG);
                head.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
                head.setTextSize(30);
                head.setLetterSpacing(0.16f);
                head.setColor(Color.rgb(70, 66, 60));
                canvas.drawText("♪ ADMIT ONE", 170, 200, head);
                if (hasQuotes) {
                    if (withQuoteText) drawQuoteText(canvas, design, style, quotes, translations, withCode, credit);
                } else {
                    drawCover(canvas, art, new RectF((W - 600) / 2f, 290, (W + 600) / 2f, 890), 12);
                }
                // The stub's own centre, risen with the perforation; the credit takes the paper's foot.
                float stubY = (H - 340 + paper.bottom) / 2f - lift;
                int ink = Color.rgb(30, 30, 34);
                int faded = Color.rgb(112, 108, 100);
                if (withCode) {
                    drawTitleBlock(canvas, title, artistName, 170, stubY, W - 340 - 360 - 30,
                            ink, faded, 36, 28);
                    drawCodeAt(canvas, codeInk, codeSlot(design, hasQuotes, lift));
                } else {
                    drawCover(canvas, art, new RectF(170, stubY - 75, 320, stubY + 75), 10);
                    drawTitleBlock(canvas, title, artistName, 350, stubY, W - 170 - 350,
                            ink, faded, 38, 29);
                }
                break;
            }
            case SPOTLIGHT: {
                // Spotlight: everything centred under a round cover, like a stage.
                float cx = W / 2f;
                if (hasQuotes) {
                    drawRoundCover(canvas, art, cx, 230, 105);
                    drawTitleBlock(canvas, title, artistName, 120, 420, W - 240,
                            Color.WHITE, Color.argb(180, 255, 255, 255), 34, 27, true);
                    Paint rule = new Paint();
                    rule.setColor(Color.argb(90, 255, 255, 255));
                    canvas.drawRect(cx - 36, 490, cx + 36, 493, rule);
                    if (withQuoteText) drawQuoteText(canvas, design, style, quotes, translations, withCode, credit);
                } else {
                    drawRoundCover(canvas, art, cx, 540, 330);
                    drawTitleBlock(canvas, title, artistName, 100, 1000, W - 200,
                            Color.WHITE, Color.argb(180, 255, 255, 255), 54, 36, true);
                }
                drawCodeAt(canvas, codeInk, codeSlot(design, hasQuotes, lift));
                break;
            }
            default: {
                // Glass: a frosted pane over the backdrop, lit from above - a header row (cover,
                // song) over a hairline rule, the lyric, and the code in a footer of its own.
                RectF panel = new RectF(GLASS_PANEL, 150, W - GLASS_PANEL, H - 150);
                Paint glass = new Paint(Paint.ANTI_ALIAS_FLAG);
                glass.setShader(new LinearGradient(0, panel.top, 0, panel.bottom,
                        Color.argb(64, 255, 255, 255), Color.argb(20, 255, 255, 255), Shader.TileMode.CLAMP));
                canvas.drawRoundRect(panel, 56, 56, glass);
                Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
                edge.setStyle(Paint.Style.STROKE);
                edge.setStrokeWidth(2.5f);
                edge.setShader(new LinearGradient(0, panel.top, 0, panel.bottom,
                        Color.argb(130, 255, 255, 255), Color.argb(26, 255, 255, 255), Shader.TileMode.CLAMP));
                canvas.drawRoundRect(panel, 56, 56, edge);
                Paint rule = new Paint();
                rule.setColor(Color.argb(38, 255, 255, 255));
                if (hasQuotes) {
                    RectF thumb = new RectF(GLASS_IN, 205, GLASS_IN + 140, 345);
                    drawCover(canvas, art, thumb, 26);
                    Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
                    ring.setStyle(Paint.Style.STROKE);
                    ring.setStrokeWidth(2f);
                    ring.setColor(Color.argb(60, 255, 255, 255));
                    canvas.drawRoundRect(thumb, 26, 26, ring);
                    float titleLeft = thumb.right + 32;
                    drawTitleBlock(canvas, title, artistName, titleLeft, thumb.centerY(), W - GLASS_IN - titleLeft,
                            Color.WHITE, Color.argb(185, 255, 255, 255), 38, 30);
                    canvas.drawRect(GLASS_IN, GLASS_RULE_Y, W - GLASS_IN, GLASS_RULE_Y + 2, rule);
                    if (withQuoteText) drawQuoteText(canvas, design, style, quotes, translations, withCode, credit);
                    if (withCode) {
                        canvas.drawRect(GLASS_IN, GLASS_FOOTER_Y - 82 - lift, W - GLASS_IN,
                                GLASS_FOOTER_Y - 80 - lift, rule);
                    }
                } else {
                    // No quote: the cover fills the pane, the song name beneath it.
                    drawCover(canvas, art, new RectF(GLASS_IN, 210, W - GLASS_IN, 210 + W - 2 * GLASS_IN), 32);
                    drawTitleBlock(canvas, title, artistName, GLASS_IN, GLASS_FOOTER_Y,
                            W - 2 * GLASS_IN - (withCode ? CODE_W_POLAROID + 30 : 0),
                            Color.WHITE, Color.argb(185, 255, 255, 255), 44, 32);
                }
                drawCodeAt(canvas, codeInk, codeSlot(design, hasQuotes, lift));
                break;
            }
        }
        drawBrandMark(canvas, design);
        if (creditBlock != null) creditBlock.draw(canvas);
    }

    // Credit: the card's bottom-most item, inside its native bottom padding (inside the paper or pane
    // on Polaroid, Ticket and Glass). The title, code and dividers of the bottom band move up by
    // CreditSpace.lift to make room; the lyric stops above the moved band.
    private static final float CREDIT_GAP = 28f;
    /** Air between the lyric box's foot and the top of the (moved) bottom band. */
    private static final float CREDIT_LYRIC_GAP = 36f;
    private static final float CREDIT_MIN_LYRIC = 120f;
    private static final float CREDIT_SIZE = 26f;
    private static final float CREDIT_MIN_SIZE = 20f;

    /**
     * Where a template's bottom band sits and where its credit ends, in the uncredited card's
     * coordinates, and the ink the credit uses. {@code bandTop} is the first thing the lyric must
     * stay above (title, code, rule or perforation); {@code bandBottom} the lowest edge of that band
     * at its tallest (a two-line title); {@code creditBottom} where the credit's last line ends.
     */
    private static final class CreditSpec {
        final float bandTop, bandBottom, creditBottom;
        final int providerInk, rowInk;
        final boolean mono;

        CreditSpec(float bandTop, float bandBottom, float creditBottom, int providerInk, int rowInk,
                   boolean mono) {
            this.bandTop = bandTop;
            this.bandBottom = bandBottom;
            this.creditBottom = creditBottom;
            this.providerInk = providerInk;
            this.rowInk = rowInk;
            this.mono = mono;
        }
    }

    /**
     * Native bottom padding per design (credited cards only; the uncredited geometry is untouched):
     * <ul>
     * <li>Minimal, Poster, Vinyl: the credit ends where the title row's tallest foot did (1287,
     * 1292, 1282), the row rising above it.</li>
     * <li>Classic: ends with the cover thumbnail (1250); rule, thumbnail, title and code rise.</li>
     * <li>Ticket: ends 48 px inside the paper's foot (1192 of 1240); perforation, notches and stub rise.</li>
     * <li>Polaroid: ends 40 px inside the print's foot (1230 of 1270); the footer row rises.</li>
     * <li>Glass: ends with the code's old foot (1160, panel foot 1200); footer rule and code rise.</li>
     * <li>Spotlight: ends 10 px below the code's old foot (1290); the code rises.</li>
     * </ul>
     * Paper designs take dark ink; the others, quiet white as for the artist line.
     */
    private static CreditSpec creditSpec(Design design, boolean withCode) {
        final int light = Color.argb(205, 255, 255, 255);
        final int lightRows = Color.argb(180, 255, 255, 255);
        switch (design) {
            case POLAROID:
                return new CreditSpec(POLAROID_FOOTER_Y - 61, POLAROID_FOOTER_Y + 61, 1230,
                        Color.rgb(48, 48, 54), Color.rgb(96, 94, 100), false);
            case MINIMAL:
                return new CreditSpec(H - 125 - 62, H - 125 + 62, H - 125 + 62, light, lightRows, false);
            case CLASSIC:
                return new CreditSpec(H - 290, H - 100, H - 100, light, lightRows, false);
            case POSTER:
                return new CreditSpec(H - 120 - 62, H - 120 + 62, H - 120 + 62, light, lightRows, false);
            case VINYL:
                return new CreditSpec(H - 130 - 62, H - 130 + 62, H - 130 + 62, light, lightRows, false);
            case TICKET:
                return new CreditSpec(H - 340, H - 340 + 176, H - 110 - 48, Color.rgb(58, 54, 48),
                        Color.rgb(92, 88, 80), true);
            case SPOTLIGHT:
                return new CreditSpec(H - 120 - 50, H - 120 + 50, H - 60, light, lightRows, false);
            default:
                // Glass without the code has no band: the lyric stops a gap above the credit instead.
                return new CreditSpec(withCode ? GLASS_FOOTER_Y - 82 : 1160 + CREDIT_LYRIC_GAP,
                        1160, 1160, light, lightRows, false);
        }
    }

    /** The credit cannot be set in its room at the smallest size: the image is not made. */
    private static final class CreditOverflowException extends IllegalStateException {
        CreditOverflowException() {
            super("Response credit does not fit the card");
        }
    }

    /** The credit laid out for one design: the provider row, then the contributors' row. */
    private static final class CreditBlock {
        final StaticLayout provider;
        final StaticLayout rows;
        final float left, top, height;
        /** How far the template's bottom band rises to make room for this block. */
        final float lift;
        /** False when even the smallest size overruns the room the lyric leaves above the band. */
        final boolean fits;

        CreditBlock(StaticLayout provider, StaticLayout rows, float left, float top, float height,
                    float lift, boolean fits) {
            this.provider = provider;
            this.rows = rows;
            this.left = left;
            this.top = top;
            this.height = height;
            this.lift = lift;
            this.fits = fits;
        }

        void draw(Canvas canvas) {
            canvas.save();
            canvas.translate(left, top);
            provider.draw(canvas);
            if (rows != null) {
                canvas.translate(0, provider.getHeight() + 6);
                rows.draw(canvas);
            }
            canvas.restore();
        }
    }

    /** The contributors' names underlined, not the lead-ins ("uploaded by", "made by") or commas. */
    private static CharSequence underlinedNames(String contributors) {
        android.text.SpannableString text = new android.text.SpannableString(contributors);
        for (int[] span : CreditSpace.nameSpans(contributors)) {
            text.setSpan(new android.text.style.UnderlineSpan(), span[0], span[1],
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return text;
    }

    private static StaticLayout creditRow(CharSequence text, TextBox box, CreditSpec spec, float size,
                                          boolean provider) {
        TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(provider ? spec.providerInk : spec.rowInk);
        paint.setTextSize(size);
        paint.setLetterSpacing(spec.mono ? 0.04f : 0.02f);
        Typeface base = spec.mono ? Typeface.MONOSPACE : Typeface.DEFAULT;
        paint.setTypeface(Typeface.create(base, provider ? Typeface.BOLD : Typeface.NORMAL));
        return StaticLayout.Builder.obtain(text, 0, text.length(), paint, (int) box.width)
                .setAlignment(box.align).setIncludePad(false).setLineSpacing(4f, 1f).build();
    }

    /**
     * The credit set at the largest size whose block still leaves the lyric its room, wrapping
     * complete names rather than cutting them. {@code box} is the design's lyric box before any
     * reserve: the block takes its width, left edge and alignment, so it reads as the quote's byline.
     * If the smallest size still overruns, the block says so ({@link CreditBlock#fits}) and the
     * image is refused rather than clipped or drawn over the quote.
     */
    private static CreditBlock creditBlock(Design design, TextBox box, boolean withCode, String credit) {
        if (credit == null || credit.isEmpty()) return null;
        CreditSpec spec = creditSpec(design, withCode);
        String[] parts = CreditSpace.rows(credit);
        // Fit is judged with the code's band (Glass's tighter case) so a preview with the code and
        // an export without it always agree on whether the credit fits.
        CreditSpec tight = creditSpec(design, true);
        float overhang = Math.max(0f, tight.bandBottom - tight.creditBottom);
        float room = CreditSpace.maxBlockHeight(box.top, tight.bandTop - overhang,
                CREDIT_GAP + CREDIT_LYRIC_GAP, CREDIT_MIN_LYRIC);
        float size = CREDIT_SIZE;
        while (true) {
            StaticLayout provider = creditRow(parts[0], box, spec, size, true);
            StaticLayout rows = parts[1].isEmpty() ? null
                    : creditRow(underlinedNames(parts[1]), box, spec, size - 2f, false);
            float height = provider.getHeight() + (rows == null ? 0f : 6f + rows.getHeight());
            if (height <= room || size <= CREDIT_MIN_SIZE) {
                return new CreditBlock(provider, rows, box.left,
                        CreditSpace.blockTop(spec.creditBottom, height), height,
                        CreditSpace.lift(height, CREDIT_GAP, spec.bandBottom, spec.creditBottom),
                        CreditSpace.fits(height, room));
            }
            size -= 2f;
        }
    }

    /** The lyric box stopped above the lifted bottom band, so quote and credit never overlap. */
    private static TextBox reserveCredit(Design design, TextBox box, boolean withCode, String credit) {
        CreditBlock block = creditBlock(design, box, withCode, credit);
        if (block == null) return box;
        float limit = creditSpec(design, withCode).bandTop - block.lift - CREDIT_LYRIC_GAP;
        return box.moved(box.left, box.top,
                CreditSpace.lyricHeight(box.top, box.height, limit, 0f, 0f, CREDIT_MIN_LYRIC));
    }

    /** How far {@code design}'s bottom band rises for this credit; 0 with no credit or no quote. */
    static float creditLift(Design design, boolean hasQuotes, String credit) {
        if (!hasQuotes) return 0f;
        CreditBlock block = creditBlock(design, textBox(design, true), true, credit);
        return block == null ? 0f : block.lift;
    }

    /**
     * A small "SpicyEx" in the top-right corner, kept clear of everything the designs put at the
     * bottom (title, Spotify Code): in the paper's margin for Polaroid, above the frosted panel for
     * Glass, in the free corner for Minimal and Classic. Sized from the card, not the screen.
     */
    private static void drawBrandMark(Canvas canvas, Design design) {
        TextPaint mark = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        mark.setTypeface(Typeface.DEFAULT_BOLD);
        mark.setTextSize(W * 0.024f);
        mark.setLetterSpacing(0.04f);
        mark.setTextAlign(Paint.Align.RIGHT);
        float right;
        float baseline;
        switch (design) {
            case POLAROID:
                // In the print's top border, over the photo's right edge.
                mark.setColor(Color.argb(120, 40, 40, 44));
                right = W - POLAROID_IN;
                baseline = POLAROID_PHOTO_TOP - 24;
                break;
            case GLASS:
                mark.setColor(Color.argb(130, 255, 255, 255));
                right = W - GLASS_PANEL - 20;
                baseline = 118;
                break;
            case CLASSIC:
                mark.setColor(Color.argb(130, 255, 255, 255));
                right = W - 90;
                baseline = 110;
                break;
            case TICKET:
                // Across from the ticket's header, in its ink.
                mark.setColor(Color.argb(130, 60, 56, 50));
                right = W - 170;
                baseline = 200;
                break;
            case POSTER:
                // Over the artwork: a soft shadow keeps it readable on a light cover.
                mark.setColor(Color.argb(190, 255, 255, 255));
                mark.setShadowLayer(8, 0, 2, Color.argb(120, 0, 0, 0));
                right = W - 90;
                baseline = 82;
                break;
            default:
                mark.setColor(Color.argb(130, 255, 255, 255));
                right = W - 90;
                baseline = 82;
                break;
        }
        canvas.drawText("Spicy EX", right, baseline, mark);
    }

    private static void drawFitted(Canvas canvas, Fitted f, TextBox box, float top) {
        float y = top;
        for (int i = 0; i < f.main.size(); i++) {
            StaticLayout l = f.main.get(i);
            canvas.save();
            canvas.translate(box.left, y);
            l.draw(canvas);
            canvas.restore();
            y += l.getHeight();
            StaticLayout sl = f.sub.get(i);
            if (sl != null) {
                float size = l.getPaint().getTextSize();
                y += size * 0.18f;
                canvas.save();
                canvas.translate(box.left, y);
                sl.draw(canvas);
                canvas.restore();
                y += sl.getHeight();
            }
            if (i < f.main.size() - 1) y += l.getPaint().getTextSize() * 0.5f;
        }
    }

    /**
     * Title (up to two lines, then ellipsized) over the artist (one line), the whole block
     * vertically centred on {@code centreY} so a wrapped title grows both ways around the anchor.
     */
    private static void drawTitleBlock(Canvas canvas, String title, String artist, float left,
                                       float centreY, float maxWidth, int color, int subColor,
                                       float titleSize, float artistSize) {
        drawTitleBlock(canvas, title, artist, left, centreY, maxWidth, color, subColor, titleSize,
                artistSize, false);
    }

    /** As above; {@code center} centres both lines within {@code maxWidth} from {@code left}. */
    private static void drawTitleBlock(Canvas canvas, String title, String artist, float left,
                                       float centreY, float maxWidth, int color, int subColor,
                                       float titleSize, float artistSize, boolean center) {
        Layout.Alignment align = center ? Layout.Alignment.ALIGN_CENTER : Layout.Alignment.ALIGN_NORMAL;
        int width = Math.max(10, Math.round(maxWidth));
        TextPaint t = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        t.setColor(color);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextSize(titleSize);
        TextPaint a = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        a.setColor(subColor);
        a.setTextSize(artistSize);
        String ti = title == null ? "" : title;
        StaticLayout titleLayout = StaticLayout.Builder.obtain(ti, 0, ti.length(), t, width)
                .setAlignment(align)
                .setMaxLines(2)
                .setEllipsize(TextUtils.TruncateAt.END)
                .setLineSpacing(0f, 1.04f)
                .setBreakStrategy(Layout.BREAK_STRATEGY_BALANCED)
                .build();
        String ar = artist == null ? "" : artist;
        StaticLayout artistLayout = StaticLayout.Builder.obtain(ar, 0, ar.length(), a, width)
                .setAlignment(align)
                .setMaxLines(1)
                .setEllipsize(TextUtils.TruncateAt.END)
                .build();
        float gap = artistSize * 0.25f;
        float height = titleLayout.getHeight() + gap + artistLayout.getHeight();
        canvas.save();
        canvas.translate(left, centreY - height / 2f);
        titleLayout.draw(canvas);
        canvas.translate(0, titleLayout.getHeight() + gap);
        artistLayout.draw(canvas);
        canvas.restore();
    }

    /**
     * The track's Spotify Code. Fetched as white bars on black and screen-blended, so on a dark
     * card the black drops out and only the bars remain; on paper, black bars on white multiplied
     * in for the same effect the other way round.
     */
    private static void drawCodeAt(Canvas canvas, Bitmap code, CodeSlot slot) {
        if (code != null) drawSpotifyCode(canvas, code, slot.right, slot.centreY, slot.width, slot.paper);
    }

    private static void drawSpotifyCode(Canvas canvas, Bitmap code, float right, float centreY,
                                        float width, boolean onPaper) {
        if (code == null || code.getWidth() <= 0) return;
        float height = width * code.getHeight() / code.getWidth();
        float left = right - width;
        float top = centreY - height / 2f;
        Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        if (Build.VERSION.SDK_INT >= 29) {
            paint.setBlendMode(onPaper ? android.graphics.BlendMode.MULTIPLY
                    : android.graphics.BlendMode.SCREEN);
        }
        if (!onPaper) paint.setAlpha(230);
        canvas.drawBitmap(code, null, new RectF(left, top, left + width, top + height), paint);
    }

    private static void drawCover(Canvas canvas, Bitmap art, RectF frame, float radius) {
        if (art == null) return;
        Path clip = new Path();
        clip.addRoundRect(frame, radius, radius, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(clip);
        canvas.drawBitmap(art, centreCrop(art, frame.width() / frame.height()), frame,
                new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG));
        canvas.restore();
    }

    /** The artwork in a circle, lifted off the card by a soft shadow and a thin light ring. */
    private static void drawRoundCover(Canvas canvas, Bitmap art, float cx, float cy, float r) {
        Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
        shadow.setColor(Color.argb(110, 0, 0, 0));
        shadow.setMaskFilter(new android.graphics.BlurMaskFilter(r * 0.18f, android.graphics.BlurMaskFilter.Blur.NORMAL));
        canvas.drawCircle(cx, cy + r * 0.06f, r, shadow);
        if (art != null) {
            Path clip = new Path();
            clip.addCircle(cx, cy, r, Path.Direction.CW);
            canvas.save();
            canvas.clipPath(clip);
            canvas.drawBitmap(art, centreCrop(art, 1f), new RectF(cx - r, cy - r, cx + r, cy + r),
                    new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG));
            canvas.restore();
        } else {
            Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
            fill.setColor(Color.argb(60, 255, 255, 255));
            canvas.drawCircle(cx, cy, r, fill);
        }
        Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(Math.max(3f, r * 0.02f));
        ring.setColor(Color.argb(90, 255, 255, 255));
        canvas.drawCircle(cx, cy, r + ring.getStrokeWidth() * 2.5f, ring);
    }

    /** A black record with fine grooves and a light sheen, the artwork as its centre label. */
    private static void drawRecord(Canvas canvas, Bitmap art, float cx, float cy, float r) {
        Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
        shadow.setColor(Color.argb(130, 0, 0, 0));
        shadow.setMaskFilter(new android.graphics.BlurMaskFilter(r * 0.12f, android.graphics.BlurMaskFilter.Blur.NORMAL));
        canvas.drawCircle(cx, cy + r * 0.05f, r, shadow);
        Paint disc = new Paint(Paint.ANTI_ALIAS_FLAG);
        disc.setColor(Color.rgb(16, 16, 18));
        canvas.drawCircle(cx, cy, r, disc);
        Paint groove = new Paint(Paint.ANTI_ALIAS_FLAG);
        groove.setStyle(Paint.Style.STROKE);
        groove.setStrokeWidth(1.6f);
        groove.setColor(Color.argb(24, 255, 255, 255));
        for (float g = r * 0.44f; g < r * 0.97f; g += r * 0.034f) canvas.drawCircle(cx, cy, g, groove);
        Paint sheen = new Paint(Paint.ANTI_ALIAS_FLAG);
        int light = Color.argb(46, 255, 255, 255);
        sheen.setShader(new android.graphics.SweepGradient(cx, cy,
                new int[]{Color.TRANSPARENT, light, Color.TRANSPARENT, Color.TRANSPARENT, light,
                        Color.TRANSPARENT, Color.TRANSPARENT},
                new float[]{0.02f, 0.1f, 0.2f, 0.52f, 0.6f, 0.7f, 1f}));
        canvas.drawCircle(cx, cy, r, sheen);
        float label = r * 0.38f;
        if (art != null) {
            Path clip = new Path();
            clip.addCircle(cx, cy, label, Path.Direction.CW);
            canvas.save();
            canvas.clipPath(clip);
            canvas.drawBitmap(art, centreCrop(art, 1f), new RectF(cx - label, cy - label, cx + label, cy + label),
                    new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG));
            canvas.restore();
        } else {
            Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
            fill.setColor(Color.rgb(200, 64, 60));
            canvas.drawCircle(cx, cy, label, fill);
        }
        Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
        rim.setStyle(Paint.Style.STROKE);
        rim.setStrokeWidth(4);
        rim.setColor(Color.argb(70, 0, 0, 0));
        canvas.drawCircle(cx, cy, label, rim);
        Paint hole = new Paint(Paint.ANTI_ALIAS_FLAG);
        hole.setColor(Color.rgb(12, 12, 14));
        canvas.drawCircle(cx, cy, Math.max(6f, r * 0.03f), hole);
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (alpha << 24);
    }

    private static android.graphics.Rect centreCrop(Bitmap bitmap, float aspect) {
        int w = bitmap.getWidth();
        int h = bitmap.getHeight();
        if (w / (float) h > aspect) {
            int cw = Math.round(h * aspect);
            return new android.graphics.Rect((w - cw) / 2, 0, (w + cw) / 2, h);
        }
        int ch = Math.round(w / aspect);
        return new android.graphics.Rect(0, (h - ch) / 2, w, (h + ch) / 2);
    }

    private static void drawBackdrop(Canvas canvas, Backdrop backdrop, Bitmap art, Bitmap artist,
                                     Bitmap lyricsBg, float dim) {
        RectF full = new RectF(0, 0, W, H);
        if (backdrop == Backdrop.COLOR && lyricsBg != null) {
            // The lyrics screen's own animated background, as it looked when the sheet opened;
            // it is already dimmed the way the user set it, so only a light vignette goes on top.
            canvas.drawBitmap(lyricsBg, null, full, new Paint(Paint.FILTER_BITMAP_FLAG));
            Paint vignette = new Paint();
            vignette.setShader(new RadialGradient(W / 2f, H / 2f, H * 0.75f,
                    Color.TRANSPARENT, Color.argb(90, 0, 0, 0), Shader.TileMode.CLAMP));
            canvas.drawRect(full, vignette);
            return;
        }
        if (backdrop == Backdrop.COLOR || art == null) {
            int[] gradient = extractGradient(art);
            Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
            bg.setShader(new LinearGradient(0, 0, W, H, gradient[0], gradient[1], Shader.TileMode.CLAMP));
            canvas.drawRect(full, bg);
        } else {
            // The lyrics screen's look: artwork dissolved into soft colour fields.
            Bitmap blurred = cachedBlur(art);
            Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
            ColorMatrix saturate = new ColorMatrix();
            saturate.setSaturation(1.5f);
            p.setColorFilter(new ColorMatrixColorFilter(saturate));
            canvas.drawBitmap(blurred, centreCrop(blurred, W / (float) H), full, p);
        }
        Paint darken = new Paint();
        darken.setColor(Color.argb(Math.round(255 * (1f - dim) * 0.9f + 40), 0, 0, 0));
        canvas.drawRect(full, darken);
        Paint vignette = new Paint();
        vignette.setShader(new RadialGradient(W / 2f, H / 2f, H * 0.75f,
                Color.TRANSPARENT, Color.argb(120, 0, 0, 0), Shader.TileMode.CLAMP));
        canvas.drawRect(full, vignette);
    }

    private static Bitmap blurSource;
    private static Bitmap blurResult;

    static synchronized Bitmap blurIfCached(Bitmap source) {
        return source == blurSource ? blurResult : null;
    }

    /** The backdrop blur of the last image asked for; the same artwork is blurred once. */
    static synchronized Bitmap cachedBlur(Bitmap source) {
        if (source != blurSource || blurResult == null) {
            blurResult = softBlur(source, 14);
            blurSource = source;
        }
        return blurResult;
    }

    /** Cheap, smooth blur: shrink to {@code tiny} px then scale back up twice (bilinear). */
    private static Bitmap softBlur(Bitmap source, int tiny) {
        int w = source.getWidth();
        int h = source.getHeight();
        float aspect = w / (float) h;
        int sw = aspect >= 1f ? tiny : Math.max(2, Math.round(tiny * aspect));
        int sh = aspect >= 1f ? Math.max(2, Math.round(tiny / aspect)) : tiny;
        Bitmap small = Bitmap.createScaledBitmap(source, sw, sh, true);
        Bitmap mid = Bitmap.createScaledBitmap(small, sw * 4, sh * 4, true);
        return Bitmap.createScaledBitmap(mid, Math.min(1080, sw * 16), Math.min(1350, sh * 16), true);
    }

    private static int[] extractGradient(Bitmap art) {
        if (art == null || art.getWidth() <= 0 || art.getHeight() <= 0) {
            return new int[]{Color.rgb(60, 60, 66), Color.rgb(14, 14, 16)};
        }
        Bitmap small = Bitmap.createScaledBitmap(art, 20, 20, true);
        long r = 0, g = 0, b = 0;
        int[] pixels = new int[400];
        small.getPixels(pixels, 0, 20, 0, 0, 20, 20);
        for (int pixel : pixels) {
            r += Color.red(pixel);
            g += Color.green(pixel);
            b += Color.blue(pixel);
        }
        float[] hsv = new float[3];
        Color.RGBToHSV((int) (r / 400), (int) (g / 400), (int) (b / 400), hsv);
        float[] top = hsv.clone();
        top[1] = Math.min(1f, top[1] * 1.3f + 0.1f);
        top[2] = Math.max(top[2], 0.5f);
        float[] bottom = hsv.clone();
        bottom[2] = Math.min(bottom[2] * 0.28f, 0.16f);
        return new int[]{Color.HSVToColor(top), Color.HSVToColor(bottom)};
    }

}
