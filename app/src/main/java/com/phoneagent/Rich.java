package com.phoneagent;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.method.LinkMovementMethod;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.noties.markwon.Markwon;
import io.noties.markwon.core.CorePlugin;
import io.noties.markwon.ext.latex.JLatexMathPlugin;
import io.noties.markwon.ext.strikethrough.StrikethroughPlugin;
import io.noties.markwon.ext.tables.TablePlugin;
import io.noties.markwon.inlineparser.MarkwonInlineParserPlugin;

/**
 * Markdown + LaTeX for model answers, rendered natively (Markwon + JLaTeXMath).
 *
 * Different models write math differently, so everything is normalised to one syntax before rendering:
 *   $…$, \(…\)                       → inline math
 *   $$…$$, \[…\], ```latex fences,
 *   \begin{equation|align|gather|…}  → display math
 * Code spans and code blocks are never touched, currency like "$5 and $10" stays text, double-escaped
 * output (\\( … \\)) and literal "\n" are repaired, and a formula that fails to parse is shown as its source
 * instead of disappearing — nothing is ever silently dropped.
 */
public final class Rich {
    private static Markwon markwon;
    private static float sizeFor = -1;
    private static int colorFor = 0;
    static volatile Throwable lastError;   // for tests/diagnostics
    private Rich() { }

    static synchronized Markwon get(Context c, float textSizePx, int color) {
        if (markwon != null && sizeFor == textSizePx && colorFor == color) return markwon;
        Context app = c.getApplicationContext();
        ru.noties.jlatexmath.JLatexMathAndroid.init(app);     // loads TeX fonts; must run before any formula
        markwon = Markwon.builder(app)
                .usePlugin(CorePlugin.create())
                .usePlugin(MarkwonInlineParserPlugin.create())
                .usePlugin(StrikethroughPlugin.create())
                .usePlugin(TablePlugin.create(app))
                .usePlugin(JLatexMathPlugin.create(textSizePx, textSizePx * 1.15f, b -> {
                    b.inlinesEnabled(true);
                    b.blocksEnabled(true);
                    b.theme().textColor(color);
                    b.theme().blockFitCanvas(true);
                    b.theme().blockHorizontalAlignment(ru.noties.jlatexmath.JLatexMathDrawable.ALIGN_CENTER);
                    b.theme().blockPadding(io.noties.markwon.ext.latex.JLatexMathTheme.Padding.symmetric((int) (textSizePx * 0.4f), 0));
                    b.errorHandler((latex, error) -> {
                        lastError = error;
                        return new SourceDrawable(latex, textSizePx * 0.9f, color);
                    });
                }))
                .build();
        sizeFor = textSizePx;
        colorFor = color;
        return markwon;
    }

    /** Render a model answer into the TextView (keeps it selectable; links tappable). */
    public static void set(TextView t, String text) {
        if (text == null) text = "";
        try {
            Markwon m = get(t.getContext(), t.getTextSize(), t.getCurrentTextColor());
            m.setMarkdown(t, normalize(text));
            t.setMovementMethod(LinkMovementMethod.getInstance());
        } catch (Throwable e) {
            t.setText(text);                       // never lose the answer because of formatting
        }
    }

    /** Answer as plain words, for reading aloud: markdown marks and TeX commands removed. */
    public static String plain(String md) {
        if (md == null) return "";
        String s = normalize(md);
        s = s.replaceAll("(?s)```.*?```", " ").replaceAll("\\$\\$", " ");
        s = s.replaceAll("\\\\(frac|dfrac)\\{([^}]*)\\}\\{([^}]*)\\}", "$2 over $3");
        s = s.replaceAll("\\\\[a-zA-Z]+", " ").replaceAll("[{}^_*#>`|]", " ").replaceAll("\\[(.*?)\\]\\(.*?\\)", "$1");
        return s.replaceAll("[ \t]+", " ").trim();
    }

    // ================================================================== answer view with code boxes

    /**
     * A whole model answer as a column: prose/math pieces rendered with {@link #set}, and every fenced code block
     * as a code box (language label, Copy button, monospace body that scrolls sideways, light highlighting).
     * Unclosed fences (a model that stopped mid-block) still become a code box.
     */
    public static LinearLayout view(Context c, String text, float sp, int color) {
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        fill(col, text, sp, color);
        return col;
    }

