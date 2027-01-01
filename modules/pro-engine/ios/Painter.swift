import AVFoundation
import Metal
import simd

/// Mirrors the uniform block of the shader below, field by field.
struct Uniforms {
  var place = SIMD4<Float>(0, 0, 1, 1), gain = SIMD4<Float>(1, 1, 1, 0), lift = SIMD4<Float>(0, 0, 0, 0), tone = SIMD4<Float>(1, 1, 1, 0)
  var shade = SIMD4<Float>(repeating: 1), shine = SIMD4<Float>(repeating: 1), filmA = SIMD4<Float>(repeating: 0), filmB = SIMD4<Float>(repeating: 0), fx = SIMD4<Float>(repeating: 0), date = SIMD4<Float>(-1, 0, 0, 0), glass = SIMD4<Float>(repeating: 0)
  var out = SIMD2<Float>(1, 0), hold = SIMD2<Float>(1, 0), unhold = SIMD2<Float>(1, 0), crop = SIMD2<Float>(1, 1), size = SIMD2<Float>(1, 1), step = SIMD2<Float>(0, 0), turn = SIMD2<Float>(1, 0), grain = SIMD2<Float>(0, 0), day = SIMD2<Float>(0, 0), grid = SIMD2<Float>(1, 1), reach = SIMD2<Float>(0, 0), how = SIMD2<Float>(1, 1)
  var flip: Float = 1, own: Float = 1, radius: Float = 0, rim: Float = 0, power: Float = 0, zebra: Float = 0, peak: Float = 0, heat: Float = 0, graded: Float = 0, yuv: Float = 0, rich: Float = 0, spare: Float = 0
}
/// A picture on the video chip: two planes of a camera frame or one of a finished photo.
struct Plate { let y: MTLTexture, c: MTLTexture?, /** clockwise turn that puts it upright */ turn: Int, /** selfie, seen as in a mirror */ own: Bool
  var upright: Float { turn % 180 != 0 ? Float(y.height) / Float(y.width) : Float(y.width) / Float(y.height) } }
struct Stroke { var plate: Plate, place = SIMD4<Float>(0, 0, 1, 1), hold = 0, out = 0, flip = false, round: Float = 0, whole = false, tools = false, maskHold = 0, soft: MTLTexture? = nil, power: Float = 0, over: Float = 1 }

/// All painting with Metal. Geometry and colours are those of Painter.kt: change both.
final class Painter {
  static let device = MTLCreateSystemDefaultDevice()
  let queue: MTLCommandQueue, cache: CVMetalTextureCache
  private let paintIt: MTLRenderPipelineState, blendIt: MTLRenderPipelineState, fieldIt: MTLRenderPipelineState, bokehIt: MTLRenderPipelineState, fineIt: MTLRenderPipelineState, settleIt: MTLRenderPipelineState, traceIt: MTLRenderPipelineState, white: MTLTexture
  private let mergeIt: MTLRenderPipelineState, resolveIt: MTLRenderPipelineState, shiftIt: MTLRenderPipelineState, mixedIt: MTLRenderPipelineState, stripIt: MTLRenderPipelineState, spliceIt: MTLRenderPipelineState
  init() throws {
    guard let d = Painter.device, let q = d.makeCommandQueue() else { throw Trouble("Видеочип недоступен") }
    var c: CVMetalTextureCache?; CVMetalTextureCacheCreate(nil, nil, d, nil, &c); guard let c else { throw Trouble("Видеочип недоступен") }
    queue = q; cache = c
    let library = try d.makeLibrary(source: Painter.source, options: nil)
    func pipe(_ fragment: String, _ format: MTLPixelFormat, blend: Bool = false) throws -> MTLRenderPipelineState {
      let p = MTLRenderPipelineDescriptor(); p.vertexFunction = library.makeFunction(name: "corner"); p.fragmentFunction = library.makeFunction(name: fragment); let a = p.colorAttachments[0]!; a.pixelFormat = format
      if blend { a.isBlendingEnabled = true; a.sourceRGBBlendFactor = .sourceAlpha; a.destinationRGBBlendFactor = .oneMinusSourceAlpha; a.sourceAlphaBlendFactor = .one; a.destinationAlphaBlendFactor = .one }
      return try d.makeRenderPipelineState(descriptor: p)
    }
    paintIt = try pipe("paint", .bgra8Unorm); blendIt = try pipe("paint", .bgra8Unorm, blend: true); fieldIt = try pipe("field", .rgba16Float); bokehIt = try pipe("bokeh", .rgba16Float); fineIt = try pipe("bokehFine", .rgba16Float); settleIt = try pipe("settle", .rgba16Float); traceIt = try pipe("trace", .rgba16Float)
    resolveIt = try pipe("resolve", .bgra8Unorm); shiftIt = try pipe("shifted", .bgra8Unorm); mixedIt = try pipe("mixed", .bgra8Unorm); stripIt = try pipe("strip", .bgra8Unorm, blend: true); spliceIt = try pipe("splice", .bgra8Unorm)
    // Frames of a series add up: colour times its weight, and the weight itself.
    let add = MTLRenderPipelineDescriptor(); add.vertexFunction = library.makeFunction(name: "corner"); add.fragmentFunction = library.makeFunction(name: "merge"); let sum = add.colorAttachments[0]!; sum.pixelFormat = .rgba16Float; sum.isBlendingEnabled = true; sum.sourceRGBBlendFactor = .one; sum.destinationRGBBlendFactor = .one; sum.sourceAlphaBlendFactor = .one; sum.destinationAlphaBlendFactor = .one; mergeIt = try d.makeRenderPipelineState(descriptor: add)
    let w = MTLTextureDescriptor.texture2DDescriptor(pixelFormat: .r8Unorm, width: 1, height: 1, mipmapped: false); white = d.makeTexture(descriptor: w)!; var one: UInt8 = 255; white.replace(region: MTLRegionMake2D(0, 0, 1, 1), mipmapLevel: 0, withBytes: &one, bytesPerRow: 1)
  }
  func texture(_ b: CVPixelBuffer, _ plane: Int, _ format: MTLPixelFormat) -> MTLTexture? {
    let planar = CVPixelBufferIsPlanar(b), w = planar ? CVPixelBufferGetWidthOfPlane(b, plane) : CVPixelBufferGetWidth(b), h = planar ? CVPixelBufferGetHeightOfPlane(b, plane) : CVPixelBufferGetHeight(b); var t: CVMetalTexture?
    CVMetalTextureCacheCreateTextureFromImage(nil, cache, b, nil, format, w, h, plane, &t); return t.flatMap(CVMetalTextureGetTexture)
  }
  func plate(_ b: CVPixelBuffer, turn: Int, own: Bool) -> Plate? { guard let y = texture(b, 0, .r8Unorm), let c = texture(b, 1, .rg8Unorm) else { return nil }; return Plate(y: y, c: c, turn: turn, own: own) }
  func sheet(_ w: Int, _ h: Int, _ format: MTLPixelFormat = .rgba16Float) -> MTLTexture? { let d = MTLTextureDescriptor.texture2DDescriptor(pixelFormat: format, width: w, height: h, mipmapped: false); d.usage = [.renderTarget, .shaderRead]; return Painter.device?.makeTexture(descriptor: d) }
  private func turn(_ a: Int) -> SIMD2<Float> { let r = Double(a) * .pi / 180; return SIMD2(Float(cos(r).rounded()), Float(sin(r).rounded())) }

