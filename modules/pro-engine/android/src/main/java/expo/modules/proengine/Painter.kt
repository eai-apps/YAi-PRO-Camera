package expo.modules.proengine

import android.opengl.GLES11Ext
import android.opengl.GLES20 as G
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.cos
import kotlin.math.sin

/** A small offscreen picture. */
internal class Sheet(val width: Int, val height: Int) {
    private val ids = IntArray(2); val texture get() = ids[0]; val frame get() = ids[1]
    init {
        G.glGenTextures(1, ids, 0); G.glBindTexture(G.GL_TEXTURE_2D, ids[0]); soften(G.GL_TEXTURE_2D)
        G.glTexImage2D(G.GL_TEXTURE_2D, 0, G.GL_RGBA, width, height, 0, G.GL_RGBA, G.GL_UNSIGNED_BYTE, null)
        G.glGenFramebuffers(1, ids, 1); G.glBindFramebuffer(G.GL_FRAMEBUFFER, ids[1]); G.glFramebufferTexture2D(G.GL_FRAMEBUFFER, G.GL_COLOR_ATTACHMENT0, G.GL_TEXTURE_2D, ids[0], 0)
        check(G.glCheckFramebufferStatus(G.GL_FRAMEBUFFER) == G.GL_FRAMEBUFFER_COMPLETE) { "Видеочипу не хватило памяти" }; G.glBindFramebuffer(G.GL_FRAMEBUFFER, 0)
    }
    val pixels: ByteBuffer by lazy { ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder()) }
    fun use() { G.glBindFramebuffer(G.GL_FRAMEBUFFER, frame); G.glViewport(0, 0, width, height) }
    fun read(): ByteBuffer { pixels.rewind(); G.glReadPixels(0, 0, width, height, G.GL_RGBA, G.GL_UNSIGNED_BYTE, pixels); pixels.rewind(); return pixels }
    fun free() { G.glDeleteFramebuffers(1, ids, 1); G.glDeleteTextures(1, ids, 0) }
    companion object { fun soften(kind: Int) { for ((k, v) in listOf(G.GL_TEXTURE_MIN_FILTER to G.GL_LINEAR, G.GL_TEXTURE_MAG_FILTER to G.GL_LINEAR, G.GL_TEXTURE_WRAP_S to G.GL_CLAMP_TO_EDGE, G.GL_TEXTURE_WRAP_T to G.GL_CLAMP_TO_EDGE)) G.glTexParameteri(kind, k, v) } }
}

/** Where and how one picture is painted. All places are counted from the lower left corner, 0..1, as the viewer sees the film. */
internal class Stroke(val texture: Int, val matrix: FloatArray, /** width / height of the picture as the phone stands upright */ val upright: Float) {
    var place = floatArrayOf(0f, 0f, 1f, 1f)
    /** How the phone is held, clockwise degrees: that much the picture is turned back. */
    var hold = 0
    /** The whole frame lies on its side in the file. */
    var out = 0
    var flip = false; var round = 0f; var whole = false
    var tools = false; var mask = 0; var maskHold = 0; var soft = 0; var power = 0f
}

