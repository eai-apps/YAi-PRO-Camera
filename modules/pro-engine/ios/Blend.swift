import Foundation
import ImageIO
import Metal
import simd

/// Several photos become one: a series against noise, one more person in a group, a panorama.
/// The rules and numbers are those of Darkroom.kt and Stage.kt: change both.
enum Blend {
  struct Loaded { let picture: MTLTexture, width: Int, height: Int, turn: Int, own: Bool, facts: [CFString: Any]?
    var plate: Plate { Plate(y: picture, c: nil, turn: turn, own: own) } }
  /// The pixels as the camera wrote them; the way they are to be turned is told beside them.
  static func load(_ data: Data, limit: Int) throws -> Loaded {
    guard let d = Painter.device, let from = CGImageSourceCreateWithData(data as CFData, nil), let image = CGImageSourceCreateImageAtIndex(from, 0, nil) else { throw Trouble("Снимок не прочитался") }
    let facts = CGImageSourceCopyPropertiesAtIndex(from, 0, nil) as? [CFString: Any], way = facts?[kCGImagePropertyOrientation] as? UInt32 ?? 1, turn = [3: 180, 4: 180, 6: 90, 5: 90, 8: 270, 7: 270][way] ?? 0
    var sample = 1; while max(image.width, image.height) / sample > limit { sample *= 2 }
    // Plain drawing keeps the numbers of the colours; the loader of MetalKit may turn them over.
    let w = image.width / sample, h = image.height / sample; guard let context = CGContext(data: nil, width: w, height: h, bitsPerComponent: 8, bytesPerRow: w * 4, space: CGColorSpace(name: CGColorSpace.sRGB)!, bitmapInfo: CGImageAlphaInfo.noneSkipFirst.rawValue | CGBitmapInfo.byteOrder32Little.rawValue) else { throw Trouble("Видеочипу не хватило памяти") }
    context.draw(image, in: CGRect(x: 0, y: 0, width: w, height: h)); let how = MTLTextureDescriptor.texture2DDescriptor(pixelFormat: .bgra8Unorm, width: w, height: h, mipmapped: false); guard let t = d.makeTexture(descriptor: how), let pixels = context.data else { throw Trouble("Видеочипу не хватило памяти") }
    t.replace(region: MTLRegionMake2D(0, 0, w, h), mipmapLevel: 0, withBytes: pixels, bytesPerRow: w * 4)
    // A mirrored selfie is already noted by the camera: ways 2, 4, 5 and 7.
    return Loaded(picture: t, width: w, height: h, turn: turn, own: [2, 4, 5, 7].contains(way), facts: facts)
  }
  /// Paints and waits until the chip is done.
  static func now(_ painter: Painter, _ work: (MTLCommandBuffer) -> Void) throws {
    guard let c = painter.queue.makeCommandBuffer() else { throw Trouble("Видеочип занят") }; work(c); c.commit(); c.waitUntilCompleted()
    if c.status == .error { throw Trouble("Видеочипу не хватило памяти") }
  }
  private static func sheet(_ painter: Painter, _ w: Int, _ h: Int, _ format: MTLPixelFormat = .bgra8Unorm) throws -> MTLTexture { guard let t = painter.sheet(w, h, format) else { throw Trouble("Видеочипу не хватило памяти") }; return t }

  /// Brightness of every point, the top row first.
  static func grey(_ t: MTLTexture) -> [Int32] {
    var p = [UInt8](repeating: 0, count: t.width * t.height * 4); p.withUnsafeMutableBytes { t.getBytes($0.baseAddress!, bytesPerRow: t.width * 4, from: MTLRegionMake2D(0, 0, t.width, t.height), mipmapLevel: 0) }
    return (0..<t.width * t.height).map { Int32(p[$0 * 4]) + 2 * Int32(p[$0 * 4 + 1]) + Int32(p[$0 * 4 + 2]) }
  }
  /// The move of `b` that fits `a` best, looked for around the guess.
  static func shift(_ a: [Int32], _ b: [Int32], _ w: Int, _ h: Int, _ gx: Int, _ gy: Int, _ reach: Int) -> (Float, Float) {
    a.withUnsafeBufferPointer { a in b.withUnsafeBufferPointer { b in
      func far(_ dx: Int, _ dy: Int) -> Int {
        var sum = 0, n = 0, y = max(4, -dy); let y1 = min(h - 4, h - dy), x0 = max(4, -dx), x1 = min(w - 4, w - dx)
        while y < y1 { var x = x0; while x < x1 { sum += Int(abs(a[y * w + x] - b[(y + dy) * w + x + dx])); n += 1; x += 2 }; y += 2 }
        return n < 500 ? Int.max / 4 : sum * 1000 / n
      }
      var best = Int.max, bx = gx, by = gy
      for y in (gy - reach)...(gy + reach) { for x in (gx - reach)...(gx + reach) { let v = far(x, y); if v < best { best = v; bx = x; by = y } } }
      func part(_ m: Int, _ p: Int) -> Float { let d = Double(m) + Double(p) - 2 * Double(best); return d <= 0 ? 0 : Float(min(0.5, max(-0.5, Double(m - p) / (2 * d)))) }
      return (Float(bx) + part(far(bx - 1, by), far(bx + 1, by)), Float(by) + part(far(bx, by - 1), far(bx, by + 1)))
    } }
  }

