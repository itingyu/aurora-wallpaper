package com.miya.aurora;

/** 高度可随内容变化的块：列布局每帧现问高度（w 的倍数），例如自选条有没有新闻带时高不同。 */
interface DynHeight {
    float heightInW();
}