    public static void fill(LinearLayout col, String text, float sp, int color) {
        col.removeAllViews();
        Context c = col.getContext();
        List<Seg> segs;
        try { segs = segments(repair(text == null ? "" : text)); }
        catch (Throwable e) { segs = new ArrayList<>(); segs.add(new Seg(false, "", text == null ? "" : text)); }
        boolean first = true;
        for (Seg g : segs) {
            if (!g.code && g.body.trim().isEmpty()) continue;
            View v;
            if (g.code) v = codeBox(c, g.lang, g.body);
            else {
                TextView t = new TextView(c);
                t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
                t.setTextColor(color);
                t.setTypeface(Ui.font(c, Ui.W400));
                t.setLineSpacing(0, 1.12f);
                set(t, g.body.replaceAll("^\\n+|\\n+$", ""));
                t.setTextIsSelectable(true);
                v = t;
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            if (!first) lp.topMargin = dp(c, 10);
            col.addView(v, lp);
            first = false;
        }
    }

    static final class Seg {
        final boolean code; final String lang, body;
        Seg(boolean code, String lang, String body) { this.code = code; this.lang = lang; this.body = body; }
    }

    private static final Pattern OPEN = Pattern.compile("^ {0,3}(`{3,}|~{3,})\\s*([\\w+#.\\-]*)[^`]*$");

    /** Splits fenced code blocks from the rest; math fences stay in the text so normalize() turns them into math. */
    static List<Seg> segments(String s) {
        List<Seg> out = new ArrayList<>();
        StringBuilder text = new StringBuilder(), code = null;
        String fence = null, lang = "";
        for (String line : s.split("\n", -1)) {
            if (code == null) {
                Matcher m = OPEN.matcher(line);
                if (m.matches()) {
                    String l = m.group(2).toLowerCase(java.util.Locale.ROOT);
                    if (isMathLang(l)) { text.append(line).append('\n'); fence = "math:" + m.group(1); continue; }
                    if (fence != null && fence.startsWith("math:")) { text.append(line).append('\n'); fence = null; continue; }
                    if (text.length() > 0) out.add(new Seg(false, "", text.toString()));
                    text.setLength(0);
                    code = new StringBuilder(); fence = m.group(1); lang = m.group(2);
                    continue;
                }
                text.append(line).append('\n');
            } else {
                String t = line.trim();
                final char fc = fence.charAt(0);
                if (t.length() >= fence.length() && t.chars().allMatch(ch -> ch == fc)) {
                    out.add(new Seg(true, lang, stripLast(code)));
                    code = null; fence = null;
                    continue;
                }
                code.append(line).append('\n');
            }
        }
        if (code != null) out.add(new Seg(true, lang, stripLast(code)));
        else if (text.length() > 0) out.add(new Seg(false, "", stripLast(text)));
        return out;
    }

    private static String stripLast(StringBuilder b) {
        String s = b.toString();
        return s.endsWith("\n") ? s.substring(0, s.length() - 1) : s;
    }

    private static boolean isMathLang(String l) { return l.equals("latex") || l.equals("math") || l.equals("tex") || l.equals("katex"); }

    /** Same over-escape repairs normalize() does, applied before splitting so fences are found. */
    private static String repair(String s) {
        if (!s.contains("\n") && s.contains("\\n")) s = s.replace("\\n", "\n");
        return s.replace("\r\n", "\n");
    }

    /** All the code blocks in an answer (for tests and "copy all code"). */
    static List<String> codeBlocks(String text) {
        List<String> out = new ArrayList<>();
        for (Seg g : segments(repair(text == null ? "" : text))) if (g.code) out.add(g.body);
        return out;
    }

    static View codeBox(Context c, String lang, String code) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFFF5F7F6);
        bg.setCornerRadius(dp(c, 14));
        bg.setStroke(Math.max(1, dp(c, 1)), 0xFFE3E8E5);
        box.setBackground(bg);
        box.setClipToOutline(true);