  /// How another photo lies over the first one: the whole picture, its middle, single points. The answer is in parts of the picture.
  private struct Fit {
    let painter: Painter, small: MTLTexture, zooms: [Float]; var own: [[Int32]] = []
    init(_ painter: Painter, _ first: Loaded) throws {
      self.painter = painter; small = try Blend.sheet(painter, 320, max(32, Int(320 / (Float(first.width) / Float(first.height))))); zooms = [1, 3, max(3, Float(first.width) / 640)]
      own = try zooms.map { try look(first.picture, $0) }
    }
    func look(_ t: MTLTexture, _ zoom: Float) throws -> [Int32] { try Blend.now(painter) { painter.paint($0, Stroke(plate: Plate(y: t, c: nil, turn: 0, own: false), whole: true, over: zoom), Look(), on: small, clear: true, seconds: 0) }; return Blend.grey(small) }
    func of(_ t: MTLTexture, _ reach: Int) throws -> SIMD2<Float> {
      var d = SIMD2<Float>(0, 0)
      for (level, zoom) in zooms.enumerated() { let unit = SIMD2(1 / (Float(small.width) * zoom), 1 / (Float(small.height) * zoom)), guess = d / unit; let (x, y) = Blend.shift(own[level], try look(t, zoom), small.width, small.height, Int(guess.x.rounded()), Int(guess.y.rounded()), level == 0 ? reach : 6); d = SIMD2(x, y) * unit }
      return d
    }
  }

  /// A series against noise: every frame is laid exactly over the first one, moving things keep only the first frame.
  static func stack(_ painter: Painter, _ first: Loaded, _ others: [Data], limit: Int, lift: Float) throws -> MTLTexture {
    let w = first.width, h = first.height, sum = try sheet(painter, w, h, .rgba16Float)
    try now(painter) { painter.merge($0, first.picture, first: first.picture, shift: SIMD2(0, 0), strict: 0, sum: sum, clear: true) }
    let fit = try Fit(painter, first)
    for data in others { try autoreleasepool { let t = try load(data, limit: limit); guard t.width == w, t.height == h else { return }; let d = try fit.of(t.picture, 12); try now(painter) { painter.merge($0, t.picture, first: first.picture, shift: d, strict: 90, sum: sum, clear: false) } } }
    // A very small copy of the first frame tells how much light is around every point.
    var at = first.picture
    for side in [640, 160, 40] { let s = try sheet(painter, side, max(8, side * h / w)); let from = at; try now(painter) { painter.paint($0, Stroke(plate: Plate(y: from, c: nil, turn: 0, own: false), whole: true), Look(), on: s, clear: true, seconds: 0) }; at = s }
    let result = try sheet(painter, w, h); let around = at; try now(painter) { painter.resolve($0, sum, around: around, lift: lift, colour: lift > 0 ? 0.08 : 0, sharp: 0.35, on: result) }
    return result
  }

