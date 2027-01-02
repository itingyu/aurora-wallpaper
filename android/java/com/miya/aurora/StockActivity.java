package com.miya.aurora;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 自选股管理页：壁纸自选列表的增删 / 调序 / 查价。 */
public class StockActivity extends Activity {

    private final List<String> watch = new ArrayList<>();
    private final Map<String, StockApi.Quote> quotes = new HashMap<>();

    private LinearLayout listBox;
    private TextView statusText;
    private EditText input;
    private SharedPreferences prefs;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(AuroraWallpaperService.PREFS, MODE_PRIVATE);
        Window win = getWindow();
        win.setStatusBarColor(0xFF05070F);
        win.setNavigationBarColor(0xFF05070F);

        watch.addAll(StockApi.loadWatchlist(this));
        for (StockApi.Quote q : StockApi.loadCache(this)) quotes.put(q.secid, q);

        buildUi();
        rebuildList();
    }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean resumed = false;

    private final Runnable autoTick = new Runnable() {
        @Override
        public void run() {
            if (!resumed) return;
            fetch();
            ui.postDelayed(this, 30_000L);
        }
    };

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        ui.removeCallbacks(autoTick);
        ui.postDelayed(autoTick, 30_000L);
        fetch();
    }

    @Override
    protected void onPause() {
        resumed = false;
        ui.removeCallbacks(autoTick);
        super.onPause();
    }

    private void buildUi() {
        int statusBar = 0;
        int resId = getResources().getIdentifier("status_bar_height", "dimen", "android");
        if (resId > 0) statusBar = getResources().getDimensionPixelSize(resId);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xFF05070F, 0xFF0A1320, 0xFF05080E}));
        scroll.setFillViewport(true);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(22), statusBar + dp(16), dp(22), dp(24));
        scroll.addView(col, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView title = new TextView(this);
        title.setText("自选股");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f);
        title.setTextColor(0xFFF2F7FF);
        title.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        title.setLetterSpacing(0.05f);
        col.addView(title);

        TextView sub = new TextView(this);
        sub.setText("壁纸最多显示 4 只自选 · 支持股票与 ETF · 红涨绿跌");
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        sub.setTextColor(0xFF8496AA);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(4);
        col.addView(sub, lp);

        // input row
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable rowBg = new GradientDrawable();
        rowBg.setCornerRadius(dp(16));
        rowBg.setColor(0x14FFFFFF);
        rowBg.setStroke(Math.max(1, dp(1f)), 0x26FFFFFF);
        row.setBackground(rowBg);
        row.setPadding(dp(14), dp(5), dp(5), dp(5));

        input = new EditText(this);
        input.setHint("股票 / ETF 代码：600519 / 510300 / sz159915");
        input.setHintTextColor(0x668C9FB2);
        input.setTextColor(0xFFFFFFFF);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        input.setSingleLine(true);
        input.setBackground(null);
        input.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        row.addView(input, new LinearLayout.LayoutParams(0, dp(46), 1f));

        final TextView addBtn = new TextView(this);
        addBtn.setText("添加");
        addBtn.setGravity(Gravity.CENTER);
        addBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        addBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        addBtn.setTextColor(0xFF04120D);
        GradientDrawable addBg = new GradientDrawable();
        addBg.setCornerRadius(dp(12));
        addBg.setColor(AuroraPalette.accent(prefs.getInt(AuroraWallpaperService.KEY_THEME, 0)));
        addBtn.setBackground(addBg);
        addBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                addStock();
            }
        });
        row.addView(addBtn, new LinearLayout.LayoutParams(dp(62), dp(38)));

        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(18);
        col.addView(row, rlp);

        statusText = new TextView(this);
        statusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        statusText.setTextColor(0xFF74879B);
        statusText.setGravity(Gravity.CENTER);
        statusText.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!watch.isEmpty()) fetch();
            }
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(10);
        col.addView(statusText, slp);

        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        llp.topMargin = dp(4);
        col.addView(listBox, llp);


        TextView hint = new TextView(this);
        hint.setText("代码支持 600519、sz000001、sh600519、510300（ETF）；\n加完返回桌面，壁纸右上「选」随时可以再回来");
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        hint.setTextColor(0xFF74879B);
        hint.setGravity(Gravity.CENTER);
        hint.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = dp(12);
        col.addView(hint, hlp);

        setContentView(scroll);
    }

    private void addStock() {
        String secid = StockSearch.normalize(input.getText().toString());
        if (secid == null) {
            Toast.makeText(this, "请输入正确的股票/ETF 代码，例如 600519、510300", Toast.LENGTH_SHORT).show();
            return;
        }
        if (watch.contains(secid)) {
            Toast.makeText(this, "已经在自选股里了", Toast.LENGTH_SHORT).show();
            return;
        }
        if (watch.size() >= StockApi.MAX_WATCH) {
            Toast.makeText(this, "最多 4 只，先删掉一只再添加", Toast.LENGTH_SHORT).show();
            return;
        }
        watch.add(secid);
        StockApi.saveWatchlist(this, watch);
        input.setText("");
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
        rebuildList();
        fetch();
    }

    private void removeStock(String secid) {
        watch.remove(secid);
        StockApi.saveWatchlist(this, watch);
        rebuildList();
        fetch();
    }

    /** 上移/下移：改的是自选顺序本身，壁纸按这个顺序排。 */
    private void moveStock(String secid, int delta) {
        int i = watch.indexOf(secid);
        if (i < 0) return;
        int j = i + delta;
        if (j < 0 || j >= watch.size()) return;
        watch.remove(i);
        watch.add(j, secid);
        StockApi.saveWatchlist(this, watch);
        rebuildList();
        // 顺序变了但行情没变：只是重排，重新取一轮保持价格刷新
        fetch();
    }

    private void fetch() {
        if (watch.isEmpty()) {
            statusText.setText("");
            return;
        }
        statusText.setText("加载行情…");
        final List<String> snapshot = new ArrayList<>(watch);
        new Thread(new Runnable() {
            @Override
            public void run() {
                List<StockApi.Quote> result;
                try {
                    result = StockApi.fetch(snapshot);
                } catch (Exception e) {
                    result = null;
                }
                final List<StockApi.Quote> fetched = result;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing()) return;
                        if (fetched != null && !fetched.isEmpty()) {
                            for (StockApi.Quote q : fetched) {
                                quotes.put(q.secid, q);
                                if (q.name != null && !q.name.trim().isEmpty()) {
                                    StockApi.saveWatchName(StockActivity.this, q.secid, q.name);
                                }
                            }
                            String time = new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date());
                            statusText.setText("更新于 " + time + " · 点此刷新");
                            rebuildList();
                        } else {
                            statusText.setText("网络异常，显示上次数据 · 点此重试");
                        }
                    }
                });
            }
        }, "stock-fetch").start();
    }

    private void rebuildList() {
        listBox.removeAllViews();
        if (watch.isEmpty()) {
            TextView tv = new TextView(this);
            tv.setText("还没有自选股，输入 6 位代码添加第一只。");
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            tv.setTextColor(0xFF74879B);
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(0, dp(18), 0, dp(18));
            listBox.addView(tv);
            return;
        }
        for (String secid : watch) {
            listBox.addView(buildRow(secid, quotes.get(secid)));
        }
    }

    private View buildRow(final String secid, StockApi.Quote q) {
        final int up = 0xFFFF4D4F;
        final int down = 0xFF22C55E;
        final int flat = 0xFF9AA7B8;

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(16));
        bg.setColor(0x12FFFFFF);
        bg.setStroke(Math.max(1, dp(1f)), 0x1FFFFFFF);
        row.setBackground(bg);
        row.setPadding(dp(14), dp(10), dp(6), dp(10));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        row.setLayoutParams(lp);

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);

        TextView name = new TextView(this);
        String shown = q != null ? q.name : null;
        if (shown == null || shown.trim().isEmpty()) shown = StockApi.loadWatchName(this, secid);
        if (shown == null || shown.trim().isEmpty()) shown = secid.toUpperCase(Locale.US);
        name.setText(shown);
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        name.setTextColor(0xFFFFFFFF);
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));

        TextView code = new TextView(this);
        code.setText(secid.length() > 2 ? secid.substring(2) : secid);
        code.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        code.setTextColor(0xFF7C8FA3);

        left.addView(name);
        left.addView(code);
        row.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView price = new TextView(this);
        price.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        price.setGravity(Gravity.END);
        price.setMinWidth(dp(74));

        TextView pct = new TextView(this);
        pct.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        pct.setGravity(Gravity.END);
        pct.setMinWidth(dp(68));

        if (q != null) {
            int c = q.pct > 0 ? up : (q.pct < 0 ? down : flat);
            price.setText(QuoteFmt.price(q.price));
            price.setTextColor(c == flat ? 0xFFFFFFFF : c);
            pct.setText(QuoteFmt.pct(q.pct));
            pct.setTextColor(c);
        } else {
            price.setText("--");
            price.setTextColor(flat);
            pct.setText("--");
            pct.setTextColor(flat);
        }
        row.addView(price);
        row.addView(pct);

        TextView upBtn = new TextView(this);
        upBtn.setText("▲");
        upBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        upBtn.setTextColor(0xFF9FBAD2);
        upBtn.setPadding(dp(8), dp(8), dp(4), dp(8));
        upBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                moveStock(secid, -1);
            }
        });
        row.addView(upBtn);

        TextView downBtn = new TextView(this);
        downBtn.setText("▼");
        downBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        downBtn.setTextColor(0xFF9FBAD2);
        downBtn.setPadding(dp(4), dp(8), dp(4), dp(8));
        downBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                moveStock(secid, 1);
            }
        });
        row.addView(downBtn);

        TextView del = new TextView(this);
        del.setText("✕");
        del.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        del.setTextColor(0xFF7C8FA3);
        del.setPadding(dp(12), dp(8), dp(8), dp(8));
        del.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                removeStock(secid);
            }
        });
        row.addView(del);

        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setBackground(bg);
        outer.setPadding(dp(14), dp(10), dp(6), dp(10));
        row.setBackground(null);
        row.setPadding(0, 0, 0, 0);
        row.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        outer.addView(row);

        TextView detail = new TextView(this);
        detail.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        detail.setTextColor(0xFF8496AA);
        detail.setLineSpacing(dp(2), 1f);
        if (q != null && q.open > 0) {
            final boolean fund = isFundCode(secid);
            if (fund) {
                detail.setText(String.format(java.util.Locale.US,
                        "今开 %.3f  最高 %.3f  最低 %.3f  昨收 %.3f\n成交量 %s  成交额 %s  振幅 %.2f%%  均价 %.3f  %s",
                        q.open, q.high, q.low, q.prevClose, StockApi.fmtHands(q.volume),
                        StockApi.fmtWanAmount(q.amount), q.amplitude, q.avgPrice,
                        q.time == null ? "" : q.time));
            } else {
                detail.setText(String.format(java.util.Locale.US,
                        "今开 %.2f  最高 %.2f  最低 %.2f  昨收 %.2f\n成交量 %s  成交额 %s  振幅 %.2f%%  换手 %.2f%%  量比 %.2f\n市盈 %.2f  市净 %.2f  总市值 %s  流通 %s  均价 %.2f  %s",
                        q.open, q.high, q.low, q.prevClose, StockApi.fmtHands(q.volume),
                        StockApi.fmtWanAmount(q.amount), q.amplitude, q.turnover, q.volRatio,
                        q.pe, q.pb, StockApi.fmtCap(q.totalCap), StockApi.fmtCap(q.floatCap),
                        q.avgPrice, q.time == null ? "" : q.time));
            }
        } else {
            detail.setVisibility(View.GONE);
        }
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = dp(4);
        outer.addView(detail, dlp);

        LinearLayout.LayoutParams lop = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lop.topMargin = dp(8);
        outer.setLayoutParams(lop);

        return outer;
    }


    /** ETF / LOF 等基金代码（5xx、15x、16x、18x）。 */
    private static boolean isFundCode(String secid) {
        if (secid == null || secid.length() < 3) return false;
        String c = secid.length() > 2 ? secid.substring(2) : secid;
        return c.startsWith("5") || c.startsWith("15") || c.startsWith("16") || c.startsWith("18");
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
