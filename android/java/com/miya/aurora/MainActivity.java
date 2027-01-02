package com.miya.aurora;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.WallpaperManager;
import android.content.ComponentName;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {

    private PreviewView preview;
    private TextView primaryBtn;
    private TextView compactBtn;
    private TextView chartBtn;
    private TextView bgBtn;
    private TextView titleView;
    private LinearLayout btnRow;
    private LinearLayout newsRow;
    private TextView newsBtn;
    private TextView overlayTip;
    private LinearLayout colBox;
    private FrameLayout rootBox;
    private boolean previewFull = false;
    private int padTitleTop = 0;
    private int insetTop = 0, insetBottom = 0;
    private static final int REQ_PICK_BG = 3021;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        StockCalendar.ensureTradeCalendar(getApplicationContext());

        Window win = getWindow();
        win.setStatusBarColor(0xFF05070F);
        win.setNavigationBarColor(0xFF05070F);
        // 始终 edge-to-edge：自己用 insets 给内容留边，全屏预览时才能铺到状态栏/导航条下面
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            win.setDecorFitsSystemWindows(false);
        } else {
            win.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }

        StockBg.ensureBgReady(this);
        buildUi();
    }

    private void buildUi() {
        int statusBar = 0;
        int resId = getResources().getIdentifier("status_bar_height", "dimen", "android");
        if (resId > 0) statusBar = getResources().getDimensionPixelSize(resId);

        FrameLayout root = new FrameLayout(this);
        rootBox = root;
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xFF05070F, 0xFF0A1320, 0xFF05080E});
        root.setBackground(bg);
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public android.view.WindowInsets onApplyWindowInsets(View v, android.view.WindowInsets insets) {
                int t, b;
                if (android.os.Build.VERSION.SDK_INT >= 30) {
                    android.graphics.Insets si = insets.getInsets(
                            android.view.WindowInsets.Type.systemBars());
                    t = si.top;
                    b = si.bottom;
                } else {
                    t = insets.getSystemWindowInsetTop();
                    b = insets.getSystemWindowInsetBottom();
                }
                insetTop = t;
                insetBottom = b;
                if (!previewFull) {
                    colBox.setPadding(dp(20), dp(14) + t, dp(20), dp(16) + b);
                }
                return insets;
            }
        });

        LinearLayout col = new LinearLayout(this);
        colBox = col;
        padTitleTop = statusBar + dp(14);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(20), padTitleTop, dp(20), dp(16));
        root.addView(col, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        TextView title = new TextView(this);
        title.setText("极光壁纸");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f);
        title.setTextColor(0xFFF2F7FF);
        title.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        title.setLetterSpacing(0.06f);
        // 点标题隐藏入口：诊断信息
        titleView = title;
        title.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                showDiag();
                return true;
            }
        });
        col.addView(title);

        preview = new PreviewView(this);
        preview.setChartOnly(true);
        preview.setTapListener(new Runnable() {
            @Override
            public void run() {
                togglePreviewFull();
            }
        });
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        plp.topMargin = dp(10);
        plp.bottomMargin = dp(12);
        col.addView(preview, plp);

        // 次级操作：一行三个等宽小按钮
        LinearLayout row = new LinearLayout(this);
        btnRow = row;
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        col.addView(row, rowLp);

        TextView stockBtn = pillButton("自选股");
        stockBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                // 与壁纸「选」按钮一致：打开自选弹框（含搜索）
                startActivity(new Intent(MainActivity.this, QuickAddActivity.class));
            }
        });
        LinearLayout.LayoutParams s1 = new LinearLayout.LayoutParams(0, dp(46), 1f);
        row.addView(stockBtn, s1);

        compactBtn = pillButton("模式：行情");
        compactBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                int nm = StockApi.nextUiMode(StockApi.loadUiMode(MainActivity.this));
                StockApi.saveUiMode(MainActivity.this, nm);
                refreshCompactBtn();
                preview.setUiMode(nm);
                preview.invalidate();
                ensureMarketData();          // 切到行情：按当前缓存时间判断缺口，缺什么补什么
            }
        });
        LinearLayout.LayoutParams s2 = new LinearLayout.LayoutParams(0, dp(46), 1f);
        s2.leftMargin = dp(8);
        row.addView(compactBtn, s2);
        refreshCompactBtn();

        bgBtn = pillButton("背景");
        // 与壁纸「图」按钮一致：点一下切下一张；长按才打开背景/相册选择
        bgBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                cycleBgFromButton();
            }
        });
        bgBtn.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                onBgBtnClick();
                return true;
            }
        });
        LinearLayout.LayoutParams s3 = new LinearLayout.LayoutParams(0, dp(46), 1f);
        s3.leftMargin = dp(8);
        row.addView(bgBtn, s3);

        // 第 4 个：图表模式（与预览右下角那排里的「分/日/周/五」同一开关）
        chartBtn = pillButton("图表：分时");
        chartBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        chartBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final int m = StockApi.nextChartMode(StockApi.loadChartMode(MainActivity.this));
                StockApi.saveChartMode(MainActivity.this, m);
                preview.setChartMode(m);
                refreshChartBtn();
                preview.invalidate();
            }
        });
        LinearLayout.LayoutParams s4 = new LinearLayout.LayoutParams(0, dp(46), 1f);
        s4.leftMargin = dp(8);
        row.addView(chartBtn, s4);
        refreshChartBtn();

        // 第二行：新闻总开关（要闻显示与抓取的总闸；关掉后所有模式都不画、不抓）
        newsRow = new LinearLayout(this);
        newsRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams nrlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nrlp.topMargin = dp(8);
        col.addView(newsRow, nrlp);
        newsBtn = pillButton("新闻：开");
        newsBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        newsBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final boolean on = !StockApi.loadNewsOn(MainActivity.this);
                StockApi.saveNewsOn(MainActivity.this, on);
                preview.setNewsEnabled(on);
                refreshNewsBtn();
            }
        });
        LinearLayout.LayoutParams nl2 = new LinearLayout.LayoutParams(0, dp(36), 1f);
        newsRow.addView(newsBtn, nl2);
        refreshNewsBtn();

        // 桌面双击弹框要从句壁纸（后台）拉起 Activity，Android 14+ 得有可见窗口 → 需要「显示在其他应用上层」权限
        overlayTip = new TextView(this);
        overlayTip.setText("桌面双击弹框：还需开启「显示在其他应用上层」权限，点此设置");
        overlayTip.setGravity(Gravity.CENTER);
        overlayTip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        overlayTip.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        overlayTip.setTextColor(0xFFFFD479);
        overlayTip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openOverlaySettings();
            }
        });
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(34));
        olp.topMargin = dp(8);
        col.addView(overlayTip, olp);
        refreshOverlayTip();

        // 主操作：设为动态壁纸
        primaryBtn = new TextView(this);
        primaryBtn.setText("设为动态壁纸");
        primaryBtn.setGravity(Gravity.CENTER);
        primaryBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        primaryBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        primaryBtn.setLetterSpacing(0.08f);
        primaryBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                applyWallpaper();
            }
        });
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52));
        blp.topMargin = dp(10);
        col.addView(primaryBtn, blp);

        setContentView(root);
        updateThemeUi();
    }

    private TextView pillButton(String label) {
        TextView b = new TextView(this);
        b.setText(label);
        b.setGravity(Gravity.CENTER);
        b.setSingleLine(true);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setLetterSpacing(0.04f);
        b.setTextColor(0xFFE6F0FA);
        GradientDrawable d = new GradientDrawable();
        d.setColor(0x14FFFFFF);
        d.setCornerRadius(dp(15));
        d.setStroke(Math.max(1, dp(1f)), 0x40FFFFFF);
        b.setBackground(d);
        return b;
    }

    /** 预览点击：铺满整屏预览 / 再点收回（同时隐藏状态栏、导航栏与其它控件）。 */
    private void togglePreviewFull() {
        previewFull = !previewFull;
        preview.setFullscreen(previewFull);
        final View decor = getWindow().getDecorView();
        if (previewFull) {
            titleView.setVisibility(View.GONE);
            btnRow.setVisibility(View.GONE);
            newsRow.setVisibility(View.GONE);
            primaryBtn.setVisibility(View.GONE);
            colBox.setPadding(0, 0, 0, 0);
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) preview.getLayoutParams();
            lp.topMargin = 0;
            lp.bottomMargin = 0;
            preview.setLayoutParams(lp);
            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
            getWindow().setStatusBarColor(0x00000000);
            getWindow().setNavigationBarColor(0x00000000);
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                getWindow().setDecorFitsSystemWindows(false);
                android.view.WindowInsetsController c = getWindow().getInsetsController();
                if (c != null) {
                    c.hide(android.view.WindowInsets.Type.statusBars()
                            | android.view.WindowInsets.Type.navigationBars());
                    c.setSystemBarsBehavior(android.view.WindowInsetsController
                            .BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                }
            } else {
                decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
            }
            decor.requestApplyInsets();
            colBox.requestLayout();
            colBox.post(new Runnable() {
                @Override
                public void run() {
                    colBox.requestLayout();
                    preview.requestLayout();
                }
            });
        } else {
            titleView.setVisibility(View.VISIBLE);
            btnRow.setVisibility(View.VISIBLE);
            if (newsRow != null) newsRow.setVisibility(View.VISIBLE);
            primaryBtn.setVisibility(View.VISIBLE);
            colBox.setPadding(dp(20), dp(14) + insetTop, dp(20), dp(16) + insetBottom);
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) preview.getLayoutParams();
            lp.topMargin = dp(10);
            lp.bottomMargin = dp(12);
            preview.setLayoutParams(lp);
            getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
            getWindow().setStatusBarColor(0xFF05070F);
            getWindow().setNavigationBarColor(0xFF05070F);
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                getWindow().setDecorFitsSystemWindows(true);
                android.view.WindowInsetsController c = getWindow().getInsetsController();
                if (c != null) {
                    c.show(android.view.WindowInsets.Type.statusBars()
                            | android.view.WindowInsets.Type.navigationBars());
                }
            } else {
                decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
            }
            decor.requestApplyInsets();
            colBox.requestLayout();
        }
    }

    @Override
    public void onBackPressed() {
        if (previewFull) {
            togglePreviewFull();
            return;
        }
        super.onBackPressed();
    }

    private void showDiag() {
        String log = Diag.dump();
        if (log.isEmpty()) log = "(暂无日志)";
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("诊断信息")
                .setMessage(log)
                .setPositiveButton("关闭", null)
                .show();
    }

    /** 图表模式按钮文字：分时 / 日K / 周K / 五日（0/1/2/3）。 */
    private void refreshNewsBtn() {
        if (newsBtn == null) return;
        final boolean on = StockApi.loadNewsOn(this);
        newsBtn.setText(on ? "新闻：开" : "新闻：关");
        newsBtn.setTextColor(on ? 0xFFE6F0FA : 0xFF8C97A6);
    }

    /** 已经有「显示在其他应用上层」权限就把那行提示藏起来。 */
    private void refreshOverlayTip() {
        if (overlayTip == null) return;
        boolean ok;
        try {
            ok = android.provider.Settings.canDrawOverlays(this);
        } catch (Throwable t) {
            ok = false;
        }
        overlayTip.setVisibility(ok ? View.GONE : View.VISIBLE);
    }

    /** 跳到系统的「显示在其他应用上层」开关；老系统/改过的系统跳不到就退到应用详情页。 */
    private void openOverlaySettings() {
        try {
            Intent i = new Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Throwable t) {
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName())));
            } catch (Throwable ignored) {
            }
        }
    }

    private void refreshChartBtn() {
        if (chartBtn == null) return;
        final int m = StockApi.loadChartMode(this);
        chartBtn.setText(m == 0 ? "图表：分时" : (m == 1 ? "图表：日K" : (m == 2 ? "图表：周K" : "图表：五日")));
    }

    private void refreshCompactBtn() {
        if (compactBtn != null) {
            int um = StockApi.loadUiMode(this);
            compactBtn.setText(um == 3 ? "模式：资讯" : "模式：行情");
        }
    }

    private void updateThemeUi() {
        final int accent = AuroraPalette.accent(0);
        final int accent2 = AuroraPalette.accent2(0);
        GradientDrawable bt = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{accent, accent2});
        bt.setCornerRadius(dp(18));
        primaryBtn.setBackground(bt);
        primaryBtn.setTextColor(0xFF04120D);
    }

    /** 模式刚切：只取主图 + 自选 K 线（走内存缓存，通常瞬时完成），立刻重绘。 */
    /**
     * 切换图表模式后立刻补该模式的 K 线：走 MarketSync.passCharts（和壁纸同一条通道、同一套 TTL 缓存）。
     * 闭市且已有快照时不发请求，直接看缓存/快照。
     */
    /** 闭市时只补缺口：画面缺数据才跑一轮（20s 一次、最多连补 4 次），没补齐就 15s 后再来。 */
    /** 页面/模式变了：按新需求补数据（缓存没过期直接复用；闭市有快照就只补缺口）。 */
    private void ensureMarketData() {
        if (preview.getUiMode() == 3) return;                // 资讯模式不要行情数据（看渲染器实际显示的模式，不看 SP：自动模式可能刚改过 SP）
        if (StockCalendar.isTradingSession() || !SnapStore.exists(this)
                || SnapStore.savedAt(this) < StockCalendar.lastCloseMs()) {
            refreshPreviewBias();
        } else {
            MarketSync.clearMissing();
            missingRefresh();
        }
    }

    private void missingRefresh() {
        new Thread(new Runnable() {
            public void run() {
                MarketSync.passMissing(getApplicationContext(), preview.rendererForSync(), preview.syncLock(),
                        new Runnable() {
                            @Override
                            public void run() {
                                runOnUiThread(new Runnable() {
                                    public void run() {
                                        preview.notifyDataApplied();
                                    }
                                });
                            }
                        });
                final boolean again = preview.rendererForSync().needsFetch() && !MarketSync.missingExhausted();
                if (again) {
                    missingHandler.postDelayed(new Runnable() {
                        public void run() {
                            missingRefresh();
                        }
                    }, 15000L);
                }
            }
        }, "missing-sync").start();
    }

    private final android.os.Handler missingHandler = new android.os.Handler(android.os.Looper.getMainLooper());

    private void fastModeRefresh() {
        final int m = StockApi.loadChartMode(this);
        if (!StockCalendar.isTradingSession() && SnapStore.exists(this)
                && SnapStore.savedAt(this) >= StockCalendar.lastCloseMs()) {
            // 闭市且有快照：只在切后的模式缺数据时补（例如某只自选没五日线），不整轮拉
            MarketSync.clearMissing();
            missingRefresh();
            return;
        }
        new Thread(new Runnable() {
            public void run() {
                MarketSync.passCharts(getApplicationContext(), preview.rendererForSync(), preview.syncLock(),
                        new Runnable() {
                            @Override
                            public void run() {
                                runOnUiThread(new Runnable() {
                                    public void run() {
                                        preview.notifyDataApplied();
                                    }
                                });
                            }
                        }, m);
            }
        }, "fast-mode").start();
    }

    /**
     * 预览刷新：不再自己抓一套，直接走壁纸同一条取数通道 MarketSync.pass
     * （单飞 / TTL / 交易日与集合竞价闸门 / 自选变更保护都在那边），结果写进预览渲染器。
     * 快讯与行情无关，按自己的 TTL 顺带刷一次。
     */
    private void refreshPreviewBias() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                MarketSync.pass(getApplicationContext(), preview.rendererForSync(), preview.syncLock(),
                        new Runnable() {
                            @Override
                            public void run() {
                                runOnUiThread(new Runnable() {
                                    public void run() {
                                        preview.notifyDataApplied();
                                    }
                                });
                            }
                        });
                NewsApi.setStockWanted(preview.rendererForSync().onWatchPage());
                NewsApi.getFresh(getApplicationContext());
                runOnUiThread(new Runnable() {
                    public void run() {
                        preview.setNews(NewsApi.topItems());
                        preview.setHot(NewsApi.hotItems());
                        preview.setStockNews(NewsApi.stockMap());
                    }
                });
            }
        }, "preview-sync").start();
    }

    @Override
    protected void onResume() {
        super.onResume();
        StockBg.ensureBgReady(this);
        preview.setChartMode(StockApi.loadChartMode(this));
        preview.reloadBgImage();
        preview.setBgMode(StockBg.loadBgMode(this));
        preview.setUiMode(StockApi.loadUiMode(this));
        preview.setNewsEnabled(StockApi.loadNewsOn(this));
        refreshNewsBtn();
        refreshOverlayTip();
        // 提前预热全市场名称表（股票+ETF），弹框搜索时不再等初次下载
        StockSearch.ensureSearchUniverse(this, null);
        refreshCompactBtn();
        refreshBgBtn();
        preview.setSnapshotJson(SnapStore.read(this));
        preview.setModeListener(new Runnable() {
            public void run() {
                // 切模式只补“新模式要用的图”，不再整轮刷新（报价/情绪/板块与模式无关，别重复打）
                fastModeRefresh();
            }
        });
        refreshChartBtn();
        preview.setBgListener(new Runnable() {
            public void run() {
                refreshBgBtn();
            }
        });
        preview.setKmpListener(new Runnable() {
            public void run() {
                refreshCompactBtn();
                ensureMarketData();      // 切到行情模式：新模式的缺口立刻补
            }
        });
        preview.setPageListener(new Runnable() {
            public void run() {
                // 翻到个股页：立刻按当前页需求补一轮（缓存新鲜的那些走缓存，不会重复请求）
                ensureMarketData();
            }
        });
        preview.setAddListener(new Runnable() {
            @Override
            public void run() {
                startActivity(new android.content.Intent(MainActivity.this, StockActivity.class));
            }
        });
        preview.setRefreshListener(new Runnable() {
            public void run() {
                doManualRefresh();
            }
        });
        // 自选被加/删过：先剔掉已删的，发现少了刚加的那只 → 立刻拉一轮（闭市也拉，否则要等开盘才出现）
        {
            final java.util.List<String> wids = StockApi.loadWatchlist(this);
            preview.syncWatchlist(wids);
            if (!preview.watchlistCovers(wids)) doManualRefresh();
        }
        // 快讯：先上缓存（有就立刻有弹幕），再后台按 TTL 刷新（不受交易时段限制）
        NewsApi.loadCached(this);
        if (NewsApi.topItems() != null || NewsApi.hotItems() != null || !NewsApi.stockMap().isEmpty()) {
            preview.setNews(NewsApi.topItems());
            preview.setHot(NewsApi.hotItems());
            preview.setStockNews(NewsApi.stockMap());
        }
        new Thread(new Runnable() {
            public void run() {
                final java.util.List<NewsApi.Item> ns = NewsApi.getFresh(getApplicationContext());
                final java.util.List<NewsApi.Item> tp = NewsApi.topItems();
                final java.util.List<NewsApi.Item> ht = NewsApi.hotItems();
                if ((ns != null && !ns.isEmpty()) || (tp != null && !tp.isEmpty())
                        || (ht != null && !ht.isEmpty())) {
                    runOnUiThread(new Runnable() {
                        public void run() {
                            preview.setNews(NewsApi.topItems());
                            preview.setHot(NewsApi.hotItems());
                            preview.setStockNews(NewsApi.stockMap());
                        }
                    });
                }
            }
        }, "preview-news").start();
        // 闭市且已有快照：预览直接用快照，不再调接口；快照缺失、或快照是收盘前抓的（盘中数据）才补一轮
        ensureMarketData();
    }

    /** 点「刷新」/ 自选刚增删：清内存 TTL 缓存，立刻重抓一整轮（闭市也抓），壁纸端一起刷。 */
    private void doManualRefresh() {
        if (StockApi.manualRefreshCoolingDown()) return;   // 10 秒冷却内忽略
        StockApi.markManualRefresh();
        final boolean newsMode = StockApi.loadUiMode(this) == 3;
        if (newsMode) {
            NewsApi.clear(this);                // 资讯模式：只清新闻缓存 → 强制重抓资讯
        } else {
            StockApi.clearRuntimeCaches();      // 行情模式：只清行情缓存与节流 → 强制重抓行情
            StockApi.clearMaCache(this);
            MarketSync.clearThrottles();
        }
        try {
            getSharedPreferences("aurora_ui", 0).edit()
                    .putLong("manual_refresh", System.currentTimeMillis()).apply();
        } catch (Throwable ignored) {
        }
        Toast.makeText(this, "正在刷新…", Toast.LENGTH_SHORT).show();
        preview.invalidate();
        preview.postInvalidateDelayed(StockApi.manualRefreshRemainingMs() + 60L);   // 冷却结束把图标画回来
        if (newsMode) refreshNewsOnly();
        else refreshMarketOnly();
    }

    /** 行情模式手动刷新：只拉行情（不动资讯）。 */
    private void refreshMarketOnly() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                MarketSync.pass(getApplicationContext(), preview.rendererForSync(), preview.syncLock(),
                        new Runnable() {
                            @Override
                            public void run() {
                                runOnUiThread(new Runnable() {
                                    public void run() {
                                        preview.notifyDataApplied();
                                    }
                                });
                            }
                        });
            }
        }, "manual-market-sync").start();
    }

    /** 资讯模式手动刷新：只拉资讯（要闻 / 个股新闻），不动行情。 */
    private void refreshNewsOnly() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                NewsApi.getFresh(getApplicationContext());
                runOnUiThread(new Runnable() {
                    public void run() {
                        preview.setNews(NewsApi.topItems());
                        preview.setHot(NewsApi.hotItems());
                        preview.setStockNews(NewsApi.stockMap());
                        preview.invalidate();
                    }
                });
            }
        }, "manual-news-sync").start();
    }

    private void refreshBgBtn() {
        if (bgBtn == null) return;
        bgBtn.setText("背景");
    }

    private void onBgBtnClick() {
        final String[] items = new String[StockBg.BG_BUILTIN_NAMES.length + 1];
        System.arraycopy(StockBg.BG_BUILTIN_NAMES, 0, items, 0, StockBg.BG_BUILTIN_NAMES.length);
        items[items.length - 1] = "从相册选择图片…";
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("壁纸背景图")
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        if (which < StockBg.BG_BUILTIN_NAMES.length) {
                            final int idx = which;
                            new Thread(new Runnable() {
                                @Override
                                public void run() {
                                    StockBg.selectBuiltinBg(MainActivity.this, idx);
                                    runOnUiThread(new Runnable() {
                                        @Override
                                        public void run() {
                                            refreshBgBtn();
                                            preview.reloadBgImage();
                                            preview.setBgMode(StockBg.loadBgMode(MainActivity.this));
                                            preview.invalidate();
                                        }
                                    });
                                }
                            }, "bg-builtin").start();
                        } else {
                            pickBgImage();
                        }
                    }
                }).show();
    }

    /** 点「背景」：按壁纸「图」按钮的规则切下一张（写盘后在 UI 线程刷预览）。 */
    private void cycleBgFromButton() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    StockBg.cycleBackground(MainActivity.this);
                } catch (Throwable t) {
                    Diag.log(MainActivity.this, "bg cycle err " + t);
                }
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        refreshBgBtn();
                        preview.reloadBgImage();
                        preview.setBgMode(StockBg.loadBgMode(MainActivity.this));
                        preview.invalidate();
                    }
                });
            }
        }, "bg-cycle").start();
    }

    private void pickBgImage() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("image/*");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivityForResult(i, REQ_PICK_BG);
        } catch (Exception e) {
            try {
                startActivityForResult(Intent.createChooser(new Intent(Intent.ACTION_GET_CONTENT)
                        .setType("image/*"), "选择背景图片"), REQ_PICK_BG);
            } catch (Exception e2) {
                Toast.makeText(this, "没有可用的图片选择器", Toast.LENGTH_LONG).show();
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_BG && resultCode == RESULT_OK && data != null
                && data.getData() != null) {
            processBgImage(data.getData());
        }
    }

    private void processBgImage(final Uri uri) {
        Toast.makeText(this, "正在处理图片…", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                boolean ok = false;
                try {
                    ok = savePickedBg(uri);
                } catch (Throwable t) {
                    Diag.log(MainActivity.this, "bg pick err " + t);
                }
                final boolean fok = ok;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (fok) {
                            Toast.makeText(MainActivity.this, "背景图片已更新", Toast.LENGTH_SHORT).show();
                            refreshBgBtn();
                            preview.reloadBgImage();
                            preview.setBgMode(StockBg.loadBgMode(MainActivity.this));
                            preview.invalidate();
                        } else {
                            Toast.makeText(MainActivity.this, "图片处理失败，换一张试试", Toast.LENGTH_LONG).show();
                        }
                    }
                });
            }
        }, "bg-pick").start();
    }

    /** 相册图：EXIF 方向纠正 → 居中裁成 9:20 → 缩到 1260×2800 → 存 JPEG。 */
    private boolean savePickedBg(Uri uri) throws Exception {
        Bitmap bmp;
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            android.graphics.ImageDecoder.Source src =
                    android.graphics.ImageDecoder.createSource(getContentResolver(), uri);
            bmp = android.graphics.ImageDecoder.decodeBitmap(src,
                    new android.graphics.ImageDecoder.OnHeaderDecodedListener() {
                        @Override
                        public void onHeaderDecoded(android.graphics.ImageDecoder dec,
                                                    android.graphics.ImageDecoder.ImageInfo info,
                                                    android.graphics.ImageDecoder.Source s) {
                            android.util.Size sz = info.getSize();
                            int m = Math.max(sz.getWidth(), sz.getHeight());
                            if (m > 3360) {
                                float k = 3360f / m;
                                dec.setTargetSize(Math.max(1, Math.round(sz.getWidth() * k)),
                                        Math.max(1, Math.round(sz.getHeight() * k)));
                            }
                            dec.setAllocator(android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE);
                        }
                    });
        } else {
            java.io.InputStream in = getContentResolver().openInputStream(uri);
            try {
                bmp = BitmapFactory.decodeStream(in);
            } finally {
                try { if (in != null) in.close(); } catch (Exception ignored) {}
            }
        }
        if (bmp == null) return false;
        final int TW = 1260, TH = 2800;
        int bw = bmp.getWidth(), bh = bmp.getHeight();
        if (bw <= 0 || bh <= 0) return false;
        float ratio = (float) TW / TH;
        int cw, ch;
        if ((float) bw / bh > ratio) { ch = bh; cw = Math.round(bh * ratio); }
        else { cw = bw; ch = Math.round(bw / ratio); }
        cw = Math.max(1, Math.min(bw, cw));
        ch = Math.max(1, Math.min(bh, ch));
        int x0 = (bw - cw) / 2, y0 = (bh - ch) / 2;
        Bitmap crop = Bitmap.createBitmap(bmp, x0, y0, cw, ch);
        if (crop != bmp) bmp.recycle();
        Bitmap out = Bitmap.createScaledBitmap(crop, TW, TH, true);
        if (out != crop) crop.recycle();
        java.io.File tmp = new java.io.File(getFilesDir(), "wallpaper_bg_new.jpg");
        java.io.FileOutputStream fos = new java.io.FileOutputStream(tmp);
        boolean comp = false;
        try {
            comp = out.compress(Bitmap.CompressFormat.JPEG, 90, fos);
        } finally {
            fos.flush();
            fos.close();
            out.recycle();
        }
        if (!comp) { tmp.delete(); return false; }
        java.io.File dst = StockBg.bgCustomFile(this);
        if (dst.exists()) dst.delete();
        if (!tmp.renameTo(dst)) return false;
        getSharedPreferences("aurora_ui", MODE_PRIVATE).edit()
                .putBoolean("bg_custom", true)
                .putInt("bg_mode", 2)
                .putLong("bg_image_ver", System.currentTimeMillis())
                .apply();
        return true;
    }

    private void applyWallpaper() {
        Diag.log(this, "applyWallpaper clicked");
        Intent intent = new Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER);
        intent.putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                new ComponentName(this, AuroraWallpaperService.class));
        try {
            startActivity(intent);
        } catch (Exception e) {
            try {
                startActivity(new Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER));
            } catch (Exception e2) {
                Toast.makeText(this, "请到 系统设置 → 壁纸 中选择「极光壁纸」", Toast.LENGTH_LONG).show();
            }
        }
    }


    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
