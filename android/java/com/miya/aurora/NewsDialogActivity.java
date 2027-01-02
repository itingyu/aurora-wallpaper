package com.miya.aurora;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.text.Spanned;
import android.text.style.URLSpan;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

/**
 * 资讯模式点「要闻」条目 → 弹框看内容。
 * 要闻自带摘要 / 正文；没有正文时弹框里异步抓原文页面摘要，
 * 都拿不到就提示点「打开原文」。卡片样式与自选股弹框一致（TransparentDialog 主题）。
 */
public class NewsDialogActivity extends Activity {

    private static final String UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36";

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics()));
    }

    /** 弹框出现后 450ms 内不响应「点空白关闭」：防触摸穿透（前一击的 ACTION_UP 落到刚出现的遮罩上把框关了）。 */
    private long shownAtMs = 0L;

    /** 当前有没有弹框在显示：底层（壁纸/预览）据此屏蔽条目点击，避免框外双击又开一个。 */
    private static volatile boolean sShowing = false;

    static boolean isShowing() {
        return sShowing;
    }

    /** 榜单框（BoardRankActivity）与新闻框共用同一「框在显示」标记：框外点击一律吞掉、翻页时钟暂停。 */
    static void markShowing(boolean on) {
        sShowing = on;
    }

    /** 防连点：0.7s 内只允许开一个框（双击/多按不叠一堆弹框）。 */
    private static long sLastOpenAt = 0L;

    static boolean canOpen() {
        final long now = android.os.SystemClock.uptimeMillis();
        if (sLastOpenAt != 0L && now - sLastOpenAt < 700L) return false;
        sLastOpenAt = now;
        return true;
    }

    private static String s(String v) {
        return v == null ? "" : v.trim();
    }

    /** 关框：立刻清掉「正在显示」标记，随后 finish，免得刚关那一下又吞掉底层点击。 */
    private void dismissNow() {
        sShowing = false;
        finish();
    }

    @Override
    protected void onDestroy() {
        sShowing = false;
        super.onDestroy();
    }

    @Override
    protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        recreate();
    }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        final String title = s(getIntent().getStringExtra("t"));
        final String url = s(getIntent().getStringExtra("u"));
        final long ts = getIntent().getLongExtra("ts", 0L);
        final String body = s(getIntent().getStringExtra("b"));
        final int accent = AuroraPalette.accent(0);

        Window w = getWindow();
        int screenW = getResources().getDisplayMetrics().widthPixels;
        // 紧凑窗口：88% 宽、高度贴内容（弹框不做全屏）。
        // 框外的手势会落到底下的预览/壁纸，用 isShowing() 在入口那层拦住，不再开新框。
        w.setLayout((int) (screenW * 0.88f), ViewGroup.LayoutParams.WRAP_CONTENT);
        w.setGravity(Gravity.CENTER);
        w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
        w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        w.setDimAmount(0.58f);
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            try {
                w.setBackgroundBlurRadius(dp(30));
            } catch (Throwable ignored) {
            }
        }

        shownAtMs = android.os.SystemClock.uptimeMillis();
        sShowing = true;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(8), dp(8), dp(8), dp(8));
        root.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (android.os.SystemClock.uptimeMillis() - shownAtMs < 450L) return;
                dismissNow();
            }
        });

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(18), dp(16), dp(18), dp(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xF00B1018);
        bg.setCornerRadius(dp(20));
        bg.setStroke(Math.max(1, dp(1f)), 0x3DFFFFFF);
        card.setBackground(bg);
        card.setClickable(true);

        TextView tvTitle = new TextView(this);
        tvTitle.setText(title);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f);
        tvTitle.setLineSpacing(dp(3), 1f);
        tvTitle.setTypeface(android.graphics.Typeface.create("sans-serif-medium",
                android.graphics.Typeface.NORMAL));
        tvTitle.setTextColor(0xFFF2F6FA);
        card.addView(tvTitle);

        TextView tvMeta = new TextView(this);
        StringBuilder meta = new StringBuilder();
        String tm = timeText(ts);
        if (!tm.isEmpty()) meta.append(tm);
        String src = sourceOf(url);
        if (!src.isEmpty()) {
            if (meta.length() > 0) meta.append(" · ");
            meta.append(src);
        }
        tvMeta.setText(meta.toString());
        tvMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        tvMeta.setTextColor(0xFF8496AA);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = dp(6);
        card.addView(tvMeta, mlp);

        bodyBox = new LinearLayout(this);
        bodyBox.setOrientation(LinearLayout.VERTICAL);
        final String bodyT = ArticleReader.tidyText(body);
        if (bodyT.isEmpty()) showBody("正在获取正文…");
        else showBody(Md.render(bodyT));
        ScrollView sc = new ScrollView(this);
        sc.setVerticalScrollBarEnabled(false);
        sc.addView(bodyBox);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        slp.topMargin = dp(12);
        card.addView(sc, slp);
        // 弹框高度上限：正文太长时内部滚动，不顶到屏幕外
        sc.getLayoutParams().height = 0;

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(14);
        card.addView(row, rlp);

        TextView openBtn = new TextView(this);
        openBtn.setText("打开原文");
        openBtn.setGravity(Gravity.CENTER);
        openBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        openBtn.setTypeface(android.graphics.Typeface.create("sans-serif-medium",
                android.graphics.Typeface.NORMAL));
        openBtn.setTextColor(0xFF04120D);
        GradientDrawable ob = new GradientDrawable();
        ob.setColor(accent);
        ob.setCornerRadius(dp(13));
        openBtn.setBackground(ob);
        openBtn.setPadding(0, dp(10), 0, dp(10));
        openBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (url.isEmpty()) return;
                try {
                    Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                } catch (Throwable ignored) {
                }
            }
        });
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1.35f);
        row.addView(openBtn, olp);

        TextView closeBtn = new TextView(this);
        closeBtn.setText("关闭");
        closeBtn.setGravity(Gravity.CENTER);
        closeBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        closeBtn.setTextColor(0xFFB9C6D6);
        GradientDrawable cb = new GradientDrawable();
        cb.setColor(0x1AFFFFFF);
        cb.setCornerRadius(dp(13));
        closeBtn.setBackground(cb);
        closeBtn.setPadding(0, dp(10), 0, dp(10));
        closeBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                dismissNow();
            }
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        clp.leftMargin = dp(10);
        row.addView(closeBtn, clp);

        final int maxH = (int) (getResources().getDisplayMetrics().heightPixels * 0.42f);
        // 先按内容自适应；超上限再收到 maxH 内滚动（原来固定 62% 高度，短正文下面一大片空白）
        sc.getLayoutParams().height = ViewGroup.LayoutParams.WRAP_CONTENT;
        sc.post(new Runnable() {
            public void run() {
                if (sc.getHeight() > maxH) {
                    sc.getLayoutParams().height = maxH;
                    sc.requestLayout();
                }
            }
        });

        root.addView(card, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (android.os.SystemClock.uptimeMillis() - shownAtMs < 450L) return;
                dismissNow();
            }
        });
        card.setOnClickListener(null);
        card.setClickable(true);
        setContentView(root);

        if (body.isEmpty() && !url.isEmpty()) {
            new Thread(new Runnable() {
                public void run() {
                    final String md = ArticleReader.loadMarkdown(url, body);
                    runOnUiThread(new Runnable() {
                        public void run() {
                            if (isFinishing()) return;
                            if (md.isEmpty()) showBody("该条暂无正文，点「打开原文」看详情。");
                            else showMarkdown(md);
                            final int maxH = (int) (getResources().getDisplayMetrics().heightPixels * 0.42f);
                            sc.post(new Runnable() {
                                public void run() {
                                    if (sc.getHeight() > maxH) {
                                        sc.getLayoutParams().height = maxH;
                                        sc.requestLayout();
                                    }
                                }
                            });
                        }
                    });
                }
            }, "news-dialog").start();
        }
    }

    // ------------------------------------------------------------- 正文渲染（文本块 + 方格表格）

    private LinearLayout bodyBox = null;

    private void showBody(CharSequence cs) {
        if (bodyBox == null) return;
        bodyBox.removeAllViews();
        bodyBox.addView(textBlock(cs));
    }

    private TextView textBlock(CharSequence cs) {
        TextView tv = new TextView(this);
        tv.setText(cs);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        tv.setLineSpacing(dp(4), 1f);
        tv.setTextColor(0xFFD6E0EC);
        return tv;
    }

    /** Markdown → 文本块 + 表格块；表格画成带边框的真方格，过宽时可横向滚动。 */
    private void showMarkdown(String md) {
        if (bodyBox == null) return;
        bodyBox.removeAllViews();
        final java.util.List<Object> blocks = Md.parse(md);
        boolean any = false;
        for (int i = 0; i < blocks.size(); i++) {
            final Object b = blocks.get(i);
            if (b instanceof Md.Table) {
                final Md.Table t = (Md.Table) b;
                final View v = tableView(t);
                final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.topMargin = dp(2);
                lp.bottomMargin = dp(10);
                bodyBox.addView(v, lp);
            } else {
                final TextView tv = textBlock((CharSequence) b);
                final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (i < blocks.size() - 1) lp.bottomMargin = dp(8);
                bodyBox.addView(tv, lp);
            }
            any = true;
        }
        if (!any) bodyBox.addView(textBlock("该条暂无正文，点「打开原文」看详情。"));
    }

    /** 管道表格 → LinearLayout 方格：列宽按列内最宽内容算（表头允许折两行），单元格 1px 描边。 */
    private View tableView(Md.Table t) {
        final int cols = Math.max(1, t.cols);
        final float cellSp = 11.2f;
        final int cellPx = (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, cellSp,
                getResources().getDisplayMetrics());
        final int padH = dp(5), padV = dp(4);
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTextSize(cellPx);
        // 表头也按整行量（不折行）：每列宽度 = 该列最宽的内容（含表头）+ 左右 padding，
        // 这样表头和数据永远同宽同高、上下对齐；整表宽过卡片就横向滚动看右边的列
        p.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        final int[] w = new int[cols];
        final CharSequence[] head = t.header && !t.rows.isEmpty() ? t.rows.get(0) : null;
        for (int c = 0; c < cols; c++) {
            float need = 0f;
            for (int r = 0; r < t.rows.size(); r++) {
                final CharSequence[] row = t.rows.get(r);
                final CharSequence cell = c < row.length ? row[c] : "";
                need = Math.max(need, p.measureText(cell == null ? "" : cell.toString()));
            }
            w[c] = Math.max(dp(26), (int) Math.ceil(need) + padH * 2);
        }

        final LinearLayout tbl = new LinearLayout(this);
        tbl.setOrientation(LinearLayout.VERTICAL);
        for (int r = 0; r < t.rows.size(); r++) {
            final boolean isHead = head != null && r == 0;
            final LinearLayout rowView = new LinearLayout(this);
            rowView.setOrientation(LinearLayout.HORIZONTAL);
            final CharSequence[] row = t.rows.get(r);
            for (int c = 0; c < cols; c++) {
                final CharSequence cell = c < row.length && row[c] != null ? row[c] : "";
                final TextView tv = new TextView(this);
                tv.setText(cell);
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, cellSp);
                tv.setSingleLine(true);
                if (isHead) {
                    tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                    tv.setTextColor(0xFFF2F6FA);
                } else {
                    tv.setTextColor(0xFFD6E0EC);
                }
                tv.setPadding(padH, padV, padH, padV);
                tv.setGravity(Gravity.CENTER_VERTICAL);
                final GradientDrawable g = new GradientDrawable();
                g.setColor(isHead ? 0x14FFFFFF : 0x00000000);
                g.setStroke(Math.max(1, dp(0.7f)), 0x47FFFFFF);
                tv.setBackground(g);
                tv.setLayoutParams(new LinearLayout.LayoutParams(w[c],
                        ViewGroup.LayoutParams.WRAP_CONTENT));
                final String link = firstLink(cell);
                if (link != null) {
                    tv.setOnClickListener(new View.OnClickListener() {
                        public void onClick(View v) {
                            openLink(link);
                        }
                    });
                }
                rowView.addView(tv);
            }
            tbl.addView(rowView);
        }

        // 表格比卡片宽时横向滚动：滚动条常显（不滚动时系统不画），一眼能看出右边还有列
        final HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(true);
        hs.setScrollbarFadingEnabled(false);
        // 右边还有列时给个渐隐边，抬头就能看出来能横滑（滚动条在表底，长表要滚到底才见得到）
        hs.setHorizontalFadingEdgeEnabled(true);
        hs.setFadingEdgeLength(dp(22));
        hs.addView(tbl);
        return hs;
    }

    private static String firstLink(CharSequence cs) {
        if (!(cs instanceof Spanned)) return null;
        final URLSpan[] us = ((Spanned) cs).getSpans(0, cs.length(), URLSpan.class);
        return us != null && us.length > 0 ? us[0].getURL() : null;
    }

    private void openLink(String url) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable ignored) {
        }
    }

    private static String timeText(long ts) {
        if (ts <= 0) return "";
        long now = System.currentTimeMillis() / 1000L;
        long day = now / 86400L;
        long d = ts / 86400L;
        // 东八区
        long nowCst = now + 8 * 3600L, tsCst = ts + 8 * 3600L;
        day = nowCst / 86400L;
        d = tsCst / 86400L;
        java.util.Calendar c = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("GMT+08:00"));
        c.setTimeInMillis(ts * 1000L);
        String hm = String.format(Locale.US, "%02d:%02d", c.get(java.util.Calendar.HOUR_OF_DAY),
                c.get(java.util.Calendar.MINUTE));
        if (day == d) return hm;
        String md = String.format(Locale.US, "%02d-%02d", c.get(java.util.Calendar.MONTH) + 1,
                c.get(java.util.Calendar.DAY_OF_MONTH));
        return md + " " + hm;
    }

    private static String sourceOf(String url) {
        if (url == null || url.isEmpty()) return "";
        try {
            String h = Uri.parse(url).getHost();
            if (h == null) return "";
            if (h.endsWith("wallstreetcn.com")) return "华尔街见闻";
            if (h.endsWith("toutiao.com")) return "今日头条";
            if (h.startsWith("www.")) h = h.substring(4);
            return h;
        } catch (Throwable ignored) {
            return "";
        }
    }

    /** 抓页面摘要：og:description / description / 第一段 <p>；失败返回空串。 */
    private static String fetchSummary(String url) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(6000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", UA);
            conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
            if (conn.getResponseCode() < 200 || conn.getResponseCode() >= 400) return "";
            InputStream in = conn.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n, total = 0;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
                total += n;
                if (total > 400_000) break;
            }
            String html = new String(bo.toByteArray(), "UTF-8");
            String d = meta(html, "og:description");
            if (d.isEmpty()) d = meta(html, "description");
            if (d.isEmpty()) d = meta(html, "twitter:description");
            if (d.isEmpty()) d = firstParagraph(html);
            d = clean(d);
            if (d.length() > 600) d = d.substring(0, 600) + "…";
            return d;
        } catch (Throwable ignored) {
            return "";
        } finally {
            try {
                if (conn != null) conn.disconnect();
            } catch (Throwable ignored) {
            }
        }
    }

    private static String meta(String html, String name) {
        try {
            String lower = html.toLowerCase(Locale.US);
            String key = "name=\"" + name.toLowerCase(Locale.US) + "\"";
            int k = lower.indexOf(key);
            if (k < 0) {
                key = "property=\"" + name.toLowerCase(Locale.US) + "\"";
                k = lower.indexOf(key);
            }
            if (k < 0) return "";
            int c = html.indexOf("content=\"", k);
            if (c < 0) return "";
            int e = html.indexOf('"', c + 9);
            if (e < 0) return "";
            return html.substring(c + 9, e);
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String firstParagraph(String html) {
        try {
            int p = html.indexOf("<p");
            if (p < 0) return "";
            int s = html.indexOf('>', p);
            int e = html.indexOf("</p>", s);
            if (s < 0 || e < 0) return "";
            return html.substring(s + 1, Math.min(e, s + 2000));
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String clean(String s) {
        if (s == null) return "";
        String t = s.replaceAll("(?s)<script.*?</script>", " ")
                .replaceAll("(?s)<style.*?</style>", " ")
                .replaceAll("<[^>]+>", " ")
                .replace("&nbsp;", " ").replace("&quot;", "\"").replace("&#39;", "'")
                .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                .replaceAll("\\s+", " ");
        return t.trim();
    }
}
