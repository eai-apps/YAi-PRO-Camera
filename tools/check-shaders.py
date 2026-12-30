#!/usr/bin/env python3
"""Compiles every shader of Painter.kt and proves that films come out upright for all four ways to hold a phone.
Needs: libegl1 libgles2 libgl1-mesa-dri, pip PyOpenGL numpy."""
import ctypes, math, os, re, sys
os.environ.setdefault('EGL_PLATFORM', 'surfaceless'); os.environ['PYOPENGL_PLATFORM'] = 'egl'; os.environ.setdefault('LIBGL_ALWAYS_SOFTWARE', '1')
import numpy as np
from OpenGL import EGL, GLES2 as G
source = open(os.path.join(os.path.dirname(__file__), '../modules/pro-engine/android/src/main/java/expo/modules/proengine/Painter.kt'), encoding='utf-8').read()
text = {k: v for k, v in re.findall(r'const val (\w+) = """(.*?)"""', source, re.S)}
d = EGL.eglGetDisplay(EGL.EGL_DEFAULT_DISPLAY); EGL.eglInitialize(d, None, None); EGL.eglBindAPI(EGL.EGL_OPENGL_ES_API)
c = (EGL.EGLConfig * 1)(); n = ctypes.c_long(); EGL.eglChooseConfig(d, (ctypes.c_int * 3)(EGL.EGL_RENDERABLE_TYPE, EGL.EGL_OPENGL_ES2_BIT, EGL.EGL_NONE), c, 1, ctypes.byref(n))
x = EGL.eglCreateContext(d, c[0], EGL.EGL_NO_CONTEXT, (ctypes.c_int * 3)(EGL.EGL_CONTEXT_CLIENT_VERSION, 2, EGL.EGL_NONE)); assert EGL.eglMakeCurrent(d, EGL.EGL_NO_SURFACE, EGL.EGL_NO_SURFACE, x)
def program(fragment):
    p = G.glCreateProgram()
    for kind, body in ((G.GL_VERTEX_SHADER, text['VERTEX']), (G.GL_FRAGMENT_SHADER, fragment)):
        s = G.glCreateShader(kind); G.glShaderSource(s, body); G.glCompileShader(s)
        if not G.glGetShaderiv(s, G.GL_COMPILE_STATUS): sys.exit(G.glGetShaderInfoLog(s).decode())
        G.glAttachShader(p, s)
    G.glBindAttribLocation(p, 0, 'aAt'); G.glLinkProgram(p)
    if not G.glGetProgramiv(p, G.GL_LINK_STATUS): sys.exit(G.glGetProgramInfoLog(p).decode())
    return p
flat = 'precision highp float;\nuniform sampler2D uPic;\n'
plain = 'precision highp float;\n'
kinds = {'+'.join(k) or 'plain': flat + ''.join(f'#define {x}\n' for x in k) + text['PAINT'] for k in [[], ['SOFT'], ['TOOLS'], ['FX'], ['SOFT', 'TOOLS'], ['SOFT', 'FX'], ['TOOLS', 'FX'], ['SOFT', 'TOOLS', 'FX']]}
kinds.update({'field': flat + text['FIELD'], 'bokeh': plain + '#define TAPS 48\n' + text['BOKEH'], 'bokeh+': plain + '#define TAPS 176\n' + text['BOKEH'], 'settle': plain + text['SETTLE'], 'merge': flat + text['MERGE'], 'resolve': flat + text['RESOLVE'], 'trace': flat + text['TRACE'], 'strip': flat + text['STRIP'], 'mixed': flat + text['MIXED']})
cut = open(os.path.join(os.path.dirname(__file__), '../modules/pro-engine/android/src/main/java/expo/modules/proengine/Cut.kt'), encoding='utf-8').read()
kinds['cut'] = re.search(r'const val FRAGMENT = """(.*?)"""', cut, re.S)[1].replace('varying vec2 vAt;', 'varying vec2 vAt;')
for name, body in kinds.items(): program(body); print('compiled', name)

