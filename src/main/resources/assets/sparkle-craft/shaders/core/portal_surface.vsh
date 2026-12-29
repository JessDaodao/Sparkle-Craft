#version 150

in vec3 Position;
in vec2 UV0;

uniform mat4 PortalMatrix;

out vec2 portalUV;
out vec4 projected;

void main() {
    portalUV = UV0;
    projected = PortalMatrix * vec4(Position, 1.0);
    gl_Position = vec4(projected.xy, 0.0, projected.w);
}
