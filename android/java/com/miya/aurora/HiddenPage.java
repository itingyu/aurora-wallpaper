package com.miya.aurora;

import android.graphics.Canvas;

/**
 * 资讯模式页：行情全关，只剩重要区（上）+ 一般区（下）两块固定高的面板，各自翻页。
 * 排版细节仍由 {@link AuroraNews} 负责（它管着新闻数据与分页时钟），这里只做页面入口。
 */
final class HiddenPage implements Page {

    private final AuroraRenderer r;

    HiddenPage(AuroraRenderer r) {
        this.r = r;
    }

    @Override
    public String id() {
        return "hidden.news";
    }

    @Override
    public void draw(Canvas canvas) {
        r.news.layoutHiddenFrame();
        if (r.isNewsEnabled()) r.news.drawHiddenNews(canvas);
    }
}
