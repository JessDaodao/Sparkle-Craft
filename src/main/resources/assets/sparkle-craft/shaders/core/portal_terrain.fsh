#version 150

uniform sampler2D Atlas;
uniform vec3 Through;
uniform vec3 Horizon;
uniform vec3 CaveFog;
uniform float Range;
uniform int Layer;

in vec3 relative;
in vec4 vertexColor;
in vec2 texCoord;
in float skyLight;

out vec4 fragColor;

void main() {
    if (dot(relative, Through) < 0.0) discard;
    vec4 texel = Layer == 1 ? textureLod(Atlas, texCoord, 0.0) : texture(Atlas, texCoord);
    vec4 color = texel * vertexColor;
    if (color.a < (Layer == 2 ? 0.001 : 0.5)) discard;
    float fog = smoothstep(Range * 0.68, Range, length(relative));
    vec3 fogColor = mix(CaveFog, Horizon, smoothstep(0.0, 1.0, skyLight));
    fragColor = vec4(mix(color.rgb, fogColor, fog), Layer == 2 ? color.a : 1.0);
}
