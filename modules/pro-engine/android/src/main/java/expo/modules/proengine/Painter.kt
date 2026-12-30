package expo.modules.proengine

import android.opengl.GLES11Ext
import android.opengl.GLES20 as G
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.cos
import kotlin.math.sin

/** A small offscreen picture. */
internal class Sheet(val width: Int, val height: Int, deep: Boolean = false) {
    private val ids = IntArray(2); val texture get() = ids[0]; val frame get() = ids[1]
    /** Holds more than 256 steps of light; old chips cannot paint into such a picture and get an ordinary one. */
    val deep: Boolean
    init {
        G.glGenTextures(1, ids, 0); G.glBindTexture(G.GL_TEXTURE_2D, ids[0]); soften(G.GL_TEXTURE_2D); G.glGenFramebuffers(1, ids, 1); G.glBindFramebuffer(G.GL_FRAMEBUFFER, ids[1])
        fun works(inside: Int, kind: Int): Boolean { G.glTexImage2D(G.GL_TEXTURE_2D, 0, inside, width, height, 0, G.GL_RGBA, kind, null); G.glFramebufferTexture2D(G.GL_FRAMEBUFFER, G.GL_COLOR_ATTACHMENT0, G.GL_TEXTURE_2D, ids[0], 0); var clean = true; while (G.glGetError() != G.GL_NO_ERROR) clean = false; return clean && G.glCheckFramebufferStatus(G.GL_FRAMEBUFFER) == G.GL_FRAMEBUFFER_COMPLETE }
        while (G.glGetError() != G.GL_NO_ERROR) Unit
        // Half floats have one name in the old rules of the chip and another in the new ones.
        this.deep = deep && (works(G.GL_RGBA, 0x8D61) || works(0x881A, 0x140B)); check(this.deep || works(G.GL_RGBA, G.GL_UNSIGNED_BYTE)) { "Видеочипу не хватило памяти" }; G.glBindFramebuffer(G.GL_FRAMEBUFFER, 0)
    }
    val pixels: ByteBuffer by lazy { ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder()) }
    fun use() { G.glBindFramebuffer(G.GL_FRAMEBUFFER, frame); G.glViewport(0, 0, width, height) }
    fun read(): ByteBuffer { pixels.rewind(); G.glReadPixels(0, 0, width, height, G.GL_RGBA, G.GL_UNSIGNED_BYTE, pixels); pixels.rewind(); return pixels }
    fun free() { G.glDeleteFramebuffers(1, ids, 1); G.glDeleteTextures(1, ids, 0) }
    companion object { fun soften(kind: Int) { for ((k, v) in listOf(G.GL_TEXTURE_MIN_FILTER to G.GL_LINEAR, G.GL_TEXTURE_MAG_FILTER to G.GL_LINEAR, G.GL_TEXTURE_WRAP_S to G.GL_CLAMP_TO_EDGE, G.GL_TEXTURE_WRAP_T to G.GL_CLAMP_TO_EDGE)) G.glTexParameteri(kind, k, v) } }
}

/** The newest rules of the video chip that it agrees to: only with them old and new chips alike paint more than 256 steps of light. */
internal fun chip(display: android.opengl.EGLDisplay, config: android.opengl.EGLConfig?): android.opengl.EGLContext {
    for (version in intArrayOf(3, 2)) { val c = android.opengl.EGL14.eglCreateContext(display, config, android.opengl.EGL14.EGL_NO_CONTEXT, intArrayOf(android.opengl.EGL14.EGL_CONTEXT_CLIENT_VERSION, version, android.opengl.EGL14.EGL_NONE), 0); if (c != null && c != android.opengl.EGL14.EGL_NO_CONTEXT) return c; android.opengl.EGL14.eglGetError() }
    return android.opengl.EGL14.EGL_NO_CONTEXT
}

/** Where and how one picture is painted. All places are counted from the lower left corner, 0..1, as the viewer sees the film. */
internal class Stroke(val texture: Int, val matrix: FloatArray, /** width / height of the picture as the phone stands upright */ val upright: Float) {
    var place = floatArrayOf(0f, 0f, 1f, 1f)
    /** How the phone is held, clockwise degrees: that much the picture is turned back. */
    var hold = 0
    /** The whole frame lies on its side in the file. */
    var out = 0
    var flip = false; var round = 0f; var whole = false
    var tools = false; var maskHold = 0
    /** The picture through an open lens, from [Painter.lens]. */
    var soft = 0; var power = 0f
    /** Enlargement beyond what the camera itself can do. */
    var over = 1f
}

