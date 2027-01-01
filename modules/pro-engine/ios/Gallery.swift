import AVFoundation
import CoreLocation
import Photos
import QuickLook
import UIKit

/// Finished work goes to «Photos». The app only remembers which of the pictures there are its own.
enum Gallery {
  private static let book = "taken"
  /// Where the device is, if the person allowed to write it into photos.
  static var place: CLLocation?
  private static var own: [String] { get { UserDefaults.standard.stringArray(forKey: book) ?? [] } set { UserDefaults.standard.set(Array(newValue.suffix(5000)), forKey: book) } }
  private static func allowed() async -> Bool { let s = await PHPhotoLibrary.requestAuthorization(for: .readWrite); return s == .authorized || s == .limited }
  /// Photo with its RAW, or a film. The files are moved, not copied.
  static func save(photo: Data? = nil, raw: Data? = nil, film: URL? = nil) async throws -> String {
    guard await allowed() else { throw Trouble("Нет доступа к «Фото»") }
    var id = "", temp: URL?
    if let raw { let u = FileManager.default.temporaryDirectory.appendingPathComponent("\(UUID().uuidString).dng"); try raw.write(to: u); temp = u }
    try await PHPhotoLibrary.shared().performChanges {
      let r = PHAssetCreationRequest.forAsset(), move = PHAssetResourceCreationOptions(); move.shouldMoveFile = true
      r.location = place
      if let photo { r.addResource(with: .photo, data: photo, options: nil); if let temp { r.addResource(with: .alternatePhoto, fileURL: temp, options: move) } }
      if let film { r.addResource(with: .video, fileURL: film, options: move) }
      id = r.placeholderForCreatedAsset?.localIdentifier ?? ""
    }
    own.append(id); return id
  }
  static func list(_ limit: Int) -> [[String: Any]] {
    let status = PHPhotoLibrary.authorizationStatus(for: .readWrite); guard status == .authorized || status == .limited else { return [] }
    let ids = Array(own.suffix(limit)); if ids.isEmpty { return [] }; var out: [[String: Any]] = []
    PHAsset.fetchAssets(withLocalIdentifiers: ids, options: nil).enumerateObjects { a, _, _ in
      out.append(["uri": a.localIdentifier, "name": PHAssetResource.assetResources(for: a).first?.originalFilename ?? "", "kind": a.mediaType == .video ? "video" : "photo", "at": (a.creationDate?.timeIntervalSince1970 ?? 0) * 1000, "bytes": 0, "width": a.pixelWidth, "height": a.pixelHeight, "ms": a.duration * 1000]) }
    return out.sorted { ($0["at"] as? Double ?? 0) > ($1["at"] as? Double ?? 0) }
  }
  static func asset(_ id: String) throws -> PHAsset { guard let a = PHAsset.fetchAssets(withLocalIdentifiers: [id], options: nil).firstObject else { throw Trouble("Снимок не прочитался") }; return a }
  static func thumb(_ id: String, _ side: Int) async throws -> String {
    let folder = FileManager.default.temporaryDirectory.appendingPathComponent("thumbs"); try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
    let file = folder.appendingPathComponent(id.replacingOccurrences(of: "/", with: "-") + "-\(side).jpg"); if FileManager.default.fileExists(atPath: file.path) { return file.absoluteString }
    let a = try asset(id), how = PHImageRequestOptions(); how.deliveryMode = .highQualityFormat; how.resizeMode = .exact; how.isNetworkAccessAllowed = true
    let image: UIImage? = await withCheckedContinuation { c in PHImageManager.default().requestImage(for: a, targetSize: CGSize(width: side, height: side), contentMode: .aspectFill, options: how) { i, _ in c.resume(returning: i) } }
    guard let data = image?.jpegData(compressionQuality: 0.85) else { throw Trouble("Снимок не прочитался") }; try data.write(to: file); return file.absoluteString
  }
  static func remove(_ ids: [String]) async throws -> Int {
    let all = PHAsset.fetchAssets(withLocalIdentifiers: ids, options: nil); let n = all.count
    do { try await PHPhotoLibrary.shared().performChanges { PHAssetChangeRequest.deleteAssets(all) } } catch let e as PHPhotosError where e.code == .userCancelled { return 0 }
    own.removeAll { ids.contains($0) }; return n
  }
  /// A real file for other apps and for the system's viewer.
  static func export(_ id: String) async throws -> URL {
    let a = try asset(id), all = PHAssetResource.assetResources(for: a); guard let r = all.first(where: { [.fullSizeVideo, .video, .fullSizePhoto, .photo].contains($0.type) }) ?? all.first else { throw Trouble("Снимок не прочитался") }
    let folder = FileManager.default.temporaryDirectory.appendingPathComponent("out"); try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true); let to = folder.appendingPathComponent(r.originalFilename); try? FileManager.default.removeItem(at: to)
    let how = PHAssetResourceRequestOptions(); how.isNetworkAccessAllowed = true; try await PHAssetResourceManager.default().writeData(for: r, toFile: to, options: how); return to
  }
  @MainActor static func top() -> UIViewController? { var c = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.flatMap(\.windows).first { $0.isKeyWindow }?.rootViewController; while let next = c?.presentedViewController { c = next }; return c }
  @MainActor static func share(_ files: [URL]) { guard let c = top() else { return }; let s = UIActivityViewController(activityItems: files, applicationActivities: nil); s.popoverPresentationController?.sourceView = c.view; s.popoverPresentationController?.sourceRect = CGRect(x: c.view.bounds.midX, y: c.view.bounds.maxY - 60, width: 1, height: 1); c.present(s, animated: true) }
  private final class One: NSObject, QLPreviewControllerDataSource { let file: URL; init(_ f: URL) { file = f }; func numberOfPreviewItems(in c: QLPreviewController) -> Int { 1 }; func previewController(_ c: QLPreviewController, previewItemAt i: Int) -> QLPreviewItem { file as NSURL } }
  @MainActor private static var shown: One?
  @MainActor static func view(_ file: URL) { let o = One(file); shown = o; let c = QLPreviewController(); c.dataSource = o; top()?.present(c, animated: true) }
}
/// Several films become one; pieces of other shapes are fitted into the shape of the first one.
final class Join {
  static let shared = Join(); private var running: AVAssetExportSession?
  func start(_ ids: [String], style: [String: Any] = [:], progress: @escaping (Int) -> Void) async throws -> String {
    guard running == nil else { throw Trouble("Склейка уже идёт") }; guard !ids.isEmpty else { throw Trouble("Выбери хотя бы одно видео") }
    var films: [AVAsset] = []
    for id in ids {
      let a = try Gallery.asset(id), how = PHVideoRequestOptions(); how.version = .current; how.isNetworkAccessAllowed = true
      let found: AVAsset? = await withCheckedContinuation { c in PHImageManager.default().requestAVAsset(forVideo: a, options: how) { v, _, _ in c.resume(returning: v) } }
      guard let v = found else { throw Trouble("Склейка не удалась") }; films.append(v)
    }
    return try await Gallery.save(film: try await join(films, style: style, progress: progress))
  }
  /// The films themselves become one file.
  func join(_ films: [AVAsset], style: [String: Any], progress: @escaping (Int) -> Void) async throws -> URL {
    let film = AVMutableComposition(), video = film.addMutableTrack(withMediaType: .video, preferredTrackID: kCMPersistentTrackID_Invalid)!; var sound: AVMutableCompositionTrack?, at = CMTime.zero, size = CGSize.zero, rate: Float = 30, steps: [AVMutableVideoCompositionInstruction] = []
    let cut = style["cut"] as? String ?? "", tune = style["music"] as? String ?? "", loud = (style["loud"] as? NSNumber)?.floatValue ?? 1, own = (style["own"] as? NSNumber)?.floatValue ?? 1
    // "white", "whip", "spin" and "glitch" are painted by the app itself, see Splice.swift.
    let kind = (Splice.kinds.firstIndex(of: cut) ?? -1) + 1, painted = films.count > 1 && ["white", "whip", "spin", "glitch"].contains(cut); var splices: [(CMTimeRange, CGAffineTransform, CGSize)] = []
    for (n, v) in films.enumerated() {
      guard let t = try await v.loadTracks(withMediaType: .video).first else { throw Trouble("Склейка не удалась") }
      let (range, natural, turn, fps) = try await t.load(.timeRange, .naturalSize, .preferredTransform, .nominalFrameRate); try video.insertTimeRange(range, of: t, at: at)
      if let s = try await v.loadTracks(withMediaType: .audio).first { if sound == nil { sound = film.addMutableTrack(withMediaType: .audio, preferredTrackID: kCMPersistentTrackID_Invalid) }; let own = try await s.load(.timeRange); try sound?.insertTimeRange(CMTimeRange(start: own.start, duration: min(own.duration, range.duration)), of: s, at: at) }
      let box = CGRect(origin: .zero, size: natural).applying(turn), shown = CGSize(width: abs(box.width), height: abs(box.height)); if size == .zero { size = shown }; rate = max(rate, fps)
      let k = min(size.width / shown.width, size.height / shown.height), move = turn.concatenating(CGAffineTransform(translationX: -box.minX, y: -box.minY)).concatenating(CGAffineTransform(scaleX: k, y: k)).concatenating(CGAffineTransform(translationX: (size.width - shown.width * k) / 2, y: (size.height - shown.height * k) / 2))
      let step = AVMutableVideoCompositionInstruction(), layer = AVMutableVideoCompositionLayerInstruction(assetTrack: video); layer.setTransform(move, at: at)
      // The last and first third of a second around a splice.
      let half = CMTime(seconds: min(0.33, range.duration.seconds / 3), preferredTimescale: 600), into = CMTimeRange(start: at, duration: half), away = CMTimeRange(start: at + range.duration - half, duration: half), enters = n > 0, leaves = n < films.count - 1
      func near(_ z: CGFloat) -> CGAffineTransform { move.concatenating(CGAffineTransform(translationX: -size.width / 2, y: -size.height / 2)).concatenating(CGAffineTransform(scaleX: z, y: z)).concatenating(CGAffineTransform(translationX: size.width / 2, y: size.height / 2)) }
      if cut == "black" { if enters { layer.setOpacityRamp(fromStartOpacity: 0, toEndOpacity: 1, timeRange: into) }; if leaves { layer.setOpacityRamp(fromStartOpacity: 1, toEndOpacity: 0, timeRange: away) } }
      if cut == "zoom" { if enters { layer.setTransformRamp(fromStart: near(1.5), toEnd: move, timeRange: into) }; if leaves { layer.setTransformRamp(fromStart: move, toEnd: near(1.9), timeRange: away) } }
      step.timeRange = CMTimeRange(start: at, duration: range.duration); step.layerInstructions = [layer]; steps.append(step); splices.append((step.timeRange, move, natural)); at = at + range.duration
    }
    let plan = AVMutableVideoComposition(); plan.renderSize = CGSize(width: (size.width / 2).rounded() * 2, height: (size.height / 2).rounded() * 2); plan.frameDuration = CMTime(value: 1, timescale: CMTimeScale(min(60, rate.rounded()))); plan.instructions = steps
    if painted { plan.customVideoCompositorClass = Splice.self; plan.instructions = splices.enumerated().map { n, s in Splice.Step(s.0, track: video.trackID, move: s.1, natural: s.2, kind: kind, enters: n > 0, leaves: n < splices.count - 1) } }
    guard let out = AVAssetExportSession(asset: film, presetName: AVAssetExportPresetHighestQuality) else { throw Trouble("Склейка не удалась") }
    let to = FileManager.default.temporaryDirectory.appendingPathComponent("join-\(UUID().uuidString).mp4"); out.outputURL = to; out.outputFileType = .mp4; out.videoComposition = plan
    // The tune starts again until the film is over and fades away at its end.
    let mix = AVMutableAudioMix(); if let sound { let p = AVMutableAudioMixInputParameters(track: sound); p.setVolume(own, at: .zero); mix.inputParameters.append(p) }
    if !tune.isEmpty, let url = tune.contains(":") ? URL(string: tune) : Join.own(tune), let line = film.addMutableTrack(withMediaType: .audio, preferredTrackID: kCMPersistentTrackID_Invalid) {
      let song = AVURLAsset(url: url); guard let t = try await song.loadTracks(withMediaType: .audio).first else { throw Trouble("Склейка не удалась") }; let whole = try await t.load(.timeRange); var here = CMTime.zero
      while here < at && whole.duration > CMTime.zero { let part = min(whole.duration, at - here); try line.insertTimeRange(CMTimeRange(start: whole.start, duration: part), of: t, at: here); here = here + part }
      let p = AVMutableAudioMixInputParameters(track: line), end = CMTime(seconds: min(1.2, at.seconds / 4), preferredTimescale: 600); p.setVolume(loud, at: .zero); p.setVolumeRamp(fromStartVolume: loud, toEndVolume: 0, timeRange: CMTimeRange(start: at - end, duration: end)); mix.inputParameters.append(p)
    }
    if !mix.inputParameters.isEmpty { out.audioMix = mix }; running = out; defer { running = nil }
    let look = Task { while !Task.isCancelled { progress(Int(out.progress * 100)); try? await Task.sleep(nanoseconds: 300_000_000) } }; await out.export(); look.cancel()
    if out.status == .cancelled { throw Trouble("Остановлено") }; guard out.status == .completed else { throw Trouble("Склейка не удалась") }
    return to
  }
  private static func own(_ name: String) -> URL? { let b = Bundle(for: Join.self), inner = b.url(forResource: "ProEngineModel", withExtension: "bundle").flatMap(Bundle.init(url:)); return (inner ?? b).url(forResource: name, withExtension: "m4a") }
  func cancel() { running?.cancelExport() }
}