  private func uniforms(_ s: Stroke, _ width: Int, _ height: Int) -> Uniforms {
    var u = Uniforms(); u.place = s.place; u.out = turn(s.out); u.hold = turn(s.hold); u.unhold = turn(-s.maskHold); u.turn = turn(s.plate.turn); u.own = s.plate.own ? -1 : 1; u.flip = s.flip ? -1 : 1; u.yuv = s.plate.c == nil ? 0 : 1
    let fw = Float(s.out % 180 != 0 ? height : width), fh = Float(s.out % 180 != 0 ? width : height), up = s.plate.upright
    var room = s.place.z * fw / (s.place.w * fh); if s.hold % 180 != 0 { room = 1 / room }
    u.crop = (s.whole ? SIMD2(1, 1) : up > room ? SIMD2(room / up, 1) : SIMD2(1, up / room)) / s.over; u.size = SIMD2(s.place.z * fw, s.place.w * fh)
    return u
  }
  private func draw(_ b: MTLCommandBuffer, _ pipe: MTLRenderPipelineState, _ target: MTLTexture, clear: Bool, _ u: Uniforms, _ textures: [MTLTexture?], card: Look? = nil) {
    let p = MTLRenderPassDescriptor(); p.colorAttachments[0].texture = target; p.colorAttachments[0].loadAction = clear ? .clear : .load; p.colorAttachments[0].clearColor = card.map { MTLClearColorMake(Double($0.frame[4]), Double($0.frame[5]), Double($0.frame[6]), 1) } ?? MTLClearColorMake(0, 0, 0, 1); p.colorAttachments[0].storeAction = .store
    guard let e = b.makeRenderCommandEncoder(descriptor: p) else { return }
    var u = u; e.setRenderPipelineState(pipe); e.setVertexBytes(&u, length: MemoryLayout<Uniforms>.stride, index: 0); e.setFragmentBytes(&u, length: MemoryLayout<Uniforms>.stride, index: 0)
    for (i, t) in textures.enumerated() { e.setFragmentTexture(t ?? white, index: i) }
    e.drawPrimitives(type: .triangleStrip, vertexStart: 0, vertexCount: 4); e.endEncoding()
  }
  func paint(_ b: MTLCommandBuffer, _ s: Stroke, _ look: Look, on target: MTLTexture, clear: Bool, seconds: Float) {
    var u = uniforms(s, target.width, target.height); let g = look.grade
    u.graded = look.graded ? 1 : 0; u.gain = SIMD4(g[0], g[1], g[2], 0); u.lift = SIMD4(g[3], g[4], g[5], 0); u.tone = SIMD4(g[6], g[7], g[8], g[9]); u.grain = SIMD2(g[10], seconds.truncatingRemainder(dividingBy: 61))
    let short = Float(min(target.width, target.height)); u.radius = s.round * short; u.rim = s.round > 0 ? short * 0.005 : 0; u.power = s.soft != nil ? s.power : 0; u.step = SIMD2(1.4 / 1080, 1.4 / 1080)
    if look.rich { let f = look.film; u.rich = 1; u.graded = 1; u.shade = SIMD4(f[0], f[1], f[2], 0); u.shine = SIMD4(f[3], f[4], f[5], 0); u.filmA = SIMD4(f[6], f[7], f[8], f[9]); u.filmB = SIMD4(f[10], f[11], f[12], f[13]); u.fx = SIMD4(look.fx[0], look.fx[1], look.fx[2], 0)
      if f[15] > 0 { let c = Calendar(identifier: .gregorian).dateComponents([.day, .month, .year], from: Date()), n = [c.day ?? 1, c.month ?? 1, (c.year ?? 0) % 100].flatMap { [Float($0 / 10), Float($0 % 10)] }; u.date = SIMD4(n[0], n[1], n[2], n[3]); u.day = SIMD2(n[4], n[5]) } }
    if s.tools { u.zebra = look.zebra; u.peak = look.peak; u.heat = look.heat ? 1 : 0 }
    draw(b, s.round > 0 ? blendIt : paintIt, target, clear: clear, u, [s.plate.y, s.plate.c, nil, s.soft], card: look.framed ? look : nil)
  }
  /// The picture through an open lens, see Painter.kt. The answer is left in `field`, upright; its alpha tells how blurred a point is.
  func lens(_ b: MTLCommandBuffer, _ plate: Plate, map: MTLTexture, mapHold: Int, focus: Float, open: Float, field: MTLTexture, second: MTLTexture, fine: Bool) {
    let s = Stroke(plate: plate, whole: true, maskHold: mapHold), w = Float(field.width), h = Float(field.height); var u = uniforms(s, field.width, field.height)
    u.grid = SIMD2(Float(map.width), Float(map.height)); u.step = SIMD2(0.35 / w, 0.35 / h); u.glass = SIMD4(focus, Depth.gain(focus, open), Depth.calm, 0); draw(b, fieldIt, field, clear: true, u, [plate.y, plate.c, map])
    let reach = min(w, h) * 0.046; u.reach = SIMD2(reach / w, reach / h); draw(b, fine ? fineIt : bokehIt, second, clear: true, u, [field])
    let gap = reach * (fine ? 0.13 : 0.25); u.reach = SIMD2(gap / w, gap / h); draw(b, settleIt, field, clear: true, u, [second])
  }
  /// One more frame of a long exposure: `past` and the picture make `next`.
  func trace(_ b: MTLCommandBuffer, _ plate: Plate, past: MTLTexture, next: MTLTexture, how: Float, count: Int) { var u = uniforms(Stroke(plate: plate, whole: true), next.width, next.height); u.how = SIMD2(how, Float(count)); draw(b, traceIt, next, clear: true, u, [plate.y, plate.c, past]) }
  private func same(_ t: MTLTexture) -> Plate { Plate(y: t, c: nil, turn: 0, own: false) }
  /// Adds one frame of a series to `sum`, moved by `shift` parts of its size.
  func merge(_ b: MTLCommandBuffer, _ frame: MTLTexture, first: MTLTexture, shift: SIMD2<Float>, strict: Float, sum: MTLTexture, clear: Bool) {
    var u = uniforms(Stroke(plate: same(frame), whole: true), sum.width, sum.height); u.how = shift; u.step = SIMD2(2 / Float(sum.width), 2 / Float(sum.height)); u.power = strict
    if clear { let p = MTLRenderPassDescriptor(); p.colorAttachments[0].texture = sum; p.colorAttachments[0].loadAction = .clear; p.colorAttachments[0].clearColor = MTLClearColorMake(0, 0, 0, 0); p.colorAttachments[0].storeAction = .store; b.makeRenderCommandEncoder(descriptor: p)?.endEncoding() }
    draw(b, mergeIt, sum, clear: false, u, [frame, nil, first])
  }
  /// `around` is a very small copy of the picture.
  func resolve(_ b: MTLCommandBuffer, _ sum: MTLTexture, around: MTLTexture, lift: Float, colour: Float, sharp: Float, on target: MTLTexture) {
    var u = uniforms(Stroke(plate: same(sum), whole: true), target.width, target.height); u.lift = SIMD4(lift, colour, sharp, 0); u.step = SIMD2(1 / Float(sum.width), 1 / Float(sum.height)); draw(b, resolveIt, target, clear: true, u, [sum, nil, around])
  }
  func shifted(_ b: MTLCommandBuffer, _ picture: MTLTexture, by: SIMD2<Float>, on target: MTLTexture) { var u = uniforms(Stroke(plate: same(picture), whole: true), target.width, target.height); u.how = by; draw(b, shiftIt, target, clear: true, u, [picture]) }
  /// The masked part of `other` steps into `first`; the mask lies upright.
  func mixed(_ b: MTLCommandBuffer, _ first: Plate, other: MTLTexture, mask: MTLTexture, gain: SIMD3<Float>, on target: MTLTexture) { var u = uniforms(Stroke(plate: first, whole: true), target.width, target.height); u.gain = SIMD4(gain.x, gain.y, gain.z, 0); draw(b, mixedIt, target, clear: true, u, [first.y, nil, mask, other]) }
  /// One strip of a panorama laid over what is there already.
  func strip(_ b: MTLCommandBuffer, _ s: Stroke, way: Float, on sheet: MTLTexture) { var u = uniforms(s, sheet.width, sheet.height); u.how = SIMD2(way, 0); draw(b, stripIt, sheet, clear: false, u, [s.plate.y, s.plate.c]) }
  /// A frame of a joined film near its splice; `move` turns and fits the source into the target, in points from the upper left corner.
  func splice(_ b: MTLCommandBuffer, _ source: MTLTexture, move: CGAffineTransform, natural: CGSize, kind: Int, part: Float, way: Float, on target: MTLTexture) {
    var u = uniforms(Stroke(plate: same(source), whole: true), target.width, target.height); let back = move.inverted()
    u.shade = SIMD4(Float(back.a), Float(back.b), Float(back.c), Float(back.d)); u.shine = SIMD4(Float(back.tx), Float(back.ty), Float(natural.width), Float(natural.height))
    u.filmA = SIMD4(Float(kind), part, way, Float(target.width) / Float(target.height)); u.filmB = SIMD4(Float(target.width), Float(target.height), 0, 0); draw(b, spliceIt, target, clear: true, u, [source])
  }
  static let source = """
#include <metal_stdlib>
using namespace metal;
struct U { float4 place, gain, lift, tone, shade, shine, filmA, filmB, fx, date, glass; float2 out, hold, unhold, crop, size, step, turn, grain, day, grid, reach, how; float flip, own, radius, rim, power, zebra, peak, heat, graded, yuv, rich, spare; };
struct V { float4 at [[position]]; float2 local, tex, mask, up; };
static float2 rot(float2 v, float2 a) { return float2(a.x * v.x - a.y * v.y, a.y * v.x + a.x * v.y); }
vertex V corner(uint i [[vertex_id]], constant U &u [[buffer(0)]]) {
  V v; float2 a = float2(i & 1, i >> 1); v.local = a; v.at = float4(rot((u.place.xy + a * u.place.zw) * 2.0 - 1.0, u.out), 0.0, 1.0);
  float2 n = rot(float2((a.x - 0.5) * u.flip, a.y - 0.5), u.hold) * u.crop; float2 m = rot(n, u.unhold); v.up = float2(n.x + 0.5, 0.5 - n.y); v.mask = float2(m.x + 0.5, 0.5 - m.y);
  float2 b = rot(float2(n.x * u.own, n.y), u.turn); v.tex = float2(b.x + 0.5, 0.5 - b.y); return v; }
constexpr sampler smooth_(filter::linear, address::clamp_to_edge);
static float3 pic(texture2d<float> y, texture2d<float> c, float2 p, float yuv) { float4 a = y.sample(smooth_, p); if (yuv < 0.5) return a.rgb; float2 k = c.sample(smooth_, p).rg - 0.5; return clamp(float3(a.r + 1.5748 * k.y, a.r - 0.1873 * k.x - 0.4681 * k.y, a.r + 1.8556 * k.x), 0.0, 1.0); }
static float light(float3 c) { return dot(c, float3(0.2126, 0.7152, 0.0722)); }
static float noise(float2 p) { float3 q = fract(float3(p.xyx) * 0.1031); q += dot(q, q.yzx + 33.33); return fract((q.x + q.y) * q.z); }
static float fmod_(float a, float b) { return a - b * floor(a / b); }
static float2 fmod_(float2 a, float b) { return a - b * floor(a / b); }
struct In { constant U &u; texture2d<float> y, k, soft4; };
// The same road as in "corner", for any point of the frame.
static float3 look_(In I, float2 a) { constant U &u = I.u; a = clamp(a, 0.001, 0.999); float2 n = rot(float2((a.x - 0.5) * u.flip, a.y - 0.5), u.hold) * u.crop; float2 b = rot(float2(n.x * u.own, n.y), u.turn); float3 c = pic(I.y, I.k, float2(b.x + 0.5, 0.5 - b.y), u.yuv);
  if (u.power > 0.0) { float4 s = I.soft4.sample(smooth_, float2(n.x + 0.5, 0.5 - n.y)); c = mix(c, s.rgb, smoothstep(0.04, 0.17, s.a) * u.power); } return c; }
static float3 hue(float h) { return clamp(abs(fract(h + float3(0.0, 0.6667, 0.3333)) * 6.0 - 3.0) - 1.0, 0.0, 1.0); }
static float hueOf(float3 c) { float a = max(c.r, max(c.g, c.b)); float b = min(c.r, min(c.g, c.b)); float d = max(a - b, 0.0001); float h = a == c.r ? (c.g - c.b) / d : a == c.g ? 2.0 + (c.b - c.r) / d : 4.0 + (c.r - c.g) / d; return fract(h / 6.0); }
static float slab(float2 p, float2 c, float2 h) { float2 d = abs(p - c) - h; return 1.0 - smoothstep(0.0, 0.05, max(d.x, d.y)); }
// Seven bars of a camera date; the number is written with them.
static float digit(float2 p, float n) { if (p.x < -0.1 || p.x > 1.1 || p.y < -0.1 || p.y > 2.1) return 0.0; float v = 0.0; float2 h = float2(0.33, 0.055); float2 u = float2(0.055, 0.38);
  if (n != 1.0 && n != 4.0) v = max(v, slab(p, float2(0.5, 2.0), h)); if (n != 5.0 && n != 6.0) v = max(v, slab(p, float2(0.95, 1.5), u)); if (n != 2.0) v = max(v, slab(p, float2(0.95, 0.5), u));
  if (n != 1.0 && n != 4.0 && n != 7.0) v = max(v, slab(p, float2(0.5, 0.0), h)); if (n == 0.0 || n == 2.0 || n == 6.0 || n == 8.0) v = max(v, slab(p, float2(0.05, 0.5), u));
  if (n == 0.0 || n == 4.0 || n == 5.0 || n == 6.0 || n == 8.0 || n == 9.0) v = max(v, slab(p, float2(0.05, 1.5), u)); if (n != 0.0 && n != 1.0 && n != 7.0) v = max(v, slab(p, float2(0.5, 1.0), h)); return v; }
static float3 scene(In I, float2 a) { constant U &u = I.u; float kind = u.fx.x; float k = u.fx.y; float2 px = 1.0 / u.size; float wide = u.size.x / u.size.y; float small = min(u.size.x, u.size.y) / 720.0;
  if (kind == 1.0) a.x = 0.5 - abs(a.x - 0.5);
  if (kind == 2.0) { float2 q = (a - 0.5) * float2(wide, 1.0); float r = length(q); float n = 3.14159265 / 4.0; float t = atan2(q.y, q.x); t = abs(fmod_(t + 0.4, 2.0 * n) - n); a = float2(cos(t), sin(t)) * r / float2(wide, 1.0) + 0.5; a = abs(fmod_(a + 1.0, 2.0) - 1.0); }
  if (kind == 11.0) { float2 b = float2(9.0, 9.0) * px * small * (0.6 + k); a = (floor(a / b) + 0.5) * b; }
  if (kind == 12.0) { float2 q = a - 0.5; a = 0.5 + q * (1.0 - k * 0.55 * smoothstep(0.55, 0.0, length(q * float2(wide, 1.0) / min(wide, 1.0)))); }
  float3 c = look_(I, a);
  if (kind == 3.0) { float d = abs(a.y - 0.46); float r = smoothstep(0.09, 0.42, d) * 15.0 * small * (0.35 + k); float3 sum = c; float n = 1.0;
    for (int i = 0; i < 40; i++) { float f = float(i) + 0.5; float t = f * 2.39996; float3 v = look_(I, a + float2(cos(t), sin(t)) * sqrt(f / 40.0) * r * px); float w = 1.0 + 3.0 * smoothstep(0.75, 1.0, light(v)); sum += v * w; n += w; } c = sum / n; float l = light(c); c = clamp((mix(float3(l), c, 1.42) - 0.5) * 1.12 + 0.52, 0.0, 1.0); }
  else if (kind == 4.0) { float d = abs(fract(hueOf(c) - u.fx.z + 0.5) - 0.5); float sat = max(c.r, max(c.g, c.b)) - min(c.r, min(c.g, c.b)); float keep = (1.0 - smoothstep(0.05 + 0.05 * k, 0.09 + 0.07 * k, d)) * smoothstep(0.09, 0.22, sat); c = mix(float3(light(c)) * 0.96, c, keep); }
  else if (kind == 5.0) { float l = smoothstep(0.03, 0.92, light(c)); float3 lo = hue(u.fx.z) * 0.32 + float3(0.02, 0.02, 0.06); float3 hi = mix(float3(1.0), hue(u.fx.z + 0.42), 0.42); c = mix(c, mix(lo, hi, l), 0.35 + 0.65 * k); }
  else if (kind == 6.0 || kind == 7.0) { float2 d = px * small * 1.5; float g00 = light(look_(I, a - d)); float g22 = light(look_(I, a + d)); float g20 = light(look_(I, a + float2(d.x, -d.y))); float g02 = light(look_(I, a + float2(-d.x, d.y))); float g10 = light(look_(I, a - float2(0.0, d.y))); float g12 = light(look_(I, a + float2(0.0, d.y))); float g01 = light(look_(I, a - float2(d.x, 0.0))); float g21 = light(look_(I, a + float2(d.x, 0.0)));
    float2 g = float2(g20 + 2.0 * g21 + g22 - g00 - 2.0 * g01 - g02, g02 + 2.0 * g12 + g22 - g00 - 2.0 * g10 - g20); float e = length(g);
    if (kind == 6.0) { float l = light(c); float2 q = a * u.size / small; float line = 0.5 + 0.5 * sin((q.x + q.y) * 0.9 + noise(floor(q * 0.35)) * 1.6); float ink = smoothstep(0.05, 0.42, e * (0.8 + k)) + (1.0 - smoothstep(0.08, 0.55, l)) * 0.55 * line; c = mix(float3(0.965, 0.95, 0.915), float3(0.15, 0.15, 0.19), clamp(ink, 0.0, 1.0)) - (noise(floor(q)) - 0.5) * 0.05; }
    else { float t = smoothstep(0.08, 0.5, e * (0.7 + k)); c = c * 0.1 + hue(atan2(g.y, g.x) / 6.2831853 + 0.55) * t * 1.15 + float3(t * t * 0.35); } }
  else if (kind == 8.0) { float2 q = (a - 0.5) * (0.012 + 0.05 * k); c = float3(look_(I, a + q).r, c.g, look_(I, a - q).b) * 0.72 + float3(look_(I, a + q * 2.4 + float2(0.012 * k, 0.0)).r, look_(I, a - q * 1.6).g, look_(I, a - q * 2.6).b) * 0.28; }
  else if (kind == 9.0) { float3 add = float3(0.0); for (int j = 0; j < 4; j++) { float t = 0.42 + float(j) * 0.785398; float2 d = float2(cos(t), sin(t)) * px * small * (5.0 + 7.0 * k); for (int i = 1; i < 9; i++) { float f = float(i); float w = 1.0 - f / 9.5; float3 v = look_(I, a + d * f); float3 z = look_(I, a - d * f); add += (v * smoothstep(0.86, 1.0, light(v)) + z * smoothstep(0.86, 1.0, light(z))) * w * w; } } c = 1.0 - (1.0 - c) * (1.0 - clamp(add * 0.17, 0.0, 1.0)); }
  else if (kind == 10.0) { float l = light(c); float n = 5.0; c = c / max(l, 0.02) * (floor(l * n) + 0.5) / n; c = mix(float3(light(c)), c, 1.6); float2 q = a * u.size / small; q = float2(q.x + q.y, q.x - q.y) * 0.11; float dots = 0.5 + 0.25 * (sin(q.x * 6.2831853 * 0.5) + sin(q.y * 6.2831853 * 0.5)); c *= 1.0 - 0.38 * step(dots, (1.0 - l) * 0.95 - 0.12) * (0.5 + 0.5 * k); }
  return clamp(c, 0.0, 1.0); }
static float3 film(In I, float3 c, float2 a) { constant U &u = I.u; float2 px = 1.0 / u.size; float small = min(u.size.x, u.size.y) / 720.0; float bloom = u.filmA.z; float halo = u.filmA.w;
  if (u.filmB.x > 0.0) { float2 q = (a - 0.5) * u.filmB.x; c.r = mix(c.r, look_(I, a + q).r, 0.85); c.b = mix(c.b, look_(I, a - q).b, 0.85); }
  if (u.filmB.w > 0.0) { float2 d = px * small * 2.2 * u.filmB.w; c = c * 0.34 + (look_(I, a + d) + look_(I, a - d) + look_(I, a + float2(d.x, -d.y)) + look_(I, a + float2(-d.x, d.y))) * 0.165; }
  if (bloom + halo > 0.0) { float3 b = float3(0.0); float h = 0.0; for (int i = 0; i < 16; i++) { float f = float(i) + 0.5; float t = f * 2.39996; float3 v = look_(I, a + float2(cos(t), sin(t)) * sqrt(f / 16.0) * 26.0 * small * px); float l = smoothstep(0.7, 1.0, light(v)); b += v * l; h += l; } c = 1.0 - (1.0 - c) * (1.0 - clamp(b / 16.0 * bloom, 0.0, 1.0)); c = 1.0 - (1.0 - c) * (1.0 - float3(0.95, 0.26, 0.07) * clamp(h / 16.0, 0.0, 1.0) * (1.0 - smoothstep(0.75, 1.0, light(c))) * halo); }
  return c; }
static float3 stock(constant U &u, float3 c, float2 a) { float l = light(c); c = mix(c, c * mix(u.shade.rgb, u.shine.rgb, smoothstep(0.0, 1.0, l)), u.filmA.x); float3 s = c * c * (3.0 - 2.0 * c); c = mix(c, s, u.filmA.y); float t = u.grain.y;
  if (u.filmB.y > 0.0) { float w = 0.5 + 0.22 * sin(t * 0.7) + 0.1 * sin(t * 1.9); float e = pow(max(0.0, 1.0 - a.x * (1.7 + 0.8 * sin(a.y * 3.0 + w * 3.0))), 2.2) + 0.55 * pow(max(0.0, a.x * 1.5 - 0.72 - 0.25 * a.y), 1.6); c = 1.0 - (1.0 - c) * (1.0 - float3(1.0, 0.36, 0.1) * clamp(e * u.filmB.y, 0.0, 0.92)); }
  if (u.filmB.z > 0.0) { float n = floor(t * 12.0); float2 q = a * u.size / min(u.size.x, u.size.y); for (int i = 0; i < 5; i++) { float f = float(i); float2 o = float2(noise(float2(n + f * 7.0, 3.0)), noise(float2(n + f * 5.0, 11.0))) * u.size / min(u.size.x, u.size.y); float r = 0.0015 + 0.004 * noise(float2(n, f + 20.0)); float2 d = q - o; d.x *= 1.0 + 2.0 * noise(float2(f, n)); c = mix(c, float3(f < 2.5 ? 0.92 : 0.06), (1.0 - smoothstep(r * 0.6, r, length(d))) * 0.75 * step(noise(float2(n + 31.0, f)), u.filmB.z)); }
    float x = noise(float2(floor(t * 3.0), 41.0)); c += (1.0 - smoothstep(0.0, 0.0012, abs(a.x - x - 0.002 * sin(a.y * 9.0)))) * 0.2 * step(0.55, noise(float2(floor(t * 3.0), 5.0))) * u.filmB.z; }
  return c; }
static float3 stamp(constant U &u, float3 c, float2 a) { if (u.date.x < 0.0) return c; float unit = min(u.size.x, u.size.y) * 0.019; float2 p = (a * u.size - float2(u.size.x - unit * 14.6, unit * 2.6)) / unit; float v = digit(p, u.date.x) + digit(p - float2(1.5, 0.0), u.date.y) + digit(p - float2(4.0, 0.0), u.date.z) + digit(p - float2(5.5, 0.0), u.date.w) + digit(p - float2(8.6, 0.0), u.day.x) + digit(p - float2(10.1, 0.0), u.day.y) + slab(p, float2(7.6, 1.95), float2(0.05, 0.2)); return mix(c, float3(1.0, 0.45, 0.1), clamp(v, 0.0, 1.0) * 0.92); }
fragment float4 paint(V v [[stage_in]], constant U &u [[buffer(0)]], texture2d<float> y [[texture(0)]], texture2d<float> k [[texture(1)]], texture2d<float> mask [[texture(2)]], texture2d<float> soft4 [[texture(3)]]) {
  float3 c; bool rich = u.rich > 0.5;
  if (rich) { In I = { u, y, k, soft4 }; c = film(I, scene(I, v.local), v.local); }
  else { c = pic(y, k, v.tex, u.yuv); if (u.power > 0.0) { float4 s = soft4.sample(smooth_, v.up); c = mix(c, s.rgb + (noise(floor(v.local * u.size)) - 0.5) * 0.014, smoothstep(0.04, 0.17, s.a) * u.power); } }
  if (u.graded > 0.5) {
    c = pow(max(c * u.gain.rgb + u.lift.rgb * (1.0 - c), 0.0), float3(1.0 / u.tone.x)); float l = light(c); c = mix(float3(l), c, u.tone.y); c = (c - 0.5) * u.tone.z + 0.5;
    if (rich) c = stock(u, clamp(c, 0.0, 1.0), v.local);
    float2 e = (v.local - 0.5) * u.size / max(u.size.x, u.size.y); c *= 1.0 - u.tone.w * smoothstep(0.12, 0.42, dot(e, e) * 1.4);
    if (u.grain.x > 0.0) { float2 g = v.local * u.size * 720.0 / min(u.size.x, u.size.y); float n = noise(floor(g) + u.grain.y * 97.0) * 0.55 + noise(floor(g * 0.5 + 0.25) + u.grain.y * 53.0) * 0.45; float b = light(clamp(c, 0.0, 1.0)); c += (n - 0.5) * u.grain.x * 1.5 * (0.35 + 2.6 * b * (1.0 - b)); }
    if (rich) c = stamp(u, c, v.local);
    c = clamp(c, 0.0, 1.0); }
  float b = light(c);
  if (u.heat > 0.5) c = b < 0.04 ? float3(0.36, 0.0, 0.55) : b < 0.12 ? float3(0.05, 0.25, 0.85) : (b > 0.40 && b < 0.47) ? float3(0.15, 0.75, 0.25) : (b > 0.54 && b < 0.61) ? float3(1.0, 0.55, 0.65) : b > 0.985 ? float3(0.95, 0.05, 0.05) : b > 0.93 ? float3(1.0, 0.85, 0.1) : float3(b);
  if (u.peak > 0.0) { float2 dx = float2(u.step.x, 0.0), dy = float2(0.0, u.step.y); float gx = light(pic(y, k, v.tex + dx, u.yuv)) - light(pic(y, k, v.tex - dx, u.yuv)); float gy = light(pic(y, k, v.tex + dy, u.yuv)) - light(pic(y, k, v.tex - dy, u.yuv)); c = mix(c, float3(1.0, 0.16, 0.12), smoothstep(u.peak, u.peak * 1.7, sqrt(gx * gx + gy * gy))); }
  if (u.zebra > 0.0 && b >= u.zebra) { float w = fmod(v.at.x + v.at.y, 18.0); c = w < 8.0 ? float3(0.05) : float3(0.98); }
  float a = 1.0;
  if (u.radius > 0.0) { float2 q = abs((v.local - 0.5) * u.size) - u.size * 0.5 + u.radius; float d = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - u.radius; c = mix(c, float3(1.0), smoothstep(-u.rim - 1.0, -u.rim, d)); a = 1.0 - smoothstep(-1.0, 0.0, d); }
  return float4(c, a); }
fragment float4 field(V v [[stage_in]], constant U &u [[buffer(0)]], texture2d<float> y [[texture(0)]], texture2d<float> k [[texture(1)]], texture2d<float> map [[texture(2)]]) {
  float2 s = u.step; float3 c = (pic(y, k, v.tex + s, u.yuv) + pic(y, k, v.tex - s, u.yuv) + pic(y, k, v.tex + float2(s.x, -s.y), u.yuv) + pic(y, k, v.tex + float2(-s.x, s.y), u.yuv)) * 0.25;
  float2 cell = floor(v.mask * u.grid) + 0.5, part = v.mask * u.grid - cell; float sum = 0.0, all_ = 0.0;
  for (int j = -2; j <= 2; j++) for (int i = -2; i <= 2; i++) { float2 o = float2(i, j); float4 t = map.sample(smooth_, (cell + o) / u.grid); float3 d = t.rgb - c; float2 f = o - part; float w = exp(-dot(f, f) * 0.45 - dot(d, d) * 70.0) + 0.0001; sum += t.a * w; all_ += w; }
  float d = sum / all_ - u.glass.x; return float4(c, 0.5 + 0.498 * sign(d) * clamp((abs(d) - u.glass.z) * u.glass.y, 0.0, 1.0)); }
static float4 disc(V v, constant U &u, texture2d<float> from, int taps) {
  float4 o = from.sample(smooth_, v.up); float own = (o.a - 0.5) * 2.0, mine = abs(own); float3 sum = o.rgb * o.rgb * 0.4; float all_ = 0.4, veil = 0.0;
  for (int i = 0; i < taps; i++) { float a = (float(i) + 0.5) * 2.39996, r = sqrt((float(i) + 0.5) / float(taps)); float4 s = from.sample(smooth_, v.up + float2(cos(a), sin(a)) * r * u.reach); float c = (s.a - 0.5) * 2.0, size = abs(c);
    if (c < own - 0.03) size = min(size, mine); float m = smoothstep(r - 0.09, r + 0.05, size), l = max(s.r, max(s.g, s.b)), w = m * (1.0 + 7.0 * smoothstep(0.86, 1.0, l)); sum += s.rgb * s.rgb * w; all_ += w; if (c > own + 0.08) veil += m; }
  return float4(sqrt(sum / all_), max(mine, clamp(veil / float(taps) * 2.2, 0.0, 1.0) * 0.3)); }
fragment float4 bokeh(V v [[stage_in]], constant U &u [[buffer(0)]], texture2d<float> from [[texture(0)]]) { return disc(v, u, from, 64); }
fragment float4 bokehFine(V v [[stage_in]], constant U &u [[buffer(0)]], texture2d<float> from [[texture(0)]]) { return disc(v, u, from, 176); }
fragment float4 settle(V v [[stage_in]], constant U &u [[buffer(0)]], texture2d<float> from [[texture(0)]]) {
  float4 o = from.sample(smooth_, v.up); float k = smoothstep(0.03, 0.5, o.a); float4 sum = o; float all_ = 1.0;
  for (int i = 0; i < 12; i++) { float f = float(i) + 0.5, a = f * 2.39996 + 0.7; float4 s = from.sample(smooth_, v.up + float2(cos(a), sin(a)) * sqrt(f / 12.0) * u.reach * k); float w = 1.0 - smoothstep(0.12, 0.3, abs(s.a - o.a)); sum += s * w; all_ += w; } return float4(sum.rgb / all_, o.a); }
fragment float4 trace(V v [[stage_in]], constant U &u [[buffer(0)]], texture2d<float> y [[texture(0)]], texture2d<float> k [[texture(1)]], texture2d<float> past [[texture(2)]]) {
  float3 c = pic(y, k, v.tex, u.yuv), p = past.sample(smooth_, v.up).rgb; float n = u.how.y, q = 1.0 / n; if (n < 1.5) return float4(c, 1.0); if (u.how.x < 1.5) return float4(mix(p, c, q), 1.0);
  if (u.how.x < 2.5) { float up = max(c.r, max(c.g, c.b)) - max(p.r, max(p.g, p.b)); return float4(mix(mix(p, c, q), max(p, c), smoothstep(0.03, 0.12, up)), 1.0); }
  float3 s = float3(max(0.35 / n, 0.004)); return float4(n < 8.0 ? mix(p, c, q) : p + clamp(c - p, -s, s), 1.0); }
static float3 around(texture2d<float> t, float2 p, float2 s) { return (t.sample(smooth_, p).rgb * 2.0 + t.sample(smooth_, p + s).rgb + t.sample(smooth_, p - s).rgb + t.sample(smooth_, p + float2(s.x, -s.y)).rgb + t.sample(smooth_, p + float2(-s.x, s.y)).rgb) / 6.0; }
// Night: many frames become one. What moved since the first frame weighs little and leaves no ghosts.
fragment float4 merge(V v [[stage_in]], constant U &u [[buffer(0)]], texture2d<float> from [[texture(0)]], texture2d<float> first [[texture(2)]]) {
  float2 p = v.tex + u.how; float3 c = from.sample(smooth_, p).rgb, d = around(from, p, u.step) - around(first, v.tex, u.step); float w = exp(-dot(d, d) * u.power); if (p.x < 0.0 || p.y < 0.0 || p.x > 1.0 || p.y > 1.0) w = 0.0; return float4(c * w, w); }
static float3 share(texture2d<float> t, float2 p) { float4 s = t.sample(smooth_, p); return s.rgb / max(s.a, 0.001); }
// Shadows are lifted by the light around the point, not by the point itself: details keep their contrast.
fragment float4 resolve(V v [[stage_in]], constant U &u [[buffer(0)]], texture2d<float> sum [[texture(0)]], texture2d<float> small [[texture(2)]]) {
  float3 c = share(sum, v.tex); float3 soft = (share(sum, v.tex + float2(u.step.x, 0.0)) + share(sum, v.tex - float2(u.step.x, 0.0)) + share(sum, v.tex + float2(0.0, u.step.y)) + share(sum, v.tex - float2(0.0, u.step.y))) * 0.25; c += (c - soft) * u.lift.z;
  float l = dot(share(small, v.tex), float3(0.3, 0.59, 0.11)); float g = 1.0 + u.lift.x * pow(1.0 - clamp(l, 0.0, 1.0), 3.0); c = max(c, 0.0) * g; float k = dot(c, float3(0.3, 0.59, 0.11)); c = mix(float3(k), c, 1.0 + u.lift.y); c = c / (1.0 + max(c - 0.8, 0.0)); return float4(clamp(c, 0.0, 1.0), 1.0); }
fragment float4 shifted(V v [[stage_in]], constant U &u [[buffer(0)]], texture2d<float> from [[texture(0)]]) { return float4(from.sample(smooth_, v.tex + u.how).rgb, 1.0); }
// One more person steps into the first photo.
fragment float4 mixed(V v [[stage_in]], constant U &u [[buffer(0)]], texture2d<float> first [[texture(0)]], texture2d<float> mask [[texture(2)]], texture2d<float> other [[texture(3)]]) {
  float3 a = first.sample(smooth_, v.tex).rgb, b = clamp(other.sample(smooth_, v.tex).rgb * u.gain.rgb, 0.0, 1.0); return float4(mix(a, b, smoothstep(0.1, 0.9, mask.sample(smooth_, v.up).r)), 1.0); }
fragment float4 strip(V v [[stage_in]], constant U &u [[buffer(0)]], texture2d<float> y [[texture(0)]], texture2d<float> k [[texture(1)]]) {
  float x = u.how.x < 0.0 ? 1.0 - v.local.x : v.local.x; return float4(pic(y, k, v.tex, u.yuv), u.how.x == 0.0 ? 1.0 : smoothstep(0.44, 0.56, x)); }
// A point of the joined picture, counted from the lower left corner as in Cut.kt; beyond the edge it is mirrored.
static float3 shot(constant U &u, texture2d<float> from, float2 p) { p = abs(fmod_(p + 1.0, 2.0) - 1.0); float2 at = float2(p.x, 1.0 - p.y) * u.filmB.xy; float2 s = float2(u.shade.x * at.x + u.shade.z * at.y + u.shine.x, u.shade.y * at.x + u.shade.w * at.y + u.shine.y) / u.shine.zw;
  if (s.x < 0.0 || s.y < 0.0 || s.x > 1.0 || s.y > 1.0) return float3(0.0); return from.sample(smooth_, s).rgb; }
fragment float4 splice(V v [[stage_in]], constant U &u [[buffer(0)]], texture2d<float> from [[texture(0)]]) {
  float k = u.filmA.x, p = u.filmA.y, way = u.filmA.z, wide = u.filmA.w; float e = p * p * (3.0 - 2.0 * p); float2 at = v.local, c = at - 0.5; float3 o;
  if (p <= 0.0) return float4(shot(u, from, at), 1.0);
  if (k < 1.5) o = shot(u, from, at) * (1.0 - e);
  else if (k < 2.5) o = mix(shot(u, from, at), float3(1.0, 0.98, 0.95), p * p);
  else { o = float3(0.0);
    for (int i = 0; i < 12; i++) { float f = float(i) / 11.0 - 0.5; float2 q;
      if (k < 3.5) q = 0.5 + c * (way > 0.0 ? 1.0 - 0.55 * e : 1.0 + 0.5 * e) * (1.0 + f * 0.35 * p);
      else if (k < 4.5) q = at + float2(way * e * 0.9 + f * 0.5 * p, 0.0);
      else if (k < 5.5) { float a = way * e * 1.3 + f * 0.7 * p; float2 d = float2(c.x * wide, c.y); d = float2(cos(a) * d.x - sin(a) * d.y, sin(a) * d.x + cos(a) * d.y) * (1.0 - 0.25 * e); q = float2(d.x / wide, d.y) + 0.5; }
      else { float row = floor(at.y * 26.0); float n = noise(float2(row, floor(p * 9.0))); q = at + float2((n - 0.5) * 0.35 * p * step(0.45, n), 0.0); }
      if (k > 5.5) { float s = 0.03 * p; o = float3(shot(u, from, q + float2(s, 0.0)).r, shot(u, from, q).g, shot(u, from, q - float2(s, 0.0)).b); break; } o += shot(u, from, q) / 12.0; } }
  return float4(o, 1.0); }
"""
}
