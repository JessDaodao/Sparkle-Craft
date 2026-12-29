package top.csituka.sparkle_craft.client.portal;

import net.minecraft.util.math.MathHelper;
import org.joml.FrustumIntersection;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import top.csituka.sparkle_craft.portal.PendantPortalEntity;

final class PortalCamera {
    static final float HALF = PendantPortalEntity.WIDTH / 2;
    static final float THIRD = PendantPortalEntity.HEIGHT / 3;
    final Matrix4f view;
    final Matrix3f rotation;
    final Matrix4f projection;
    final Matrix4f inverse;
    final Vector3f eye;
    final Vector3f through;
    final FrustumIntersection frustum;

    PortalCamera(Matrix4f pose, Matrix4f projection, float yaw, Bounds bounds, int width, int height) {
        this(new Matrix4f(pose).rotateY((float) Math.PI + (float) Math.toRadians(yaw)), projection,
                new Vector3f(0, 0, 1).rotateY((float) -Math.toRadians(yaw)), bounds, width, height);
    }

    PortalCamera(Matrix4f view, Matrix4f projection, Bounds screen) {
        this(view, projection, new Vector3f(), screen, screen.width, screen.height);
    }

    private PortalCamera(Matrix4f view, Matrix4f projection, Vector3f through, Bounds bounds, int width, int height) {
        this.view = view;
        rotation = view.normalize3x3(new Matrix3f());
        this.through = through;
        Matrix4f camera = new Matrix4f(view).invert();
        inverse = new Matrix4f(camera).mul(new Matrix4f(projection).invert());
        Vector4f origin = inverse.getColumn(2, new Vector4f());
        eye = Math.abs(origin.w) > 1e-6f ? new Vector3f(origin.x, origin.y, origin.z).div(origin.w)
                : camera.getTranslation(new Vector3f());
        if (through.dot(eye) > 0) {
            through.negate();
        }
        this.projection = clip(projection, camera);
        float sx = (float) width / bounds.width;
        float sy = (float) height / bounds.height;
        float tx = (float) (width - 2 * bounds.x - bounds.width) / bounds.width;
        float ty = (float) (height - 2 * bounds.y - bounds.height) / bounds.height;
        frustum = new FrustumIntersection(new Matrix4f().translation(tx, ty, 0).scale(sx, sy, 1)
                .mul(this.projection).mul(view));
    }

    private Matrix4f clip(Matrix4f original, Matrix4f camera) {
        if (-through.dot(eye) < 0.05f) {
            return original;
        }
        Vector4f plane = new Vector4f(through, 0);
        Vector4f projected = inverse.transformTranspose(plane, new Vector4f());
        float far = Math.abs(projected.x) + Math.abs(projected.y) + projected.z + projected.w;
        if (far <= 0.001f) {
            return original;
        }
        Vector4f near = camera.transformTranspose(plane).mul(2 / far);
        return new Matrix4f(original).setRow(2, near.sub(original.getRow(3, new Vector4f())));
    }

    record Bounds(int x, int y, int width, int height) {
        static Bounds of(Matrix4f matrix, float size, int width, int height) {
            float minX = 1;
            float maxX = -1;
            float minY = 1;
            float maxY = -1;
            int behind = 0;
            for (int i = -1; i <= 1; i++) {
                Vector4f p = matrix.transform(new Vector4f(i * HALF * size, (i == 0 ? -2 : 1) * THIRD * size, 0, 1));
                if (p.w <= 0.001f) {
                    behind++;
                    continue;
                }
                minX = Math.min(minX, p.x / p.w);
                maxX = Math.max(maxX, p.x / p.w);
                minY = Math.min(minY, p.y / p.w);
                maxY = Math.max(maxY, p.y / p.w);
            }
            if (behind > 0) {
                return behind == 3 ? new Bounds(0, 0, 0, 0) : new Bounds(0, 0, width, height);
            }
            int left = MathHelper.clamp(MathHelper.floor((minX + 1) * width / 2) - 2, 0, width);
            int right = MathHelper.clamp(MathHelper.ceil((maxX + 1) * width / 2) + 2, 0, width);
            int bottom = MathHelper.clamp(MathHelper.floor((minY + 1) * height / 2) - 2, 0, height);
            int top = MathHelper.clamp(MathHelper.ceil((maxY + 1) * height / 2) + 2, 0, height);
            return new Bounds(left, bottom, right - left, top - bottom);
        }
    }
}
