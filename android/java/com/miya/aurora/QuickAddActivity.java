package com.miya.aurora;

import android.app.Activity;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/** Small floating dialog (dialog-themed activity) for adding / removing watchlist stocks. */
public class QuickAddActivity extends Activity {

    private final List<String> watch = new ArrayList<>();
    private final java.util.Map<String, String> names = new java.util.HashMap<>();
    private String lastQuery = "";
    private EditText input;
    private LinearLayout listBox;
    private LinearLayout suggestBox;
    private final android.os.Handler uiHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private Runnable pendingSearch;
    private TextView status;
    private int accent;

    private void loadNames() {
        names.clear();
        try {
            for (StockApi.Quote q : StockApi.loadCache(this)) {
                if (q.secid != null && q.name != null && !q.name.trim().isEmpty()) {
                    names.put(q.secid, q.name.trim());
                }
            }
        } catch (Throwable ignored) {
        }
        for (String id : watch) {
            if (names.containsKey(id)) continue;
            String nm = StockApi.loadWatchName(this, id);
            if (nm != null && !nm.isEmpty()) names.put(id, nm);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadNames();
        rebuildList();
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics()));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        accent = AuroraPalette.accent(0);
        watch.addAll(StockApi.loadWatchlist(this));
        loadNames();

        Window w = getWindow();
        int screenW = getResources().getDisplayMetrics().widthPixels;
        w.setLayout((int) (screenW * 0.86f), ViewGroup.LayoutParams.WRAP_CONTENT);
        w.setGravity(Gravity.CENTER);
        // 透明弹框：窗口底全透明 + 背后轻压暗 + 系统毛玻璃，卡片本身半透明
        w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
        w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        w.setDimAmount(0.58f);
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            try {
                w.setBackgroundBlurRadius(dp(30));
            } catch (Throwable ignored) {
            }
        }

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(18), dp(16), dp(18), dp(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xF00B1018);
        bg.setCornerRadius(dp(20));
        bg.setStroke(Math.max(1, dp(1f)), 0x3DFFFFFF);
        col.setBackground(bg);

        TextView title = new TextView(this);
        title.setText("自选股");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
        title.setTypeface(android.graphics.Typeface.create("sans-serif-medium",
                android.graphics.Typeface.NORMAL));
        title.setTextColor(0xFFF2F6FA);
        col.addView(title);

        TextView sub = new TextView(this);
        sub.setText("壁纸最多显示 4 只 · 支持股票与 ETF · 红涨绿跌");
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        sub.setTextColor(0xFF8496AA);
        col.addView(sub);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(12);
        col.addView(row, rlp);

        input = new EditText(this);
        input.setHint("名称 / 拼音 / 代码（支持模糊，如 沪300、510300、沪深300ETF）");
        input.setHintTextColor(0xFF5D6E80);
        input.setTextColor(0xFFEAF1F8);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        GradientDrawable ibg = new GradientDrawable();
        ibg.setColor(0x14FFFFFF);
        ibg.setCornerRadius(dp(12));
        ibg.setStroke(Math.max(1, dp(1f)), 0x26FFFFFF);
        input.setBackground(ibg);
        input.setPadding(dp(12), dp(8), dp(12), dp(8));
        row.addView(input, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView addBtn = new TextView(this);
        addBtn.setText("添加");
        addBtn.setGravity(Gravity.CENTER);
        addBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        addBtn.setTypeface(android.graphics.Typeface.create("sans-serif-medium",
                android.graphics.Typeface.NORMAL));
        addBtn.setTextColor(0xFF04120D);
        GradientDrawable addBg = new GradientDrawable();
        addBg.setCornerRadius(dp(12));
        addBg.setColor(accent);
        addBtn.setBackground(addBg);
        addBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                addStock();
            }
        });
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(62), dp(38));
        blp.leftMargin = dp(8);
        row.addView(addBtn, blp);

        input.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(android.text.Editable s) {
                scheduleSearch(s.toString());
            }
        });

        suggestBox = new LinearLayout(this);
        suggestBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams sblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sblp.topMargin = dp(4);
        col.addView(suggestBox, sblp);

        status = new TextView(this);
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        status.setTextColor(0xFF74879B);
        status.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(8);
        col.addView(status, slp);

        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        llp.topMargin = dp(4);
        col.addView(listBox, llp);

        LinearLayout foot = new LinearLayout(this);
        foot.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.topMargin = dp(10);
        col.addView(foot, flp);

        TextView full = new TextView(this);
        full.setText("打开完整页面");
        full.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        full.setTextColor(accent);
        full.setPadding(0, dp(6), 0, dp(6));
        full.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(QuickAddActivity.this, StockActivity.class));
                finish();
            }
        });
        foot.addView(full, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView close = new TextView(this);
        close.setText("关闭");
        close.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        close.setTextColor(0xFF9FB0C2);
        close.setPadding(dp(10), dp(6), 0, dp(6));
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        foot.addView(close);

        setContentView(col);
        rebuildList();
        // 预热全市场股票+ETF 名称表（后台，失败不影响 smartbox 直搜）；好了之后把当前输入重搜一遍
        StockSearch.ensureSearchUniverse(this, new Runnable() {
            @Override
            public void run() {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (input != null && input.getText() != null
                                && input.getText().length() > 0 && !isFinishing()) {
                            scheduleSearch(input.getText().toString());
                        }
                    }
                });
            }
        });
    }

    private void addStock() {
        String secid = StockSearch.normalize(input.getText().toString());
        if (secid == null) {
            // not a plain code: use the suggestion list (name / pinyin search)
            if (suggestBox.getChildCount() > 0) {
                Toast.makeText(this, "点下面匹配到的股票即可添加", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "输入名称（茅台）、拼音首字母（gzmt）或代码（600519）",
                        Toast.LENGTH_SHORT).show();
            }
            return;
        }
        addSecid(secid);
    }

    private void addSecid(String secid) {
        addSecid(secid, null);
    }

    private void addSecid(String secid, String knownName) {
        if (secid == null) return;
        if (knownName != null && !knownName.trim().isEmpty()) {
            names.put(secid, knownName.trim());
            StockApi.saveWatchName(this, secid, knownName);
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
        suggestBox.removeAllViews();
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
        rebuildList();
        status.setText("已添加 " + secid.toUpperCase(java.util.Locale.US) + "，壁纸会立刻刷新");
    }

    /** 命中字符高亮：粗体 + 主色（模糊匹配时命中字符可以不相邻）。 */
    private void applyMatchHighlight(android.text.Spannable span, String text, int offset, String query) {
        if (text == null || text.isEmpty() || query == null || query.trim().isEmpty()) return;
        int[] idx = MarketMath.fuzzyMatchIndices(text, query);
        for (int id : idx) {
            int st = offset + id;
            if (st < 0 || st + 1 > span.length()) continue;
            span.setSpan(new android.text.style.ForegroundColorSpan(accent),
                    st, st + 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            span.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
                    st, st + 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    private void scheduleSearch(String q) {
        if (pendingSearch != null) uiHandler.removeCallbacks(pendingSearch);
        final String query = q == null ? "" : q.trim();
        lastQuery = query;
        if (query.isEmpty()) {
            suggestBox.removeAllViews();
            return;
        }
        pendingSearch = new Runnable() {
            @Override
            public void run() {
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        java.util.List<StockSearch.Suggest> res = null;
                        try {
                            res = StockSearch.search(QuickAddActivity.this, query);
                        } catch (Exception ignored) {
                        }
                        final java.util.List<StockSearch.Suggest> out = res;
                        uiHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                if (!isFinishing()) showSuggestions(out);
                            }
                        });
                    }
                }, "stock-search").start();
            }
        };
        uiHandler.postDelayed(pendingSearch, 300L);
    }

    private void showSuggestions(java.util.List<StockSearch.Suggest> list) {
        suggestBox.removeAllViews();
        if (list == null || list.isEmpty()) {
            if (lastQuery != null && !lastQuery.trim().isEmpty()) {
                TextView empty = new TextView(this);
                empty.setText("没有按名称匹配的股票 / ETF（首次加载全市场名称表约 5 秒，加载完会自动重搜）");
                empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                empty.setTextColor(0x80FFFFFF);
                empty.setPadding(dp(8), dp(8), dp(8), dp(8));
                suggestBox.addView(empty);
            }
            return;
        }
        for (int k = 0; k < list.size() && k < 8; k++) {
            final StockSearch.Suggest sg = list.get(k);
            final String code = sg.secid.length() > 2 ? sg.secid.substring(2) : sg.secid;
            final String py = sg.pinyin == null ? "" : sg.pinyin;
            String lbl = sg.name + "  " + code;
            int pyStart = -1;
            if (!py.isEmpty()) {
                lbl += "  (" + py + ")";
                pyStart = lbl.length() - py.length() - 1;
            }
            final String tg = sg.typeLabel();
            if (!tg.isEmpty() && !sg.name.toUpperCase(java.util.Locale.US).contains(tg)) {
                lbl += "  " + tg;
            }
            final String label = lbl;
            android.text.SpannableString span = new android.text.SpannableString(label);
            applyMatchHighlight(span, sg.name, 0, lastQuery);
            if (pyStart >= 0) applyMatchHighlight(span, py, pyStart, lastQuery);
            TextView row = new TextView(this);
            row.setText(span);
            row.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            row.setTextColor(0xFFDCE8F4);
            row.setPadding(dp(6), dp(9), dp(6), dp(9));
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    addSecid(sg.secid, sg.name);
                }
            });
            suggestBox.addView(row);
        }
    }

        /** 调序：与上/下一只交换位置，立刻写盘（壁纸监听 watchlist 变化后会按新顺序重排）。 */
    private void moveStock(String secid, int delta) {
        int i = watch.indexOf(secid);
        if (i < 0) return;
        int j = i + delta;
        if (j < 0 || j >= watch.size()) return;
        watch.remove(i);
        watch.add(j, secid);
        StockApi.saveWatchlist(this, watch);
        rebuildList();
        status.setText("顺序已调整");
    }

    private void removeStock(String secid) {
        watch.remove(secid);
        StockApi.saveWatchlist(this, watch);
        rebuildList();
        status.setText("已删除");
    }

    private void rebuildList() {
        listBox.removeAllViews();
        if (watch.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("暂无自选股，上面输入代码添加");
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            empty.setTextColor(0xFF74879B);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, dp(10), 0, dp(6));
            listBox.addView(empty);
            return;
        }
        for (final String secid : watch) {
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.HORIZONTAL);
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setPadding(0, dp(7), 0, dp(7));

            TextView name = new TextView(this);
            final String nm = names.get(secid);
            final String code = secid.length() > 2 ? secid.substring(2) : secid;
            name.setText((nm != null && !nm.isEmpty()) ? (nm + "  " + code)
                    : secid.toUpperCase(java.util.Locale.US));
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            name.setTextColor(0xFFE6EEF6);
            item.addView(name, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            final int idxNow = watch.indexOf(secid);
            TextView up = new TextView(this);
            up.setText("▲");
            up.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            up.setTextColor(idxNow > 0 ? 0xFF9FBAD2 : 0x33FFFFFF);
            up.setPadding(dp(10), dp(4), dp(6), dp(4));
            up.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    moveStock(secid, -1);
                }
            });
            item.addView(up);

            TextView down = new TextView(this);
            down.setText("▼");
            down.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            down.setTextColor(idxNow >= 0 && idxNow < watch.size() - 1 ? 0xFF9FBAD2 : 0x33FFFFFF);
            down.setPadding(dp(6), dp(4), dp(6), dp(4));
            down.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    moveStock(secid, 1);
                }
            });
            item.addView(down);

            TextView del = new TextView(this);
            del.setText("✕");
            del.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            del.setTextColor(0xFF8A9BAD);
            del.setPadding(dp(12), dp(4), dp(4), dp(4));
            del.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    removeStock(secid);
                }
            });
            item.addView(del);
            listBox.addView(item);
        }
    }
}
