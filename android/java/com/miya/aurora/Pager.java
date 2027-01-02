package com.miya.aurora;

/**
 * 一组同屏页的状态机（策略无关）：当前页、自动轮播、手动翻页后的暂停。
 * 只认毫秒时钟，不碰 Canvas；渲染器每帧 tick 一次，并据此排下一帧的延时。
 */
final class Pager {

    private int pages;
    private final long dwellMs;
    private int index = 0;
    private long sinceMs = 0L;
    private boolean started = false;
    /** 手动翻页后暂停自动轮播到这个时刻（一次 dwell）。 */
    private long holdUntilMs = 0L;

    Pager(int pages, long dwellMs) {
        this.pages = Math.max(1, pages);
        this.dwellMs = Math.max(0L, dwellMs);
    }

    int count() {
        return pages;
    }

    /** 数据变了页数会变（自选条 1 页/2 页）：改页数并夹住当前页。 */
    void setPages(int n) {
        pages = Math.max(1, n);
        if (index >= pages) {
            index = 0;
            sinceMs = 0L;
            started = false;
        }
    }

    int index() {
        return index;
    }

    boolean multi() {
        return pages > 1 && dwellMs > 0L;
    }

    /** 时钟推进：到点自动翻页，返回 true 表示这一帧换了页（调用方应重绘）。 */
    boolean tick(long nowMs) {
        if (pages <= 1) {
            index = 0;
            return false;
        }
        if (!started) {
            started = true;
            sinceMs = nowMs;
            return false;
        }
        if (dwellMs <= 0L || nowMs < holdUntilMs) return false;
        final long elapsed = nowMs - sinceMs;
        if (elapsed < dwellMs) return false;
        final long skip = elapsed / dwellMs;
        index = (int) ((index + skip) % pages);
        sinceMs = nowMs;
        return true;
    }

    /** 手动翻页（dir = +1 下一页 / -1 上一页）：立即生效，并暂停自动轮播一轮。 */
    void step(int dir, long nowMs) {
        if (pages <= 1) return;
        index = ((index + (dir < 0 ? -1 : 1)) % pages + pages) % pages;
        sinceMs = nowMs;
        holdUntilMs = nowMs + dwellMs;
    }

    /** 直接跳到指定页（数据变了重置用）。 */
    void jump(int i, long nowMs) {
        index = ((i % pages) + pages) % pages;
        sinceMs = nowMs;
    }

    /** 距下次自动翻页的毫秒；不需要轮播返回 -1。 */
    long delayToNext(long nowMs) {
        if (!multi()) return -1L;
        final long base = Math.max(sinceMs, holdUntilMs);
        final long d = base + dwellMs - nowMs;
        return Math.max(0L, d);
    }
}
