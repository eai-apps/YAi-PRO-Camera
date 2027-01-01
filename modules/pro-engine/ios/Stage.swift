import AVFoundation
import ImageIO
import Metal
import QuartzCore
import UIKit
import Vision

/// The heart of the camera on iPhone and iPad: cameras -> video chip -> screen and tape. The events and their meaning are those of Stage.kt.
final class Stage: NSObject, AVCaptureVideoDataOutputSampleBufferDelegate, AVCaptureAudioDataOutputSampleBufferDelegate {
  /// Frames, sound and painting live on ``work``; sessions open and close on ``control``.
  private let work = DispatchQueue(label: "yai.pro.work", qos: .userInteractive), control = DispatchQueue(label: "yai.pro.control", qos: .userInitiated)
  private final class Eye { let lens: Lens, output = AVCaptureVideoDataOutput(); var link: AVCaptureConnection?, frame: CVPixelBuffer?, turn = 90; init(_ l: Lens) { lens = l } }
  private let screen: CAMetalLayer, tell: ([String: Any]) -> Void, painter: Painter
  private var setup = Setup(), hand = Hand(), look = Look(), hears = Hears(), zoom = 1.0, key = ""
  private var session: AVCaptureSession?, eye: Eye?, second: Eye?, photoOutput = AVCapturePhotoOutput(), ear: AVCaptureSession?, mouth = AVCaptureAudioDataOutput(), earKey = ""
  private var ready = false, closed = false, watchers: [NSObjectProtocol] = [], timer: DispatchSourceTimer?, began = CACurrentMediaTime()
  private var tape: Tape?, tapeHold = 0, tapeOut = 0, peaks: [Float] = [], bins: [[Int]] = [], lastLevels = 0.0, lastScreen = 0.0, spotted = false, locked = false
  /// Turn of the screen and of the device, clockwise degrees. Changed on the main thread, read by the painter.
  var screenHold = 0, phoneHold = 0

  init(screen: CAMetalLayer, tell: @escaping ([String: Any]) -> Void) throws {
    self.screen = screen; self.tell = tell; painter = try Painter(); super.init()
    let t = DispatchSource.makeTimerSource(queue: work); t.schedule(deadline: .now() + 0.3, repeating: 0.12); t.setEventHandler { [weak self] in self?.report() }; t.resume(); timer = t
  }
  private func trouble(_ e: Error, _ kind: String = "error") { if !closed { tell(["kind": kind, "message": (e as? Trouble)?.words ?? e.localizedDescription]) } }

  // MARK: wishes
  func set(_ v: Setup) { control.async { let old = self.setup; self.setup = v; if v.key != self.key { self.reopen(filming: old) } } }
  func set(_ v: Hand) { control.async { self.hand = v; self.adjust() } }
  func set(_ v: Look) { work.async { self.look = v } }
  func hear(_ v: Hears) { control.async { self.hears = v; self.listen() } }
  func zoomTo(_ v: Double) { control.async { self.zoom = v; self.work.async { self.aim = nil }; self.applyZoom() } }
  private func change(_ d: AVCaptureDevice, _ f: () -> Void) { do { try d.lockForConfiguration(); f(); d.unlockForConfiguration() } catch { trouble(error) } }
  /// Enlargement that the camera itself does not give.
  private func over(_ l: Lens) -> Float { Float(max(1, zoom * l.one / Double(l.device.maxAvailableVideoZoomFactor))) }
  private func applyZoom() { guard let l = eye?.lens else { return }; change(l.device) { l.device.videoZoomFactor = min(max(CGFloat(self.zoom * l.one), l.device.minAvailableVideoZoomFactor), l.device.maxAvailableVideoZoomFactor) } }

