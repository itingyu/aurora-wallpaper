package com.miya.aurora;

import android.graphics.Color;
import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.style.URLSpan;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 精简 Markdown → Spannable（弹框正文用，够用就好，不引第三方库）。
 * 支持：## 标题 / - 列表 / > 引用 / **粗体** / `代码` / [文字](链接)，以及 | a | b | 管道表格。
 * parse() 把正文切成「文本块 / 表格块」两类，表格由 NewsDialogActivity 画成带边框的真方格。
 */
final class Md {

    private static final Pattern INLINE = Pattern.compile(
            "\\*\\*(.+?)\\*\\*|\\[([^\\]]+)\\]\\(([^)\\s]+)\\)|`([^`]+)`");

    private static final int COL_TEXT = 0xFFE6EDF7;
    private static final int COL_LINK = 0xFF7EC8FF;
    private static final int COL_QUOTE = 0xFFA9B8CD;
    private static final int COL_CODE = 0xFFB8E0A8;

    private Md() {
    }

    /** 表格块：每格已经是渲染好的 Spannable（粗体、蓝色链接都在），行列对齐交给人来画。 */
    static final class Table {
        final java.util.ArrayList<CharSequence[]> rows = new java.util.ArrayList<CharSequence[]>();
        boolean header = false;
        int cols = 0;
    }

    /**
     * 正文 → 块序列：{@link CharSequence}（文本块）或 {@link Table}（表格块）。
     * 行首行尾都是 | 的连续行算一张表；`| --- |` 分隔行说明上一行是表头。
     */
    static java.util.List<Object> parse(String md) {
        final java.util.ArrayList<Object> out = new java.util.ArrayList<Object>();
        if (md == null) return out;
        final String[] lines = md.replace("\r", "").split("\n", -1);
        final StringBuilder prose = new StringBuilder();
        java.util.ArrayList<String[]> rows = null;
        for (int i = 0; i < lines.length; i++) {
            final String s = lines[i].trim();
            final boolean isRow = s.length() >= 2 && s.charAt(0) == '|' && s.charAt(s.length() - 1) == '|';
            if (isRow) {
                if (prose.length() > 0) {
                    flushProse(out, prose);
                }
                if (rows == null) rows = new java.util.ArrayList<String[]>();
                rows.add(cells(s));
            } else {
                if (rows != null) {
                    out.add(buildTable(rows));
                    rows = null;
                }
                if (!s.isEmpty()) prose.append(s).append('\n');
            }
        }
        if (prose.length() > 0) flushProse(out, prose);
        if (rows != null) out.add(buildTable(rows));
        return out;
    }

    private static void flushProse(java.util.ArrayList<Object> out, StringBuilder prose) {
        final CharSequence cs = render(prose.toString());
        prose.setLength(0);
        if (cs.length() > 0) out.add(cs);
    }

