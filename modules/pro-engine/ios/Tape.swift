import AVFoundation

/// One recording. A pause only stops its clock. The file is written in pieces every ten seconds, so even a crash leaves a film that opens.
final class Tape {
  let url: URL, width: Int, height: Int
  private let writer: AVAssetWriter, picture: AVAssetWriterInput, adaptor: AVAssetWriterInputPixelBufferAdaptor, voice: AVAssetWriterInput?
  private let slow: Double, lapse: Double, lock = NSLock()
  private var zero: CMTime?, gap = CMTime.zero, pausedAt: CMTime?, resumedAt = CMTime.negativeInfinity, last = CMTime.negativeInfinity, taken = CMTime.negativeInfinity, frames = 0, closed = false, started = false
  var paused: Bool { lock.lock(); defer { lock.unlock() }; return pausedAt != nil }
  var lengthMs: Double { lock.lock(); defer { lock.unlock() }; return last.isNumeric ? last.seconds * 1000 : 0 }
  var bytes: Double { ((try? url.resourceValues(forKeys: [.fileSizeKey]))?.fileSize).map(Double.init) ?? 0 }
  var failure: String? { writer.status == .failed ? writer.error?.localizedDescription ?? "Запись прервана" : nil }

  init(width: Int, height: Int, turn: Int, fps: Int, hevc: Bool, mbps: Double, slow: Double, lapse: Double, sound: Bool, soundSettings: [String: Any]?) throws {
    self.width = width; self.height = height; self.slow = slow; self.lapse = lapse
    url = FileManager.default.temporaryDirectory.appendingPathComponent("PRO_\(UUID().uuidString).mp4"); writer = try AVAssetWriter(outputURL: url, fileType: .mp4); writer.movieFragmentInterval = CMTime(value: 10, timescale: 1)
    // The same rule as autoMbps in src/logic.ts and Tape.kt.
    let area = Double(width * height) / Double(1920 * 1080), bits = mbps > 0 ? mbps * 1e6 : 20e6 * pow(area, 0.8) * pow(max(1, Double(fps) / 30), 0.6) * (hevc ? 0.7 : 1)
    var how: [String: Any] = [AVVideoAverageBitRateKey: Int(bits), AVVideoExpectedSourceFrameRateKey: slow > 1 || lapse > 0 ? 30 : fps]; if !hevc { how[AVVideoProfileLevelKey] = AVVideoProfileLevelH264HighAutoLevel }
    picture = AVAssetWriterInput(mediaType: .video, outputSettings: [AVVideoCodecKey: hevc ? AVVideoCodecType.hevc : AVVideoCodecType.h264, AVVideoWidthKey: width, AVVideoHeightKey: height, AVVideoCompressionPropertiesKey: how,
      AVVideoColorPropertiesKey: [AVVideoColorPrimariesKey: AVVideoColorPrimaries_ITU_R_709_2, AVVideoTransferFunctionKey: AVVideoTransferFunction_ITU_R_709_2, AVVideoYCbCrMatrixKey: AVVideoYCbCrMatrix_ITU_R_709_2]])
    picture.expectsMediaDataInRealTime = true; picture.transform = CGAffineTransform(rotationAngle: CGFloat(turn) * .pi / 180)
    adaptor = AVAssetWriterInputPixelBufferAdaptor(assetWriterInput: picture, sourcePixelBufferAttributes: [kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA, kCVPixelBufferWidthKey as String: width, kCVPixelBufferHeightKey as String: height, kCVPixelBufferMetalCompatibilityKey as String: true, kCVPixelBufferIOSurfacePropertiesKey as String: [String: Any]()])
    guard writer.canAdd(picture) else { throw Trouble("Телефон не принял эти настройки камеры") }; writer.add(picture)
    if sound { let v = AVAssetWriterInput(mediaType: .audio, outputSettings: soundSettings ?? [AVFormatIDKey: kAudioFormatMPEG4AAC, AVSampleRateKey: 48000, AVNumberOfChannelsKey: 1, AVEncoderBitRateKey: 160_000]); v.expectsMediaDataInRealTime = true; if writer.canAdd(v) { writer.add(v); voice = v } else { voice = nil } } else { voice = nil }
    guard writer.startWriting() else { throw Trouble(writer.error?.localizedDescription ?? "Запись прервана") }; writer.startSession(atSourceTime: .zero)
  }
  /// Time of a frame in the film, or nil if this frame does not belong to it.
  func stamp(_ at: CMTime) -> CMTime? {
    lock.lock(); defer { lock.unlock() }
    if closed || pausedAt != nil || at < resumedAt { return nil }
    if zero == nil { zero = at }
    let t = at - zero! - gap; if t < .zero { return nil }
    if lapse > 0 { if frames > 0, (at - taken).seconds < lapse { return nil }; taken = at; last = CMTime(value: CMTimeValue(frames), timescale: 30); frames += 1; return last }
    var out = slow > 1 ? CMTimeMultiplyByFloat64(t, multiplier: slow) : t; if out <= last { out = last + CMTime(value: 1, timescale: 1000) }; last = out; frames += 1; return out
  }
  func buffer() -> CVPixelBuffer? { guard let pool = adaptor.pixelBufferPool else { return nil }; var b: CVPixelBuffer?; CVPixelBufferPoolCreatePixelBuffer(nil, pool, &b); return b }
  func add(_ b: CVPixelBuffer, at: CMTime) { lock.lock(); defer { lock.unlock() }; if !closed || !finishing, picture.isReadyForMoreMediaData, writer.status == .writing { adaptor.append(b, withPresentationTime: at); started = true } }
  func hear(_ s: CMSampleBuffer) {
    lock.lock(); defer { lock.unlock() }
    guard let voice, !closed, pausedAt == nil, let zero, writer.status == .writing, voice.isReadyForMoreMediaData else { return }
    let at = CMSampleBufferGetPresentationTimeStamp(s); if at < zero || at < resumedAt { return }
    var moved: CMSampleBuffer?, timing = CMSampleTimingInfo(duration: CMTime(value: 1, timescale: CMTimeScale(CMSampleBufferGetFormatDescription(s).flatMap { CMAudioFormatDescriptionGetStreamBasicDescription($0)?.pointee.mSampleRate } ?? 48000)), presentationTimeStamp: at - zero - gap, decodeTimeStamp: .invalid)
    CMSampleBufferCreateCopyWithNewTiming(allocator: nil, sampleBuffer: s, sampleTimingEntryCount: 1, sampleTimingArray: &timing, sampleBufferOut: &moved); if let moved { voice.append(moved) }
  }
  private var finishing = false
  func pause(_ now: CMTime) { lock.lock(); if pausedAt == nil, !closed { pausedAt = now }; lock.unlock() }
  func resume(_ now: CMTime) { lock.lock(); if let p = pausedAt { if zero != nil { gap = gap + (now - p) }; resumedAt = now; pausedAt = nil }; lock.unlock() }
  /// No new frames after this; those already on the video chip may still come through ``add``.
  func close() { lock.lock(); closed = true; lock.unlock() }
  func finish(_ give: @escaping (Result<URL, Error>) -> Void) {
    lock.lock(); closed = true; finishing = true; let any = started; lock.unlock()
    guard any, writer.status == .writing else { let words = failure ?? "Запись слишком короткая"; writer.cancelWriting(); try? FileManager.default.removeItem(at: url); give(.failure(Trouble(words))); return }
    picture.markAsFinished(); voice?.markAsFinished(); writer.finishWriting { [self] in writer.status == .completed ? give(.success(url)) : give(.failure(Trouble(writer.error?.localizedDescription ?? "Запись прервана"))) }
  }
}
