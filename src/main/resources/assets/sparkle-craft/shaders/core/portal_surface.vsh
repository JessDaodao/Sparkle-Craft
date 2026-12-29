#version 150

in vec3 Position;
in vec2 UV0;

uniform mat4 PortalMatrix;

out vec2 portalUV;
out vec4 projected;

void main() {
    portalUV = UV0;
    projected = PortalMatrix * vec4(Position, 1.0);
    gl_Position = projected;
    gl_Position.z = max(gl_Position.z, -gl_Position.w);
}
