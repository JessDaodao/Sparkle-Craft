package top.csituka.sparkle_craft.client;

import net.minecraft.util.math.MathHelper;

public final class PendantAnimation {
    private PendantAnimation() {}

    public static float smooth(float progress) {
        float t = MathHelper.clamp(progress, 0, 1);
        return t * t * (3 - 2 * t);
    }

    public static float easeOut(float progress) {
        return smooth((float) Math.cbrt(progress));
    }

    public static float easeIn(float progress) {
        return 1 - easeOut(1 - progress);
    }
}
