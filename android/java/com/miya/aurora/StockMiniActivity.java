package com.miya.aurora;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;

/**
 * 双击个股页卡片的迷你图弹出的放大框：流通 / 总市值 / 市盈 / 市净 / 内盘 / 外盘 / 量 / 额 + 放大的迷你图。
 * 数据全在打开时由壁纸（或预览）塞进 intent：位图路径 + 8 组「标签/数值」，不联网。
 */
public class StockMiniActivity extends Activity {

    /** 正在显示的那只股票的代码（null = 弹框没开）。 */
    private static volatile String openCode = null;
    /** 壁纸抓到新行情就 publish 一次：+1 的序号让弹框知道该刷新画面了。 */
    private static volatile long liveSeq = 0L;
    private static volatile Bitmap liveBmp = null;
    private static volatile String[] liveStats = null;

    private long shownAtMs = 0L;
    private ImageView ivMini = null;
    private TextView[] vVal = null;
    private TextView[] vLab = null;
    private long seenSeq = 0L;
    private final android.os.Handler liveH = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable livePoll = new Runnable() {
        public void run() {
            if (liveSeq != seenSeq) applyLive();
            liveH.postDelayed(this, 700L);
        }
    };

    /** 弹框正开着的那只票的代码；没开返回 null。 */
    static String showingCode() {
        return openCode;
    }

    /** 壁纸/预览抓到新数据时调用：把最新一份放大图 + 指标推给正开着的弹框。 */
    static void publish(String code, Bitmap bmp, String[] stats) {
        if (code == null || !code.equals(openCode)) return;
        if (bmp != null) liveBmp = bmp;
        if (stats != null && stats.length >= 2) liveStats = stats;
        liveSeq++;
    }

