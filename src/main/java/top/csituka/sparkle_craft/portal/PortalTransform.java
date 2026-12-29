package top.csituka.sparkle_craft.portal;

import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

public final class PortalTransform {
    private PortalTransform() {}

    public static float turn(float from, float to) {
        return MathHelper.wrapDegrees(to + 180 - from);
    }

    public static Vec3d rotate(Vec3d vector, float degrees) {
        double angle = Math.toRadians(degrees);
        double cos = Math.cos(angle);
        double sin = Math.sin(angle);
        return new Vec3d(vector.x * cos - vector.z * sin, vector.y, vector.x * sin + vector.z * cos);
    }

    public static Vec3d map(Vec3d position, Vec3d from, Vec3d to, float degrees) {
        return to.add(rotate(position.subtract(from), degrees));
    }
}
