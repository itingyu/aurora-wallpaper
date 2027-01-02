package com.miya.aurora;

import android.graphics.Canvas;

/** 页面上的一块内容：在给定矩形里自画（Composite 的叶子节点）。 */
interface Block {
    void draw(Canvas canvas, Box box);
}
