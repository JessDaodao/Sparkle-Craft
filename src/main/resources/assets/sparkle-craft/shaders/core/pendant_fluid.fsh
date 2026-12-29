#version 150

uniform vec4 ColorModulator;
uniform vec2 ScreenSize;
uniform float Seconds;

in vec2 texCoord0;
out vec4 fragColor;

vec3 fluid(vec2 p, float time) {
    for (int i = 1; i <= 3; ++i) {
        float k = float(i);
        p.x += 0.85 / k * sin(k * p.y + time + 0.7 * k);
        p.y += 0.78 / k * cos(k * p.x - 0.9 * time);
    }

    float stream = 2.4 * p.y + 1.3 * p.x + 0.55 * sin(2.0 * p.x + time) - time;
    float wave = sin(stream);
    float shine = 1.0 / (1.0 + 55.0 * wave * wave);
    float depth = 0.46 + 0.33 * cos(stream) + 0.06 * cos(3.0 * stream + p.x);
    float hue = 0.5 + 0.5 * sin(0.85 * p.x - 0.5 * p.y + 0.6 * time);
    vec3 ink = mix(vec3(0.55, 0.12, 0.81), vec3(0.04, 0.63, 0.92), hue);
    return ink * depth + vec3(0.18, 0.24, 0.32) * shine;
}

void main() {
    vec2 centered = texCoord0 * 2.0 - 1.0;
    vec2 p = centered * ScreenSize / max(ScreenSize.y, 1.0);
    float margin = smoothstep(0.42, 1.05, length(centered * centered));
    vec3 color = vec3(0.03, 0.024, 0.09) + fluid(p * 1.9, Seconds * 0.24) * mix(0.32, 0.9, margin);
    fragColor = vec4(color, 1.0) * ColorModulator;
}
