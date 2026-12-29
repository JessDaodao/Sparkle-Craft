#version 150

uniform sampler2D Mask;
uniform sampler2D Scene;
uniform float Reveal;
uniform float Opacity;
uniform float Seconds;

in vec2 portalUV;
in vec4 projected;

out vec4 fragColor;

const float TAU = 6.2831853;

vec3 ripple(vec2 uv) {
    vec2 grid = vec2(64.0, 56.0);
    vec2 pixel = (floor(uv * grid) + 0.5) / grid;
    vec2 offset = (pixel - vec2(0.5, 1.0 / 3.0)) * vec2(1.0, 0.8660254);
    float wave = cos(TAU * (4.0 * length(offset) - fract(0.5 * Seconds)));
    return texture(Mask, uv).rgb * (0.88 + 0.12 * wave);
}

void main() {
    if (projected.w <= 0.0 || projected.z > projected.w) {
        discard;
    }
    vec2 screen = projected.xy / projected.w * 0.5 + 0.5;
    gl_FragDepth = clamp(projected.z / projected.w * 0.5 + 0.5, 0.0, 1.0);
    if (Reveal >= 1.0) {
        fragColor = vec4(texture(Scene, screen).rgb, Opacity);
        return;
    }
    vec3 color = ripple(portalUV);
    if (Reveal > 0.0) {
        float front = mix(-0.08, 1.08, Reveal) + 0.05 * sin(TAU * (4.0 * portalUV.x + 0.5 * Reveal));
        float cover = smoothstep(front - 0.025, front + 0.025, portalUV.y);
        color = mix(texture(Scene, screen).rgb, color, cover);
    }
    fragColor = vec4(color, 1.0);
}
