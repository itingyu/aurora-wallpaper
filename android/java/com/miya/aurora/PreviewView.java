package com.miya.aurora;

import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Path;
import android.view.MotionEvent;
import android.view.View;

/** Static in-app preview: redraws only when something changes (no animation loop). */
public class PreviewView extends View {

    private final AuroraRenderer renderer = new AuroraRenderer();
    /** 与 MarketSync 的后台写入共用的一把锁：预览里对 renderer 的读写都在锁内。 */
    private final Object lock = new Object();
    private final Path clip = new Path();
    private final float radius;
    private boolean fullscreen = false;
    private Runnable tapListener;
    private Runnable refreshListener;
    private Runnable addListener;

    /** 供 MarketSync.pass 直接写入的渲染器：调用方必须先持 syncLock()。 */
    AuroraRenderer rendererForSync() {
        return renderer;
    }

    Object syncLock() {
        return lock;
    }

    public void setAddListener(Runnable r) {
        addListener = r;
    }

    public PreviewView(Context context) {
        super(context);
        radius = 26f * context.getResources().getDisplayMetrics().density;
        renderer.setBgImagePath(StockBg.bgImageFile(context).getAbsolutePath());
        // 资讯模式点要闻 → 弹框看内容
        renderer.setItemOpener(new AuroraNews.ItemOpener() {
            public void openNewsItem(NewsApi.Item it) {
                if (it == null) return;
                try {
                    final Intent i = new Intent(getContext(), NewsDialogActivity.class);
                    i.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION);
                    i.putExtra("t", it.title == null ? "" : it.title);
                    i.putExtra("u", it.url == null ? "" : it.url);
                    i.putExtra("b", it.body == null ? "" : it.body);
                    i.putExtra("ts", it.ts);
                    getContext().startActivity(i);
                } catch (Throwable t) {
                    Diag.log(getContext(), "preview openNewsDialog failed: " + t);
                }
            }
        });
    }

    public void setFullscreen(boolean on) {
        fullscreen = on;
        invalidate();
    }

    public void setRefreshListener(Runnable r) {
        refreshListener = r;
    }

    /** 自选被改：立刻剔掉已删的那几只（预览不等下一轮抓取）。 */
    public void syncWatchlist(java.util.List<String> ids) {
        synchronized (lock) {
            renderer.retainWatchlist(ids);
            invalidate();
        }
    }

    public boolean watchlistCovers(java.util.List<String> ids) {
        synchronized (lock) {
            return renderer.watchlistCovers(ids);
        }
    }

    public void setTapListener(Runnable r) {
        tapListener = r;
    }

    public void setDataVisible(boolean v) {
        synchronized (lock) {
            renderer.setDataVisible(v);
            invalidate();
        }
    }

    public void reloadBgImage() {
        synchronized (lock) {
            renderer.setBgImagePath(StockBg.bgImageFile(getContext()).getAbsolutePath());
            renderer.reloadBgImage();
            invalidate();
        }
    }

    public void setUiMode(int m) {
        synchronized (lock) {
            renderer.setUiMode(m);
            invalidate();
        }
    }

    public void setNewsEnabled(boolean on) {
        synchronized (lock) {
            renderer.setNewsEnabled(on);
            invalidate();
        }
    }

    public int getUiMode() {
        synchronized (lock) {
            return renderer.getUiMode();
        }
    }

    public void setBgMode(int m) {
        synchronized (lock) {
            renderer.setBgMode(m);
            renderer.setScene(m == 2, !StockBg.isCustomBg(getContext()));
            invalidate();
        }
    }

    public void setTheme(int theme) {
        synchronized (lock) {
            renderer.setTheme(theme);
            invalidate();
        }
    }

    public void setPrevClose(float v) {
        synchronized (lock) {
            renderer.setPrevClose(v);
            invalidate();
        }
    }

    public void setStats(String[] lines) {
        synchronized (lock) {
            renderer.setStats(lines);
            invalidate();
        }
    }

    public void setBreadth(int up, int flat, int down) {
        synchronized (lock) {
            renderer.setBreadth(up, flat, down);
            invalidate();
        }
    }

    public void setTrend(float[] prices, float pct) {
        synchronized (lock) {
            renderer.setTrend(prices, pct);
            invalidate();
        }
    }

    public void setIndices(java.util.List<StockApi.Quote> list) {
        synchronized (lock) {
            renderer.setIndices(list);
            invalidate();
        }
    }

    public void setSectors(java.util.List<StockApi.Sector> list) {
        synchronized (lock) {
            renderer.setSectors(list);
            invalidate();
        }
    }

    public void setConcepts(java.util.List<StockApi.Sector> list) {
        synchronized (lock) {
            renderer.setConcepts(list);
            invalidate();
        }
    }

    public void setWatchlist(java.util.List<StockApi.Quote> list) {
        synchronized (lock) {
            renderer.setWatchlist(list);
            invalidate();
        }
    }

    private Runnable modeListener;
    private Runnable bgListener;
    private Runnable kmpListener;
    private Runnable pageListener;

    /** 翻页（大盘页 ↔ 个股页）后回调：切到个股页要立刻按当前页的数据需求抓一轮。 */
    public void setPageListener(Runnable r) {
        pageListener = r;
    }
    private float insetX, insetY;

    public void setModeListener(Runnable r) {
        modeListener = r;
    }

    public void setBgListener(Runnable r) {
        bgListener = r;
    }

    public void setKmpListener(Runnable r) {
        kmpListener = r;
    }

    /** 冷启动先贴上一帧快照（不等网络）。 */
    public void setIndexLive(StockApi.Quote q) {
        synchronized (lock) {
            renderer.setIndexLive(q);
            invalidate();
        }
    }

    public void setSnapshotJson(String json) {
        synchronized (lock) {
            if (json == null || json.isEmpty()) return;
            renderer.restoreSnapshot(json);
            invalidate();
        }
    }

    public void setChartMode(int mode) {
        synchronized (lock) {
            renderer.setChartMode(mode);
            invalidate();
        }
    }

    public void setDayBars(java.util.List<StockApi.Bar> bars) {
        synchronized (lock) {
            renderer.setDayBars(bars);
            invalidate();
        }
    }

    public void setWeekBars(java.util.List<StockApi.Bar> bars) {
        synchronized (lock) {
            renderer.setWeekBars(bars);
            invalidate();
        }
    }

    public void setWatchBars(java.util.List<java.util.List<StockApi.Bar>> bars, int mode,
                             java.util.List<String> ids) {
        renderer.setWatchBars(bars, mode, ids);
        invalidate();
    }

    public void setFiveBars(java.util.List<StockApi.Bar> bars) {
        synchronized (lock) {
            renderer.setFiveBars(bars);
            invalidate();
        }
    }

    /** mini 图纵轴范围平滑过渡：多刷几帧让它收敛。 */
    /** 数据到齐一轮：重画 + 触发动画 + 让开着的弹框（个股 mini / 行业概念榜）也刷新一份。 */
    void notifyDataApplied() {
        invalidate();
        kickAnim();
        renderer.refreshOpenDialogs();
    }

    public void kickAnim() {
        for (int k = 1; k <= 18; k++) postInvalidateDelayed(k * 45L);
    }

    public void setWatchMa(java.util.List<float[]> list, java.util.List<String> ids) {
        synchronized (lock) {
            renderer.setWatchMa(list, ids);
            invalidate();
        }
    }

    public void setWatchTrends(java.util.List<float[]> list, java.util.List<String> ids) {
        synchronized (lock) {
            renderer.setWatchTrends(list, ids);
            invalidate();
        }
    }

    public void setChartOnly(boolean on) {
        synchronized (lock) {
            renderer.setChartOnly(on);
            invalidate();
        }
    }

    /** 政策/行业快讯 → 顶部轮播。 */
    public void setNews(java.util.List<NewsApi.Item> list) {
        synchronized (lock) {
            renderer.setNews(list);
            invalidate();
        }
    }

    /** 已停用的热榜数据（界面不再显示）。 */
    public void setHot(java.util.List<NewsApi.Item> list) {
        synchronized (lock) {
            renderer.setHot(list);
            invalidate();
        }
    }

    /** 自选个股新闻 → 贴在各股下面。 */
    public void setStockNews(java.util.Map<String, java.util.List<NewsApi.Item>> m) {
        synchronized (lock) {
            renderer.setStockNews(m);
            invalidate();
        }
    }

    private boolean danTicking = false;
    private final Runnable danTick = new Runnable() {
        @Override
        public void run() {
            danTicking = false;
            if (!isShown()) return;
            invalidate();
        }
    };

    /** 弹幕在跑 → 自己续帧（约 16fps），停了自动断。 */
    private void kickDanmaku() {
        synchronized (lock) {
            if (danTicking) return;
            long d = renderer.newsTickDelayMs();
            if (d <= 0) return;
            danTicking = true;
            postDelayed(danTick, Math.max(16L, d));
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(danTick);
        danTicking = false;
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        synchronized (lock) {
            final int vw = getWidth();
            final int vh = getHeight();
            if (vw <= 0 || vh <= 0) return;
            if (fullscreen) {
                // 全屏预览：整块 view 就是屏幕，不再有圆角/内嵌（内嵌偏移要清零，否则触摸命中框会偏）
                insetX = 0;
                insetY = 0;
                renderer.resize(vw, vh);
                final int saveF = canvas.save();
                renderer.draw(canvas, 0f, 0.5f);
                canvas.restoreToCount(saveF);
                kickDanmaku();
                return;
            }
            // 按真机屏幕比例 (1260x2800) 内嵌绘制：预览不再被压扁，排版和锁屏一致
            float pw = vh * 1260f / 2800f;
            float ph = vh;
            if (pw > vw) {
                pw = vw;
                ph = vw * 2800f / 1260f;
            }
            final int w = Math.round(pw);
            final int h = Math.round(ph);
            final float ox = (vw - w) * 0.5f;
            final float oy = (vh - h) * 0.5f;
            insetX = ox;
            insetY = oy;
            renderer.resize(w, h);
            clip.reset();
            clip.addRoundRect(ox, oy, ox + w, oy + h, radius, radius, Path.Direction.CW);
            final int save = canvas.save();
            canvas.clipPath(clip);
            canvas.translate(ox, oy);
            renderer.draw(canvas, 0f, 0.5f);
            canvas.restoreToCount(save);
            kickDanmaku();
        }
    }

    private float downX = 0f, downY = 0f;

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        synchronized (lock) {
            final int act = e.getActionMasked();
            if (act == MotionEvent.ACTION_DOWN) {
                downX = e.getX();
                downY = e.getY();
                if (renderer.pressDown(e.getX() - insetX, e.getY() - insetY)) invalidate();
                return true;
            }
            if (act == MotionEvent.ACTION_CANCEL) {
                renderer.pressUp();
                invalidate();
                return true;
            }
            if (act == MotionEvent.ACTION_UP) {
                renderer.pressUp();
                invalidate();
                final float rx = e.getX() - insetX;
                final float ry = e.getY() - insetY;
                if (renderer.hitBgButton(rx, ry)) {
                    StockBg.cycleBackground(getContext());
                    renderer.setBgMode(2);
                    renderer.setBgImagePath(StockBg.bgImageFile(getContext()).getAbsolutePath());
                    renderer.reloadBgImage();
                    renderer.setScene(true, !StockBg.isCustomBg(getContext()));
                    if (bgListener != null) bgListener.run();
                    invalidate();
                    return true;
                }
                final int navDir = renderer.hitPageArrow(rx, ry);
                if (navDir != 0) {
                    renderer.flipPage(navDir);
                    invalidate();
                    if (pageListener != null) pageListener.run();
                    return true;
                }
                if (renderer.hitCompactButton(rx, ry)) {
                    final int nm = StockApi.nextUiMode(renderer.getUiMode());
                    renderer.setUiMode(nm);
                    StockApi.saveUiMode(getContext(), nm);
                    invalidate();
                    if (kmpListener != null) kmpListener.run();
                    return true;
                }
                if (renderer.hitRefreshButton(rx, ry)) {
                    if (refreshListener != null) refreshListener.run();
                    return true;
                }
                if (renderer.newsTap(rx, ry)) {
                    invalidate();
                    return true;
                }
                final int cardIdx = renderer.stockMiniTap(rx, ry);
                if (cardIdx >= 0) {
                    if (!NewsDialogActivity.isShowing() && NewsDialogActivity.canOpen()) {
                        try {
                            final StockApi.Quote q = renderer.watchList != null
                                    && cardIdx < renderer.watchList.length ? renderer.watchList[cardIdx] : null;
                            if (q != null) {
                                final Intent i = new Intent(getContext(), StockMiniActivity.class);
                                i.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION);
                                i.putExtra("t", q.name + " " + (q.secid == null ? "" : q.secid));
                                i.putExtra("c", q.code == null ? "" : q.code);
                                i.putExtra("p", StockMiniActivity.saveMini(getContext(), renderer.miniBitmap(cardIdx)));
                                i.putExtra("s", StockMiniActivity.statsOf(q));
                                getContext().startActivity(i);
                            }
                        } catch (Throwable t) {
                            Diag.log(getContext(), "preview openStockMiniDialog failed: " + t);
                        }
                    }
                    return true;
                }
                final int boardKind = renderer.boardTap(rx, ry);
                if (boardKind != 0) {
                    final boolean open = !NewsDialogActivity.isShowing() && NewsDialogActivity.canOpen();
                    if (open) {
                        try {
                            final Intent i = new Intent(getContext(), BoardRankActivity.class);
                            i.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION);
                            i.putExtra("k", boardKind == 2 ? "con" : "ind");
                            i.putExtra("fb", renderer.boardFallback(boardKind == 2));
                            getContext().startActivity(i);
                        } catch (Throwable t) {
                            Diag.log(getContext(), "preview openBoardDialog failed: " + t);
                        }
                    }
                    return true;
                }
                if (renderer.hitAddButton(rx, ry)) {
                    if (addListener != null) addListener.run();
                    return true;
                }
                if (renderer.hitModeButton(rx, ry)) {
                    final int m = StockApi.nextChartMode(renderer.getChartMode());
                    renderer.setChartMode(m);
                    StockApi.saveChartMode(getContext(), m);
                    invalidate();
                    if (modeListener != null) modeListener.run();
                    return true;
                }
                // 双击命中的第一下（板块 / 迷你图）也要吃掉：不然这里会被当成「点了空白」切成全屏预览，
                // 第二下落到全屏坐标系里就更点不中了
                if (renderer.boardHitAt(rx, ry) || renderer.miniHitAt(rx, ry)) {
                    return true;
                }
                final int slop = android.view.ViewConfiguration.get(getContext()).getScaledTouchSlop();
                if (tapListener != null && Math.abs(e.getX() - downX) < slop && Math.abs(e.getY() - downY) < slop) {
                    tapListener.run();
                    return true;
                }
            }
            return super.onTouchEvent(e);
        }
    }
}
