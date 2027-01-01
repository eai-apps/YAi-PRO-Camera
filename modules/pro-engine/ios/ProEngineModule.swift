import AVFoundation
import CoreLocation
import ExpoModulesCore

final class Refusal: Exception, @unchecked Sendable { private let words: String; init(_ e: Error) { words = (e as? Trouble)?.words ?? e.localizedDescription; super.init() }; override var reason: String { words } }

public final class ProEngineModule: Module {
  private func stage() throws -> Stage { guard let s = ProCameraView.current?.stage else { throw Refusal(Trouble("Камера ещё не готова")) }; return s }
  private func tidy<T>(_ f: () async throws -> T) async throws -> T { do { return try await f() } catch let e as Refusal { throw e } catch { throw Refusal(error) } }
  private func file(_ name: String) throws -> URL { let f = try FileManager.default.url(for: .applicationSupportDirectory, in: .userDomainMask, appropriateFor: nil, create: true); return f.appendingPathComponent("\(name).json") }
  private static func kind(_ what: String) -> AVMediaType { what == "CAMERA" ? .video : .audio }

  public func definition() -> ModuleDefinition {
    Name("ProEngine")
    Events("onKey", "onJoin")
    View(ProCameraView.self) {
      Events("onStage")
      Prop("setup") { (v: ProCameraView, m: [String: Any]) in v.setup(Setup(m)) }
      Prop("hand") { (v: ProCameraView, m: [String: Any]) in v.hand(Hand(m)) }
      Prop("look") { (v: ProCameraView, m: [String: Any]) in v.look(Look(m)) }
      Prop("sound") { (v: ProCameraView, m: [String: Any]) in v.hears(Hears(m)) }
      Prop("zoom") { (v: ProCameraView, z: Double) in v.zoom(z) }
      Prop("tilt") { (v: ProCameraView, on: Bool) in v.tilt = on }
      Prop("active") { (v: ProCameraView, on: Bool) in DispatchQueue.main.async { v.active = on } }
    }
    OnAppEntersBackground { DispatchQueue.main.async { ProCameraView.last?.away = true } }
    OnAppEntersForeground { DispatchQueue.main.async { ProCameraView.last?.away = false } }

    AsyncFunction("ask") { (what: [String]) async in for w in what { _ = await AVCaptureDevice.requestAccess(for: ProEngineModule.kind(w)) } }
    Function("granted") { (what: String) in AVCaptureDevice.authorizationStatus(for: ProEngineModule.kind(what)) == .authorized }
    AsyncFunction("report") { () in Lens.report().merging(["skills": ["trace", "over", "series", "pano", "together", "cuts"]]) { $1 } }.runOnQueue(.main)
    AsyncFunction("microphones") { () -> [String] in Array(NSOrderedSet(array: (AVAudioSession.sharedInstance().availableInputs ?? []).map(Stage.title))) as? [String] ?? [] }
    Function("focus") { (x: Double, y: Double, hold: Bool) in DispatchQueue.main.async { if let v = ProCameraView.current { v.stage?.touch(x, y, hold, view: v.bounds.size) } } }
    Function("focusFree") { ProCameraView.current?.stage?.focusFree() }
    AsyncFunction("photo") { (flash: String, keep: Bool) async throws -> [String] in try await self.tidy { try await self.stage().photo(flash, keep: keep) } }
    Function("traceStop") { ProCameraView.current?.stage?.traceStop() }
    Function("place") { (lat: Double?, lon: Double?, alt: Double?) in Gallery.place = lat.flatMap { a in lon.map { CLLocation(coordinate: CLLocationCoordinate2D(latitude: a, longitude: $0), altitude: alt ?? 0, horizontalAccuracy: 30, verticalAccuracy: alt == nil ? -1 : 30, timestamp: Date()) } } }
    AsyncFunction("record") { () async throws in try await self.tidy { try self.stage().record() } }
    AsyncFunction("pause") { () async throws in try await self.tidy { try self.stage().pause() } }
    AsyncFunction("resume") { () async throws in try await self.tidy { try self.stage().resume() } }
    AsyncFunction("stop") { () async throws -> [String] in try await self.tidy { try await self.stage().stop() } }

    AsyncFunction("list") { (limit: Int) in Gallery.list(limit) }
    AsyncFunction("thumb") { (uri: String, side: Int) async throws -> String in try await self.tidy { try await Gallery.thumb(uri, side) } }
    AsyncFunction("remove") { (uris: [String]) async throws -> Int in try await self.tidy { try await Gallery.remove(uris) } }
    AsyncFunction("view") { (uri: String) async throws in try await self.tidy { let f = try await Gallery.export(uri); await Gallery.view(f) } }
    AsyncFunction("share") { (uris: [String]) async throws in try await self.tidy { var files: [URL] = []; for u in uris { files.append(try await Gallery.export(u)) }; await Gallery.share(files) } }
    AsyncFunction("join") { (pieces: [[String: Any]], style: [String: Any]) async throws -> String in try await self.tidy { try await Join.shared.start(pieces.compactMap { $0["uri"] as? String }, style: style) { self.sendEvent("onJoin", ["progress": $0]) } } }
    Function("joinStop") { Join.shared.cancel() }
    Function("freeBytes") { () -> Double in Double((try? URL(fileURLWithPath: NSHomeDirectory()).resourceValues(forKeys: [.volumeAvailableCapacityForImportantUsageKey]))?.volumeAvailableCapacityForImportantUsage ?? 0) }
    AsyncFunction("keys") { (on: Bool) in ProCameraView.listen(on) { [weak self] in self?.sendEvent("onKey", ["key": "shutter"]) } }.runOnQueue(.main)
    AsyncFunction("load") { (name: String) -> String in (try? String(contentsOf: self.file(name), encoding: .utf8)) ?? "" }
    AsyncFunction("save") { (name: String, text: String) in try text.write(to: self.file(name), atomically: true, encoding: .utf8) }
  }
}
