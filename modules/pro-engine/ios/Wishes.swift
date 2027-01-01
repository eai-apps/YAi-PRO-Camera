import Foundation

struct Trouble: LocalizedError { let words: String; init(_ words: String) { self.words = words }; var errorDescription: String? { words } }

/// What the person wants. The names, units and rules are those of Setup.kt; the shared contract is modules/pro-engine/index.ts.
struct Setup {
  private(set) var lens = "", second = "", mode = "photo", width = 1920, height = 1080, fps = 30, hevc = false, mbps = 0.0, shape = 4.0 / 3, every = 1.0, trace = "", seconds = 4.0, series = 1, lift: Float = 0
  private(set) var steady = false, raw = false, sound = false, soft = false, mirror = false
  init(_ m: [String: Any] = [:]) {
    func n(_ k: String, _ d: Double) -> Double { (m[k] as? NSNumber)?.doubleValue ?? d }
    func b(_ k: String) -> Bool { m[k] as? Bool ?? false }
    lens = m["lens"] as? String ?? ""; second = m["second"] as? String ?? ""; mode = m["mode"] as? String ?? "photo"
    width = Int(n("width", 1920)); height = Int(n("height", 1080)); fps = max(1, Int(n("fps", 30))); hevc = m["codec"] as? String == "hevc"; mbps = n("mbps", 0); shape = n("shape", 4.0 / 3); every = max(0.05, n("every", 1)); trace = m["trace"] as? String ?? ""; seconds = min(60, max(0.5, n("seconds", 4))); series = min(12, max(1, Int(n("series", 1)))); lift = Float(min(3, max(0, n("lift", 0))))
    steady = b("steady"); raw = b("raw"); sound = b("sound"); soft = b("soft"); mirror = b("mirror")
  }
  var film: Bool { mode != "photo" }
  /// Painted from the running picture; "together" takes two photos and makes one.
  var live: Bool { !trace.isEmpty && trace != "together" }
  var key: String { [lens, second, mode, "\(width)x\(height)", "\(fps)", "\(steady)"].joined(separator: "|") }
}
struct Hand {
  var iso: Double?, ns: Double?, focus: Double?, kelvin: Double?, tint = 0.0, ev = 0.0, lockLight = false, lockColour = false, torch = false, close = false
  init(_ m: [String: Any] = [:]) {
    func n(_ k: String) -> Double? { (m[k] as? NSNumber)?.doubleValue }
    iso = n("iso"); ns = n("ns"); focus = n("focus"); kelvin = n("kelvin"); tint = n("tint") ?? 0; ev = n("ev") ?? 0
    lockLight = m["lockLight"] as? Bool ?? false; lockColour = m["lockColour"] as? Bool ?? false; torch = m["torch"] as? Bool ?? false; close = m["close"] as? Bool ?? false
  }
}
struct Look {
  static let plain: [Float] = [1, 1, 1, 0, 0, 0, 1, 1, 1, 0, 0]
  var grade = Look.plain, zebra: Float = 0, peak: Float = 0, heat = false, levels = false, melt: Float = 0, layout = "pip", x: Float = 1, y: Float = 0, swapped = false, film = [Float](repeating: 0, count: 16), fx: [Float] = [0, 0, 0]
  var rich: Bool { fx[0] > 0 || film.contains { $0 != 0 } }
  /// margins left, bottom, right, top as parts of the short side, colour rgb, shape of the picture
  var frame = [Float](repeating: 0, count: 8)
  var framed: Bool { frame.contains { $0 != 0 } }
  var changed: Bool { graded || rich || framed }
  /// Where the picture stands inside its frame; the rules are those of Setup.kt.
  func window(_ w: Float, _ h: Float) -> SIMD4<Float> {
    let s = min(w, h); var x = frame[0] * s / w, y = frame[1] * s / h, pw = 1 - x - frame[2] * s / w, ph = 1 - y - frame[3] * s / h
    if frame[7] > 0 { let own = pw * w / (ph * h), to = w > h || frame[7] > 1.9 ? frame[7] : 1 / frame[7]; if own > to { let n = ph * h * to / w; x += (pw - n) / 2; pw = n } else { let n = pw * w / to / h; y += (ph - n) / 2; ph = n } }
    return SIMD4(x, y, pw, ph)
  }
  var graded: Bool { grade != Look.plain }
  init(_ m: [String: Any] = [:]) {
    func n(_ k: String, _ d: Float) -> Float { (m[k] as? NSNumber)?.floatValue ?? d }
    if let g = m["grade"] as? [Any], g.count == 11 { grade = g.map { ($0 as? NSNumber)?.floatValue ?? 0 } }
    if let f = m["film"] as? [Any], f.count == 16 { film = f.map { ($0 as? NSNumber)?.floatValue ?? 0 } }; if let f = m["fx"] as? [Any], f.count == 3 { fx = f.map { ($0 as? NSNumber)?.floatValue ?? 0 } }
    if let f = m["frame"] as? [Any], f.count == 8 { frame = f.map { ($0 as? NSNumber)?.floatValue ?? 0 } } else if film[14] > 0 { frame = [0.06, 0.22, 0.06, 0.06, 0.955, 0.945, 0.915, 0] }
    zebra = n("zebra", 0); peak = n("peak", 0); heat = m["heat"] as? Bool ?? false; levels = m["levels"] as? Bool ?? false; melt = min(1, max(0, n("melt", 0)))
    layout = m["layout"] as? String ?? "pip"; x = min(1, max(0, n("x", 1))); y = min(1, max(0, n("y", 0))); swapped = m["swapped"] as? Bool ?? false
  }
}
struct Hears { var on = false, clean = false, gain: Float = 1, device = ""
  init(_ m: [String: Any] = [:]) { on = m["on"] as? Bool ?? false; clean = m["clean"] as? Bool ?? false; gain = (m["gain"] as? NSNumber)?.floatValue ?? 1; device = m["device"] as? String ?? "" } }