/** All painting on the video chip. One object belongs to one GL context. */
internal class Painter(private val live: Boolean) {
    private val corners = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).also { it.asFloatBuffer().put(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)) }
    private val kind = if (live) GLES11Ext.GL_TEXTURE_EXTERNAL_OES else G.GL_TEXTURE_2D
    private val programs = HashMap<String, Int>(); private val places = HashMap<String, Int>()
    private fun program(name: String): Int = programs.getOrPut(name) {
        fun shader(type: Int, text: String): Int { val id = G.glCreateShader(type); val ok = IntArray(1); G.glShaderSource(id, text); G.glCompileShader(id); G.glGetShaderiv(id, G.GL_COMPILE_STATUS, ok, 0); check(ok[0] != 0) { "Шейдер $name: ${G.glGetShaderInfoLog(id)}" }; return id }
        val head = (if (live) "#extension GL_OES_EGL_image_external : require\n" else "") + "precision highp float;\nuniform ${if (live) "samplerExternalOES" else "sampler2D"} uPic;\n"
        val body = when (name) { "spread" -> SPREAD; "melt" -> "precision highp float;\n$MELT"; "soft" -> "#define SOFT\n$PAINT"; "tools" -> "#define TOOLS\n$PAINT"; "soft+tools" -> "#define SOFT\n#define TOOLS\n$PAINT"; else -> PAINT }
        val id = G.glCreateProgram(); val ok = IntArray(1)
        G.glAttachShader(id, shader(G.GL_VERTEX_SHADER, VERTEX)); G.glAttachShader(id, shader(G.GL_FRAGMENT_SHADER, if (name == "melt") body else head + body))
        G.glBindAttribLocation(id, 0, "aAt"); G.glLinkProgram(id); G.glGetProgramiv(id, G.GL_LINK_STATUS, ok, 0); check(ok[0] != 0) { "Шейдер $name: ${G.glGetProgramInfoLog(id)}" }; id
    }
    private var now = 0; private var nowName = ""
    private fun at(name: String) = places.getOrPut("$nowName.$name") { G.glGetUniformLocation(now, name) }
    private fun use(name: String) { now = program(name); nowName = name; G.glUseProgram(now) }
    private fun turn(name: String, degrees: Int) { val a = Math.toRadians(degrees.toDouble()); G.glUniform2f(at(name), Math.round(cos(a)).toFloat(), Math.round(sin(a)).toFloat()) }
    private fun bind(slot: Int, kind: Int, texture: Int, name: String) { G.glActiveTexture(G.GL_TEXTURE0 + slot); G.glBindTexture(kind, texture); G.glUniform1i(at(name), slot) }
    private fun quad() { G.glBindBuffer(G.GL_ARRAY_BUFFER, 0); G.glEnableVertexAttribArray(0); corners.position(0); G.glVertexAttribPointer(0, 2, G.GL_FLOAT, false, 8, corners); G.glDrawArrays(G.GL_TRIANGLE_STRIP, 0, 4); G.glActiveTexture(G.GL_TEXTURE0) }

    private fun geometry(s: Stroke, width: Int, height: Int) {
        G.glUniform4f(at("uPlace"), s.place[0], s.place[1], s.place[2], s.place[3]); turn("uOut", s.out); turn("uHold", s.hold); turn("uUnhold", -s.maskHold)
        // The frame as the viewer sees it; the picture fills its place and loses the edges that do not fit.
        val fw = if (s.out % 180 != 0) height else width; val fh = if (s.out % 180 != 0) width else height
        var room = s.place[2] * fw / (s.place[3] * fh); if (s.hold % 180 != 0) room = 1 / room
        val cw = if (s.whole || s.upright <= room) 1f else room / s.upright; val ch = if (s.whole || s.upright <= room) (if (s.whole) 1f else s.upright / room) else 1f
        G.glUniform2f(at("uCrop"), cw, ch); G.glUniform1f(at("uFlip"), if (s.flip) -1f else 1f); G.glUniformMatrix4fv(at("uTurn"), 1, false, s.matrix, 0)
        G.glUniform2f(at("uSize"), s.place[2] * fw, s.place[3] * fh)
    }
    /** [width] and [height] are those of the target as it lies in memory. */
    fun paint(s: Stroke, look: Look, width: Int, height: Int, seconds: Float) {
        val soft = s.power > 0f && s.soft != 0 && s.mask != 0; val tools = s.tools && (look.zebra > 0 || look.peak > 0 || look.heat)
        use(if (soft && tools) "soft+tools" else if (soft) "soft" else if (tools) "tools" else "plain")
        geometry(s, width, height)
        bind(0, kind, s.texture, "uPic"); if (soft) { bind(1, G.GL_TEXTURE_2D, s.mask, "uMask"); bind(2, G.GL_TEXTURE_2D, s.soft, "uSoft"); G.glUniform1f(at("uPower"), s.power) }
        val g = look.grade
        G.glUniform1f(at("uGraded"), if (look.graded) 1f else 0f); G.glUniform3f(at("uGain"), g[0], g[1], g[2]); G.glUniform3f(at("uLift"), g[3], g[4], g[5]); G.glUniform4f(at("uTone"), g[6], g[7], g[8], g[9]); G.glUniform2f(at("uGrain"), g[10], seconds % 61f)
        val short = minOf(width, height).toFloat(); G.glUniform1f(at("uRadius"), s.round * short); G.glUniform1f(at("uRim"), if (s.round > 0) short * .005f else 0f)
        if (tools) { G.glUniform1f(at("uZebra"), look.zebra); G.glUniform1f(at("uPeak"), look.peak); G.glUniform1f(at("uHeat"), if (look.heat) 1f else 0f); G.glUniform2f(at("uNear"), 1.4f / 1080, 1.4f / 1080) }
        if (s.round > 0) { G.glEnable(G.GL_BLEND); G.glBlendFuncSeparate(G.GL_SRC_ALPHA, G.GL_ONE_MINUS_SRC_ALPHA, G.GL_ONE, G.GL_ONE) }
        quad(); if (s.round > 0) G.glDisable(G.GL_BLEND)
    }
    /** Background only, spread into a soft picture: [small] and [result] are of one size. The result lies as the phone stands upright. */
    fun melt(texture: Int, matrix: FloatArray, upright: Float, mask: Int, maskHold: Int, strength: Float, small: Sheet, result: Sheet) {
        val s = Stroke(texture, matrix, upright).apply { whole = true; this.maskHold = maskHold }
        small.use(); use("spread"); geometry(s, small.width, small.height); bind(0, kind, texture, "uPic"); bind(1, G.GL_TEXTURE_2D, mask, "uMask"); G.glUniform2f(at("uStep"), .5f / small.width, .5f / small.height); quad()
        result.use(); use("melt"); geometry(s, result.width, result.height); bind(0, G.GL_TEXTURE_2D, small.texture, "uSource")
        val reach = minOf(result.width, result.height) * .032f * (.35f + .65f * strength); G.glUniform2f(at("uReach"), reach / result.width, reach / result.height); quad()
    }
    fun free() { programs.values.forEach { G.glDeleteProgram(it) }; programs.clear() }

    private companion object {
        const val VERTEX = """attribute vec2 aAt; uniform vec4 uPlace; uniform vec2 uOut; uniform vec2 uHold; uniform vec2 uUnhold; uniform vec2 uCrop; uniform float uFlip; uniform mat4 uTurn;
varying vec2 vAt; varying vec2 vTex; varying vec2 vMask; varying vec2 vUp;
vec2 rot(vec2 v, vec2 a) { return vec2(a.x * v.x - a.y * v.y, a.y * v.x + a.x * v.y); }
void main() { vAt = aAt; gl_Position = vec4(rot((uPlace.xy + aAt * uPlace.zw) * 2.0 - 1.0, uOut), 0.0, 1.0);
  vec2 n = rot(vec2((aAt.x - 0.5) * uFlip, aAt.y - 0.5), uHold) * uCrop; vUp = n + 0.5; vMask = rot(n, uUnhold) + 0.5; vTex = (uTurn * vec4(vUp, 0.0, 1.0)).xy; }"""
        const val PAINT = """uniform vec2 uSize; uniform float uRadius; uniform float uRim; uniform float uGraded; uniform vec3 uGain; uniform vec3 uLift; uniform vec4 uTone; uniform vec2 uGrain;
varying vec2 vAt; varying vec2 vTex; varying vec2 vMask; varying vec2 vUp;
#ifdef SOFT
uniform sampler2D uMask; uniform sampler2D uSoft; uniform float uPower;
#endif
#ifdef TOOLS
uniform float uZebra; uniform float uPeak; uniform float uHeat; uniform vec2 uNear;
#endif
float light(vec3 c) { return dot(c, vec3(0.2126, 0.7152, 0.0722)); }
float noise(vec2 p) { vec3 q = fract(vec3(p.xyx) * 0.1031); q += dot(q, q.yzx + 33.33); return fract((q.x + q.y) * q.z); }
void main() { vec3 c = texture2D(uPic, vTex).rgb;
#ifdef SOFT
  float person = smoothstep(0.32, 0.68, texture2D(uMask, vMask).r); vec4 s = texture2D(uSoft, vUp);
  vec3 far = mix(c, s.rgb / max(s.a, 0.004), smoothstep(0.004, 0.03, s.a)); c = mix(c, far, (1.0 - person) * uPower);
#endif
  if (uGraded > 0.5) {
    c = pow(max(c * uGain + uLift * (1.0 - c), 0.0), vec3(1.0 / uTone.x)); float l = light(c); c = mix(vec3(l), c, uTone.y); c = (c - 0.5) * uTone.z + 0.5;
    vec2 e = (vAt - 0.5) * vec2(uSize.x / max(uSize.x, uSize.y), uSize.y / max(uSize.x, uSize.y)); c *= 1.0 - uTone.w * smoothstep(0.12, 0.42, dot(e, e) * 1.4);
    if (uGrain.x > 0.0) c += (noise(floor(vAt * uSize * 720.0 / min(uSize.x, uSize.y)) + uGrain.y * 97.0) - 0.5) * uGrain.x * (1.0 - 0.6 * light(clamp(c, 0.0, 1.0)));
    c = clamp(c, 0.0, 1.0);
  }
#ifdef TOOLS
  float v = light(c);
  if (uHeat > 0.5) c = v < 0.04 ? vec3(0.36, 0.0, 0.55) : v < 0.12 ? vec3(0.05, 0.25, 0.85) : (v > 0.40 && v < 0.47) ? vec3(0.15, 0.75, 0.25) : (v > 0.54 && v < 0.61) ? vec3(1.0, 0.55, 0.65) : v > 0.985 ? vec3(0.95, 0.05, 0.05) : v > 0.93 ? vec3(1.0, 0.85, 0.1) : vec3(v);
  if (uPeak > 0.0) { vec2 dx = vec2(uNear.x, 0.0); vec2 dy = vec2(0.0, uNear.y);
    float gx = light(texture2D(uPic, vTex + dx).rgb) - light(texture2D(uPic, vTex - dx).rgb); float gy = light(texture2D(uPic, vTex + dy).rgb) - light(texture2D(uPic, vTex - dy).rgb);
    c = mix(c, vec3(1.0, 0.16, 0.12), smoothstep(uPeak, uPeak * 1.7, sqrt(gx * gx + gy * gy))); }
  if (uZebra > 0.0 && v >= uZebra) { float w = mod(gl_FragCoord.x + gl_FragCoord.y, 18.0); c = w < 8.0 ? vec3(0.05) : vec3(0.98); }
#endif
  float a = 1.0;
  if (uRadius > 0.0) { vec2 q = abs((vAt - 0.5) * uSize) - uSize * 0.5 + uRadius; float d = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - uRadius; c = mix(c, vec3(1.0), smoothstep(-uRim - 1.0, -uRim, d)); a = 1.0 - smoothstep(-1.0, 0.0, d); }
  gl_FragColor = vec4(c, a); }"""
        // Lamps weigh more than walls and turn into discs of light; no colour of the person leaks into the background.
        const val SPREAD = """uniform sampler2D uMask; uniform vec2 uStep; varying vec2 vTex; varying vec2 vMask; varying vec2 vUp; varying vec2 vAt;
void main() { vec3 c = (texture2D(uPic, vTex + uStep).rgb + texture2D(uPic, vTex - uStep).rgb + texture2D(uPic, vTex + vec2(uStep.x, -uStep.y)).rgb + texture2D(uPic, vTex + vec2(-uStep.x, uStep.y)).rgb) * 0.25;
  float l = max(c.r, max(c.g, c.b)); float back = (1.0 - smoothstep(0.12, 0.5, texture2D(uMask, vMask).r)) * (0.22 + 0.78 * smoothstep(0.75, 1.0, l)); gl_FragColor = vec4(c * back, back); }"""
        const val MELT = """uniform sampler2D uSource; uniform vec2 uReach; varying vec2 vUp; varying vec2 vTex; varying vec2 vMask; varying vec2 vAt;
void main() { vec4 all4 = vec4(0.0); for (int i = 0; i < 32; i++) { float n = float(i) + 0.5; float a = n * 2.39996; all4 += texture2D(uSource, vUp + vec2(cos(a), sin(a)) * sqrt(n / 32.0) * uReach); } gl_FragColor = all4 / 32.0; }"""
    }
}