def texture(a):
    t = G.glGenTextures(1); G.glBindTexture(G.GL_TEXTURE_2D, t); G.glPixelStorei(G.GL_UNPACK_ALIGNMENT, 1); G.glPixelStorei(G.GL_PACK_ALIGNMENT, 1)
    for k in (G.GL_TEXTURE_MIN_FILTER, G.GL_TEXTURE_MAG_FILTER): G.glTexParameteri(G.GL_TEXTURE_2D, k, G.GL_LINEAR)
    for k in (G.GL_TEXTURE_WRAP_S, G.GL_TEXTURE_WRAP_T): G.glTexParameteri(G.GL_TEXTURE_2D, k, G.GL_CLAMP_TO_EDGE)
    G.glTexImage2D(G.GL_TEXTURE_2D, 0, G.GL_RGBA, a.shape[1], a.shape[0], 0, G.GL_RGBA, G.GL_UNSIGNED_BYTE, a[::-1].tobytes() if True else a); return t
def world(w, h):
    """The scene as people see it: red grows to the right, green upwards, a blue spot in the upper left."""
    a = np.zeros((h, w, 4), np.uint8); a[..., 0] = np.linspace(0, 255, w)[None]; a[..., 1] = np.linspace(255, 0, h)[:, None]; a[..., 3] = 255; a[: h // 4, : w // 4, 2] = 255; return a
p = program(flat + text['PAINT']); G.glUseProgram(p); at = lambda k: G.glGetUniformLocation(p, k)
quad = np.array([0, 0, 1, 0, 0, 1, 1, 1], np.float32)
for hold in (0, 90, 180, 270):
    lying = hold % 180 != 0; w, h = (160, 90) if lying else (90, 160); seen = world(w, h)
    # The phone turned clockwise by "hold" sees the world turned the other way round in its own upright frame.
    own = np.rot90(seen, hold // 90); oh, ow = own.shape[:2]; pic = texture(own)
    out = 0 if lying else 90; fw, fh = 160, 90
    target = texture(np.zeros((fh, fw, 4), np.uint8)); f = G.glGenFramebuffers(1); G.glBindFramebuffer(G.GL_FRAMEBUFFER, f); G.glFramebufferTexture2D(G.GL_FRAMEBUFFER, G.GL_COLOR_ATTACHMENT0, G.GL_TEXTURE_2D, target, 0); G.glViewport(0, 0, fw, fh)
    turn = lambda k, a: G.glUniform2f(at(k), round(math.cos(math.radians(a))), round(math.sin(math.radians(a))))
    G.glUniform4f(at('uPlace'), 0, 0, 1, 1); turn('uOut', out); turn('uHold', hold); turn('uUnhold', 0); G.glUniform2f(at('uCrop'), 1, 1); G.glUniform1f(at('uFlip'), 1); G.glUniformMatrix4fv(at('uTurn'), 1, False, np.eye(4, dtype=np.float32)); G.glUniform2f(at('uSize'), w, h); G.glUniform1f(at('uGraded'), 0); G.glUniform1f(at('uRadius'), 0)
    G.glActiveTexture(G.GL_TEXTURE0); G.glBindTexture(G.GL_TEXTURE_2D, pic); G.glUniform1i(at('uPic'), 0); G.glEnableVertexAttribArray(0); G.glVertexAttribPointer(0, 2, G.GL_FLOAT, False, 0, quad); G.glDrawArrays(G.GL_TRIANGLE_STRIP, 0, 4)
    got = np.frombuffer(G.glReadPixels(0, 0, fw, fh, G.GL_RGBA, G.GL_UNSIGNED_BYTE), np.uint8).reshape(fh, fw, 4)[::-1]
    shown = np.rot90(got, -out // 90); far = np.abs(shown.astype(int) - seen.astype(int)).mean(); print(f'held {hold}: difference {far:.2f}'); assert shown.shape == seen.shape and far < 2, 'the film is turned the wrong way'
print('ok')
