package io.pzstorm.storm.advice.retainedtrees;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL33;
import zombie.core.ShaderHelper;

/**
 * The retained tree program. The fragment stage is vanilla's {@code vboRenderer_PositionColorUV}.
 * The vertex stage adds the chunk origin relative to the camera, looks up the colour and stagger of
 * the vertex's slot, and moves vertices of slots not drawn this frame outside the clip volume.
 *
 * <p>The clip-space z it writes equals vanilla's {@code o.z + 2 * userDepth}: the vertex carries
 * the part that is fixed per tree, {@code uChunkDepth} the part that depends on the player's chunk,
 * and the slot's {@code y} the depth stagger. Render thread only.
 */
final class RetainedTreeShader {

    static final String VERTEX =
            "#version 330\n"
                    + "layout(location = 0) in vec3 aPosition;\n"
                    + "layout(location = 1) in vec2 aUV;\n"
                    + "layout(location = 2) in float aDepth;\n"
                    + "layout(location = 3) in float aSlot;\n"
                    + "uniform mat4 uProjection;\n"
                    + "uniform vec3 uOrigin;\n"
                    + "uniform float uChunkDepth;\n"
                    + "uniform vec4 uColor[64];\n"
                    + "uniform vec2 uSlot[64];\n"
                    + "out vec4 vColor;\n"
                    + "out vec2 vUV1;\n"
                    + "void main() {\n"
                    + "    int slot = int(aSlot + 0.5);\n"
                    + "    vec2 s = uSlot[slot];\n"
                    + "    vColor = uColor[slot];\n"
                    + "    vUV1 = aUV;\n"
                    + "    if (s.x < 0.5) {\n"
                    + "        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);\n"
                    + "    } else {\n"
                    + "        vec4 o = uProjection * vec4(uOrigin + aPosition, 1.0);\n"
                    + "        o.z = aDepth + uChunkDepth + s.y;\n"
                    + "        gl_Position = o;\n"
                    + "    }\n"
                    + "}\n";

    static final String FRAGMENT =
            "#version 120\n"
                    + "uniform sampler2D DIFFUSE;\n"
                    + "varying vec4 vColor;\n"
                    + "varying vec2 vUV1;\n"
                    + "void main() {\n"
                    + "    vec4 texel = texture2D(DIFFUSE, vUV1);\n"
                    + "    if (texel.a < 0.01) {\n"
                    + "        discard;\n"
                    + "    }\n"
                    + "    gl_FragColor = vColor * texel;\n"
                    + "}\n";

    private static final int GL_NEAREST = 9728;
    private static final int GL_CLAMP_TO_EDGE = 33071;

    static int program;

    /** Vanilla sets nearest filtering on every tree run, so a sampler stands in for it. */
    static int sampler;

    static int uProjection;
    static int uOrigin;
    static int uChunkDepth;
    static int uColor;
    static int uSlot;

    private RetainedTreeShader() {}

    /** Compiles on first use. A failure latches retained trees off and returns false. */
    static boolean ready() {
        if (program != 0) {
            return true;
        }
        int vertex = 0;
        int fragment = 0;
        int linked = 0;
        try {
            vertex = compile(GL20.GL_VERTEX_SHADER, VERTEX);
            fragment = compile(GL20.GL_FRAGMENT_SHADER, FRAGMENT);
            linked = GL20.glCreateProgram();
            GL20.glAttachShader(linked, vertex);
            GL20.glAttachShader(linked, fragment);
            GL20.glLinkProgram(linked);
            if (GL20.glGetProgrami(linked, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
                throw new IllegalStateException(
                        "retained tree program link failed: " + GL20.glGetProgramInfoLog(linked));
            }
            uProjection = location(linked, "uProjection");
            uOrigin = location(linked, "uOrigin");
            uChunkDepth = location(linked, "uChunkDepth");
            uColor = location(linked, "uColor");
            uSlot = location(linked, "uSlot");
            ShaderHelper.glUseProgramObjectARB(linked);
            GL20.glUniform1i(location(linked, "DIFFUSE"), 0);
            ShaderHelper.glUseProgramObjectARB(0);
            if (sampler == 0) {
                sampler = GL33.glGenSamplers();
                GL33.glSamplerParameteri(sampler, GL11.GL_TEXTURE_MIN_FILTER, GL_NEAREST);
                GL33.glSamplerParameteri(sampler, GL11.GL_TEXTURE_MAG_FILTER, GL_NEAREST);
                GL33.glSamplerParameteri(sampler, GL11.GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
                GL33.glSamplerParameteri(sampler, GL11.GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
            }
            program = linked;
            linked = 0;
            return true;
        } catch (Throwable t) {
            RetainedTrees.fail("shader setup", t, true);
            return false;
        } finally {
            if (linked != 0) {
                GL20.glDeleteProgram(linked);
            }
            if (vertex != 0) {
                GL20.glDeleteShader(vertex);
            }
            if (fragment != 0) {
                GL20.glDeleteShader(fragment);
            }
        }
    }

    private static int compile(int type, String source) {
        int shader = GL20.glCreateShader(type);
        GL20.glShaderSource(shader, source);
        GL20.glCompileShader(shader);
        if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
            String log = GL20.glGetShaderInfoLog(shader);
            GL20.glDeleteShader(shader);
            throw new IllegalStateException("retained tree shader compile failed: " + log);
        }
        return shader;
    }

    private static int location(int program, String name) {
        int location = GL20.glGetUniformLocation(program, name);
        if (location < 0) {
            throw new IllegalStateException("retained tree shader has no uniform " + name);
        }
        return location;
    }
}