        LinearLayout head = new LinearLayout(c);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(c, 14), dp(c, 4), dp(c, 6), dp(c, 4));
        GradientDrawable hb = new GradientDrawable();
        hb.setColor(0xFFECF0EE);
        float r = dp(c, 14);
        hb.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        head.setBackground(hb);
        TextView label = new TextView(c);
        label.setText(lang == null || lang.isEmpty() ? "code" : lang.toLowerCase(java.util.Locale.ROOT));
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        label.setTextColor(Ui.MUTED);
        label.setTypeface(Ui.font(c, Ui.W600));
        head.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
        head.addView(copyChip(c, () -> code, "Copy"));
        box.addView(head, new LinearLayout.LayoutParams(-1, -2));

        HorizontalScrollView hs = new HorizontalScrollView(c);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setFillViewport(true);
        TextView body = new TextView(c);
        body.setTypeface(Typeface.MONOSPACE);
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        body.setTextColor(0xFF1F2328);
        body.setLineSpacing(0, 1.15f);
        body.setHorizontallyScrolling(true);
        body.setText(highlight(code, lang));
        body.setTextIsSelectable(true);
        body.setPadding(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 13));
        hs.addView(body, new HorizontalScrollView.LayoutParams(-2, -2));
        box.addView(hs, new LinearLayout.LayoutParams(-1, -2));
        return box;
    }

    public interface Text { String get(); }

    /** Small "copy" pill: icon (+ optional label); flips to a check + "Copied" for a moment. */
    public static View copyChip(Context c, Text what, String label) {
        LinearLayout b = new LinearLayout(c);
        b.setGravity(Gravity.CENTER_VERTICAL);
        b.setPadding(dp(c, label == null ? 7 : 10), dp(c, 6), dp(c, label == null ? 7 : 10), dp(c, 6));
        b.setBackgroundResource(R.drawable.bg_ripple_round);
        b.setContentDescription(label == null ? "Copy" : label);
        ImageView ic = new ImageView(c);
        ic.setImageResource(R.drawable.ic_copy);
        ic.setColorFilter(Ui.MUTED);
        b.addView(ic, new LinearLayout.LayoutParams(dp(c, 15), dp(c, 15)));
        TextView t = null;
        if (label != null) {
            t = new TextView(c);
            t.setText(label);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            t.setTextColor(Ui.MUTED);
            t.setTypeface(Ui.font(c, Ui.W600));
            t.setPadding(dp(c, 6), 0, 0, 0);
            b.addView(t);
        }
        final TextView tl = t;
        Handler h = new Handler(Looper.getMainLooper());
        b.setOnClickListener(v -> {
            try {
                ((ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Orca", what.get()));
            } catch (Exception ignored) { }
            v.performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM);
            ic.setImageResource(R.drawable.ic_check);
            ic.setColorFilter(Ui.SUCCESS);
            if (tl != null) { tl.setText("Copied"); tl.setTextColor(Ui.SUCCESS); }
            h.removeCallbacksAndMessages(null);
            h.postDelayed(() -> {
                ic.setImageResource(R.drawable.ic_copy);
                ic.setColorFilter(Ui.MUTED);
                if (tl != null) { tl.setText(label); tl.setTextColor(Ui.MUTED); }
            }, 1600);
        });
        return b;
    }

    // ------------------------------------------------------------------ tiny highlighter

    private static final Set<String> KEYWORDS = new HashSet<>(java.util.Arrays.asList((
            "abstract and as assert async await break case catch class const continue def default del do elif else enum export "
          + "extends false final finally fn for from func function go if implements import in instanceof interface is lambda let "
          + "match mod mut new nil none not null or package pass private protected pub public raise return self static struct "
          + "super switch this throw throws true try type typeof use val var void when where while with yield None True False "
          + "int long float double boolean bool char byte short string String echo fi then done esac select insert update delete "
          + "into values create table drop alter join left right inner outer on group by order limit having distinct").split(" ")));

    private static final Pattern TOKENS = Pattern.compile(
            "(?<cm>/\\*[\\s\\S]*?\\*/|//[^\\n]*|#(?![!{\\[])[^\\n]*|--[^\\n]*)"
          + "|(?<st>\"(?:\\\\.|[^\"\\\\\\n])*\"|'(?:\\\\.|[^'\\\\\\n])*'|`(?:\\\\.|[^`\\\\])*`)"
          + "|(?<nm>\\b\\d+(?:\\.\\d+)?\\b)"
          + "|(?<id>\\b[A-Za-z_][A-Za-z0-9_]*\\b)");

    static CharSequence highlight(String code, String lang) {
        SpannableStringBuilder sb = new SpannableStringBuilder(code);
        if (code.length() > 20000) return sb;
        String l = lang == null ? "" : lang.toLowerCase(java.util.Locale.ROOT);
        boolean hashComments = l.isEmpty() || l.matches("py|python|sh|bash|zsh|shell|ruby|rb|yaml|yml|toml|r|perl|ps1|powershell|dockerfile|make|makefile|conf|ini");
        boolean dashComments = l.matches("sql|lua|haskell|hs");
        boolean prose = l.matches("text|txt|plain|plaintext|output|console|log|md|markdown|csv");
        if (prose) return sb;
        Matcher m = TOKENS.matcher(code);
        while (m.find()) {
            int s = m.start(), e = m.end();
            if (m.group("cm") != null) {
                String g = m.group("cm");
                if (g.startsWith("#") && !hashComments) continue;
                if (g.startsWith("--") && !dashComments) continue;
                sb.setSpan(new ForegroundColorSpan(0xFF8A8F98), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new StyleSpan(Typeface.ITALIC), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (m.group("st") != null) {
                sb.setSpan(new ForegroundColorSpan(0xFFB4530F), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (m.group("nm") != null) {
                sb.setSpan(new ForegroundColorSpan(0xFF2459C9), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (KEYWORDS.contains(m.group("id"))) {
                sb.setSpan(new ForegroundColorSpan(0xFF1E7A45), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new StyleSpan(Typeface.BOLD), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (e < code.length() && code.charAt(e) == '(') {
                sb.setSpan(new ForegroundColorSpan(0xFF6D3FC0), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        return sb;
    }

    private static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    // ================================================================== normalisation

    private static final Pattern FENCE = Pattern.compile("(?s)```([a-zA-Z0-9_+-]*)[ \\t]*\\n(.*?)```");
    private static final Pattern INLINE_CODE = Pattern.compile("`[^`\\n]+`");
    private static final Pattern ENV = Pattern.compile("(?s)\\\\begin\\{(equation|align|gather|multline|eqnarray|displaymath|math)(\\*?)\\}(.*?)\\\\end\\{\\1\\2\\}");
    private static final Pattern BARE_ENV = Pattern.compile("(?s)(?<!\\$)\\\\begin\\{(pmatrix|bmatrix|vmatrix|Bmatrix|matrix|cases|array|aligned|gathered|split)\\}(.*?)\\\\end\\{\\1\\}");
    private static final Pattern DISPLAY_BRACKET = Pattern.compile("(?s)\\\\\\[(.+?)\\\\\\]");
    private static final Pattern INLINE_PAREN = Pattern.compile("(?s)\\\\\\((.+?)\\\\\\)");
    private static final Pattern DOUBLE_DOLLAR = Pattern.compile("(?s)\\$\\$(.+?)\\$\\$");
    private static final Pattern SINGLE_DOLLAR = Pattern.compile("(?<![\\\\$\\w])\\$(?!\\s)([^$\\n]{1,400}?)(?<!\\s)(?<!\\\\)\\$(?![\\w$])");

    public static String normalize(String s) {
        if (s == null) return "";
        // repairs for over-escaped output
        if (!s.contains("\n") && s.contains("\\n")) s = s.replace("\\n", "\n");
        if (s.matches("(?s).*\\\\\\\\[\\[(].*") && !s.matches("(?s).*(?<!\\\\)\\\\[\\[(].*"))
            s = s.replace("\\\\(", "\\(").replace("\\\\)", "\\)").replace("\\\\[", "\\[").replace("\\\\]", "\\]");

        StringBuilder out = new StringBuilder();
        // 1) split off fenced code blocks; latex/math/tex fences become display math
        Matcher f = FENCE.matcher(s);
        int last = 0;
        while (f.find()) {
            out.append(text(s.substring(last, f.start())));
            String lang = f.group(1).toLowerCase(java.util.Locale.ROOT);
            if (lang.equals("latex") || lang.equals("math") || lang.equals("tex") || lang.equals("katex")) out.append(block(f.group(2)));
            else out.append(f.group());
            last = f.end();
        }
        out.append(text(s.substring(last)));
        return out.toString();
    }

    /** Non-code text: protect inline code, then convert every math syntax. */
    private static String text(String s) {
        if (s.isEmpty()) return s;
        java.util.List<String> codes = new java.util.ArrayList<>();
        Matcher c = INLINE_CODE.matcher(s);
        StringBuffer sb = new StringBuffer();
        while (c.find()) { codes.add(c.group()); c.appendReplacement(sb, Matcher.quoteReplacement("\u0000C" + (codes.size() - 1) + "\u0000")); }
        c.appendTail(sb);
        s = sb.toString();

        java.util.List<String> maths = new java.util.ArrayList<>();   // finished math, protected from later passes
        s = replace(s, ENV, (m, src) -> keep(maths, block(envBody(m.group(1), m.group(3)))));
        s = replace(s, DISPLAY_BRACKET, (m, src) -> keep(maths, block(m.group(1))));
        s = replace(s, DOUBLE_DOLLAR, (m, src) -> keep(maths, isOwnLine(m, src) ? block(m.group(1)) : inline(m.group(1))));
        s = replace(s, BARE_ENV, (m, src) -> keep(maths, block(m.group())));
        s = replace(s, INLINE_PAREN, (m, src) -> keep(maths, inline(m.group(1))));
        s = replace(s, SINGLE_DOLLAR, (m, src) -> looksLikeMath(m.group(1)) ? keep(maths, inline(m.group(1))) : m.group());

        s = s.replace("$", "\\$");            // any $ left is text (prices); escaped so it can't start math
        for (int i = maths.size() - 1; i >= 0; i--) s = s.replace("\u0000M" + i + "\u0000", maths.get(i));
        for (int i = codes.size() - 1; i >= 0; i--) s = s.replace("\u0000C" + i + "\u0000", codes.get(i));
        return s;
    }

    private interface Rep { String r(Matcher m, String src); }

    private static String replace(String s, Pattern p, Rep r) {
        Matcher m = p.matcher(s);
        StringBuffer sb = new StringBuffer();
        while (m.find()) m.appendReplacement(sb, Matcher.quoteReplacement(r.r(m, s)));
        m.appendTail(sb);
        return sb.toString();
    }

    private static String keep(java.util.List<String> maths, String rendered) {
        maths.add(rendered);
        return "\u0000M" + (maths.size() - 1) + "\u0000";
    }

    /** $$…$$ standing on its own line(s) is display math; inside a sentence it's inline. */
    private static boolean isOwnLine(Matcher m, String src) {
        if (m.group(0).contains("\n")) return true;
        int st = m.start(), en = m.end();
        int ls = src.lastIndexOf('\n', st - 1) + 1;
        int le = src.indexOf('\n', en);
        return src.substring(ls, st).trim().isEmpty() && src.substring(en, le < 0 ? src.length() : le).trim().isEmpty();
    }

    /** align/eqnarray → aligned (works inside a display block), equation/gather → body. */
    private static String envBody(String env, String body) {
        switch (env) {
            case "align": case "eqnarray": return "\\begin{aligned}" + body.replace("&=&", "&=") + "\\end{aligned}";
            case "gather": return "\\begin{gathered}" + body + "\\end{gathered}";
            case "multline": return body.replace("\\\\", " ");
            default: return body;
        }
    }

    private static String clean(String tex) {
        tex = tex.trim();
        tex = tex.replace("\\label{", "\\text{").replaceAll("\\\\tag\\{[^}]*\\}", "").replace("\\nonumber", "").replace("\\notag", "");
        tex = tex.replace("\\displaystyle", "\\displaystyle ");
        return tex;
    }

    private static String inline(String tex) {
        tex = clean(tex).replace('\n', ' ');
        return tex.isEmpty() ? "" : "$$" + tex + "$$";
    }

    private static String block(String tex) {
        tex = clean(tex);
        return tex.isEmpty() ? "" : "\n\n$$\n" + tex + "\n$$\n\n";
    }

    /** "$x^2$" is math; "$5 and $10" or "$20" isn't. */
    private static boolean looksLikeMath(String in) {
        String t = in.trim();
        if (t.matches("[\\d.,\\s]+[kKmMbB]?")) return false;              // a price
        if (t.matches("\\d[\\d.,]*\\s+\\w.*")) return false;              // "$5 and…"
        if (t.matches("[a-zA-Z]")) return true;                             // single variable
        return t.matches(".*[\\\\^_{}=<>+\\-*/()|].*") || t.matches("[a-zA-Z0-9]{1,3}");
    }

    /** When a formula can't be parsed, show its source in monospace instead of dropping it. */
    static final class SourceDrawable extends Drawable {
        private final String text;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        SourceDrawable(String latex, float size, int color) {
            text = latex.length() > 120 ? latex.substring(0, 119) + "…" : latex;
            p.setTextSize(size);
            p.setColor(color);
            p.setTypeface(Typeface.MONOSPACE);
            Rect r = new Rect();
            p.getTextBounds(text, 0, text.length(), r);
            setBounds(0, 0, (int) p.measureText(text) + 8, (int) (size * 1.4f));
        }
        @Override public void draw(Canvas c) { c.drawText(text, getBounds().left + 4, getBounds().bottom - p.descent() - 2, p); }
        @Override public int getIntrinsicWidth() { return getBounds().width(); }
        @Override public int getIntrinsicHeight() { return getBounds().height(); }
        @Override public void setAlpha(int a) { }
        @Override public void setColorFilter(ColorFilter cf) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
