#version 150

in vec3 Position;
in vec4 Color;
in vec2 UV0;
in ivec2 UV2;
in vec3 Normal;

uniform sampler2D Lightmap;
uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec3 ChunkOffset;

out vec3 relative;
out vec4 vertexColor;
out vec2 texCoord;

void main() {
    relative = Position + ChunkOffset;
    gl_Position = ProjMat * ModelViewMat * vec4(relative, 1.0);
    vec2 light = clamp(vec2(UV2) / 256.0, vec2(0.5 / 16.0), vec2(15.5 / 16.0));
    vertexColor = Color * texture(Lightmap, light);
    texCoord = UV0;
}