/** All painting on the video chip. One object belongs to one GL context. */
internal class Painter(private val live: Boolean) {
    private val corners = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).also { it.asFloatBuffer().put(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)) }
    private val kind = if (live) GLES11Ext.GL_TEXTURE_EXTERNAL_OES else G.GL_TEXTURE_2D
    private val programs = HashMap<String, Int>(); private val places = HashMap<String, Int>()
    private fun program(name: String): Int = programs.getOrPut(name) {
        fun shader(type: Int, text: String): Int { val id = G.glCreateShader(type); val ok = IntArray(1); G.glShaderSource(id, text); G.glCompileShader(id); G.glGetShaderiv(id, G.GL_COMPILE_STATUS, ok, 0); check(ok[0] != 0) { "Шейдер $name: ${G.glGetShaderInfoLog(id)}" }; return id }
        val head = (if (live) "#extension GL_OES_EGL_image_external : require\n" else "") + "precision highp float;\nuniform ${if (live) "samplerExternalOES" else "sampler2D"} uPic;\n"
        val own = when (name) { "field" -> FIELD; "bokeh" -> "precision highp float;\n#define TAPS 48\n$BOKEH"; "bokeh+" -> "precision highp float;\n#define TAPS 176\n$BOKEH"; "settle" -> "precision highp float;\n$SETTLE"; "merge" -> MERGE; "resolve" -> RESOLVE; "trace" -> TRACE; "strip" -> STRIP; "mixed" -> MIXED; else -> name.split('+').filter { it != "plain" }.joinToString("") { "#define ${it.uppercase()}\n" } + PAINT }
        val body = if (name.startsWith("bokeh") || name == "settle") own else head + own
        val id = G.glCreateProgram(); val ok = IntArray(1)
        G.glAttachShader(id, shader(G.GL_VERTEX_SHADER, VERTEX)); G.glAttachShader(id, shader(G.GL_FRAGMENT_SHADER, body))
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
        G.glUniform2f(at("uCrop"), cw / s.over, ch / s.over); G.glUniform1f(at("uFlip"), if (s.flip) -1f else 1f); G.glUniformMatrix4fv(at("uTurn"), 1, false, s.matrix, 0)
        G.glUniform2f(at("uSize"), s.place[2] * fw, s.place[3] * fh)
    }
    /** [width] and [height] are those of the target as it lies in memory. */
    fun paint(s: Stroke, look: Look, width: Int, height: Int, seconds: Float) {
        val soft = s.power > 0f && s.soft != 0; val tools = s.tools && (look.zebra > 0 || look.peak > 0 || look.heat); val fx = look.rich
        use(listOfNotNull("plain", "soft".takeIf { soft }, "tools".takeIf { tools }, "fx".takeIf { fx }).joinToString("+"))
        geometry(s, width, height)
        bind(0, kind, s.texture, "uPic"); if (soft) { bind(1, G.GL_TEXTURE_2D, s.soft, "uSoft"); G.glUniform1f(at("uPower"), s.power) }
        if (fx) { val f = look.film; G.glUniform3f(at("uShade"), f[0], f[1], f[2]); G.glUniform3f(at("uShine"), f[3], f[4], f[5]); G.glUniform4f(at("uFilmA"), f[6], f[7], f[8], f[9]); G.glUniform4f(at("uFilmB"), f[10], f[11], f[12], f[13]); G.glUniform3f(at("uFx"), look.fx[0], look.fx[1], look.fx[2])
            val d = if (f[15] > 0) today() else null; G.glUniform4f(at("uDate"), d?.get(0) ?: -1f, d?.get(1) ?: 0f, d?.get(2) ?: 0f, d?.get(3) ?: 0f); G.glUniform2f(at("uDay"), d?.get(4) ?: 0f, d?.get(5) ?: 0f) }
        val g = look.grade
        G.glUniform1f(at("uGraded"), if (look.graded || fx) 1f else 0f); G.glUniform3f(at("uGain"), g[0], g[1], g[2]); G.glUniform3f(at("uLift"), g[3], g[4], g[5]); G.glUniform4f(at("uTone"), g[6], g[7], g[8], g[9]); G.glUniform2f(at("uGrain"), g[10], seconds % 61f)
        val short = minOf(width, height).toFloat(); G.glUniform1f(at("uRadius"), s.round * short); G.glUniform1f(at("uRim"), if (s.round > 0) short * .005f else 0f)
        if (tools) { G.glUniform1f(at("uZebra"), look.zebra); G.glUniform1f(at("uPeak"), look.peak); G.glUniform1f(at("uHeat"), if (look.heat) 1f else 0f); G.glUniform2f(at("uNear"), 1.4f / 1080, 1.4f / 1080) }
        if (s.round > 0) { G.glEnable(G.GL_BLEND); G.glBlendFuncSeparate(G.GL_SRC_ALPHA, G.GL_ONE_MINUS_SRC_ALPHA, G.GL_ONE, G.GL_ONE) }
        quad(); if (s.round > 0) G.glDisable(G.GL_BLEND)
    }
    private fun today(): FloatArray { val c = java.util.Calendar.getInstance(); return listOf(c.get(java.util.Calendar.DAY_OF_MONTH), c.get(java.util.Calendar.MONTH) + 1, c.get(java.util.Calendar.YEAR) % 100).flatMap { listOf(it / 10f - it % 10 / 10f, (it % 10).toFloat()) }.map { Math.round(it).toFloat() }.toFloatArray() }
    /**
     * The picture as an open lens sees it. [map] holds the small picture and, in alpha, how near each point is (1 = nearest), [side] is its size.
     * [focus]: the sharp distance, [gain]: how fast sharpness goes away, [calm]: depth of the sharp zone. The answer is left in [field], as the phone stands upright; its alpha tells how blurred a point is.
     */
    fun lens(texture: Int, matrix: FloatArray, upright: Float, map: Int, side: Int, mapHold: Int, focus: Float, gain: Float, calm: Float, field: Sheet, second: Sheet, fine: Boolean) {
        val s = Stroke(texture, matrix, upright).apply { whole = true; maskHold = mapHold }
        field.use(); use("field"); geometry(s, field.width, field.height); bind(0, kind, texture, "uPic"); bind(1, G.GL_TEXTURE_2D, map, "uMap")
        G.glUniform2f(at("uGrid"), side.toFloat(), side.toFloat()); G.glUniform2f(at("uStep"), .35f / field.width, .35f / field.height); G.glUniform4f(at("uGlass"), focus, gain, calm, 0f); quad()
        second.use(); use(if (fine) "bokeh+" else "bokeh"); geometry(s, second.width, second.height); bind(0, G.GL_TEXTURE_2D, field.texture, "uSource")
        val reach = minOf(second.width, second.height) * REACH; G.glUniform2f(at("uReach"), reach / second.width, reach / second.height); quad()
        // The field has done its work and takes the finished picture.
        val gap = reach * (if (fine) .13f else .25f); field.use(); use("settle"); geometry(s, field.width, field.height); bind(0, G.GL_TEXTURE_2D, second.texture, "uSource"); G.glUniform2f(at("uReach"), gap / field.width, gap / field.height); quad()
    }
    /** Lays a frame into the long sheet of a panorama at [place]; [way]: 1 to the right, -1 to the left, 0 the first one. */
    fun strip(texture: Int, matrix: FloatArray, upright: Float, hold: Int, place: FloatArray, way: Float, sheet: Sheet) {
        sheet.use(); use("strip"); geometry(Stroke(texture, matrix, upright).apply { whole = true; this.hold = hold; this.place = place }, sheet.width, sheet.height); bind(0, kind, texture, "uPic"); G.glUniform2f(at("uHow"), way, 0f)
        G.glEnable(G.GL_BLEND); G.glBlendFuncSeparate(G.GL_SRC_ALPHA, G.GL_ONE_MINUS_SRC_ALPHA, G.GL_ONE, G.GL_ONE); quad(); G.glDisable(G.GL_BLEND)
    }
    /** The masked part of [other] steps into [first]. */
    fun mixed(first: Int, matrix: FloatArray, other: Int, otherMatrix: FloatArray, mask: Int, maskHold: Int, gain: FloatArray, result: Sheet) {
        result.use(); use("mixed"); geometry(Stroke(first, matrix, 1f).apply { whole = true; this.maskHold = maskHold }, result.width, result.height); bind(0, kind, first, "uPic"); bind(1, G.GL_TEXTURE_2D, other, "uOther"); bind(2, G.GL_TEXTURE_2D, mask, "uMask")
        G.glUniform3f(at("uGain"), gain[0], gain[1], gain[2]); G.glUniformMatrix4fv(at("uOther4"), 1, false, otherMatrix, 0); quad()
    }
    /** One more frame of a long exposure: [past] and the picture make [next]. */
    fun trace(texture: Int, matrix: FloatArray, upright: Float, past: Sheet, next: Sheet, how: Float, count: Int) {
        next.use(); use("trace"); geometry(Stroke(texture, matrix, upright).apply { whole = true }, next.width, next.height); bind(0, kind, texture, "uPic"); bind(1, G.GL_TEXTURE_2D, past.texture, "uPast"); G.glUniform2f(at("uHow"), how, 0f); G.glUniform1f(at("uCount"), count.toFloat()); quad()
    }
    /** Adds one frame of a series to [sum], moved by [dx], [dy] of its size. */
    fun merge(frame: Int, first: Int, matrix: FloatArray, dx: Float, dy: Float, strict: Float, sum: Sheet) {
        sum.use(); use("merge"); geometry(Stroke(frame, matrix, 1f).apply { whole = true }, sum.width, sum.height); bind(0, kind, frame, "uPic"); bind(1, G.GL_TEXTURE_2D, first, "uFirst")
        G.glUniform2f(at("uShift"), dx, dy); G.glUniform2f(at("uStep"), 2f / sum.width, 2f / sum.height); G.glUniform1f(at("uStrict"), strict); G.glEnable(G.GL_BLEND); G.glBlendFunc(G.GL_ONE, G.GL_ONE); quad(); G.glDisable(G.GL_BLEND)
    }
    /** [around] is a very small copy of the sum. */
    fun resolve(sum: Sheet, around: Sheet, lift: Float, colour: Float, sharp: Float, result: Sheet) {
        val plain = FloatArray(16).also { android.opengl.Matrix.setIdentityM(it, 0) }
        result.use(); use("resolve"); geometry(Stroke(sum.texture, plain, 1f).apply { whole = true }, result.width, result.height); bind(0, kind, sum.texture, "uPic"); bind(1, G.GL_TEXTURE_2D, around.texture, "uAround")
        G.glUniform3f(at("uLiftUp"), lift, colour, sharp); G.glUniform2f(at("uStep"), 1f / sum.width, 1f / sum.height); quad()
    }
    fun free() { programs.values.forEach { G.glDeleteProgram(it) }; programs.clear() }

    companion object {
        /** The widest circle of blur, as a part of the short side of the picture. */
        const val REACH = .046f
        const val VERTEX = """attribute vec2 aAt; uniform vec4 uPlace; uniform vec2 uOut; uniform highp vec2 uHold; uniform vec2 uUnhold; uniform highp vec2 uCrop; uniform highp float uFlip; uniform highp mat4 uTurn;
varying vec2 vAt; varying vec2 vTex; varying vec2 vMask; varying vec2 vUp;
vec2 rot(vec2 v, vec2 a) { return vec2(a.x * v.x - a.y * v.y, a.y * v.x + a.x * v.y); }
void main() { vAt = aAt; gl_Position = vec4(rot((uPlace.xy + aAt * uPlace.zw) * 2.0 - 1.0, uOut), 0.0, 1.0);
  vec2 n = rot(vec2((aAt.x - 0.5) * uFlip, aAt.y - 0.5), uHold) * uCrop; vUp = n + 0.5; vMask = rot(n, uUnhold) + 0.5; vTex = (uTurn * vec4(vUp, 0.0, 1.0)).xy; }"""
        const val PAINT = """uniform vec2 uSize; uniform float uRadius; uniform float uRim; uniform float uGraded; uniform vec3 uGain; uniform vec3 uLift; uniform vec4 uTone; uniform vec2 uGrain;
varying vec2 vAt; varying vec2 vTex; varying vec2 vMask; varying vec2 vUp;
#ifdef SOFT
uniform sampler2D uSoft; uniform float uPower;
#endif
#ifdef TOOLS
uniform float uZebra; uniform float uPeak; uniform float uHeat; uniform vec2 uNear;
#endif
float light(vec3 c) { return dot(c, vec3(0.2126, 0.7152, 0.0722)); }
float noise(vec2 p) { vec3 q = fract(vec3(p.xyx) * 0.1031); q += dot(q, q.yzx + 33.33); return fract((q.x + q.y) * q.z); }
#ifdef FX
uniform highp vec2 uHold; uniform highp vec2 uCrop; uniform highp float uFlip; uniform highp mat4 uTurn;
uniform vec3 uShade; uniform vec3 uShine; uniform vec4 uFilmA; uniform vec4 uFilmB; uniform vec3 uFx; uniform vec4 uDate; uniform vec2 uDay;
// uFilmA: split, curve, bloom, halation; uFilmB: colour shift, leak, dust, softness; uFx: kind, amount, colour
vec2 up(vec2 a) { vec2 v = vec2((a.x - 0.5) * uFlip, a.y - 0.5); return vec2(uHold.x * v.x - uHold.y * v.y, uHold.y * v.x + uHold.x * v.y) * uCrop + 0.5; }
vec3 pic(vec2 a) { vec2 u = up(clamp(a, 0.001, 0.999)); vec3 c = texture2D(uPic, (uTurn * vec4(u, 0.0, 1.0)).xy).rgb;
#ifdef SOFT
  vec4 s = texture2D(uSoft, u); c = mix(c, s.rgb, smoothstep(0.04, 0.17, s.a) * uPower);
#endif
  return c; }
vec3 hue(float h) { return clamp(abs(fract(h + vec3(0.0, 0.6667, 0.3333)) * 6.0 - 3.0) - 1.0, 0.0, 1.0); }
float hueOf(vec3 c) { float a = max(c.r, max(c.g, c.b)); float b = min(c.r, min(c.g, c.b)); float d = max(a - b, 0.0001); float h = a == c.r ? (c.g - c.b) / d : a == c.g ? 2.0 + (c.b - c.r) / d : 4.0 + (c.r - c.g) / d; return fract(h / 6.0); }
float slab(vec2 p, vec2 c, vec2 h) { vec2 d = abs(p - c) - h; return 1.0 - smoothstep(0.0, 0.05, max(d.x, d.y)); }
// Seven bars of a camera date; the number is written with them.
float digit(vec2 p, float n) { if (p.x < -0.1 || p.x > 1.1 || p.y < -0.1 || p.y > 2.1) return 0.0; float v = 0.0; vec2 h = vec2(0.33, 0.055); vec2 u = vec2(0.055, 0.38);
  if (n != 1.0 && n != 4.0) v = max(v, slab(p, vec2(0.5, 2.0), h)); if (n != 5.0 && n != 6.0) v = max(v, slab(p, vec2(0.95, 1.5), u)); if (n != 2.0) v = max(v, slab(p, vec2(0.95, 0.5), u));
  if (n != 1.0 && n != 4.0 && n != 7.0) v = max(v, slab(p, vec2(0.5, 0.0), h)); if (n == 0.0 || n == 2.0 || n == 6.0 || n == 8.0) v = max(v, slab(p, vec2(0.05, 0.5), u));
  if (n == 0.0 || n == 4.0 || n == 5.0 || n == 6.0 || n == 8.0 || n == 9.0) v = max(v, slab(p, vec2(0.05, 1.5), u)); if (n != 0.0 && n != 1.0 && n != 7.0) v = max(v, slab(p, vec2(0.5, 1.0), h)); return v; }
vec3 scene(vec2 a) { float kind = uFx.x; float k = uFx.y; vec2 px = 1.0 / uSize; float wide = uSize.x / uSize.y; float small = min(uSize.x, uSize.y) / 720.0;
  if (kind == 1.0) a.x = 0.5 - abs(a.x - 0.5);
  if (kind == 2.0) { vec2 q = (a - 0.5) * vec2(wide, 1.0); float r = length(q); float n = 3.14159265 / 4.0; float t = atan(q.y, q.x); t = abs(mod(t + 0.4, 2.0 * n) - n); a = vec2(cos(t), sin(t)) * r / vec2(wide, 1.0) + 0.5; a = abs(mod(a + 1.0, 2.0) - 1.0); }
  if (kind == 11.0) { vec2 b = vec2(9.0, 9.0) * px * small * (0.6 + k); a = (floor(a / b) + 0.5) * b; }
  if (kind == 12.0) { vec2 q = a - 0.5; a = 0.5 + q * (1.0 - k * 0.55 * smoothstep(0.55, 0.0, length(q * vec2(wide, 1.0) / min(wide, 1.0)))); }
  vec3 c = pic(a);
  if (kind == 3.0) { float d = abs(a.y - 0.46); float r = smoothstep(0.09, 0.42, d) * 15.0 * small * (0.35 + k); vec3 sum = c; float n = 1.0;
    for (int i = 0; i < 40; i++) { float f = float(i) + 0.5; float t = f * 2.39996; vec3 v = pic(a + vec2(cos(t), sin(t)) * sqrt(f / 40.0) * r * px); float w = 1.0 + 3.0 * smoothstep(0.75, 1.0, light(v)); sum += v * w; n += w; } c = sum / n; float l = light(c); c = clamp((mix(vec3(l), c, 1.42) - 0.5) * 1.12 + 0.52, 0.0, 1.0); }
  else if (kind == 4.0) { float d = abs(fract(hueOf(c) - uFx.z + 0.5) - 0.5); float sat = max(c.r, max(c.g, c.b)) - min(c.r, min(c.g, c.b)); float keep = (1.0 - smoothstep(0.05 + 0.05 * k, 0.09 + 0.07 * k, d)) * smoothstep(0.09, 0.22, sat); c = mix(vec3(light(c)) * 0.96, c, keep); }
  else if (kind == 5.0) { float l = smoothstep(0.03, 0.92, light(c)); vec3 lo = hue(uFx.z) * 0.32 + vec3(0.02, 0.02, 0.06); vec3 hi = mix(vec3(1.0), hue(uFx.z + 0.42), 0.42); c = mix(c, mix(lo, hi, l), 0.35 + 0.65 * k); }
  else if (kind == 6.0 || kind == 7.0) { vec2 d = px * small * 1.5; float g00 = light(pic(a - d)); float g22 = light(pic(a + d)); float g20 = light(pic(a + vec2(d.x, -d.y))); float g02 = light(pic(a + vec2(-d.x, d.y))); float g10 = light(pic(a - vec2(0.0, d.y))); float g12 = light(pic(a + vec2(0.0, d.y))); float g01 = light(pic(a - vec2(d.x, 0.0))); float g21 = light(pic(a + vec2(d.x, 0.0)));
    vec2 g = vec2(g20 + 2.0 * g21 + g22 - g00 - 2.0 * g01 - g02, g02 + 2.0 * g12 + g22 - g00 - 2.0 * g10 - g20); float e = length(g);
    if (kind == 6.0) { float l = light(c); vec2 q = a * uSize / small; float line = 0.5 + 0.5 * sin((q.x + q.y) * 0.9 + noise(floor(q * 0.35)) * 1.6); float ink = smoothstep(0.05, 0.42, e * (0.8 + k)) + (1.0 - smoothstep(0.08, 0.55, l)) * 0.55 * line; c = mix(vec3(0.965, 0.95, 0.915), vec3(0.15, 0.15, 0.19), clamp(ink, 0.0, 1.0)) - (noise(floor(q)) - 0.5) * 0.05; }
    else { float t = smoothstep(0.08, 0.5, e * (0.7 + k)); c = c * 0.1 + hue(atan(g.y, g.x) / 6.2831853 + 0.55) * t * 1.15 + vec3(t * t * 0.35); } }
  else if (kind == 8.0) { vec2 q = (a - 0.5) * (0.012 + 0.05 * k); c = vec3(pic(a + q).r, c.g, pic(a - q).b) * 0.72 + vec3(pic(a + q * 2.4 + vec2(0.012 * k, 0.0)).r, pic(a - q * 1.6).g, pic(a - q * 2.6).b) * 0.28; }
  else if (kind == 9.0) { vec3 add = vec3(0.0); for (int j = 0; j < 4; j++) { float t = 0.42 + float(j) * 0.785398; vec2 d = vec2(cos(t), sin(t)) * px * small * (5.0 + 7.0 * k); for (int i = 1; i < 9; i++) { float f = float(i); float w = 1.0 - f / 9.5; vec3 v = pic(a + d * f); vec3 z = pic(a - d * f); add += (v * smoothstep(0.86, 1.0, light(v)) + z * smoothstep(0.86, 1.0, light(z))) * w * w; } } c = 1.0 - (1.0 - c) * (1.0 - clamp(add * 0.17, 0.0, 1.0)); }
  else if (kind == 10.0) { float l = light(c); float n = 5.0; c = c / max(l, 0.02) * (floor(l * n) + 0.5) / n; c = mix(vec3(light(c)), c, 1.6); vec2 q = a * uSize / small; q = vec2(q.x + q.y, q.x - q.y) * 0.11; float dots = 0.5 + 0.25 * (sin(q.x * 6.2831853 * 0.5) + sin(q.y * 6.2831853 * 0.5)); c *= 1.0 - 0.38 * step(dots, (1.0 - l) * 0.95 - 0.12) * (0.5 + 0.5 * k); }
  return clamp(c, 0.0, 1.0); }
vec3 film(vec3 c, vec2 a) { vec2 px = 1.0 / uSize; float small = min(uSize.x, uSize.y) / 720.0; float bloom = uFilmA.z; float halo = uFilmA.w;
  if (uFilmB.x > 0.0) { vec2 q = (a - 0.5) * uFilmB.x; c.r = mix(c.r, pic(a + q).r, 0.85); c.b = mix(c.b, pic(a - q).b, 0.85); }
  if (uFilmB.w > 0.0) { vec2 d = px * small * 2.2 * uFilmB.w; c = c * 0.34 + (pic(a + d) + pic(a - d) + pic(a + vec2(d.x, -d.y)) + pic(a + vec2(-d.x, d.y))) * 0.165; }
  if (bloom + halo > 0.0) { vec3 b = vec3(0.0); float h = 0.0; for (int i = 0; i < 16; i++) { float f = float(i) + 0.5; float t = f * 2.39996; vec3 v = pic(a + vec2(cos(t), sin(t)) * sqrt(f / 16.0) * 26.0 * small * px); float l = smoothstep(0.7, 1.0, light(v)); b += v * l; h += l; } c = 1.0 - (1.0 - c) * (1.0 - clamp(b / 16.0 * bloom, 0.0, 1.0)); c = 1.0 - (1.0 - c) * (1.0 - vec3(0.95, 0.26, 0.07) * clamp(h / 16.0, 0.0, 1.0) * (1.0 - smoothstep(0.75, 1.0, light(c))) * halo); }
  return c; }
vec3 stock(vec3 c, vec2 a) { float l = light(c); c = mix(c, c * mix(uShade, uShine, smoothstep(0.0, 1.0, l)), uFilmA.x); vec3 s = c * c * (3.0 - 2.0 * c); c = mix(c, s, uFilmA.y); float t = uGrain.y;
  if (uFilmB.y > 0.0) { float w = 0.5 + 0.22 * sin(t * 0.7) + 0.1 * sin(t * 1.9); float e = pow(max(0.0, 1.0 - a.x * (1.7 + 0.8 * sin(a.y * 3.0 + w * 3.0))), 2.2) + 0.55 * pow(max(0.0, a.x * 1.5 - 0.72 - 0.25 * a.y), 1.6); c = 1.0 - (1.0 - c) * (1.0 - vec3(1.0, 0.36, 0.1) * clamp(e * uFilmB.y, 0.0, 0.92)); }
  if (uFilmB.z > 0.0) { float n = floor(t * 12.0); vec2 q = a * uSize / min(uSize.x, uSize.y); for (int i = 0; i < 5; i++) { float f = float(i); vec2 o = vec2(noise(vec2(n + f * 7.0, 3.0)), noise(vec2(n + f * 5.0, 11.0))) * uSize / min(uSize.x, uSize.y); float r = 0.0015 + 0.004 * noise(vec2(n, f + 20.0)); vec2 d = q - o; d.x *= 1.0 + 2.0 * noise(vec2(f, n)); c = mix(c, vec3(f < 2.5 ? 0.92 : 0.06), (1.0 - smoothstep(r * 0.6, r, length(d))) * 0.75 * step(noise(vec2(n + 31.0, f)), uFilmB.z)); }
    float x = noise(vec2(floor(t * 3.0), 41.0)); c += (1.0 - smoothstep(0.0, 0.0012, abs(a.x - x - 0.002 * sin(a.y * 9.0)))) * 0.2 * step(0.55, noise(vec2(floor(t * 3.0), 5.0))) * uFilmB.z; }
  return c; }
vec3 stamp(vec3 c, vec2 a) { if (uDate.x < 0.0) return c; float u = min(uSize.x, uSize.y) * 0.019; vec2 p = (a * uSize - vec2(uSize.x - u * 14.6, u * 2.6)) / u; float v = digit(p, uDate.x) + digit(p - vec2(1.5, 0.0), uDate.y) + digit(p - vec2(4.0, 0.0), uDate.z) + digit(p - vec2(5.5, 0.0), uDate.w) + digit(p - vec2(8.6, 0.0), uDay.x) + digit(p - vec2(10.1, 0.0), uDay.y) + slab(p, vec2(7.6, 1.95), vec2(0.05, 0.2)); return mix(c, vec3(1.0, 0.45, 0.1), clamp(v, 0.0, 1.0) * 0.92); }
#endif
void main() {
#ifdef FX
  vec3 c = film(scene(vAt), vAt);
#else
  vec3 c = texture2D(uPic, vTex).rgb;
#ifdef SOFT
  vec4 s = texture2D(uSoft, vUp); float melted = smoothstep(0.04, 0.17, s.a) * uPower; c = mix(c, s.rgb + (noise(floor(vAt * uSize)) - 0.5) * 0.014, melted);
#endif
#endif
  if (uGraded > 0.5) {
    c = pow(max(c * uGain + uLift * (1.0 - c), 0.0), vec3(1.0 / uTone.x)); float l = light(c); c = mix(vec3(l), c, uTone.y); c = (c - 0.5) * uTone.z + 0.5;
#ifdef FX
    c = stock(clamp(c, 0.0, 1.0), vAt);
#endif
    vec2 e = (vAt - 0.5) * vec2(uSize.x / max(uSize.x, uSize.y), uSize.y / max(uSize.x, uSize.y)); c *= 1.0 - uTone.w * smoothstep(0.12, 0.42, dot(e, e) * 1.4);
    if (uGrain.x > 0.0) { vec2 g = vAt * uSize * 720.0 / min(uSize.x, uSize.y); float n = noise(floor(g) + uGrain.y * 97.0) * 0.55 + noise(floor(g * 0.5 + 0.25) + uGrain.y * 53.0) * 0.45; float v = light(clamp(c, 0.0, 1.0)); c += (n - 0.5) * uGrain.x * 1.5 * (0.35 + 2.6 * v * (1.0 - v)); }
#ifdef FX
    c = stamp(c, vAt);
#endif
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
        // The depth map is coarse. Its edges are laid along the edges of the colours, then turned into the size of the blur circle: 0.5 is sharp, more is nearer, less is farther.
        const val FIELD = """uniform sampler2D uMap; uniform vec2 uGrid; uniform vec2 uStep; uniform vec4 uGlass; varying vec2 vTex; varying vec2 vMask; varying vec2 vUp; varying vec2 vAt;
void main() { vec3 c = (texture2D(uPic, vTex + uStep).rgb + texture2D(uPic, vTex - uStep).rgb + texture2D(uPic, vTex + vec2(uStep.x, -uStep.y)).rgb + texture2D(uPic, vTex + vec2(-uStep.x, uStep.y)).rgb) * 0.25;
  vec2 cell = floor(vMask * uGrid) + 0.5; vec2 part = vMask * uGrid - cell; float sum = 0.0; float all = 0.0;
  for (int y = -2; y <= 2; y++) for (int x = -2; x <= 2; x++) { vec2 o = vec2(float(x), float(y)); vec4 s = texture2D(uMap, (cell + o) / uGrid); vec3 d = s.rgb - c; vec2 f = o - part; float w = exp(-dot(f, f) * 0.45 - dot(d, d) * 70.0) + 0.0001; sum += s.a * w; all += w; }
  float d = sum / all - uGlass.x; float r = sign(d) * clamp((abs(d) - uGlass.z) * uGlass.y, 0.0, 1.0); gl_FragColor = vec4(c, 0.5 + 0.498 * r); }"""
        // A lens gathers light: each point spreads over its own circle, nothing sharp leaks into the blur, lamps become discs.
        const val BOKEH = """uniform sampler2D uSource; uniform vec2 uReach; varying vec2 vUp; varying vec2 vTex; varying vec2 vMask; varying vec2 vAt;
void main() { vec4 o = texture2D(uSource, vUp); float own = (o.a - 0.5) * 2.0; float mine = abs(own); vec3 sum = o.rgb * o.rgb * 0.4; float all = 0.4; float veil = 0.0;
  for (int i = 0; i < TAPS; i++) { float n = (float(i) + 0.5) / float(TAPS); float a = (float(i) + 0.5) * 2.39996; float r = sqrt(n); vec4 s = texture2D(uSource, vUp + vec2(cos(a), sin(a)) * r * uReach); float c = (s.a - 0.5) * 2.0; float size = abs(c);
    if (c < own - 0.03) size = min(size, mine); float m = smoothstep(r - 0.09, r + 0.05, size); float l = max(s.r, max(s.g, s.b)); float w = m * (1.0 + 7.0 * smoothstep(0.86, 1.0, l)); sum += s.rgb * s.rgb * w; all += w; if (c > own + 0.08) veil += m; }
  gl_FragColor = vec4(sqrt(sum / all), max(mine, clamp(veil / float(TAPS) * 2.2, 0.0, 1.0) * 0.3)); }"""
        // The circle is made of separate points; a second small circle closes the gaps between them.
        const val SETTLE = """uniform sampler2D uSource; uniform vec2 uReach; varying vec2 vUp; varying vec2 vTex; varying vec2 vMask; varying vec2 vAt;
void main() { vec4 o = texture2D(uSource, vUp); float k = smoothstep(0.03, 0.5, o.a); vec4 sum = o; float all = 1.0; for (int i = 0; i < 12; i++) { float f = float(i) + 0.5; float a = f * 2.39996 + 0.7; vec4 s = texture2D(uSource, vUp + vec2(cos(a), sin(a)) * sqrt(f / 12.0) * uReach * k); float w = 1.0 - smoothstep(0.12, 0.3, abs(s.a - o.a)); sum += s * w; all += w; } gl_FragColor = vec4(sum.rgb / all, o.a); }"""
        // A long exposure grows on the screen: 1 water (the middle of all frames), 2 lights (the brightest wins), 3 an empty square (what stands still wins).
        const val TRACE = """uniform sampler2D uPast; uniform vec2 uHow; uniform float uCount; varying vec2 vTex; varying vec2 vUp; varying vec2 vAt; varying vec2 vMask;
void main() { vec3 c = texture2D(uPic, vTex).rgb; vec3 p = texture2D(uPast, vUp).rgb; float k = 1.0 / uCount; vec3 r;
  if (uCount < 1.5) r = c; else if (uHow.x < 1.5) r = mix(p, c, k); else if (uHow.x < 2.5) { float up = max(c.r, max(c.g, c.b)) - max(p.r, max(p.g, p.b)); r = mix(mix(p, c, k), max(p, c), smoothstep(0.03, 0.12, up)); } else { vec3 s = vec3(max(0.35 / uCount, 0.004)); r = uCount < 8.0 ? mix(p, c, k) : p + clamp(c - p, -s, s); }
  gl_FragColor = vec4(r, 1.0); }"""
        // A panorama is laid strip by strip: ahead of its middle a frame covers, behind it the earlier frames stay.
        const val STRIP = """uniform vec2 uHow; varying vec2 vTex; varying vec2 vUp; varying vec2 vAt; varying vec2 vMask; void main() { float x = uHow.x < 0.0 ? 1.0 - vAt.x : vAt.x; gl_FragColor = vec4(texture2D(uPic, vTex).rgb, uHow.x == 0.0 ? 1.0 : smoothstep(0.44, 0.56, x)); }"""
        // One more person steps into the first photo.
        const val MIXED = """uniform sampler2D uOther; uniform sampler2D uMask; uniform vec3 uGain; uniform mat4 uOther4; varying vec2 vTex; varying vec2 vUp; varying vec2 vAt; varying vec2 vMask; void main() { vec3 a = texture2D(uPic, vTex).rgb; vec3 b = texture2D(uOther, (uOther4 * vec4(vUp, 0.0, 1.0)).xy).rgb * uGain; gl_FragColor = vec4(mix(a, clamp(b, 0.0, 1.0), smoothstep(0.1, 0.9, texture2D(uMask, vMask).r)), 1.0); }"""
        // Night: many frames become one. What moved since the first frame weighs little and leaves no ghosts.
        const val MERGE = """uniform sampler2D uFirst; uniform vec2 uShift; uniform vec2 uStep; uniform float uStrict; varying vec2 vTex; varying vec2 vUp; varying vec2 vAt; varying vec2 vMask;
vec3 around(sampler2D t, vec2 p) { return (texture2D(t, p).rgb * 2.0 + texture2D(t, p + uStep).rgb + texture2D(t, p - uStep).rgb + texture2D(t, p + vec2(uStep.x, -uStep.y)).rgb + texture2D(t, p + vec2(-uStep.x, uStep.y)).rgb) / 6.0; }
void main() { vec2 p = vTex + uShift; vec3 c = texture2D(uPic, p).rgb; vec3 d = around(uPic, p) - around(uFirst, vTex); float w = exp(-dot(d, d) * uStrict); if (p.x < 0.0 || p.y < 0.0 || p.x > 1.0 || p.y > 1.0) w = 0.0; gl_FragColor = vec4(c * w, w); }"""
        // Shadows are lifted by the light around the point, not by the point itself: details keep their contrast.
        const val RESOLVE = """uniform sampler2D uAround; uniform vec3 uLiftUp; uniform vec2 uStep; varying vec2 vTex; varying vec2 vUp; varying vec2 vAt; varying vec2 vMask;
vec3 at(vec2 p) { vec4 s = texture2D(uPic, p); return s.rgb / max(s.a, 0.001); }
void main() { vec3 c = at(vTex); vec3 soft = (at(vTex + vec2(uStep.x, 0.0)) + at(vTex - vec2(uStep.x, 0.0)) + at(vTex + vec2(0.0, uStep.y)) + at(vTex - vec2(0.0, uStep.y))) * 0.25; c += (c - soft) * uLiftUp.z;
  vec4 r = texture2D(uAround, vTex); float l = dot(r.rgb / max(r.a, 0.001), vec3(0.3, 0.59, 0.11)); float g = 1.0 + uLiftUp.x * pow(1.0 - clamp(l, 0.0, 1.0), 3.0); c = max(c, 0.0) * g; float v = dot(c, vec3(0.3, 0.59, 0.11)); c = mix(vec3(v), c, 1.0 + uLiftUp.y); c = c / (1.0 + max(c - 0.8, 0.0)); gl_FragColor = vec4(clamp(c, 0.0, 1.0), 1.0); }"""
    }
}
