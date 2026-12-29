#version 150

uniform sampler2D Sun;
uniform sampler2D Moon;
uniform sampler2D Clouds;
uniform sampler2D EndSky;
uniform sampler2D Surface;
uniform int SkyType;
uniform vec3 Eye;
uniform vec3 SkyColor;
uniform vec3 Horizon;
uniform vec3 CaveFog;
uniform vec4 Boundary;
uniform float SkyLight;
uniform vec4 Celestial;
uniform vec4 Sunset;
uniform vec3 CloudOffset;
uniform vec3 CloudColor;

in vec3 ray;
out vec4 fragColor;

vec2 cubeUV(vec3 d) {
    vec3 a = abs(d);
    if (a.x >= max(a.y, a.z)) return d.zy / a.x;
    if (a.y >= a.z) return d.xz / a.y;
    return d.xy / a.z;
}

float stars(vec3 d) {
    vec2 p = cubeUV(d) * 100.0;
    vec3 q = fract(floor(p).xyx * vec3(0.1031, 0.1030, 0.0973));
    q += dot(q, q.yzx + 33.33);
    float id = fract((q.x + q.y) * q.z);
    float distanceToStar = length(fract(p) - 0.5);
    return step(0.994, id) * (1.0 - smoothstep(0.06, 0.21, distanceToStar));
}

vec3 lights(vec3 d) {
    vec3 rotated = vec3(d.z, dot(d.xy, Celestial.xy), dot(d.xy, vec2(-Celestial.y, Celestial.x)));
    float night = 1.0 - clamp(Celestial.y * 2.0 + 0.25, 0.0, 1.0);
    vec3 light = vec3(stars(rotated) * night * night * 0.5);
    vec2 p = rotated.xz / max(0.01, abs(rotated.y));
    if (rotated.y > 0.0 && max(abs(p.x), abs(p.y)) < 0.3) {
        vec4 sun = texture(Sun, p / 0.6 + 0.5);
        light += sun.rgb * sun.a;
    }
    if (rotated.y < 0.0 && max(abs(p.x), abs(p.y)) < 0.2) {
        vec2 phase = vec2(mod(Celestial.z, 4.0), floor(Celestial.z / 4.0));
        vec4 moon = texture(Moon, (phase + vec2(-p.x, p.y) / 0.4 + 0.5) / vec2(4.0, 2.0));
        light += moon.rgb * moon.a;
    }
    return light * Celestial.w;
}

float skyVisibility(vec3 d) {
    if (Boundary.w <= 0.0) return smoothstep(0.0, 1.0, SkyLight);
    float projection = dot(Eye, d);
    float distanceToEdge = sqrt(max(0.0, projection * projection + Boundary.w * Boundary.w - dot(Eye, Eye))) - projection;
    vec3 edge = Boundary.xyz + Eye + d * distanceToEdge;
    ivec2 cell = clamp(ivec2(floor(edge.xz)), ivec2(0), textureSize(Surface, 0) - 1);
    vec4 sampleHeight = texelFetch(Surface, cell, 0);
    if (sampleHeight.a == 0.0) return smoothstep(0.0, 1.0, SkyLight);
    float ground = round(sampleHeight.r * 255.0) - 128.0;
    return smoothstep(ground, ground + 1.0, edge.y);
}

void main() {
    vec3 d = normalize(ray);
    if (SkyType == 1) {
        fragColor = vec4(Horizon, 1.0);
        return;
    }
    if (SkyType == 2) {
        fragColor = vec4(texture(EndSky, fract(cubeUV(d) * 8.0)).rgb * 0.16, 1.0);
        return;
    }

    float visibility = skyVisibility(d);
    if (visibility <= 0.0) {
        fragColor = vec4(CaveFog, 1.0);
        return;
    }
    vec3 color = mix(Horizon, SkyColor, smoothstep(0.0, 0.30, d.y));
    float glow = max(0.0, d.x * sign(Celestial.x)) * (1.0 - smoothstep(0.0, 0.65, abs(d.y)));
    color = mix(color, Sunset.rgb, glow * Sunset.a * Celestial.w);
    color += lights(d) * smoothstep(-0.05, 0.04, d.y);
    if (d.y * CloudOffset.y > 0.0) {
        float distanceToClouds = CloudOffset.y / d.y;
        vec2 uv = (CloudOffset.xz + d.xz * distanceToClouds) / 3072.0;
        float cover = texture(Clouds, fract(uv)).a * (1.0 - smoothstep(360.0, 640.0, distanceToClouds));
        color = mix(color, CloudColor, cover * 0.78);
    }
    fragColor = vec4(mix(CaveFog, color, visibility), 1.0);
}
