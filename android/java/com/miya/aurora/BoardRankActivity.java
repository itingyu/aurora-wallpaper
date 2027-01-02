package com.miya.aurora;

import android.app.Activity;
import android.content.Intent;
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
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * 双击「行业 / 概念」弹出的榜单框：横式条形对比图（{@link BoardRankView}）。
 * 数据不联网：直接读壁纸抓好的全量榜单（{@link BoardStore} 内存 → SP 全量缓存 → 旧 key → intent 兜底），
 * 所以跟界面上的前 5 条永远是同一份、同一刻的数。
 */
public class BoardRankActivity extends Activity {

    /** 榜单数据变了就刷新：壁纸每抓到新榜单会把 BoardStore 的时间戳顶新，这里每 800ms 比一次。 */
    private static final long POLL_MS = 800L;
    private boolean concept = false;
    private String fbRaw = "";
    private BoardRankView chartView = null;
    private ScrollView scrollView = null;
    private TextView hintView = null;
    private TextView metaView = null;
    private long seenAt = 0L;
    private final android.os.Handler liveH = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable livePoll = new Runnable() {
        public void run() {
            final long at = BoardStore.at(concept);
            if (at > 0L && at != seenAt) {
                seenAt = at;
                final List<StockApi.Sector> res = loadBoard(concept, fbRaw);
                if (!res.isEmpty()) show(res);
            }
            liveH.postDelayed(this, POLL_MS);
        }
    };


    private static final float LIST_MAX_H = 0.62f;   // 滚动区最高占整屏比例

    private long shownAtMs = 0L;

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics()));
    }

    private void dismissNow() {
        NewsDialogActivity.markShowing(false);
        finish();
    }

    @Override
    protected void onDestroy() {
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

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        this.concept = "con".equals(getIntent().getStringExtra("k"));
        this.fbRaw = getIntent().getStringExtra("fb") == null ? "" : getIntent().getStringExtra("fb");
        final String kindName = this.concept ? "概念" : "行业";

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
        tvTitle.setText(kindName + " · 涨幅榜");
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f);
        tvTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvTitle.setTextColor(0xFFF2F6FA);
        card.addView(tvTitle);

        TextView tvMeta = new TextView(this);
        tvMeta.setText("条长 = 涨幅大小（满格为榜内最大）　红涨 · 绿跌 · 灰平");
        tvMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        tvMeta.setTextColor(0xFF8496AA);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = dp(6);
        card.addView(tvMeta, mlp);

        final TextView tvHint = new TextView(this);
        tvHint.setText("正在获取榜单…");
        tvHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        tvHint.setTextColor(0xFF9FB0C4);
        tvHint.setGravity(Gravity.CENTER);
        tvHint.setPadding(0, dp(26), 0, dp(26));
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = dp(8);
        card.addView(tvHint, hlp);

        final BoardRankView chart = new BoardRankView(this);
        final ScrollView sc = new ScrollView(this);
        sc.setVerticalScrollBarEnabled(false);
        sc.setOverScrollMode(View.OVER_SCROLL_NEVER);
        sc.addView(chart);
        sc.setVisibility(View.GONE);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(12);
        card.addView(sc, slp);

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

        chartView = chart;
        scrollView = sc;
        hintView = tvHint;
        metaView = tvMeta;
        seenAt = BoardStore.at(this.concept);

        // 不再联网：跟壁纸共用同一份全量榜单（BoardStore 内存 → SP 缓存 → intent 兜底）
        final List<StockApi.Sector> res = loadBoard(this.concept, this.fbRaw);
        if (res.isEmpty()) {
            hintView.setText("榜单还没抓到，等壁纸刷新后再看");
        } else {
            show(res);
        }
        liveH.postDelayed(livePoll, POLL_MS);       // 数据一变就换一份新的进来
    }

    /** 把一份榜单画出来（首次和后续刷新都走这里）。 */
    private void show(List<StockApi.Sector> res) {
        if (res == null || res.isEmpty() || chartView == null) return;
        hintView.setVisibility(View.GONE);
        metaView.setText("共 " + res.size() + " 条");
        metaView.setVisibility(View.VISIBLE);
        chartView.setData(res);
        final int maxH = Math.round(getResources().getDisplayMetrics().heightPixels * LIST_MAX_H);
        final ViewGroup.LayoutParams lp = scrollView.getLayoutParams();
        lp.height = Math.min(maxH, chartView.contentHeight());
        scrollView.setVisibility(View.VISIBLE);
    }

    /** 取榜单：内存里的最新一份 → SP 缓存 → 传进来的壁纸当前几条；全程不联网。 */
    private List<StockApi.Sector> loadBoard(boolean concept, String fbRaw) {
        final List<StockApi.Sector> mem = BoardStore.get(concept);
        if (mem != null && !mem.isEmpty()) return mem;
        List<StockApi.Sector> cached = StockApi.loadSectors(this, concept ? "conceptsAll" : "sectorsAll");
        if (!cached.isEmpty()) return cached;
        cached = StockApi.loadSectors(this, concept ? "concepts" : "sectors");   // 旧 key 兼容
        if (!cached.isEmpty()) return cached;
        return parseFallback(fbRaw);
    }

    /** 兜底数据：每行一条 {@link StockApi.Sector#encode()} 文本。 */
    private static List<StockApi.Sector> parseFallback(String raw) {
        final List<StockApi.Sector> out = new ArrayList<StockApi.Sector>();
        if (raw == null || raw.length() == 0) return out;
        for (String ln : raw.split("\n")) {
            final StockApi.Sector sc = StockApi.Sector.decode(ln);
            if (sc != null) out.add(sc);
        }
        return out;
    }
}