  /// Two photos of one place: whoever stands in the second and not in the first steps into the first one.
  /// The newcomer is found by nearness: where he stands, the second picture is nearer than the first.
  /// The answer is upright.
  static func together(_ painter: Painter, _ a: Loaded, _ second: Data, limit: Int) throws -> MTLTexture {
    let b = try load(second, limit: limit); guard a.width == b.width, a.height == b.height, a.turn == b.turn, a.own == b.own else { throw Trouble("Держи телефон так же, как в первый раз") }
    let w = a.width, h = a.height, move = try Fit(painter, a).of(b.picture, 26), moved = try sheet(painter, w, h)
    try now(painter) { painter.shifted($0, b.picture, by: move, on: moved) }
    let side = Depth.photo, n = side * side, depth = try Depth()
    func look(_ t: MTLTexture) throws -> [UInt8] {
      guard let square = Depth.square(side), let on = painter.texture(square, 0, .bgra8Unorm) else { throw Trouble("Видеочипу не хватило памяти") }
      try now(painter) { painter.paint($0, Stroke(plate: Plate(y: t, c: nil, turn: a.turn, own: a.own), whole: true), Look(), on: on, clear: true, seconds: 0) }
      let map = try depth.find(square, aim: nil, still: true).map; var p = [UInt8](repeating: 0, count: n * 4); p.withUnsafeMutableBytes { map.getBytes($0.baseAddress!, bytesPerRow: side * 4, from: MTLRegionMake2D(0, 0, side, side), mipmapLevel: 0) }; return p
    }
    let pa = try look(a.picture), pb = try look(moved)
    func near(_ p: [UInt8], _ i: Int) -> Float { Float(p[i * 4 + 3]) / 255 }
    // The two maps have their own scales: what did not change tells how one becomes the other.
    var k = 1.0, c = 0.0
    for limit in [0.5, 0.25, 0.12, 0.07, 0.05] {
      var m = 0, sx = 0.0, sy = 0.0, xx = 0.0, xy = 0.0
      for i in stride(from: 0, to: n, by: 5) { let x = Double(near(pb, i)), y = Double(near(pa, i)); if abs(k * x + c - y) < limit { m += 1; sx += x; sy += y; xx += x * x; xy += x * y } }
      let d = Double(m) * xx - sx * sx; if m > n / 40, d > 1e-3 { k = min(3, max(0.3, (Double(m) * xy - sx * sy) / d)); c = (sy - k * sx) / Double(m) }
    }
    var mask = [Float](repeating: 0, count: n), gain = [Double](repeating: 0, count: 6)
    for i in 0..<n {
      let more = Float(k) * near(pb, i) + Float(c) - near(pa, i); var other = 0
      for q in 0..<3 { let u = Int(pa[i * 4 + q]), v = Int(pb[i * 4 + q]); other += abs(u - v); if abs(more) < 0.04, (12...243).contains(u), (12...243).contains(v) { gain[q] += Double(u); gain[q + 3] += Double(v) } }
      mask[i] = more > 0.055 && other > 18 ? 1 : 0
    }
    // Specks go away; a person is one large patch.
    let soft = blur(blur(mask, side, 3), side, 3); var seen = [Int](repeating: 0, count: n), sizes = [0], queue = [Int](repeating: 0, count: n)
    for s in 0..<n where soft[s] > 0.5 && seen[s] == 0 {
      let id = sizes.count; var from = 0, to = 1; queue[0] = s; seen[s] = id
      while from < to { let i = queue[from]; from += 1; let x = i % side, y = i / side
        for (nx, ny) in [(x - 1, y), (x + 1, y), (x, y - 1), (x, y + 1)] where nx >= 0 && nx < side && ny >= 0 && ny < side { let j = ny * side + nx; if seen[j] == 0, soft[j] > 0.5 { seen[j] = id; queue[to] = j; to += 1 } } }
      sizes.append(to)
    }
    let large = sizes.max() ?? 0; guard large > n / 220 else { throw Trouble("Не вижу, кто добавился. Сними второй кадр ещё раз") }
    let body = (0..<n).map { seen[$0] > 0 && sizes[seen[$0]] > max(n / 300, large / 12) ? Float(1) : 0 }, wide = blur(blur(body, side, 5), side, 4)
    var out = (0..<n).map { i -> UInt8 in let before = near(pa, i) - (Float(k) * near(pb, i) + Float(c)) > 0.06; return UInt8((before ? 0 : min(1, max(0, (wide[i] - 0.08) / 0.3))) * 255) }
    guard let d = Painter.device else { throw Trouble("Видеочип недоступен") }; let how = MTLTextureDescriptor.texture2DDescriptor(pixelFormat: .r8Unorm, width: side, height: side, mipmapped: false); guard let stencil = d.makeTexture(descriptor: how) else { throw Trouble("Видеочипу не хватило памяти") }
    stencil.replace(region: MTLRegionMake2D(0, 0, side, side), mipmapLevel: 0, withBytes: &out, bytesPerRow: side)
    let lying = a.turn % 180 != 0, result = try sheet(painter, lying ? h : w, lying ? w : h), colour = (0..<3).map { q in gain[q + 3] > 0 ? Float(min(1.6, max(0.6, gain[q] / gain[q + 3]))) : 1 }
    try now(painter) { painter.mixed($0, a.plate, other: moved, mask: stencil, gain: SIMD3(colour[0], colour[1], colour[2]), on: result) }
    return result
  }
  private static func blur(_ a: [Float], _ side: Int, _ r: Int) -> [Float] {
    var t = a, o = a; let k = 1 / Float(2 * r + 1)
    for y in 0..<side { var s: Float = 0; for x in -r...r { s += a[y * side + min(side - 1, max(0, x))] }; for x in 0..<side { t[y * side + x] = s * k; s += a[y * side + min(side - 1, x + r + 1)] - a[y * side + max(0, x - r)] } }
    for x in 0..<side { var s: Float = 0; for y in -r...r { s += t[min(side - 1, max(0, y)) * side + x] }; for y in 0..<side { o[y * side + x] = s * k; s += t[min(side - 1, y + r + 1) * side + x] - t[max(0, y - r) * side + x] } }
    return o
  }

