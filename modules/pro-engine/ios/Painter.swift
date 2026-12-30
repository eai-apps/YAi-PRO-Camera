import AVFoundation
import Metal
import simd

/// Mirrors the uniform block of the shader below, field by field.
struct Uniforms {
  var place = SIMD4<Float>(0, 0, 1, 1), gain = SIMD4<Float>(1, 1, 1, 0), lift = SIMD4<Float>(0, 0, 0, 0), tone = SIMD4<Float>(1, 1, 1, 0)
  var out = SIMD2<Float>(1, 0), hold = SIMD2<Float>(1, 0), unhold = SIMD2<Float>(1, 0), crop = SIMD2<Float>(1, 1), size = SIMD2<Float>(1, 1), step = SIMD2<Float>(0, 0), turn = SIMD2<Float>(1, 0), grain = SIMD2<Float>(0, 0)
  var flip: Float = 1, own: Float = 1, radius: Float = 0, rim: Float = 0, power: Float = 0, zebra: Float = 0, peak: Float = 0, heat: Float = 0, graded: Float = 0, yuv: Float = 0
}
/// A picture on the video chip: two planes of a camera frame or one of a finished photo.
struct Plate { let y: MTLTexture, c: MTLTexture?, /** clockwise turn that puts it upright */ turn: Int, /** selfie, seen as in a mirror */ own: Bool
  var upright: Float { turn % 180 != 0 ? Float(y.height) / Float(y.width) : Float(y.width) / Float(y.height) } }
struct Stroke { var plate: Plate, place = SIMD4<Float>(0, 0, 1, 1), hold = 0, out = 0, flip = false, round: Float = 0, whole = false, tools = false, mask: MTLTexture? = nil, maskHold = 0, soft: MTLTexture? = nil, power: Float = 0 }

