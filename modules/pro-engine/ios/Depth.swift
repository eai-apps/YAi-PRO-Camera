import CoreVideo
import Foundation
import Metal
import Vision
#if canImport(onnxruntime_objc)
import onnxruntime_objc
#endif

/// Tells how near every point of a picture is. The rules are those of Depth.kt: change both.
/// Without the model (the engine test is built without pods) people stand near and everything else far.
final class Depth {
  static let quick = 252, photo = 518, calm: Float = 0.075
  static func gain(_ focus: Float, _ open: Float) -> Float { 1.15 / max(0.4, focus) * open }
  struct Found { let map: MTLTexture, focus: Float }
  private let finder = VNGeneratePersonSegmentationRequest()
  private var near: [Float] = [], low: Float = 0, high: Float = 1, first = true
  #if canImport(onnxruntime_objc)
  private let world: ORTEnv, brain: ORTSession
  init() throws {
    let bundle = Bundle(for: Depth.self), inner = bundle.url(forResource: "ProEngineModel", withExtension: "bundle").flatMap(Bundle.init(url:))
    guard let path = (inner ?? bundle).path(forResource: "depth", ofType: "onnx") else { throw Trouble("Телефон не справился с размытием фона") }
    let o = try ORTSessionOptions(); try o.setIntraOpNumThreads(4); try o.setGraphOptimizationLevel(.all); world = try ORTEnv(loggingLevel: .warning); brain = try ORTSession(env: world, modelPath: path, sessionOptions: o)
  }
  private func think(_ input: [Float], _ side: Int, _ mask: [Float]) throws -> [Float] {
    let data = input.withUnsafeBufferPointer { NSMutableData(bytes: $0.baseAddress, length: $0.count * 4) }, n = NSNumber(value: side)
    let out = try brain.run(withInputs: ["image": ORTValue(tensorData: data, elementType: .float, shape: [1, 3, n, n])], outputNames: ["depth"], runOptions: nil); guard let v = out["depth"] else { throw Trouble("Телефон не справился с размытием фона") }
    let d = try v.tensorData() as Data; return d.withUnsafeBytes { Array($0.bindMemory(to: Float.self)) }
  }
  #else
  init() throws {}
  private func think(_ input: [Float], _ side: Int, _ mask: [Float]) throws -> [Float] { mask.map { $0 * 4 } }
  #endif

  static func square(_ side: Int) -> CVPixelBuffer? { var b: CVPixelBuffer?; CVPixelBufferCreate(nil, side, side, kCVPixelFormatType_32BGRA, [kCVPixelBufferMetalCompatibilityKey: true, kCVPixelBufferIOSurfacePropertiesKey: [String: Any]()] as CFDictionary, &b); return b }
  /// `b` is a square upright picture. `aim` is the chosen point of it, from its lower left corner.
  func find(_ b: CVPixelBuffer, aim: SIMD2<Float>?, still: Bool) throws -> Found {
    let side = CVPixelBufferGetWidth(b), n = side * side; if near.count != n { near = [Float](repeating: 0, count: n); first = true }
    let mask = people(b, side, still); CVPixelBufferLockBaseAddress(b, .readOnly); defer { CVPixelBufferUnlockBaseAddress(b, .readOnly) }
    guard let p = CVPixelBufferGetBaseAddress(b)?.assumingMemoryBound(to: UInt8.self), let device = Painter.device else { throw Trouble("Видеочип недоступен") }; let row = CVPixelBufferGetBytesPerRow(b)
    var input = [Float](repeating: 0, count: n * 3), out = [UInt8](repeating: 0, count: n * 4); let mean: [Float] = [0.485, 0.456, 0.406], spread: [Float] = [0.229, 0.224, 0.225]
    for y in 0..<side { for x in 0..<side { let i = y * row + x * 4, k = y * side + x; for c in 0..<3 { let v = p[i + 2 - c]; input[c * n + k] = (Float(v) / 255 - mean[c]) / spread[c]; out[k * 4 + c] = v } } }
    let raw = try think(input, side, mask); guard raw.count >= n else { throw Trouble("Телефон не справился с размытием фона") }
    let order = stride(from: 0, to: n, by: 7).map { raw[$0] }.sorted(), a = order[order.count / 50], z = max(a + 1, order[order.count - 1 - order.count / 50])
    if first || still { low = a; high = z } else { low += (a - low) * 0.25; high += (z - high) * 0.25 }
    for i in 0..<n { let v = min(1, max(0, (raw[i] - low) / (high - low))); near[i] = first || still ? v : near[i] + (v - near[i]) * (abs(v - near[i]) > 0.15 ? 0.85 : 0.5); out[i * 4 + 3] = UInt8(near[i] * 255) }
    first = false
    let d = MTLTextureDescriptor.texture2DDescriptor(pixelFormat: .rgba8Unorm, width: side, height: side, mipmapped: false); guard let t = device.makeTexture(descriptor: d) else { throw Trouble("Видеочипу не хватило памяти") }
    t.replace(region: MTLRegionMake2D(0, 0, side, side), mipmapLevel: 0, withBytes: out, bytesPerRow: side * 4); return Found(map: t, focus: focus(side, mask, aim))
  }
  private func focus(_ side: Int, _ mask: [Float], _ aim: SIMD2<Float>?) -> Float {
    if let aim { let r = max(3, side / 45), cx = min(side - 1 - r, max(r, Int(aim.x * Float(side)))), cy = min(side - 1 - r, max(r, Int((1 - aim.y) * Float(side)))); var own: [Float] = []; for y in (cy - r)...(cy + r) { for x in (cx - r)...(cx + r) { own.append(near[y * side + x]) } }; own.sort(); return own[own.count / 2] }
    let person = mask.reduce(0, +) / Float(max(1, mask.count)) > 0.018; var bins = [Float](repeating: 0, count: 101), all: Float = 0
    for y in stride(from: 0, to: side, by: 2) { for x in stride(from: 0, to: side, by: 2) { let dx = (Float(x) + 0.5) / Float(side) - 0.5, dy = (Float(y) + 0.5) / Float(side) - 0.48, m = max(0, 1 - (dx * dx + dy * dy) * 4.2), k = y * side + x, w = person ? (mask[k] > 0.6 ? 0.15 + m : 0) : m * m * m; bins[Int(near[k] * 100)] += w; all += w } }
    var sum: Float = 0; for i in 0...100 { sum += bins[i]; if sum >= all * (person ? 0.5 : 0.72) { return Float(i) / 100 } }; return 0.5
  }
  private func people(_ b: CVPixelBuffer, _ side: Int, _ still: Bool) -> [Float] {
    var out = [Float](repeating: 0, count: side * side); finder.qualityLevel = still ? .accurate : .balanced; finder.outputPixelFormat = kCVPixelFormatType_OneComponent8
    try? VNImageRequestHandler(cvPixelBuffer: b, orientation: .up).perform([finder]); guard let m = finder.results?.first?.pixelBuffer else { return out }
    CVPixelBufferLockBaseAddress(m, .readOnly); defer { CVPixelBufferUnlockBaseAddress(m, .readOnly) }; let w = CVPixelBufferGetWidth(m), h = CVPixelBufferGetHeight(m), row = CVPixelBufferGetBytesPerRow(m); guard let p = CVPixelBufferGetBaseAddress(m)?.assumingMemoryBound(to: UInt8.self) else { return out }
    for y in 0..<side { for x in 0..<side { out[y * side + x] = Float(p[y * h / side * row + x * w / side]) / 255 } }; return out
  }
}
