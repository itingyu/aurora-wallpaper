package com.miya.aurora;

/**
 * 不可变矩形（虚拟内容坐标）：布局计算的通用值对象。
 * 纯数据、不依赖 Android，可直接在桌面 JVM 上跑布局断言。
 */
final class Box {
    final float left, top, right, bottom;

    Box(float left, float top, float right, float bottom) {
        this.left = left;
        this.top = top;
        this.right = right;
        this.bottom = bottom;
    }

    static Box of(float left, float top, float width, float height) {
        return new Box(left, top, left + width, top + height);
    }

    float width() {
        return right - left;
    }

    float height() {
        return bottom - top;
    }

    float centerY() {
        return (top + bottom) * 0.5f;
    }

    /** 横向居中：返回以本框中心为轴的 x（画居中文字用）。 */
    float centerX() {
        return (left + right) * 0.5f;
    }

    /** 纵向再切一段：从本框顶往下 topFrac（0..1）× 高度处起，取 heightFrac × 高度。 */
    Box slice(float topFrac, float heightFrac) {
        final float hh = height();
        return new Box(left, top + hh * topFrac, right, top + hh * (topFrac + heightFrac));
    }

    /** 顶/底各收 dy。 */
    Box vInset(float dy) {
        return new Box(left, top + dy, right, bottom - dy);
    }

    /** 左/右各收 dx。 */
    Box hInset(float dx) {
        return new Box(left + dx, top, right - dx, bottom);
    }

    Box shift(float dx, float dy) {
        return new Box(left + dx, top + dy, right + dx, bottom + dy);
    }

    @Override
    public String toString() {
        return "Box[" + left + "," + top + " - " + right + "," + bottom + "]";
    }
}