/// All painting with Metal. Geometry and colours are those of Painter.kt: change both.
final class Painter {
  static let device = MTLCreateSystemDefaultDevice()
  let queue: MTLCommandQueue, cache: CVMetalTextureCache
  private let paintIt: MTLRenderPipelineState, blendIt: MTLRenderPipelineState, spreadIt: MTLRenderPipelineState, meltIt: MTLRenderPipelineState, white: MTLTexture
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
    paintIt = try pipe("paint", .bgra8Unorm); blendIt = try pipe("paint", .bgra8Unorm, blend: true); spreadIt = try pipe("spread", .rgba16Float); meltIt = try pipe("melt", .rgba16Float)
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
    u.crop = s.whole ? SIMD2(1, 1) : up > room ? SIMD2(room / up, 1) : SIMD2(1, up / room); u.size = SIMD2(s.place.z * fw, s.place.w * fh)
    return u
  }
  private func draw(_ b: MTLCommandBuffer, _ pipe: MTLRenderPipelineState, _ target: MTLTexture, clear: Bool, _ u: Uniforms, _ textures: [MTLTexture?]) {
    let p = MTLRenderPassDescriptor(); p.colorAttachments[0].texture = target; p.colorAttachments[0].loadAction = clear ? .clear : .load; p.colorAttachments[0].clearColor = MTLClearColorMake(0, 0, 0, 1); p.colorAttachments[0].storeAction = .store
    guard let e = b.makeRenderCommandEncoder(descriptor: p) else { return }
    var u = u; e.setRenderPipelineState(pipe); e.setVertexBytes(&u, length: MemoryLayout<Uniforms>.stride, index: 0); e.setFragmentBytes(&u, length: MemoryLayout<Uniforms>.stride, index: 0)
    for (i, t) in textures.enumerated() { e.setFragmentTexture(t ?? white, index: i) }
    e.drawPrimitives(type: .triangleStrip, vertexStart: 0, vertexCount: 4); e.endEncoding()
  }
  func paint(_ b: MTLCommandBuffer, _ s: Stroke, _ look: Look, on target: MTLTexture, clear: Bool, seconds: Float) {
    var u = uniforms(s, target.width, target.height); let g = look.grade
    u.graded = look.graded ? 1 : 0; u.gain = SIMD4(g[0], g[1], g[2], 0); u.lift = SIMD4(g[3], g[4], g[5], 0); u.tone = SIMD4(g[6], g[7], g[8], g[9]); u.grain = SIMD2(g[10], seconds.truncatingRemainder(dividingBy: 61))
    let short = Float(min(target.width, target.height)); u.radius = s.round * short; u.rim = s.round > 0 ? short * 0.005 : 0; u.power = s.mask != nil && s.soft != nil ? s.power : 0; u.step = SIMD2(1.4 / 1080, 1.4 / 1080)
    if s.tools { u.zebra = look.zebra; u.peak = look.peak; u.heat = look.heat ? 1 : 0 }
    draw(b, s.round > 0 ? blendIt : paintIt, target, clear: clear, u, [s.plate.y, s.plate.c, s.mask, s.soft])
  }
  /// The soft background lies as the phone stands upright.
  func melt(_ b: MTLCommandBuffer, _ plate: Plate, mask: MTLTexture, maskHold: Int, strength: Float, small: MTLTexture, result: MTLTexture) {
    var u = uniforms(Stroke(plate: plate, whole: true, maskHold: maskHold), small.width, small.height); u.step = SIMD2(0.5 / Float(small.width), 0.5 / Float(small.height))
    draw(b, spreadIt, small, clear: true, u, [plate.y, plate.c, mask])
    let reach = Float(min(result.width, result.height)) * 0.032 * (0.35 + 0.65 * strength); u.step = SIMD2(reach / Float(result.width), reach / Float(result.height)); draw(b, meltIt, result, clear: true, u, [small])
  }
  static let source = """
#include <metal_stdlib>
using namespace metal;
struct U { float4 place, gain, lift, tone; float2 out, hold, unhold, crop, size, step, turn, grain; float flip, own, radius, rim, power, zebra, peak, heat, graded, yuv; };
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
fragment float4 paint(V v [[stage_in]], constant U &u [[buffer(0)]], texture2d<float> y [[texture(0)]], texture2d<float> k [[texture(1)]], texture2d<float> mask [[texture(2)]], texture2d<float> soft4 [[texture(3)]]) {
  float3 c = pic(y, k, v.tex, u.yuv);
  if (u.power > 0.0) { float person = smoothstep(0.32, 0.68, mask.sample(smooth_, v.mask).r); float4 s = soft4.sample(smooth_, v.up); float3 far = mix(c, s.rgb / max(s.a, 0.004), smoothstep(0.004, 0.03, s.a)); c = mix(c, far, (1.0 - person) * u.power); }
  if (u.graded > 0.5) {
    c = pow(max(c * u.gain.rgb + u.lift.rgb * (1.0 - c), 0.0), float3(1.0 / u.tone.x)); float l = light(c); c = mix(float3(l), c, u.tone.y); c = (c - 0.5) * u.tone.z + 0.5;
    float2 e = (v.local - 0.5) * u.size / max(u.size.x, u.size.y); c *= 1.0 - u.tone.w * smoothstep(0.12, 0.42, dot(e, e) * 1.4);
    if (u.grain.x > 0.0) c += (noise(floor(v.local * u.size * 720.0 / min(u.size.x, u.size.y)) + u.grain.y * 97.0) - 0.5) * u.grain.x * (1.0 - 0.6 * light(clamp(c, 0.0, 1.0)));
    c = clamp(c, 0.0, 1.0); }
  float b = light(c);
  if (u.heat > 0.5) c = b < 0.04 ? float3(0.36, 0.0, 0.55) : b < 0.12 ? float3(0.05, 0.25, 0.85) : (b > 0.40 && b < 0.47) ? float3(0.15, 0.75, 0.25) : (b > 0.54 && b < 0.61) ? float3(1.0, 0.55, 0.65) : b > 0.985 ? float3(0.95, 0.05, 0.05) : b > 0.93 ? float3(1.0, 0.85, 0.1) : float3(b);
  if (u.peak > 0.0) { float2 dx = float2(u.step.x, 0.0), dy = float2(0.0, u.step.y); float gx = light(pic(y, k, v.tex + dx, u.yuv)) - light(pic(y, k, v.tex - dx, u.yuv)); float gy = light(pic(y, k, v.tex + dy, u.yuv)) - light(pic(y, k, v.tex - dy, u.yuv)); c = mix(c, float3(1.0, 0.16, 0.12), smoothstep(u.peak, u.peak * 1.7, sqrt(gx * gx + gy * gy))); }
  if (u.zebra > 0.0 && b >= u.zebra) { float w = fmod(v.at.x + v.at.y, 18.0); c = w < 8.0 ? float3(0.05) : float3(0.98); }
  float a = 1.0;
  if (u.radius > 0.0) { float2 q = abs((v.local - 0.5) * u.size) - u.size * 0.5 + u.radius; float d = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - u.radius; c = mix(c, float3(1.0), smoothstep(-u.rim - 1.0, -u.rim, d)); a = 1.0 - smoothstep(-1.0, 0.0, d); }
  return float4(c, a); }
fragment float4 spread(V v [[stage_in]], constant U &u [[buffer(0)]], texture2d<float> y [[texture(0)]], texture2d<float> k [[texture(1)]], texture2d<float> mask [[texture(2)]]) {
  float2 s = u.step; float3 c = (pic(y, k, v.tex + s, u.yuv) + pic(y, k, v.tex - s, u.yuv) + pic(y, k, v.tex + float2(s.x, -s.y), u.yuv) + pic(y, k, v.tex + float2(-s.x, s.y), u.yuv)) * 0.25;
  float l = max(c.r, max(c.g, c.b)); float back = (1.0 - smoothstep(0.12, 0.5, mask.sample(smooth_, v.mask).r)) * (0.22 + 0.78 * smoothstep(0.75, 1.0, l)); return float4(c * back, back); }
fragment float4 melt(V v [[stage_in]], constant U &u [[buffer(0)]], texture2d<float> from [[texture(0)]]) {
  float4 sum = float4(0.0); for (int i = 0; i < 32; i++) { float n = float(i) + 0.5; float a = n * 2.39996; sum += from.sample(smooth_, v.up + float2(cos(a), sin(a)) * sqrt(n / 32.0) * u.step); } return sum / 32.0; }
"""
}