    /** 把最新推送的数据画到界面上（主线程）。 */
    private void applyLive() {
        seenSeq = liveSeq;
        final Bitmap b = liveBmp;
        if (b != null && ivMini != null) ivMini.setImageBitmap(b);
        final String[] st = liveStats;
        if (st != null && vVal != null && vLab != null) {
            final int n = Math.min(vVal.length, st.length / 2);
            for (int k = 0; k < n; k++) {
                vLab[k].setText(st[k * 2]);
                vVal[k].setText(st[k * 2 + 1]);
                vVal[k].setTextColor(statusColor(st, k));
            }
        }
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics()));
    }

    private void dismissNow() {
        openCode = null;
        liveH.removeCallbacks(livePoll);
        NewsDialogActivity.markShowing(false);
        finish();
    }

    @Override
    protected void onDestroy() {
        openCode = null;
        liveH.removeCallbacks(livePoll);
        NewsDialogActivity.markShowing(false);
        super.onDestroy();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        recreate();
    }

    /** 把放大后的迷你图位图写进缓存目录，返回路径（Intent 传路径比传位图轻）。 */
    static String saveMini(Context ctx, Bitmap bmp) {
        if (bmp == null) return "";
        try {
            File f = new File(ctx.getCacheDir(), "stock_mini.png");
            FileOutputStream fo = new FileOutputStream(f);
            bmp.compress(Bitmap.CompressFormat.PNG, 100, fo);
            fo.close();
            return f.getAbsolutePath();
        } catch (Throwable t) {
            return "";
        }
    }

    /** 弹框要显示的 16 组「标签 / 数值」：卡片上那 7 项（昨 开 高 低 均 振幅 量比）也复制一份过来，
     *  加上 流通 总市值 市盈 市净 内盘 外盘 量 额 换手。 */
    static String[] statsOf(StockApi.Quote q) {
        if (q == null) return new String[0];
        return new String[]{
                "流通", q.floatCap > 0 ? StockApi.fmtCap(q.floatCap) : "--",
                "总市值", q.totalCap > 0 ? StockApi.fmtCap(q.totalCap) : "--",
                "市盈", q.pe > 0 ? Txt.F2.f(q.pe) : "--",
                "市净", q.pb > 0 ? Txt.F2.f(q.pb) : "--",
                "内盘", q.inner > 0 ? Txt.lots(q.inner) : "--",
                "外盘", q.outer > 0 ? Txt.lots(q.outer) : "--",
                "量", q.volume > 0 ? StockApi.fmtHands(q.volume) : "--",
                "额", q.amount > 0 ? StockApi.fmtWanAmount(q.amount) : "--",
                "换手", q.turnover > 0 ? Txt.F1.f(q.turnover) + "%" : "--",
                "昨", q.prevClose > 0 ? Txt.F2.f(q.prevClose) : "--",
                "开", q.open > 0 ? Txt.F2.f(q.open) : "--",
                "高", q.high > 0 ? Txt.F2.f(q.high) : "--",
                "低", q.low > 0 ? Txt.F2.f(q.low) : "--",
                "均", q.avgPrice > 0 ? Txt.F2.f(q.avgPrice) : "--",
                "振幅", Txt.F1.f(q.amplitude) + "%",
                "量比", q.volRatio > 0 ? Txt.F2.f(q.volRatio) : "--",
                "涨停", q.limitUp > 0 ? Txt.F2.f(q.limitUp) : "--",
                "跌停", q.limitDown > 0 ? Txt.F2.f(q.limitDown) : "--",
                "委差", weiChaText(q),
                "委比", weiBiText(q)};
    }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        final Intent in = getIntent();
        final String title = in.getStringExtra("t");
        final String path = in.getStringExtra("p");
        final String[] st = in.getStringArrayExtra("s");
        openCode = in.getStringExtra("c");
        seenSeq = liveSeq;

        Window w = getWindow();
        final int screenW = getResources().getDisplayMetrics().widthPixels;
        w.setLayout((int) (screenW * 0.88f), ViewGroup.LayoutParams.WRAP_CONTENT);
        w.setGravity(Gravity.CENTER);
        w.setBackgroundDrawable(new ColorDrawable(0x00000000));
        w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        w.setDimAmount(0.58f);
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                w.setBackgroundBlurRadius(dp(30));
            } catch (Throwable ignored) {
            }
        }

        shownAtMs = SystemClock.uptimeMillis();
        NewsDialogActivity.markShowing(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(8), dp(8), dp(8), dp(8));
        root.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (SystemClock.uptimeMillis() - shownAtMs < 450L) return;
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
        tvTitle.setText(title == null ? "" : title);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f);
        tvTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvTitle.setTextColor(0xFFF2F6FA);
        card.addView(tvTitle);

        // ---- 放大的迷你图 ----
        Bitmap bmp = path == null || path.isEmpty() ? null : BitmapFactory.decodeFile(path);
        if (bmp != null) {
            ImageView iv = new ImageView(this);
            ivMini = iv;
            iv.setImageBitmap(bmp);
            iv.setAdjustViewBounds(true);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ilp.topMargin = dp(12);
            card.addView(iv, ilp);
        } else {
            TextView tvNo = new TextView(this);
            tvNo.setText("暂时没有图（数据还没到）");
            tvNo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            tvNo.setTextColor(0xFF9FB0C4);
            tvNo.setGravity(Gravity.CENTER);
            tvNo.setPadding(0, dp(26), 0, dp(26));
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            nlp.topMargin = dp(8);
            card.addView(tvNo, nlp);
        }

        // ---- 指标(grid)：3 列，行数按条数算（8 组 = 3 行） ----
        if (st != null && st.length >= 2) {
            final int cells = st.length / 2;
            final int rows = (cells + 2) / 3;
            vVal = new TextView[cells];
            vLab = new TextView[cells];
            final float d = getResources().getDisplayMetrics().density;
            LinearLayout grid = new LinearLayout(this);
            grid.setOrientation(LinearLayout.VERTICAL);
            for (int row = 0; row < rows; row++) {
                LinearLayout line = new LinearLayout(this);
                line.setOrientation(LinearLayout.HORIZONTAL);
                for (int col = 0; col < 3; col++) {
                    final int k = row * 3 + col;
                    LinearLayout cell = new LinearLayout(this);
                    cell.setOrientation(LinearLayout.HORIZONTAL);      // 指标和值同一行
                    cell.setGravity(Gravity.CENTER_VERTICAL);
                    TextView lb = new TextView(this);
                    TextView vl = new TextView(this);
                    lb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
                    lb.setTextColor(0xFF8496AA);
                    lb.setSingleLine(true);
                    vl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
                    vl.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                    vl.setTextColor(0xFFEAF2FF);
                    vl.setSingleLine(true);
                    vl.setPadding(dp(5), 0, 0, 0);
                    if (k < cells) {                 // 底色之后再上色，别被默认白盖掉
                        lb.setText(st[k * 2]);
                        vl.setText(st[k * 2 + 1]);
                        vl.setTextColor(statusColor(st, k));
                        vLab[k] = lb;
                        vVal[k] = vl;
                    }
                    cell.addView(lb);
                    cell.addView(vl);
                    line.addView(cell, new LinearLayout.LayoutParams(0,
                            ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                }
                LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (row > 0) llp.topMargin = Math.round(10 * d);
                grid.addView(line, llp);
            }
            LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            glp.topMargin = dp(12);
            card.addView(grid, glp);
        }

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
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(14);
        card.addView(closeBtn, blp);

        root.addView(card, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.setOnClickListener(null);
        card.setClickable(true);
        setContentView(root);
        liveH.postDelayed(livePoll, 700L);          // 弹框开着的时候，数据一变就刷新
    }

    /** 委差（手）：五档买量合计 − 卖量合计，带正负号。 */
    static String weiChaText(StockApi.Quote q) {
        final double d = weiCha(q);
        if (d == 0d) return "--";
        return (d > 0 ? "+" : "-") + Txt.F0.f(Math.abs(d));
    }

    /** 委比：(买量 − 卖量) / (买量 + 卖量) × 100%。 */
    static String weiBiText(StockApi.Quote q) {
        final double b = sum(q == null ? null : q.bidV), a = sum(q == null ? null : q.askV);
        if (b + a <= 0d) return "--";
        final double r = (b - a) / (b + a) * 100d;
        return (r > 0 ? "+" : "") + Txt.F2.f(r) + "%";
    }

    private static double weiCha(StockApi.Quote q) {
        return sum(q == null ? null : q.bidV) - sum(q == null ? null : q.askV);
    }

    private static double sum(double[] v) {
        if (v == null) return 0d;
        double t = 0d;
        for (double x : v) t += x;
        return t;
    }

    private static final int UP = 0xFFFF5A63, DOWN = 0xFF2BD08A, NEUTRAL = 0xFFDCE7F2, DIM = 0xFFC9D6E4;

    /** 指标值配色：价格类跟昨收比红绿，涨跌停/委差委比按方向，量能类中性。 */
    static int statusColor(String[] st, int k) {
        final String label = st[k * 2], value = st[k * 2 + 1];
        if ("内盘".equals(label)) return DOWN;
        if ("外盘".equals(label)) return UP;
        if ("涨停".equals(label)) return num(value) > 0f ? UP : NEUTRAL;
        if ("跌停".equals(label)) return num(value) > 0f ? DOWN : NEUTRAL;
        if ("委差".equals(label) || "委比".equals(label)) {
            if (value != null && value.startsWith("+")) return UP;
            if (value != null && value.startsWith("-")) return DOWN;
            return NEUTRAL;
        }
        if ("开".equals(label) || "高".equals(label) || "低".equals(label) || "均".equals(label)) {
            final float v = num(value), pc = num(find(st, "昨"));
            if (v <= 0f || pc <= 0f) return NEUTRAL;
            if (v > pc) return UP;
            if (v < pc) return DOWN;
            return NEUTRAL;
        }
        if ("量".equals(label) || "额".equals(label) || "换手".equals(label)
                || "振幅".equals(label) || "量比".equals(label)) return DIM;
        if ("流通".equals(label) || "总市值".equals(label) || "市盈".equals(label)
                || "市净".equals(label) || "昨".equals(label)) return NEUTRAL;
        return Color.parseColor("#FFEAF2FF");
    }

    private static float num(String v) {
        if (v == null) return 0f;
        try {
            return Float.parseFloat(v.replace("%", "").replace(",", "").trim());
        } catch (Throwable t) {
            return 0f;
        }
    }

    private static String find(String[] st, String label) {
        for (int i = 0; i + 1 < st.length; i += 2) {
            if (label.equals(st[i])) return st[i + 1];
        }
        return null;
    }
}