  /// A small upright copy of the first photo, shown over the viewfinder so that the second one is taken from the same spot.
  static func ghost(_ jpeg: Data, mirror: Bool) throws -> String {
    guard let from = CGImageSourceCreateWithData(jpeg as CFData, nil), let small = CGImageSourceCreateThumbnailAtIndex(from, 0, [kCGImageSourceCreateThumbnailFromImageAlways: true, kCGImageSourceCreateThumbnailWithTransform: true, kCGImageSourceThumbnailMaxPixelSize: 1200] as CFDictionary) else { throw Trouble("Снимок не прочитался") }
    var image = small
    if mirror, let c = CGContext(data: nil, width: small.width, height: small.height, bitsPerComponent: 8, bytesPerRow: 0, space: CGColorSpace(name: CGColorSpace.sRGB)!, bitmapInfo: CGImageAlphaInfo.noneSkipFirst.rawValue | CGBitmapInfo.byteOrder32Little.rawValue) {
      c.translateBy(x: CGFloat(small.width), y: 0); c.scaleBy(x: -1, y: 1); c.draw(small, in: CGRect(x: 0, y: 0, width: small.width, height: small.height)); image = c.makeImage() ?? small
    }
    let folder = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
    for old in (try? FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil)) ?? [] where old.lastPathComponent.hasPrefix("ghost") { try? FileManager.default.removeItem(at: old) }
    let file = folder.appendingPathComponent("ghost\(Int(Date().timeIntervalSince1970 * 1000)).jpg")
    guard let to = CGImageDestinationCreateWithURL(file as CFURL, "public.jpeg" as CFString, 1, nil) else { throw Trouble("Не удалось сохранить снимок") }
    CGImageDestinationAddImage(to, image, [kCGImageDestinationLossyCompressionQuality: 0.8] as CFDictionary); guard CGImageDestinationFinalize(to) else { throw Trouble("Не удалось сохранить снимок") }
    return "ghost:" + file.absoluteString
  }
}

/// Panorama: the phone turns, strips of the running picture are laid side by side. Used from one queue only.
final class Sweep {
  let hold: Int, look: Look, give: (Result<Data, Error>) -> Void
  var enough = false
  private let painter: Painter, sheet: MTLTexture, eyes: MTLTexture, frameW: Float
  private var x: Float = 0, y: Float = 0, way: Float = 0, last: [Int32]?, vx = 0, vy = 0, low: Float = 0, high: Float = 0
  private var w: Float { Float(sheet.width) }
  private var h: Float { Float(sheet.height) }
  /// How much of the widest picture is filled, and how far the phone has slipped up or down.
  var done: Double { Double(way == 0 ? 0 : way > 0 ? (x + frameW) / w : 1 - x / w) }
  var tilt: Double { Double(y / h) }