  // MARK: opening
  private func reopen(filming old: Setup) {
    if closed || setup.lens.isEmpty { return }
    #if targetEnvironment(simulator)
    return
    #else
    do {
      guard AVCaptureDevice.authorizationStatus(for: .video) == .authorized else { throw Trouble("Нет доступа к камере") }
      let lenses = Lens.all(); guard let lens = lenses.first(where: { $0.key == setup.lens }) else { throw Trouble("Такого объектива нет") }
      key = setup.key; let other = lenses.first { $0.key == setup.second && !setup.second.isEmpty }; work.sync { ready = false; drop("Камера закрылась"); mate = nil }
      session?.stopRunning(); watchers.forEach(NotificationCenter.default.removeObserver); watchers = []
      let s: AVCaptureSession = other != nil && AVCaptureMultiCamSession.isMultiCamSupported ? AVCaptureMultiCamSession() : AVCaptureSession(), one = Eye(lens); var two = other.map(Eye.init); if !(s is AVCaptureMultiCamSession) { two = nil }
      s.beginConfiguration(); s.automaticallyConfiguresApplicationAudioSession = false; s.automaticallyConfiguresCaptureDeviceForWideColor = false; if !setup.film { s.sessionPreset = .photo } else if !(s is AVCaptureMultiCamSession) { s.sessionPreset = .inputPriority }
      photoOutput = AVCapturePhotoOutput()
      do { try connect(one, s); if let t = two { try connect(t, s) }; if two == nil, s.canAddOutput(photoOutput) { s.addOutput(photoOutput) } } catch { s.commitConfiguration(); throw error }
      if setup.film { try choose(one, pair: two != nil); if let t = two { try choose(t, pair: true) } } else { change(lens.device) { if lens.device.activeFormat.supportedColorSpaces.contains(.sRGB) { lens.device.activeColorSpace = .sRGB } } }
      if two == nil, let best = lens.device.activeFormat.supportedMaxPhotoDimensions.max(by: { Int($0.width) * Int($0.height) < Int($1.width) * Int($1.height) }) { photoOutput.maxPhotoDimensions = best; photoOutput.maxPhotoQualityPrioritization = .quality }
      for e in [one, two].compactMap({ $0 }) { if let l = e.link, l.isVideoStabilizationSupported { l.preferredVideoStabilizationMode = setup.steady && setup.film ? .auto : .off } }
      s.commitConfiguration()
      if let m = s as? AVCaptureMultiCamSession, m.hardwareCost > 1 { throw Trouble("Телефон не принял эти настройки камеры") }
      watch(s); session = s; spotted = false; locked = false; work.sync { eye = one; second = two; found = nil; focus = -1; aim = nil }; learn(one); if let t = two { learn(t) }
      adjust(); applyZoom(); listen(); s.startRunning()
    } catch { key = ""; if setup.second.isEmpty { tell(["kind": "lost", "message": (error as? Trouble)?.words ?? error.localizedDescription, "busy": false, "lens": setup.lens]) } else { trouble(error, "one") } }
    #endif
  }
  private func connect(_ e: Eye, _ s: AVCaptureSession) throws {
    let refused = Trouble("Телефон не принял эти настройки камеры"), input = try AVCaptureDeviceInput(device: e.lens.device); guard s.canAddInput(input), s.canAddOutput(e.output) else { throw refused }
    s.addInputWithNoConnections(input); e.output.alwaysDiscardsLateVideoFrames = true; e.output.setSampleBufferDelegate(self, queue: work); s.addOutputWithNoConnections(e.output)
    guard let port = input.ports(for: .video, sourceDeviceType: e.lens.device.deviceType, sourceDevicePosition: e.lens.device.position).first else { throw refused }
    let link = AVCaptureConnection(inputPorts: [port], output: e.output); guard s.canAddConnection(link) else { throw refused }; s.addConnection(link); e.link = link
    e.output.videoSettings = [kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_420YpCbCr8BiPlanarFullRange, kCVPixelBufferMetalCompatibilityKey as String: true]
    if link.isVideoMirroringSupported { link.automaticallyAdjustsVideoMirroring = false; link.isVideoMirrored = false }
    // The photo output of a session built by hand needs its input connection as well; the session makes it when the output is added.
  }
  private func choose(_ e: Eye, pair: Bool) throws {
    let d = e.lens.device, w = pair ? 1280 : setup.width, h = pair ? 720 : setup.height, fps = setup.mode == "lapse" ? 30 : setup.fps
    guard let f = Lens.format(d, w, h, fps, pair: pair) ?? Lens.format(d, 1920, 1080, 30, pair: pair) else { throw Trouble("Телефон не принял эти настройки камеры") }
    let real = f.videoSupportedFrameRateRanges.contains { $0.maxFrameRate >= Double(fps) - 0.01 } ? fps : 30
    change(d) { d.activeFormat = f; d.activeVideoMinFrameDuration = CMTime(value: 1, timescale: CMTimeScale(real)); d.activeVideoMaxFrameDuration = CMTime(value: 1, timescale: CMTimeScale(real)); if f.supportedColorSpaces.contains(.sRGB) { d.activeColorSpace = .sRGB } }
  }
  /// How this sensor lies inside the device; newer front cameras do not lie like the older ones.
  private func learn(_ e: Eye) {
    if #available(iOS 17.0, *) {
      DispatchQueue.main.async {
        let c = AVCaptureDevice.RotationCoordinator(device: e.lens.device, previewLayer: nil), hold = self.phoneHold, a = Int(c.videoRotationAngleForHorizonLevelCapture.rounded()), turn = ((e.lens.front ? a + hold : a - hold) % 360 + 360) % 360
        self.work.async { e.turn = turn / 90 * 90 }
      }
    }
  }
  private func watch(_ s: AVCaptureSession) {
    let c = NotificationCenter.default
    watchers.append(c.addObserver(forName: .AVCaptureSessionRuntimeError, object: s, queue: nil) { [weak self] n in self?.lost((n.userInfo?[AVCaptureSessionErrorKey] as? NSError)?.localizedDescription ?? "Камера не ответила") })
    watchers.append(c.addObserver(forName: .AVCaptureSessionWasInterrupted, object: s, queue: nil) { [weak self] n in
      guard let self, let code = n.userInfo?[AVCaptureSessionInterruptionReasonKey] as? Int, let why = AVCaptureSession.InterruptionReason(rawValue: code) else { return }
      switch why { case .videoDeviceNotAvailableDueToSystemPressure: self.lost("Телефон перегрелся, камера остановлена"); case .videoDeviceInUseByAnotherClient: self.lost("Камеру забрала другая программа"); case .videoDeviceNotAvailableInBackground: self.stopLost(""); default: self.stopLost("Запись прервана") } })
  }
  private func lost(_ words: String) { stopLost(words); control.async { if self.closed { return }; self.key = ""; self.tell(["kind": "lost", "message": words, "busy": true, "lens": self.setup.lens]) } }

  // MARK: by hand
  private func adjust() {
    guard let l = eye?.lens else { return }; let d = l.device, h = hand
    change(d) {
      if d.hasTorch, d.isTorchModeSupported(.on) { let want: AVCaptureDevice.TorchMode = h.torch ? .on : .off; if d.torchMode != want { d.torchMode = want } }
      if let iso = h.iso, let ns = h.ns, d.isExposureModeSupported(.custom) {
        let f = d.activeFormat, frame = setup.film ? 1 / Double(setup.fps) : 1, time = min(max(ns / 1e9, f.minExposureDuration.seconds), min(f.maxExposureDuration.seconds, frame))
        d.setExposureModeCustom(duration: CMTime(seconds: time, preferredTimescale: 1_000_000_000), iso: min(max(Float(iso), f.minISO), f.maxISO), completionHandler: nil)
      } else {
        let mode: AVCaptureDevice.ExposureMode = h.lockLight || locked || still ? .locked : .continuousAutoExposure; if d.exposureMode != mode, d.isExposureModeSupported(mode) { d.exposureMode = mode }
        d.setExposureTargetBias(min(max(Float(h.ev), d.minExposureTargetBias), d.maxExposureTargetBias), completionHandler: nil)
      }
      if let k = h.kelvin, d.isLockingWhiteBalanceWithCustomDeviceGainsSupported {
        var g = d.deviceWhiteBalanceGains(for: AVCaptureDevice.WhiteBalanceTemperatureAndTintValues(temperature: Float(k), tint: Float(h.tint))); let top = d.maxWhiteBalanceGain
        g.redGain = min(max(1, g.redGain), top); g.greenGain = min(max(1, g.greenGain), top); g.blueGain = min(max(1, g.blueGain), top); d.setWhiteBalanceModeLocked(with: g, completionHandler: nil)
      } else { let mode: AVCaptureDevice.WhiteBalanceMode = h.lockColour || still ? .locked : .continuousAutoWhiteBalance; if d.whiteBalanceMode != mode, d.isWhiteBalanceModeSupported(mode) { d.whiteBalanceMode = mode } }
      if d.isAutoFocusRangeRestrictionSupported { let want: AVCaptureDevice.AutoFocusRangeRestriction = h.close ? .near : .none; if d.autoFocusRangeRestriction != want { d.autoFocusRangeRestriction = want } }
      if let f = h.focus, l.near > 0 { d.setFocusModeLocked(lensPosition: Float(1 - min(1, max(0, f / l.near))), completionHandler: nil) }
      else if !spotted, d.focusMode != .continuousAutoFocus, d.isFocusModeSupported(.continuousAutoFocus) { d.focusMode = .continuousAutoFocus }
    }
  }
  /// A touch on the viewfinder, 0..1 from its upper left corner.
  func touch(_ x: Double, _ y: Double, _ hold: Bool, view: CGSize) {
    let turnOfScreen = screenHold
    control.async {
      guard let e = self.eye, view.width > 0, view.height > 0 else { return }; let d = e.lens.device, px = x - 0.5, py = 0.5 - y, r = Double(turnOfScreen) * .pi / 180
      let up = Double(self.work.sync { () -> Float in guard let f = e.frame else { return 0.75 }; let w = Float(CVPixelBufferGetWidth(f)), h = Float(CVPixelBufferGetHeight(f)); return e.turn % 180 != 0 ? h / w : w / h })
      var nx = cos(r) * px - sin(r) * py, ny = sin(r) * px + cos(r) * py, shape = Double(view.width / view.height); if turnOfScreen % 180 != 0 { shape = 1 / shape }; if up > shape { nx *= shape / up } else { ny *= up / shape }
      let more = Double(self.over(e.lens)); nx /= more; ny /= more; let point = SIMD2(Float(min(1, max(0, nx + 0.5))), Float(min(1, max(0, ny + 0.5)))); self.work.async { if self.look.melt > 0 { self.aim = point } }
      if e.lens.front { nx = -nx }; let t = Double(e.turn) * .pi / 180, bx = cos(t) * nx - sin(t) * ny, by = sin(t) * nx + cos(t) * ny, p = CGPoint(x: min(1, max(0, bx + 0.5)), y: min(1, max(0, 0.5 - by)))
      self.spotted = true; self.locked = false
      self.change(d) { if self.hand.focus == nil, d.isFocusPointOfInterestSupported, d.isFocusModeSupported(.autoFocus) { d.focusPointOfInterest = p; d.focusMode = .autoFocus }; if self.hand.iso == nil, d.isExposurePointOfInterestSupported { d.exposurePointOfInterest = p; d.exposureMode = .continuousAutoExposure } }
      if hold { self.control.asyncAfter(deadline: .now() + 0.9) { if self.spotted { self.locked = true; self.adjust() } } }
    }
  }
  func focusFree() { control.async { guard let d = self.eye?.lens.device else { return }; self.spotted = false; self.locked = false; self.work.async { self.aim = nil }; self.change(d) { let c = CGPoint(x: 0.5, y: 0.5); if d.isFocusPointOfInterestSupported { d.focusPointOfInterest = c }; if d.isExposurePointOfInterestSupported { d.exposurePointOfInterest = c } }; self.adjust() } }

  // MARK: sound
  private func listen() {
    let want = hears.on && AVCaptureDevice.authorizationStatus(for: .audio) == .authorized ? "\(hears.clean)|\(hears.device)" : ""; if tape != nil || want == earKey { return }
    ear?.stopRunning(); ear = nil; earKey = want; work.async { self.peaks = [] }; if want.isEmpty { return }
    do {
      let a = AVAudioSession.sharedInstance(); try a.setCategory(.playAndRecord, mode: hears.clean ? .measurement : .videoRecording, options: [.mixWithOthers, .allowBluetoothHFP, .defaultToSpeaker]); try a.setActive(true); if !hears.device.isEmpty, let i = a.availableInputs?.first(where: { Stage.title($0) == hears.device }) { try a.setPreferredInput(i) }
      let s = AVCaptureSession(); s.automaticallyConfiguresApplicationAudioSession = false; guard let mic = AVCaptureDevice.default(for: .audio) else { throw Trouble("Микрофон занят") }; let input = try AVCaptureDeviceInput(device: mic); mouth = AVCaptureAudioDataOutput(); mouth.setSampleBufferDelegate(self, queue: work)
      guard s.canAddInput(input), s.canAddOutput(mouth) else { throw Trouble("Микрофон занят") }; s.addInput(input); s.addOutput(mouth); s.startRunning(); ear = s
    } catch { earKey = ""; trouble(error, "sound") }
  }
  static func title(_ p: AVAudioSessionPortDescription) -> String { switch p.portType { case .builtInMic: return "phone"; case .headsetMic, .lineIn: return "wired"; case .bluetoothHFP: return "bluetooth"; default: return "usb:\(p.portName)" } }
  private func loud(_ s: CMSampleBuffer) {
    guard let b = CMSampleBufferGetDataBuffer(s), let f = CMSampleBufferGetFormatDescription(s), let d = CMAudioFormatDescriptionGetStreamBasicDescription(f)?.pointee, d.mBitsPerChannel == 16 else { return }
    var length = 0, p: UnsafeMutablePointer<CChar>?; guard CMBlockBufferGetDataPointer(b, atOffset: 0, lengthAtOffsetOut: nil, totalLengthOut: &length, dataPointerOut: &p) == noErr, let p else { return }
    let n = length / 2, channels = max(1, Int(d.mChannelsPerFrame)), gain = hears.gain; var top = [Float](repeating: 0, count: min(2, channels))
    p.withMemoryRebound(to: Int16.self, capacity: n) { q in for i in 0..<n { if gain != 1 { q[i] = Int16(max(-32768, min(32767, Float(q[i]) * gain))) }; let c = i % channels; if c < 2 { top[c] = max(top[c], abs(Float(q[i])) / 32768) } } }
    if top.count == 1 { top.append(top[0]) }; if peaks.count != 2 { peaks = [0, 0] }; peaks[0] = max(peaks[0], top[0]); peaks[1] = max(peaks[1], top[1])
  }

  // MARK: frames
  private func host(_ t: CMTime, _ s: AVCaptureSession?) -> CMTime { s?.synchronizationClock.map { CMSyncConvertTime(t, from: $0, to: CMClockGetHostTimeClock()) } ?? t }
  func captureOutput(_ output: AVCaptureOutput, didOutput sample: CMSampleBuffer, from connection: AVCaptureConnection) {
    if closed { return }; let at = CMSampleBufferGetPresentationTimeStamp(sample)
    if output === mouth {
      loud(sample); guard let tape else { return }; let t = host(at, ear); if t == at { tape.hear(sample); return }
      var timing = CMSampleTimingInfo(); CMSampleBufferGetSampleTimingInfo(sample, at: 0, timingInfoOut: &timing); timing.presentationTimeStamp = t; var moved: CMSampleBuffer?; CMSampleBufferCreateCopyWithNewTiming(allocator: nil, sampleBuffer: sample, sampleTimingEntryCount: 1, sampleTimingArray: &timing, sampleBufferOut: &moved); if let moved { tape.hear(moved) }; return
    }
    guard let b = CMSampleBufferGetImageBuffer(sample) else { return }
    if let s = second, output === s.output { s.frame = b; return }; guard let e = eye, output === e.output else { return }
    e.frame = b; if !ready { ready = true; hello(e) }
    autoreleasepool { frame(e, b, host(at, session)) }
  }
  private var field: MTLTexture?, spare: MTLTexture?, found: Depth.Found?, mapHold = 0, focus: Float = -1, lastFocus = 0.0, thinking = false, depth: Depth?, depthBroken = false
  /// The chosen sharp point as the device stands upright, from the lower left corner.
  private var aim: SIMD2<Float>?
  private let thinker = DispatchQueue(label: "yai.pro.depth", qos: .userInitiated)
  /// The same point in the picture as people see it when the device is held so.
  private func seen(_ hold: Int) -> SIMD2<Float>? { aim.map { p in let a = -Float(hold) * .pi / 180, x = p.x - 0.5, y = p.y - 0.5; return SIMD2(cos(a) * x - sin(a) * y + 0.5, sin(a) * x + cos(a) * y + 0.5) } }
  private func frame(_ e: Eye, _ b: CVPixelBuffer, _ at: CMTime) {
    guard let plate = painter.plate(b, turn: e.turn, own: e.lens.front), let commands = painter.queue.makeCommandBuffer() else { return }
    let now = CACurrentMediaTime(), seconds = Float(now - began), melt = setup.mode != "slow" && look.melt > 0; if melt { prepare(plate, commands, now) }; expose(plate, commands, now); sweepOn(Plate(y: plate.y, c: plate.c, turn: plate.turn, own: false))
    if setup.mode != "slow" || now - lastScreen > 0.03, let d = screen.nextDrawable() { lastScreen = now; compose(plate, on: d.texture, commands, screenHold, 0, true, seconds); commands.present(d) }
    if let tape, let t = tape.stamp(at), let into = tape.buffer(), let target = painter.texture(into, 0, .bgra8Unorm) { compose(plate, on: target, commands, tapeHold, tapeOut, false, seconds); commands.addCompletedHandler { _ in tape.add(into, at: t) } }
    // The camera's own picture must stay alive until the chip has read it.
    commands.addCompletedHandler { _ in withExtendedLifetime(b) {} }; commands.commit()
    if let words = tape?.failure { stopLost(words) }
    if look.levels, now - lastLevels > 0.1 { lastLevels = now; measure(b) }
  }
  private func compose(_ plate: Plate, on target: MTLTexture, _ c: MTLCommandBuffer, _ hold: Int, _ out: Int, _ onScreen: Bool, _ seconds: Float) {
    let two = second.flatMap { e in e.frame.flatMap { painter.plate($0, turn: e.turn, own: e.lens.front) } }
    func stroke(_ p: Plate) -> Stroke { Stroke(plate: p, hold: hold, out: out, flip: p.own && !onScreen && !setup.mirror, tools: onScreen) }
    guard let two else { var s = stroke(plate)
      if let t = tracing, t.count > 0 { s.plate = Plate(y: t.now, c: nil, turn: 0, own: false) } else if look.melt > 0, setup.mode != "slow", found != nil, let f = field { s.soft = f; s.power = 1 }
      if let l = eye?.lens { s.over = over(l) }; if look.framed { let w = Float(target.width), h = Float(target.height); s.place = out % 180 != 0 ? look.window(h, w) : look.window(w, h) }
      painter.paint(c, s, look, on: target, clear: true, seconds: seconds); if onScreen { sweep?.preview(c, on: target) }; return }
    var a = stroke(look.swapped ? two : plate), b = stroke(look.swapped ? plate : two); let fw = Float(out % 180 != 0 ? target.height : target.width), fh = Float(out % 180 != 0 ? target.width : target.height)
    switch look.layout {
    case "rows": a.place = SIMD4(0, 0.5, 1, 0.5); b.place = SIMD4(0, 0, 1, 0.5)
    case "sides": a.place = SIMD4(0, 0, 0.5, 1); b.place = SIMD4(0.5, 0, 0.5, 1)
    default: let short = min(fw, fh), round = look.layout == "round", pw = short * (round ? 0.36 : 0.32) / fw, ph = short * (round ? 0.36 : 0.32 * 4 / 3) / fh, gx = short * 0.045 / fw, gy = short * 0.045 / fh
      b.place = SIMD4(gx + (1 - 2 * gx - pw) * look.x, 1 - gy - ph - (1 - 2 * gy - ph) * look.y, pw, ph); b.round = round ? 0.18 : 0.035 }
    painter.paint(c, a, look, on: target, clear: true, seconds: seconds); painter.paint(c, b, look, on: target, clear: false, seconds: seconds)
  }
  /// The picture through an open lens; nearness is found beside the camera and may be a few frames old.
  private func prepare(_ plate: Plate, _ c: MTLCommandBuffer, _ now: Double) {
    if depthBroken { return }; let up = plate.upright, w = up < 1 ? 540 : Int(540 * up), h = up < 1 ? Int(540 / up) : 540; if field?.width != w || field?.height != h { field = painter.sheet(w, h); spare = painter.sheet(w, h) }
    if !thinking, let own = painter.queue.makeCommandBuffer(), let b = Depth.square(Depth.quick), let t = painter.texture(b, 0, .bgra8Unorm) {
      thinking = true; let hold = phoneHold, point = seen(hold); painter.paint(own, Stroke(plate: plate, hold: hold, whole: true), Look(), on: t, clear: true, seconds: 0)
      own.addCompletedHandler { _ in withExtendedLifetime(plate.y) {}; self.thinker.async {
        let answer = Result { () throws -> Depth.Found in let d = try self.depth ?? Depth(); self.depth = d; return try d.find(b, aim: point, still: false) }
        self.work.async { self.thinking = false; switch answer { case .success(let f): self.found = f; self.mapHold = hold; case .failure(let e): self.depthBroken = true; self.trouble(e) } } } }; own.commit()
    }
    guard let f = found, let field, let spare else { return }; let dt = min(0.2, now - lastFocus); lastFocus = now; focus = focus < 0 ? f.focus : focus + (f.focus - focus) * Float(1 - exp(-dt / 0.22))
    painter.lens(c, plate, map: f.map, mapHold: mapHold, focus: focus, open: look.melt, field: field, second: spare, fine: false)
  }

  // MARK: long exposure
  private final class Trace { let how: Float, seconds: Double, a: MTLTexture, b: MTLTexture, began: Double, hold: Int, look: Look, give: (Result<Data, Error>) -> Void; var count = 0, now: MTLTexture, enough = false
    init(how: Float, seconds: Double, a: MTLTexture, b: MTLTexture, began: Double, hold: Int, look: Look, give: @escaping (Result<Data, Error>) -> Void) { self.how = how; self.seconds = seconds; self.a = a; self.b = b; self.began = began; self.hold = hold; self.look = look; self.give = give; now = a } }
  private var tracing: Trace?
  private func expose(_ plate: Plate, _ c: MTLCommandBuffer, _ now: Double) {
    guard let t = tracing else { return }; let next = t.now === t.a ? t.b : t.a; t.count += 1; painter.trace(c, plate, past: t.now, next: next, how: t.how, count: t.count); t.now = next
    if !t.enough, now - t.began < t.seconds { return }; tracing = nil; let flip = plate.own && !setup.mirror
    c.addCompletedHandler { _ in self.work.async {
      guard let own = self.painter.queue.makeCommandBuffer() else { t.give(.failure(Trouble("Видеочип занят"))); return }; let lying = t.hold % 180 != 0
      t.give(Result { try Darkroom.jpeg(width: (lying ? next.height : next.width) / 2 * 2, height: (lying ? next.width : next.height) / 2 * 2, painter: self.painter, commands: own, facts: nil) { target, c in var s = Stroke(plate: Plate(y: next, c: nil, turn: 0, own: false), hold: t.hold, flip: flip); if t.look.framed { s.place = t.look.window(Float(target.width), Float(target.height)) }; self.painter.paint(c, s, t.look, on: target, clear: true, seconds: 7) } })
    } }
  }
  func traceStop() { work.async { self.tracing?.enough = true; self.sweep?.enough = true; self.mate = nil } }
  private func longExposure(_ hold: Int, _ l: Look, _ plan: Setup) async throws -> Data {
    try await withCheckedThrowingContinuation { c in work.async {
      guard self.tracing == nil else { c.resume(throwing: Trouble("Снимок ещё делается")); return }
      guard let e = self.eye, let f = e.frame, let p = self.painter.plate(f, turn: e.turn, own: false) else { c.resume(throwing: Trouble("Камера ещё не готова")); return }
      let w = p.turn % 180 != 0 ? p.y.height : p.y.width, h = p.turn % 180 != 0 ? p.y.width : p.y.height; guard let a = self.painter.sheet(w, h), let b = self.painter.sheet(w, h) else { c.resume(throwing: Trouble("Видеочипу не хватило памяти")); return }
      self.tracing = Trace(how: plan.trace == "lights" ? 2 : plan.trace == "crowd" ? 3 : 1, seconds: plan.seconds, a: a, b: b, began: CACurrentMediaTime(), hold: hold, look: l) { c.resume(with: $0) }
    } }
  }
  private func measure(_ b: CVPixelBuffer) {
    CVPixelBufferLockBaseAddress(b, .readOnly); defer { CVPixelBufferUnlockBaseAddress(b, .readOnly) }; guard let y = CVPixelBufferGetBaseAddressOfPlane(b, 0)?.assumingMemoryBound(to: UInt8.self), let k = CVPixelBufferGetBaseAddressOfPlane(b, 1)?.assumingMemoryBound(to: UInt8.self) else { return }
    let w = CVPixelBufferGetWidth(b), h = CVPixelBufferGetHeight(b), ry = CVPixelBufferGetBytesPerRowOfPlane(b, 0), rk = CVPixelBufferGetBytesPerRowOfPlane(b, 1); var all = [[Int]](repeating: [Int](repeating: 0, count: 48), count: 4)
    for j in 0..<96 { for i in 0..<96 { let x = i * w / 96, v = j * h / 96, l = Float(y[v * ry + x]), q = v / 2 * rk + x / 2 * 2, u = Float(k[q]) - 128, r = Float(k[q + 1]) - 128; for (n, c) in [l, l + 1.5748 * r, l - 0.1873 * u - 0.4681 * r, l + 1.8556 * u].enumerated() { all[n][min(47, max(0, Int(c) * 48 / 256))] += 1 } } }; bins = all
  }

  // MARK: messages
  private func hello(_ e: Eye) { let p = photoOutput.maxPhotoDimensions, f = e.frame; tell(["kind": "ready", "lens": e.lens.key, "width": f.map(CVPixelBufferGetWidth) ?? 0, "height": f.map(CVPixelBufferGetHeight) ?? 0, "photoWidth": Int(p.width), "photoHeight": Int(p.height), "photo": second == nil, "raw": !photoOutput.availableRawPhotoPixelFormatTypes.isEmpty]) }
  private func report() {
    guard !closed, ready, let l = eye?.lens else { return }; let d = l.device; let heat: Int = { switch ProcessInfo.processInfo.thermalState { case .nominal: return 0; case .fair: return 1; case .serious: return 3; default: return 4 } }()
    var m: [String: Any] = ["kind": "stats", "iso": Int(d.iso), "ns": d.exposureDuration.seconds * 1e9, "focus": Double(1 - d.lensPosition) * l.near, "sharp": d.isAdjustingFocus ? 0 : 1, "levels": look.levels ? bins : [], "sound": peaks.map { $0 <= 0 ? -60 : max(-60, 20 * log10(Double($0))) }, "mic": AVAudioSession.sharedInstance().currentRoute.inputs.first?.portName ?? "", "heat": heat]
    peaks = peaks.map { _ in 0 }; if let tape { m["ms"] = tape.lengthMs; m["bytes"] = tape.bytes; m["paused"] = tape.paused }; if let t = tracing { m["trace"] = min(1, (CACurrentMediaTime() - t.began) / t.seconds) }; if let s = sweep { m["trace"] = s.done; m["tilt"] = s.tilt }; tell(m)
  }

  // MARK: filming
  func record() throws {
    let sounds = control.sync { ear != nil ? mouth.recommendedAudioSettingsForAssetWriter(writingTo: .mp4) : nil }, hasEar = control.sync { ear != nil }
    try work.sync {
      guard tape == nil else { throw Trouble("Запись уже идёт") }; guard ready, !closed else { throw Trouble("Камера ещё не готова") }
      let long = setup.film ? setup.width : 1920, short = setup.film ? setup.height : 1080; tapeHold = phoneHold; tapeOut = tapeHold % 180 != 0 ? 0 : 90; let slow = setup.mode == "slow", lapse = setup.mode == "lapse"
      tape = try Tape(width: long, height: short, turn: tapeOut, fps: setup.fps, hevc: setup.hevc, mbps: setup.mbps, slow: slow ? Double(setup.fps) / 30 : 1, lapse: lapse ? setup.every : 0, sound: hasEar && !slow && !lapse, soundSettings: sounds)
    }
  }
  private var now: CMTime { CMClockGetTime(CMClockGetHostTimeClock()) }
  func pause() throws { try work.sync { guard let tape else { throw Trouble("Запись не идёт") }; tape.pause(now) } }
  func resume() throws { try work.sync { guard let tape else { throw Trouble("Запись не идёт") }; tape.resume(now) } }
  func stop() async throws -> [String] {
    let t: Tape = try work.sync { guard let t = tape else { throw Trouble("Запись не идёт") }; tape = nil; t.close(); return t }
    // Frames that the video chip still holds belong to the film.
    try? await Task.sleep(nanoseconds: 120_000_000)
    let url: URL = try await withCheckedThrowingContinuation { c in t.finish { c.resume(with: $0) } }; control.async { self.listen() }; return [try await Gallery.save(film: url)]
  }
  /// What has been filmed is saved whatever happens to the camera.
  private func stopLost(_ words: String) {
    work.async {
      guard let t = self.tape else { return }; self.tape = nil; t.close(); var task = UIBackgroundTaskIdentifier.invalid; task = UIApplication.shared.beginBackgroundTask { UIApplication.shared.endBackgroundTask(task) }
      self.work.asyncAfter(deadline: .now() + 0.12) { t.finish { r in Task { var uris: [String] = []; if case .success(let u) = r, let id = try? await Gallery.save(film: u) { uris = [id] }; self.tell(["kind": "stopped", "message": words, "uris": uris]); await UIApplication.shared.endBackgroundTask(task) } } }
    }
  }

  // MARK: photo
  private var shots: [Int64: Shot] = [:]
  private final class Shot: NSObject, AVCapturePhotoCaptureDelegate {
    var photo: Data?, raw: Data?, failed: Error?; let done: (Shot) -> Void; init(_ d: @escaping (Shot) -> Void) { done = d }
    func photoOutput(_ o: AVCapturePhotoOutput, didFinishProcessingPhoto p: AVCapturePhoto, error: Error?) { if let error { failed = error }; if p.isRawPhoto { raw = p.fileDataRepresentation() } else { photo = p.fileDataRepresentation() } }
    func photoOutput(_ o: AVCapturePhotoOutput, didFinishCaptureFor s: AVCaptureResolvedPhotoSettings, error: Error?) { if let error, failed == nil { failed = error }; done(self) }
  }
  func photo(_ flash: String, keep: Bool) async throws -> [String] {
    let (l, plan, hold, pair, e, point) = work.sync { (look, setup, phoneHold, second != nil, eye, seen(phoneHold)) }; guard let e, work.sync(execute: { ready }) else { throw Trouble("Камера ещё не готова") }
    if pair { let d = try work.sync { try both(hold) }; return [try await Gallery.save(photo: d)] }
    if plan.trace == "pano" { return [try await Gallery.save(photo: try await panorama(hold, l))] }
    if plan.live { return [try await Gallery.save(photo: try await longExposure(hold, l, plan))] }
    let more = over(e.lens), aimed = point.map { e.lens.front && !plan.mirror ? SIMD2(1 - $0.x, $0.y) : $0 }, shape = plan.film ? 0 : plan.shape
    if plan.trace == "together" {
      let data = try await take(flash, hold, plan, e, quick: false).photo!
      guard let first = work.sync(execute: { mate }) else { let seen = try Blend.ghost(data, mirror: e.lens.front && !plan.mirror); work.sync { mate = data }; return [seen] }
      let made = try Darkroom.develop(first, l, shape: shape, melt: false, over: more, others: [data], together: true); let id = try await Gallery.save(photo: made); work.sync { mate = nil }; return [id]
    }
    if plan.series > 1, !plan.film {
      var frames: [Data] = []
      for _ in 0..<plan.series { do { frames.append(try await take("off", hold, plan, e, quick: true).photo!) } catch { if frames.isEmpty { throw error }; break } }
      do { return [try await Gallery.save(photo: try Darkroom.develop(frames[0], l, shape: shape, melt: false, aim: aimed, over: more, others: Array(frames.dropFirst()), lift: plan.lift))] }
      catch { let id = try await Gallery.save(photo: frames[0]); tell(["kind": "error", "message": "Обработка не удалась, сохранён исходный снимок"]); return [id] }
    }
    let shot = try await take(flash, hold, plan, e, quick: false), data = shot.photo!, change = l.changed || more > 1.01 || l.melt > 0 && !plan.film || shape > 1.4 || shape > 0 && shape < 1.2; var out: [String] = []
    if change { let made = try Darkroom.develop(data, l, shape: shape, melt: !plan.film, aim: aimed, over: more); out.append(try await Gallery.save(photo: made, raw: keep ? nil : shot.raw)) }
    if !change || keep { out.append(try await Gallery.save(photo: data, raw: shot.raw)) }
    return out
  }
  /// One picture from the camera; `photo` of the answer is always there.
  private func take(_ flash: String, _ hold: Int, _ plan: Setup, _ e: Eye, quick: Bool) async throws -> Shot {
    try await withCheckedThrowingContinuation { c in control.async {
      let o = self.photoOutput; guard self.session?.isRunning == true, let link = o.connection(with: .video) else { c.resume(throwing: Trouble("Сейчас фото недоступно")); return }
      let turn = ((e.lens.front ? e.turn - hold : e.turn + hold) % 360 + 360) % 360
      if #available(iOS 17.0, *) { if link.isVideoRotationAngleSupported(CGFloat(turn)) { link.videoRotationAngle = CGFloat(turn) } } else if link.isVideoOrientationSupported { link.videoOrientation = [90: .portrait, 270: .portraitUpsideDown, 0: .landscapeRight, 180: .landscapeLeft][turn] ?? .portrait }
      if link.isVideoMirroringSupported { link.automaticallyAdjustsVideoMirroring = false; link.isVideoMirrored = plan.mirror && e.lens.front }
      let bayer = o.availableRawPhotoPixelFormatTypes.first { AVCapturePhotoOutput.isBayerRAWPixelFormat($0) } ?? o.availableRawPhotoPixelFormatTypes.first
      let s: AVCapturePhotoSettings = plan.raw && !plan.film ? bayer.map { AVCapturePhotoSettings(rawPixelFormatType: $0, processedFormat: [AVVideoCodecKey: AVVideoCodecType.jpeg]) } ?? AVCapturePhotoSettings(format: [AVVideoCodecKey: AVVideoCodecType.jpeg]) : AVCapturePhotoSettings(format: [AVVideoCodecKey: AVVideoCodecType.jpeg])
      if s.rawPhotoPixelFormatType == 0 { s.maxPhotoDimensions = o.maxPhotoDimensions; s.photoQualityPrioritization = plan.soft || plan.film ? .speed : quick || self.hand.iso != nil ? .balanced : .quality }
      let want: AVCaptureDevice.FlashMode = flash == "on" ? .on : flash == "auto" ? .auto : .off; if !plan.film, o.supportedFlashModes.contains(want) { s.flashMode = want }
      let made = Shot { done in self.control.async { self.shots[s.uniqueID] = nil }; if done.photo == nil { c.resume(throwing: done.failed ?? Trouble("Камера не отдала снимок. Попробуй ещё раз.")) } else { c.resume(returning: done) } }
      self.shots[s.uniqueID] = made; o.capturePhoto(with: s, delegate: made)
    } }
  }
  private var sweep: Sweep?, mate: Data?, still = false
  private func panorama(_ hold: Int, _ l: Look) async throws -> Data {
    try await withCheckedThrowingContinuation { c in work.async {
      guard self.sweep == nil else { c.resume(throwing: Trouble("Снимок ещё делается")); return }
      guard let e = self.eye, let f = e.frame, let p = self.painter.plate(f, turn: e.turn, own: false) else { c.resume(throwing: Trouble("Камера ещё не готова")); return }
      do { self.sweep = try Sweep(self.painter, p, hold: hold, look: l) { c.resume(with: $0) } } catch { c.resume(throwing: error); return }
      // Parts of one picture must match: light and colour stay as they are until it is done.
      self.hold(true)
    } }
  }
  private func hold(_ on: Bool) { control.async { self.still = on; self.adjust() } }
  private func sweepOn(_ plate: Plate) {
    guard let s = sweep else { return }
    do { try s.add(plate); if !s.enough { return }; sweep = nil; hold(false); s.give(Result { try s.picture() }) } catch { sweep = nil; hold(false); s.give(.failure(error)) }
  }
  /// A picture that was being made cannot be finished when the camera changes or goes.
  private func drop(_ words: String) { if let t = tracing { tracing = nil; t.give(.failure(Trouble(words))) }; if let s = sweep { sweep = nil; hold(false); s.give(.failure(Trouble(words))) } }
  /// Both cameras in one photo, painted as the film is.
  private func both(_ hold: Int) throws -> Data {
    guard let e = eye, let f = e.frame, let p = painter.plate(f, turn: e.turn, own: e.lens.front), let c = painter.queue.makeCommandBuffer() else { throw Trouble("Камера ещё не готова") }
    let lying = hold % 180 != 0; return try Darkroom.jpeg(width: lying ? 1920 : 1080, height: lying ? 1080 : 1920, painter: painter, commands: c, facts: nil) { t, c in self.compose(p, on: t, c, hold, 0, false, 0) }
  }
  func close() {
    stopLost(""); work.async { self.drop("Камера закрылась") }; control.async { self.closed = true; self.timer?.cancel(); self.watchers.forEach(NotificationCenter.default.removeObserver); self.session?.stopRunning(); self.ear?.stopRunning(); self.session = nil; self.ear = nil; try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation) }
  }
}

