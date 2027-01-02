package com.miya.aurora;

import android.graphics.Canvas;

import java.util.ArrayList;
import java.util.List;

/**
 * 纵向块列（Composite）：把若干 Block 按「固定高 + 权重」自上而下摆进一个矩形。
 * 固定高以「屏宽 w 的倍数」给出（版式尺寸都以 w 为基准，换分辨率不变形）；
 * 权重块分掉固定高与间距之后剩下的高度。页内块的顺序、比例改这里即可，不用动绘制代码。
 */
final class BlockColumn implements Block {

    private static final class Slot {
        Block block;
        float weight;      // >0 时按权重分剩余高度
        float fixedInW;    // >0 时固定高 = fixedInW × w
        float gapBeforeW;  // 与本块一起挂在上一块下面的间距（w 倍数）
    }

    private final List<Slot> slots = new ArrayList<Slot>();
    private float weightSum = 0f;

    /** 追加一个按权重分高的块。 */
    BlockColumn add(Block block, float weight) {
        final Slot s = new Slot();
        s.block = block;
        s.weight = weight;
        weightSum += weight;
        slots.add(s);
        return this;
    }

    /** 追加一个固定高的块（高度以屏宽 w 的倍数计）。 */
    BlockColumn addFixed(Block block, float heightInW) {
        final Slot s = new Slot();
        s.block = block;
        s.fixedInW = heightInW;
        slots.add(s);
        return this;
    }

    /** 固定高：优先问实现 {@link DynHeight} 的块要当前高度，否则用注册的固定值。 */
    private static float fixedOf(Slot s) {
        return s.block instanceof DynHeight ? ((DynHeight) s.block).heightInW() : s.fixedInW;
    }

    /** 给最后加入的块加一段「与上一块之间的间距」（w 倍数）。 */
    BlockColumn gapBefore(float gapInW) {
        if (!slots.isEmpty()) slots.get(slots.size() - 1).gapBeforeW = gapInW;
        return this;
    }

    @Override
    public void draw(Canvas canvas, Box box) {
        draw(canvas, box, box.width() / (1f - 2f * Layouts.MARGIN));
    }

    /** 同 draw，但屏宽由调用方给（块高/间距都以 w 为基准，避免再从矩形反推）。 */
    void draw(Canvas canvas, Box box, float w) {
        if (box == null || slots.isEmpty()) return;
        float fixed = 0f;
        for (int i = 0; i < slots.size(); i++) {
            final Slot s = slots.get(i);
            final float fh = fixedOf(s);
            if (fh > 0f) fixed += fh * w;
            fixed += s.gapBeforeW * w;
        }
        final float free = Math.max(0f, box.height() - fixed);
        final float unit = weightSum > 0f ? free / weightSum : 0f;
        float y = box.top;
        for (int i = 0; i < slots.size(); i++) {
            final Slot s = slots.get(i);
            y += s.gapBeforeW * w;
            final float fh = fixedOf(s);
            final float h = fh > 0f ? fh * w : s.weight * unit;
            if (h > 0f) s.block.draw(canvas, new Box(box.left, y, box.right, y + h));
            y += h;
        }
    }
}
