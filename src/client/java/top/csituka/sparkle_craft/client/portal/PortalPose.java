package top.csituka.sparkle_craft.client.portal;

import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import top.csituka.sparkle_craft.client.PendantAnimation;
import top.csituka.sparkle_craft.portal.PendantPortalEntity;

public record PortalPose(PendantPortalEntity portal, float age, float expansion, float scale, float inner) {
    public static PortalPose of(PendantPortalEntity portal, float tickDelta) {
        long closing = portal.closingAge();
        float age = portal.openingAge() + (closing < 0 ? tickDelta : -closing);
        if ((age < 0 && portal.origin().lengthSquared() == 0) || closing >= PendantPortalEntity.CLOSE_TICKS) {
            return null;
        }
        float expansion = PendantAnimation.easeOut(age / PendantPortalEntity.EXPAND_TICKS);
        float scale = MathHelper.lerp(expansion, 0.075f, 1);
        if (closing >= 0) {
            scale *= 1 - PendantAnimation.easeIn((closing + tickDelta) / PendantPortalEntity.CLOSE_TICKS);
        }
        float inner = MathHelper.lerp(expansion, 0.95f, PendantPortalEntity.INNER_SCALE);
        return new PortalPose(portal, age, expansion, scale, inner);
    }

    float surfaceSize() {
        return expansion > 0 ? scale * inner : 0;
    }

    Matrix4f surfaceMatrix(MatrixStack matrices, Vec3d eye, float tickDelta) {
        double delta = portal.age == 0 ? 1 : tickDelta;
        matrices.push();
        try {
            matrices.translate(MathHelper.lerp(delta, portal.lastRenderX, portal.getX()) - eye.x,
                    MathHelper.lerp(delta, portal.lastRenderY, portal.getY()) - eye.y,
                    MathHelper.lerp(delta, portal.lastRenderZ, portal.getZ()) - eye.z);
            apply(matrices);
            return new Matrix4f(matrices.peek().getPositionMatrix());
        } finally {
            matrices.pop();
        }
    }

    public void apply(MatrixStack matrices) {
        float flight = 1 + age / PendantPortalEntity.FLIGHT_TICKS;
        float travel = PendantAnimation.smooth(flight);
        float turn = PendantAnimation.smooth((flight - 0.5f) * 2);
        Vector3f origin = portal.origin();
        matrices.translate(origin.x * (1 - travel), MathHelper.lerp(travel, origin.y, PortalCamera.THIRD * 2),
                origin.z * (1 - travel));
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(-portal.facing()));
        matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(180 * (1 - turn)));
    }
}