/// Filters, portrait and other shapes for a finished photo: the shaders of the viewfinder at the full size of the photo.
enum Darkroom {
  static func develop(_ data: Data, _ look: Look, shape: Double, melt: Bool = true, aim: SIMD2<Float>? = nil, over: Float = 1, others: [Data] = [], lift: Float = 0, together: Bool = false) throws -> Data {
    // A series needs room for the sum of its frames: very large photos are halved.
    let many = !others.isEmpty || lift > 0, limit = many ? 5000 : 16384, painter = try Painter(), first = try Blend.load(data, limit: limit), facts = first.facts
    var plate = first.plate
    if together, let second = others.first { plate = Plate(y: try Blend.together(painter, first, second, limit: limit), c: nil, turn: 0, own: false) }
    else if many { plate = Plate(y: try Blend.stack(painter, first, others, limit: limit, lift: lift), c: nil, turn: first.turn, own: first.own) }
    var ow = plate.turn % 180 != 0 ? plate.y.height : plate.y.width, oh = plate.turn % 180 != 0 ? plate.y.width : plate.y.height
    if shape > 0 { let own = Double(max(ow, oh)) / Double(min(ow, oh)); if shape > own { if ow > oh { oh = Int(Double(ow) / shape) } else { ow = Int(Double(oh) / shape) } } else { if ow > oh { ow = Int(Double(oh) * shape) } else { oh = Int(Double(ow) * shape) } } }
    if over > 1.01 { let k = max(1 / Double(over), min(1, 2400 / Double(max(ow, oh)))); ow = Int(Double(ow) * k); oh = Int(Double(oh) * k) }
    var stroke = Stroke(plate: plate); stroke.over = over; if look.framed { stroke.place = look.window(Float(ow), Float(oh)) }; guard let commands = painter.queue.makeCommandBuffer() else { throw Trouble("Видеочип занят") }
    if melt, look.melt > 0, let b = Depth.square(Depth.photo), let tiny = painter.texture(b, 0, .bgra8Unorm), let first = painter.queue.makeCommandBuffer() {
      painter.paint(first, Stroke(plate: plate, whole: true), Look(), on: tiny, clear: true, seconds: 0); first.commit(); first.waitUntilCompleted(); let up = plate.upright, sw = up > 1 ? Int(1440 * up) : 1440, sh = up > 1 ? 1440 : Int(1440 / up), f = try Depth().find(b, aim: aim, still: true)
      if let a = painter.sheet(sw, sh), let s = painter.sheet(sw, sh) { painter.lens(commands, plate, map: f.map, mapHold: 0, focus: f.focus, open: look.melt, field: a, second: s, fine: true); stroke.soft = a; stroke.power = 1 }
    }
    return try jpeg(width: ow / 2 * 2, height: oh / 2 * 2, painter: painter, commands: commands, facts: facts) { target, c in painter.paint(c, stroke, look, on: target, clear: true, seconds: 7) }
  }
  static func jpeg(width: Int, height: Int, painter: Painter, commands: MTLCommandBuffer, facts: [CFString: Any]?, _ draw: (MTLTexture, MTLCommandBuffer) -> Void) throws -> Data {
    var b: CVPixelBuffer?; CVPixelBufferCreate(nil, width, height, kCVPixelFormatType_32BGRA, [kCVPixelBufferMetalCompatibilityKey: true, kCVPixelBufferIOSurfacePropertiesKey: [String: Any]()] as CFDictionary, &b); guard let b, let t = painter.texture(b, 0, .bgra8Unorm) else { throw Trouble("Видеочипу не хватило памяти") }
    draw(t, commands); commands.commit(); commands.waitUntilCompleted(); CVPixelBufferLockBaseAddress(b, .readOnly); defer { CVPixelBufferUnlockBaseAddress(b, .readOnly) }
    guard let c = CGContext(data: CVPixelBufferGetBaseAddress(b), width: width, height: height, bitsPerComponent: 8, bytesPerRow: CVPixelBufferGetBytesPerRow(b), space: CGColorSpace(name: CGColorSpace.sRGB)!, bitmapInfo: CGImageAlphaInfo.noneSkipFirst.rawValue | CGBitmapInfo.byteOrder32Little.rawValue), let image = c.makeImage() else { throw Trouble("Не удалось сохранить снимок") }
    var own = facts ?? [:]; own[kCGImagePropertyOrientation] = 1; own[kCGImagePropertyPixelWidth] = nil; own[kCGImagePropertyPixelHeight] = nil; own[kCGImagePropertyMakerAppleDictionary] = nil; if var x = own[kCGImagePropertyTIFFDictionary] as? [CFString: Any] { x[kCGImagePropertyTIFFOrientation] = 1; own[kCGImagePropertyTIFFDictionary] = x }; own[kCGImageDestinationLossyCompressionQuality] = 0.95
    let data = NSMutableData(); guard let to = CGImageDestinationCreateWithData(data, "public.jpeg" as CFString, 1, nil) else { throw Trouble("Не удалось сохранить снимок") }; CGImageDestinationAddImage(to, image, own as CFDictionary); guard CGImageDestinationFinalize(to) else { throw Trouble("Не удалось сохранить снимок") }; return data as Data
  }
}