    /** 按未转义的 | 切格（\| 还原成字面竖线）。 */
    private static String[] cells(String line) {
        final String body = line.substring(1, line.length() - 1);
        final java.util.ArrayList<String> cs = new java.util.ArrayList<String>();
        final StringBuilder cur = new StringBuilder();
        for (int i = 0; i < body.length(); i++) {
            final char c = body.charAt(i);
            if (c == '\\' && i + 1 < body.length() && body.charAt(i + 1) == '|') {
                cur.append('|');
                i++;
            } else if (c == '|') {
                cs.add(cur.toString().trim());
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        cs.add(cur.toString().trim());
        return cs.toArray(new String[0]);
    }

    private static boolean isSepRow(String[] c) {
        if (c == null || c.length == 0) return false;
        for (String v : c) {
            final String t = v.trim();
            if (t.isEmpty()) continue;
            if (t.length() < 2) return false;
            for (int i = 0; i < t.length(); i++) {
                final char ch = t.charAt(i);
                if (ch != '-' && ch != ':' && ch != ' ') return false;
            }
        }
        return true;
    }

    private static Table buildTable(java.util.ArrayList<String[]> raw) {
        final Table t = new Table();
        int sepAt = -1;
        for (int i = 0; i < raw.size(); i++) {
            if (isSepRow(raw.get(i))) {
                sepAt = i;
                break;
            }
        }
        boolean hasHeader = sepAt == 1;
        t.header = hasHeader;
        int cols = 0;
        for (String[] r : raw) if (!isSepRow(r)) cols = Math.max(cols, r.length);
        t.cols = cols;
        for (int i = 0; i < raw.size(); i++) {
            if (i == sepAt) continue;
            final String[] r = raw.get(i);
            final CharSequence[] cells = new CharSequence[cols];
            boolean any = false;
            for (int j = 0; j < cols; j++) {
                final String v = j < r.length ? r[j] : "";
                cells[j] = inline(v, hasHeader && i == 0);
                if (!v.isEmpty()) any = true;
            }
            if (!any) continue;   // 空表头行（无表头时脚本塞的空行）直接丢
            t.rows.add(cells);
        }
        return t;
    }

    /** 行内 Markdown → Spannable（1 倍字号；boldAll 用于表头）。 */
    static CharSequence inline(String text, boolean boldAll) {
        final SpannableStringBuilder sb = new SpannableStringBuilder();
        if (text != null && !text.isEmpty()) appendInline(sb, text, 1f, boldAll, false);
        return sb;
    }

    static CharSequence render(String md) {
        final SpannableStringBuilder sb = new SpannableStringBuilder();
        if (md == null) return sb;
        final String[] lines = md.replace("\r", "").split("\n", -1);
        for (int k = 0; k < lines.length; k++) {
            String s = lines[k].trim();
            if (s.isEmpty()) continue;
            float scale = 1f;
            boolean bold = false;
            boolean quote = false;
            if (s.startsWith("### ")) {
                s = s.substring(4);
                scale = 1.10f;
                bold = true;
            } else if (s.startsWith("## ")) {
                s = s.substring(3);
                scale = 1.26f;
                bold = true;
            } else if (s.startsWith("# ")) {
                s = s.substring(2);
                scale = 1.34f;
                bold = true;
            } else if (s.startsWith("- ") || s.startsWith("* ")) {
                s = "· " + s.substring(2);
            } else if (s.startsWith("> ")) {
                s = s.substring(2);
                quote = true;
            } else if (s.startsWith("```")) {
                continue;
            }
            if (sb.length() > 0) sb.append("\n\n");
            appendInline(sb, s, scale, bold, quote);
        }
        // 收尾删掉多余的换行
        while (sb.length() > 0 && sb.charAt(sb.length() - 1) == '\n') {
            sb.delete(sb.length() - 1, sb.length());
        }
        return sb;
    }

    private static void appendInline(SpannableStringBuilder sb, String text, float scale,
                                     boolean boldAll, boolean quote) {
        int pos = 0;
        final Matcher m = INLINE.matcher(text);
        while (m.find()) {
            if (m.start() > pos) plain(sb, text.substring(pos, m.start()), scale, boldAll, quote, COL_TEXT);
            if (m.group(1) != null) {
                // 粗体块里还可能有 [链接](url) / `代码`，递归解析，否则会露出裸 markdown
                appendInline(sb, m.group(1), scale, true, quote);
            } else if (m.group(2) != null) {
                final String label = m.group(2);
                final String url = m.group(3);
                final int st = sb.length();
                plain(sb, label, scale, boldAll, quote, COL_LINK);
                if (url != null && (url.startsWith("http://") || url.startsWith("https://"))) {
                    sb.setSpan(new URLSpan(url), st, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            } else if (m.group(4) != null) {
                plain(sb, m.group(4), scale, false, quote, COL_CODE);
            }
            pos = m.end();
        }
        if (pos < text.length()) plain(sb, text.substring(pos), scale, boldAll, quote, COL_TEXT);
    }

    private static void plain(SpannableStringBuilder sb, String s, float scale, boolean bold,
                              boolean quote, int color) {
        if (s == null || s.isEmpty()) return;
        final int st = sb.length();
        sb.append(s);
        final int en = sb.length();
        if (bold) sb.setSpan(new StyleSpan(Typeface.BOLD), st, en, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        if (scale != 1f) sb.setSpan(new RelativeSizeSpan(scale), st, en, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.setSpan(new ForegroundColorSpan(quote ? COL_QUOTE : color), st, en, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }
}
