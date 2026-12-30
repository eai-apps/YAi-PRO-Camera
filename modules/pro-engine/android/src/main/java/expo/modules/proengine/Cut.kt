package expo.modules.proengine

import android.content.Context
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import android.opengl.GLES20 as G

/** The last and first third of a second around a splice: films pass into each other. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class Cut(private val kind: Int, private val enters: Boolean, private val leaves: Boolean, private val lengthUs: Long) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean) = Program(useHdr)
    inner class Program(hdr: Boolean) : BaseGlShaderProgram(hdr, 1) {
        private val gl = GlProgram(VERTEX, FRAGMENT); private var began = -1L; private var shape = 1f
        override fun configure(width: Int, height: Int): Size { shape = width.toFloat() / height; gl.setBufferAttribute("aAt", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE); return Size(width, height) }
        override fun drawFrame(texture: Int, timeUs: Long) {
            // Times may be counted from the first film or from this one: its own first frame is the zero.
            if (began < 0) began = timeUs; val t = timeUs - began; val room = minOf(HALF, lengthUs / 3).toFloat()
            val come = if (enters) (1 - t / room).coerceIn(0f, 1f) else 0f; val go = if (leaves) (1 - (lengthUs - t) / room).coerceIn(0f, 1f) else 0f
            try { gl.use(); gl.setSamplerTexIdUniform("uPic", texture, 0); gl.setFloatsUniform("uHow", floatArrayOf(kind.toFloat(), maxOf(come, go), if (go > come) 1f else -1f, shape)); gl.bindAttributesAndUniforms(); G.glDrawArrays(G.GL_TRIANGLE_STRIP, 0, 4) } catch (e: GlUtil.GlException) { throw VideoFrameProcessingException(e, timeUs) }
        }
        override fun release() { super.release(); runCatching { gl.delete() } }
    }
    companion object {
        /** In the order of the numbers in the shader. */
        val kinds = listOf("black", "white", "zoom", "whip", "spin", "glitch"); private const val HALF = 330_000L
        const val VERTEX = "attribute vec4 aAt; varying vec2 vAt; void main() { gl_Position = aAt; vAt = aAt.xy * 0.5 + 0.5; }"
        const val FRAGMENT = """precision highp float; uniform sampler2D uPic; uniform vec4 uHow; varying vec2 vAt;
vec3 pic(vec2 p) { p = abs(mod(p + 1.0, 2.0) - 1.0); return texture2D(uPic, p).rgb; }
float noise(vec2 p) { return fract(sin(dot(p, vec2(12.9898, 78.233))) * 43758.5453); }
void main() { float k = uHow.x; float p = uHow.y; float e = p * p * (3.0 - 2.0 * p); vec2 c = vAt - 0.5; vec3 o;
  if (p <= 0.0) { gl_FragColor = vec4(texture2D(uPic, vAt).rgb, 1.0); return; }
  if (k < 1.5) o = pic(vAt) * (1.0 - e);
  else if (k < 2.5) o = mix(pic(vAt), vec3(1.0, 0.98, 0.95), p * p);
  else { o = vec3(0.0);
    for (int i = 0; i < 12; i++) { float f = float(i) / 11.0 - 0.5; vec2 q;
      if (k < 3.5) q = 0.5 + c * (uHow.z > 0.0 ? 1.0 - 0.55 * e : 1.0 + 0.5 * e) * (1.0 + f * 0.35 * p);
      else if (k < 4.5) q = vAt + vec2(uHow.z * e * 0.9 + f * 0.5 * p, 0.0);
      else if (k < 5.5) { float a = uHow.z * e * 1.3 + f * 0.7 * p; vec2 d = vec2(c.x * uHow.w, c.y); d = vec2(cos(a) * d.x - sin(a) * d.y, sin(a) * d.x + cos(a) * d.y) * (1.0 - 0.25 * e); q = vec2(d.x / uHow.w, d.y) + 0.5; }
      else { float row = floor(vAt.y * 26.0); float n = noise(vec2(row, floor(p * 9.0))); q = vAt + vec2((n - 0.5) * 0.35 * p * step(0.45, n), 0.0); }
      if (k > 5.5) { float s = 0.03 * p; o = vec3(pic(q + vec2(s, 0.0)).r, pic(q).g, pic(q - vec2(s, 0.0)).b); break; } o += pic(q) / 12.0; } }
  gl_FragColor = vec4(o, 1.0); }"""
    }
}
