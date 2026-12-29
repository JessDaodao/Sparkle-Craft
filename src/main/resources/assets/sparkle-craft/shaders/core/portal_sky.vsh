#version 150

in vec3 Position;

uniform mat4 InverseViewProjection;
uniform vec3 Eye;

out vec3 ray;

void main() {
    gl_Position = vec4(Position.xy, 1.0, 1.0);
    vec4 farPoint = InverseViewProjection * gl_Position;
    ray = farPoint.xyz - Eye * farPoint.w;
}