  init(_ painter: Painter, _ plate: Plate, hold: Int, look: Look, give: @escaping (Result<Data, Error>) -> Void) throws {
    self.painter = painter; self.hold = hold; self.look = look; self.give = give
    var pw = plate.turn % 180 != 0 ? plate.y.height : plate.y.width, ph = plate.turn % 180 != 0 ? plate.y.width : plate.y.height; if hold % 180 != 0 { swap(&pw, &ph) }
    let shape = Float(pw) / Float(ph), tall = min(ph, 1800) / 2 * 2; frameW = Float(tall) * shape; let wide = min(8192, Int(frameW * 6)) / 2 * 2, gw = shape < 1 ? 240 : 320
    guard let s = painter.sheet(wide, tall, .bgra8Unorm), let e = painter.sheet(gw, Int(Float(gw) / shape), .bgra8Unorm) else { throw Trouble("Видеочипу не хватило памяти") }; sheet = s; eyes = e
    try Blend.now(painter) { c in let p = MTLRenderPassDescriptor(); p.colorAttachments[0].texture = s; p.colorAttachments[0].loadAction = .clear; p.colorAttachments[0].clearColor = MTLClearColorMake(0, 0, 0, 1); p.colorAttachments[0].storeAction = .store; c.makeRenderCommandEncoder(descriptor: p)?.endEncoding() }
  }
  /// One more frame from the camera.
  func add(_ plate: Plate) throws {
    let frame = Stroke(plate: plate, hold: hold, whole: true)
    try Blend.now(painter) { painter.paint($0, frame, Look(), on: eyes, clear: true, seconds: 0) }
    let now = Blend.grey(eyes); guard let before = last else { last = now; return }
    let (dx, dy) = Blend.shift(before, now, eyes.width, eyes.height, vx, vy, 7); vx = Int(dx.rounded()); vy = Int(dy.rounded())
    // Small steps wait until they add up, so errors do not.
    guard abs(dx) >= 3 || abs(dy) >= 3 else { return }
    last = now; vx = 0; vy = 0; let unit = frameW / Float(eyes.width)
    if way == 0, abs(dx) >= 3 {
      way = dx < 0 ? 1 : -1; x = way > 0 ? 0 : w - frameW; var s = frame; s.place = SIMD4(x / w, 0, frameW / w, 1); try Blend.now(painter) { painter.strip($0, s, way: 0, on: sheet) }
    } else if way != 0 {
      // Rows are counted from the top in the small copy and from the bottom on the sheet.
      x -= dx * unit; y += dy * unit; low = min(low, y); high = max(high, y)
      if dx * way < 0 { var s = frame; s.place = SIMD4(x / w, y / h, frameW / w, 1); try Blend.now(painter) { painter.strip($0, s, way: way, on: sheet) } }
    }
    if way > 0 && x + frameW * 1.05 >= w || way < 0 && x <= frameW * 0.05 || high - low > h * 0.4 { enough = true }
  }
  /// The growing panorama lies over the lower part of the picture on the screen.
  func preview(_ c: MTLCommandBuffer, on target: MTLTexture) {
    var s = Stroke(plate: Plate(y: sheet, c: nil, turn: 0, own: false), whole: true); s.place = SIMD4(0.03, 0.03, 0.94, 0.94 * Float(target.width) * h / w / Float(target.height))
    painter.paint(c, s, Look(), on: target, clear: false, seconds: 0)
  }
  /// What has been laid, cut to the part that has no black edges.
  func picture() throws -> Data {
    guard way != 0 else { throw Trouble("Веди телефон в сторону, а не держи на месте") }
    let from = way > 0 ? 0 : min(w, max(0, x)), to = way > 0 ? min(w, x + frameW) : w, bottom = max(0, high), top = min(h, h + low), ow = Int(to - from) / 2 * 2, oh = Int(top - bottom) / 2 * 2
    guard ow > 100, oh > 100 else { throw Trouble("Не получилось: держи телефон ровнее") }
    guard let c = painter.queue.makeCommandBuffer() else { throw Trouble("Видеочип занят") }
    return try Darkroom.jpeg(width: ow, height: oh, painter: painter, commands: c, facts: nil) { target, c in
      var s = Stroke(plate: Plate(y: sheet, c: nil, turn: 0, own: false), whole: true); s.place = SIMD4(-from / Float(ow), -bottom / Float(oh), w / Float(ow), h / Float(oh)); painter.paint(c, s, look, on: target, clear: true, seconds: 7)
    }
  }
}
