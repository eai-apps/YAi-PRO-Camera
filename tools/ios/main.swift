import AVFoundation
import Metal
import UIKit
// The engine without a camera, inside a simulator: painted frames go through the real shaders, tape and darkroom.
func check(_ ok: Bool, _ words: String) { print(ok ? "ok \(words)" : "FAILED \(words)"); if !ok { exit(1) } }
func world(_ w: Int, _ h: Int) -> [UInt8] { var a = [UInt8](repeating: 255, count: w * h * 4); for y in 0..<h { for x in 0..<w { let i = (y * w + x) * 4; a[i + 2] = UInt8(x * 255 / (w - 1)); a[i + 1] = UInt8(255 - y * 255 / (h - 1)); a[i] = y < h / 4 && x < w / 4 ? 255 : 0 } }; return a }
/// What a phone turned clockwise by "turns" quarters sees in its own frame: the world turned the other way.
func turned(_ a: [UInt8], _ w: Int, _ h: Int, _ turns: Int) -> ([UInt8], Int, Int) { var a = a, w = w, h = h; for _ in 0..<turns { var b = a; for y in 0..<h { for x in 0..<w { let from = (y * w + x) * 4, to = ((w - 1 - x) * h + y) * 4; for c in 0..<4 { b[to + c] = a[from + c] } } }; a = b; swap(&w, &h) }; return (a, w, h) }
let painter = try Painter(), device = Painter.device!
func texture(_ a: [UInt8], _ w: Int, _ h: Int) -> MTLTexture { let d = MTLTextureDescriptor.texture2DDescriptor(pixelFormat: .bgra8Unorm, width: w, height: h, mipmapped: false); d.usage = [.shaderRead, .renderTarget]; let t = device.makeTexture(descriptor: d)!; t.replace(region: MTLRegionMake2D(0, 0, w, h), mipmapLevel: 0, withBytes: a, bytesPerRow: w * 4); return t }
for hold in [0, 90, 180, 270] { for sensor in [0, 90] {
  let lying = hold % 180 != 0, w = lying ? 160 : 90, h = lying ? 90 : 160, seen = world(w, h)
  let (own, ow, oh) = turned(seen, w, h, hold / 90), (raw, rw, rh) = turned(own, ow, oh, sensor / 90), plate = Plate(y: texture(raw, rw, rh), c: nil, turn: sensor, own: false), out = lying ? 0 : 90
  var buffer: CVPixelBuffer?; CVPixelBufferCreate(nil, 160, 90, kCVPixelFormatType_32BGRA, [kCVPixelBufferMetalCompatibilityKey: true, kCVPixelBufferIOSurfacePropertiesKey: [String: Any]()] as CFDictionary, &buffer)
  let c = painter.queue.makeCommandBuffer()!; painter.paint(c, Stroke(plate: plate, hold: hold, out: out), Look(), on: painter.texture(buffer!, 0, .bgra8Unorm)!, clear: true, seconds: 0); c.commit(); c.waitUntilCompleted()
  CVPixelBufferLockBaseAddress(buffer!, .readOnly); let p = CVPixelBufferGetBaseAddress(buffer!)!.assumingMemoryBound(to: UInt8.self), row = CVPixelBufferGetBytesPerRow(buffer!); var got = [UInt8](); for y in 0..<90 { got.append(contentsOf: UnsafeBufferPointer(start: p + y * row, count: 640)) }; CVPixelBufferUnlockBaseAddress(buffer!, .readOnly)
  // The player turns the file clockwise by "out".
  let (shown, sw, _) = turned(got, 160, 90, out == 0 ? 0 : 3); var far = 0; for i in 0..<shown.count where i % 4 != 3 { far += abs(Int(shown[i]) - Int(seen[i])) }
  check(sw == w && Double(far) / Double(w * h * 3) < 3, "held \(hold), sensor \(sensor): difference \(Double(far) / Double(w * h * 3))")
} }
func film(_ hevc: Bool, _ slow: Double) async throws -> AVURLAsset {
  let tape = try Tape(width: 1280, height: 720, turn: 90, fps: 30, hevc: hevc, mbps: 0, slow: slow, lapse: 0, sound: false, soundSettings: nil), plate = Plate(y: texture(world(90, 160), 90, 160), c: nil, turn: 0, own: false)
  let start = CMTime(value: 100, timescale: 1)
  for i in 0..<90 { let at = start + CMTime(value: CMTimeValue(i), timescale: 30); if i == 30 { tape.pause(at) }; if i == 60 { tape.resume(at) }
    if let t = tape.stamp(at), let b = tape.buffer() { let c = painter.queue.makeCommandBuffer()!; painter.paint(c, Stroke(plate: plate, out: 90), Look(), on: painter.texture(b, 0, .bgra8Unorm)!, clear: true, seconds: 0); c.commit(); c.waitUntilCompleted(); try await Task.sleep(nanoseconds: 15_000_000); tape.add(b, at: t) } }
  let url: URL = try await withCheckedThrowingContinuation { c in tape.finish { c.resume(with: $0) } }; return AVURLAsset(url: url)
}
for (hevc, slow, want) in [(false, 1.0, 2.0), (true, 1.0, 2.0), (false, 4.0, 8.0)] {
  let a = try await film(hevc, slow), length = try await a.load(.duration).seconds, t = try await a.loadTracks(withMediaType: .video)[0], (size, way) = try await t.load(.naturalSize, .preferredTransform)
  check(abs(length - want) < 0.4, "film \(hevc ? "HEVC" : "H.264") lasts \(length) s without the pause"); check(size.width == 1280 && way.b == 1 && way.c == -1, "film stands upright")
}
let d = NSMutableData(), (px, _, _) = turned(world(1200, 1600), 1200, 1600, 0); var data = px
let context = CGContext(data: &data, width: 1200, height: 1600, bitsPerComponent: 8, bytesPerRow: 4800, space: CGColorSpace(name: CGColorSpace.sRGB)!, bitmapInfo: CGImageAlphaInfo.noneSkipFirst.rawValue | CGBitmapInfo.byteOrder32Little.rawValue)!, to = CGImageDestinationCreateWithData(d, "public.jpeg" as CFString, 1, nil)!; CGImageDestinationAddImage(to, context.makeImage()!, nil); CGImageDestinationFinalize(to)
for (shape, w, h) in [(4.0 / 3, 1200, 1600), (1.0, 1200, 1200), (16.0 / 9, 900, 1600)] { let i = UIImage(data: try Darkroom.develop(d as Data, Look(["melt": 0.7, "grade": [1, 1, 1, 0, 0, 0, 1, 0.5, 1.1, 0.2, 0]]), shape: shape))!; check(Int(i.size.width) == w && Int(i.size.height) == h, "photo \(Int(i.size.width)) x \(Int(i.size.height))") }
// A series of one picture gives the same picture; a shaken series is laid back on the first frame.
func jpeg(_ a: [UInt8], _ w: Int, _ h: Int) -> Data { var a = a; let c = CGContext(data: &a, width: w, height: h, bitsPerComponent: 8, bytesPerRow: w * 4, space: CGColorSpace(name: CGColorSpace.sRGB)!, bitmapInfo: CGImageAlphaInfo.noneSkipFirst.rawValue | CGBitmapInfo.byteOrder32Little.rawValue)!, d = NSMutableData(), to = CGImageDestinationCreateWithData(d, "public.jpeg" as CFString, 1, nil)!; CGImageDestinationAddImage(to, c.makeImage()!, [kCGImageDestinationLossyCompressionQuality: 0.95] as CFDictionary); CGImageDestinationFinalize(to); return d as Data }
/// A wall of blocks of different brightness, seen from `left`, `top`.
func wall(_ w: Int, _ h: Int, _ left: Int, _ top: Int, _ block: Int = 12) -> [UInt8] { var a = [UInt8](repeating: 255, count: w * h * 4); for y in 0..<h { for x in 0..<w { let u = (x + left + 4000) / block, v = (y + top + 4000) / block, k = UInt32(truncatingIfNeeded: u &* 374761393 &+ v &* 668265263), n = (k ^ (k >> 13)) &* 1274126177, i = (y * w + x) * 4; let g = UInt8(40 + (n >> 24) % 176); a[i] = g; a[i + 1] = g; a[i + 2] = g } }; return a }
func pixels(_ d: Data) -> ([UInt8], Int, Int) { let i = UIImage(data: d)!.cgImage!; var a = [UInt8](repeating: 0, count: i.width * i.height * 4); let c = CGContext(data: &a, width: i.width, height: i.height, bitsPerComponent: 8, bytesPerRow: i.width * 4, space: CGColorSpace(name: CGColorSpace.sRGB)!, bitmapInfo: CGImageAlphaInfo.noneSkipFirst.rawValue | CGBitmapInfo.byteOrder32Little.rawValue)!; c.draw(i, in: CGRect(x: 0, y: 0, width: i.width, height: i.height)); return (a, i.width, i.height) }
func apart(_ a: Data, _ b: Data) -> Double { let (x, w, h) = pixels(a), (y, _, _) = pixels(b); var far = 0, n = 0; for row in h / 10..<h * 9 / 10 { for col in w / 10..<w * 9 / 10 { far += abs(Int(x[(row * w + col) * 4 + 1]) - Int(y[(row * w + col) * 4 + 1])); n += 1 } }; return Double(far) / Double(n) }
let still = jpeg(wall(960, 1280, 0, 0), 960, 1280), alone = try Darkroom.develop(still, Look(), shape: 4.0 / 3)
for (words, others) in [("same", [still, still, still]), ("shaken", [jpeg(wall(960, 1280, 9, -6), 960, 1280), jpeg(wall(960, 1280, -14, 11), 960, 1280)])] {
  let made = try Darkroom.develop(still, Look(), shape: 4.0 / 3, others: others), far = apart(made, alone); check(far < 6, "series \(words): difference \(far)")
}
let night = try Darkroom.develop(still, Look(), shape: 4.0 / 3, others: [still, still], lift: 1.1); check(UIImage(data: night)!.size == CGSize(width: 960, height: 1280), "night picture")
do { _ = try Darkroom.develop(still, Look(), shape: 4.0 / 3, others: [still], together: true); check(false, "together of two equal photos must refuse") } catch { check((error as? Trouble)?.words.hasPrefix("Не вижу") == true, "together: nobody new, \((error as? Trouble)?.words ?? "\(error)")") }
check(try Blend.ghost(still, mirror: true).hasPrefix("ghost:file://"), "ghost of the first photo")
// The phone turns to the right: the wall goes left in the frame. Blocks of an odd size: every second point is measured,
// and blocks laid exactly on even rows would fit one row off just as well.
for way in [1, -1] {
  let sweep = try Sweep(painter, Plate(y: texture(wall(480, 640, 0, 0, 13), 480, 640), c: nil, turn: 0, own: false), hold: 0, look: Look()) { _ in }
  for i in 0..<60 { try autoreleasepool { try sweep.add(Plate(y: texture(wall(480, 640, way * i * 14, 0, 13), 480, 640), c: nil, turn: 0, own: false)) } }
  let (p, w, h) = pixels(try sweep.picture()); check(w > 900 && h > 560, "panorama \(way): \(w) x \(h)")
  let from = way > 0 ? 14 : 480 - 14 - w, want = wall(w, h, from, 0, 13); var far = 0; for i in stride(from: 1, to: p.count, by: 4) { far += abs(Int(p[i]) - Int(want[i])) }; check(Double(far) / Double(w * h) < 20, "panorama \(way) shows the wall: difference \(Double(far) / Double(w * h))")
}
// Films pass into each other in every way.
let one = try await film(false, 1), two = try await film(false, 1)
for cut in ["", "black", "zoom", "white", "whip", "spin", "glitch"] {
  let url = try await Join.shared.join([one, two], style: ["cut": cut]) { _ in }, made = AVURLAsset(url: url), length = try await made.load(.duration).seconds
  let look = AVAssetImageGenerator(asset: made); look.appliesPreferredTrackTransform = true; look.requestedTimeToleranceBefore = .zero; look.requestedTimeToleranceAfter = .zero
  func mean(_ t: Double) async throws -> Double { let i = try await look.image(at: CMTime(seconds: t, preferredTimescale: 600)).image, (p, w, h) = pixels(UIImage(cgImage: i).pngData()!); var sum = 0; for k in 0..<w * h { sum += Int(p[k * 4]) + Int(p[k * 4 + 1]) + Int(p[k * 4 + 2]) }; return Double(sum) / Double(w * h * 3) }
  let first = try await one.load(.duration).seconds, middle = try await mean(1), splice = try await mean(first + 0.001); check(abs(length - 4) < 0.5, "joined \(cut.isEmpty ? "plain" : cut): \(length) s, light \(middle) and \(splice) at the splice")
  if cut == "white" { check(splice > middle + 60, "the flash is bright") }
  if cut == "black" { check(splice < middle - 40, "the splice goes dark") }
}
print("engine works")
