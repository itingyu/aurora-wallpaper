package com.miya.aurora;

import android.graphics.Canvas;

/** 同屏的一页（Composite 的容器节点）：行情两页、资讯页各实现一个。 */
interface Page {
    /** 稳定标识，日志与调试用。 */
    String id();

    /** 在版心内画出这一页。 */
    void draw(Canvas canvas);

    /** 命中「行业板块 / 概念板块」时返回 1=行业 2=概念，否则 0。 */
    default int boardHit(float x, float y) {
        return 0;
    }
}
