import AVFoundation
import UIKit

/// One camera as an app may open it: a single glass or a group of them that the system switches by itself.
struct Lens {
  let device: AVCaptureDevice, ratio: Double, inner: Bool
  var key: String { device.uniqueID }
  var front: Bool { device.position == .front }
  /// Zoom factor at which this camera sees like the main glass: a group begins with its widest one.
  var one: Double { device.isVirtualDevice && device.constituentDevices.first?.deviceType == .builtInUltraWideCamera ? device.virtualDeviceSwitchOverVideoZoomFactors.first?.doubleValue ?? 1 : 1 }
  var near: Double { device.isLockingFocusWithCustomLensPositionSupported ? (device.minimumFocusDistance > 0 ? 1000 / Double(device.minimumFocusDistance) : 10) : 0 }

  static func all() -> [Lens] {
    func find(_ side: AVCaptureDevice.Position, _ kinds: [AVCaptureDevice.DeviceType]) -> [AVCaptureDevice] { AVCaptureDevice.DiscoverySession(deviceTypes: kinds, mediaType: .video, position: side).devices }
    var out: [Lens] = []
    for side in [AVCaptureDevice.Position.back, .front] {
      let single = find(side, [.builtInWideAngleCamera, .builtInUltraWideCamera, .builtInTelephotoCamera])
      let group = find(side, [.builtInTripleCamera, .builtInDualWideCamera, .builtInDualCamera]).first
      let wide = single.first { $0.deviceType == .builtInWideAngleCamera } ?? single.first
      func angle(_ d: AVCaptureDevice) -> Double { tan(Double(d.activeFormat.videoFieldOfView) * .pi / 360) }
      if let group { out.append(Lens(device: group, ratio: 1, inner: false)) }
      for d in single { out.append(Lens(device: d, ratio: d == wide ? 1 : wide.map { angle($0) / max(0.01, angle(d)) } ?? 1, inner: group != nil || d != wide)) }
    }
    return out
  }
  private static func size(_ f: AVCaptureDevice.Format) -> CMVideoDimensions { CMVideoFormatDescriptionGetDimensions(f.formatDescription) }
  private static func usual(_ f: AVCaptureDevice.Format) -> Bool { CMFormatDescriptionGetMediaSubType(f.formatDescription) == kCVPixelFormatType_420YpCbCr8BiPlanarFullRange }
  private static func films(_ f: AVCaptureDevice.Format, _ fps: Double) -> Bool { f.videoSupportedFrameRateRanges.contains { $0.minFrameRate <= fps && $0.maxFrameRate >= fps - 0.01 } }
  /// The best format of the sensor for a film; ``pair`` asks for one that works beside another camera.
  static func format(_ d: AVCaptureDevice, _ width: Int, _ height: Int, _ fps: Int, pair: Bool) -> AVCaptureDevice.Format? {
    d.formats.filter { usual($0) && Int(size($0).width) == width && Int(size($0).height) == height && films($0, Double(fps)) && (!pair || $0.isMultiCamSupported) }
      .max { a, b in (pair ? (a.isVideoBinned ? 1 : 0, 0) : (a.isVideoBinned ? 0 : 1, Int(a.supportedMaxPhotoDimensions.map { $0.width }.max() ?? 0))) < (pair ? (b.isVideoBinned ? 1 : 0, 0) : (b.isVideoBinned ? 0 : 1, Int(b.supportedMaxPhotoDimensions.map { $0.width }.max() ?? 0))) }
  }
  static func report() -> [String: Any] {
    #if targetEnvironment(simulator)
    // A simulator has no camera. These invented lenses only let the screens be seen.
    let v: [[String: Any]] = [24, 30, 60].map { ["w": 3840, "h": 2160, "fps": $0, "codecs": ["hevc"]] } + [24, 30, 60].map { ["w": 1920, "h": 1080, "fps": $0, "codecs": ["h264", "hevc"]] }
    func fake(_ key: String, _ more: [String: Any]) -> [String: Any] { let base: [String: Any] = ["key": key, "front": false, "hidden": false, "inner": true, "virtual": false, "ratio": 1, "focal35": 26, "aperture": 1.8, "level": "apple", "manual": true, "minIso": 50, "maxIso": 6400, "minNs": 2e4, "maxNs": 1e9, "near": 7, "kelvin": true, "flat": false, "raw": true, "ten": true, "steady": true, "optical": false, "torch": true, "minEv": -8, "maxEv": 8, "minZoom": 1, "maxZoom": 30, "photoW": 4032, "photoH": 3024, "videos": v, "slow": [["w": 1920, "h": 1080, "fps": 120]]]; return base.merging(more) { $1 } }
    return ["phone": "Simulator", "system": "iOS", "pairsKnown": true, "pairs": [["w", "f"]], "lenses": [fake("all", ["inner": false, "virtual": true, "manual": false, "near": 0, "kelvin": false, "minZoom": 0.5]), fake("w", [:]), fake("u", ["ratio": 0.5]), fake("f", ["front": true, "inner": false, "torch": false])]]
    #else
    var info = utsname(); uname(&info)
    let model = withUnsafeBytes(of: &info.machine) { String(decoding: $0.prefix { $0 != 0 }, as: UTF8.self) }, lenses = all()
    var pairs: [[String]] = []
    if AVCaptureMultiCamSession.isMultiCamSupported {
      let sets = AVCaptureDevice.DiscoverySession(deviceTypes: [.builtInWideAngleCamera, .builtInUltraWideCamera, .builtInTelephotoCamera], mediaType: .video, position: .unspecified).supportedMultiCamDeviceSets
      pairs = sets.map { $0.map(\.uniqueID) }.filter { $0.count == 2 }
    }
    return ["phone": "\(UIDevice.current.model) (\(model))", "system": "\(UIDevice.current.systemName) \(UIDevice.current.systemVersion)", "pairs": pairs, "pairsKnown": true, "lenses": lenses.map { $0.facts() }]
    #endif
  }
  private func facts() -> [String: Any] {
    let d = device, all = d.formats.filter(Lens.usual)
    var videos: [[String: Any]] = [], slow: [[String: Any]] = []
    for (w, h) in [(3840, 2160), (1920, 1080), (1280, 720)] {
      let own = all.filter { Int(Lens.size($0).width) == w && Int(Lens.size($0).height) == h }
      for fps in [24, 25, 30, 50, 60] where own.contains(where: { Lens.films($0, Double(fps)) }) { videos.append(["w": w, "h": h, "fps": fps, "codecs": h == 2160 && fps > 30 ? ["hevc"] : ["h264", "hevc"]]) }
      for fps in [120, 240] where own.contains(where: { Lens.films($0, Double(fps)) }) { slow.append(["w": w, "h": h, "fps": fps]) }
    }
    let photo = d.formats.flatMap(\.supportedMaxPhotoDimensions).max { Int($0.width) * Int($0.height) < Int($1.width) * Int($1.height) }, f = d.activeFormat, single = !d.isVirtualDevice
    let ten = d.formats.contains { CMFormatDescriptionGetMediaSubType($0.formatDescription) == kCVPixelFormatType_420YpCbCr10BiPlanarVideoRange && $0.isVideoHDRSupported }
    return ["key": key, "front": front, "hidden": false, "inner": inner, "virtual": !single, "ratio": ratio, "focal35": 36 / (2 * tan(Double(f.videoFieldOfView) * .pi / 360)) * (d.isVirtualDevice ? one : 1), "aperture": Double(d.lensAperture), "level": "apple",
      "manual": single && d.isExposureModeSupported(.custom), "minIso": Double(f.minISO.rounded(.up)), "maxIso": Double(f.maxISO.rounded(.down)), "minNs": f.minExposureDuration.seconds * 1e9, "maxNs": f.maxExposureDuration.seconds * 1e9,
      "near": single ? near : 0, "kelvin": single && d.isLockingWhiteBalanceWithCustomDeviceGainsSupported, "flat": false, "raw": single && !front, "ten": ten, "steady": d.formats.contains { $0.isVideoStabilizationModeSupported(.standard) }, "optical": false, "torch": d.hasTorch,
      "minEv": Double(d.minExposureTargetBias), "maxEv": Double(d.maxExposureTargetBias), "minZoom": 1 / one, "maxZoom": Double(d.maxAvailableVideoZoomFactor) / one, "photoW": Int(photo?.width ?? 0), "photoH": Int(photo?.height ?? 0), "videos": videos, "slow": slow]
  }
}
