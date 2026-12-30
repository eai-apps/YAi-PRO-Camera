import AVKit
import CoreMotion
import ExpoModulesCore
import UIKit

/// The viewfinder. The camera lives exactly as long as this view is on the screen and ``active``.
final class ProCameraView: ExpoView {
  static weak var current: ProCameraView?
  let onStage = EventDispatcher()
  private let glass = CAMetalLayer(), motion = CMMotionManager()
  private(set) var stage: Stage?
  private var setup: Setup?, hand: Hand?, look: Look?, hears: Hears?, zoomed = 1.0, hold = 0
  var tilt = false
  var active = false { didSet { decide() } }
  /// The person has left the app; the camera comes back by itself.
  var away = false { didSet { decide() } }
  static weak var last: ProCameraView?
  private func decide() { active && !away ? open() : shut() }
  required init(appContext: AppContext? = nil) {
    super.init(appContext: appContext); clipsToBounds = true; backgroundColor = .black
    glass.device = Painter.device; glass.pixelFormat = .bgra8Unorm; glass.framebufferOnly = true; glass.isOpaque = true; glass.maximumDrawableCount = 3; glass.allowsNextDrawableTimeout = true; glass.colorspace = CGColorSpace(name: CGColorSpace.sRGB); layer.addSublayer(glass)
  }
  func setup(_ v: Setup) { setup = v; stage?.set(v) }
  func hand(_ v: Hand) { hand = v; stage?.set(v) }
  func look(_ v: Look) { look = v; stage?.set(v) }
  func hears(_ v: Hears) { hears = v; stage?.hear(v) }
  func zoom(_ v: Double) { zoomed = v; stage?.zoomTo(v) }
  override func layoutSubviews() {
    super.layoutSubviews(); let k = window?.screen.scale ?? 2; CATransaction.begin(); CATransaction.setDisableActions(true); glass.frame = bounds; glass.contentsScale = k; if bounds.width > 0 { glass.drawableSize = CGSize(width: bounds.width * k, height: bounds.height * k) }; CATransaction.commit(); stage?.screenHold = side()
  }
  private func side() -> Int { switch window?.windowScene?.interfaceOrientation { case .landscapeRight: return 270; case .landscapeLeft: return 90; case .portraitUpsideDown: return 180; default: return 0 } }
  private func open() {
    guard active, !away, stage == nil, window != nil else { return }
    do {
      let s = try Stage(screen: glass) { [weak self] m in DispatchQueue.main.async { self?.onStage(m) } }; stage = s; ProCameraView.current = self; s.screenHold = side(); s.phoneHold = hold
      if let look { s.set(look) }; if let hand { s.set(hand) }; s.zoomTo(zoomed); if let setup { s.set(setup) }; if let hears { s.hear(hears) }
    } catch { onStage(["kind": "error", "message": (error as? Trouble)?.words ?? error.localizedDescription]) }
  }
  private func shut() { stage?.close(); stage = nil; if ProCameraView.current === self { ProCameraView.current = nil } }
  override func didMoveToWindow() {
    super.didMoveToWindow(); if window != nil { ProCameraView.last = self }; if window == nil { motion.stopDeviceMotionUpdates(); shut(); return }; if active { open() }
    guard motion.isDeviceMotionAvailable, !motion.isDeviceMotionActive else { return }; motion.deviceMotionUpdateInterval = 0.066
    motion.startDeviceMotionUpdates(to: .main) { [weak self] m, _ in
      guard let self, let g = m?.gravity else { return }; let flat = abs(g.z) > 0.86, angle = (atan2(g.x, -g.y) * 180 / .pi + 360).truncatingRemainder(dividingBy: 360)
      if !flat, abs((angle - Double(self.hold) + 540).truncatingRemainder(dividingBy: 360) - 180) > 55 { self.hold = Int((angle / 90).rounded()) * 90 % 360; self.stage?.phoneHold = self.hold; self.onStage(["kind": "hold", "hold": self.hold]) }
      if self.tilt { self.onStage(["kind": "tilt", "roll": (angle - Double(self.hold) + 540).truncatingRemainder(dividingBy: 360) - 180, "flat": flat, "x": -g.x * 9.8, "y": -g.y * 9.8]) }
    }
  }
  /// Volume keys, headsets and the Camera Control button press the shutter (iOS 17.2 and newer).
  private static var keys: UIInteraction?; private static weak var keysWindow: UIWindow?
  static func listen(_ on: Bool, _ press: @escaping () -> Void) {
    guard #available(iOS 17.2, *) else { return }
    if let w = UIApplication.shared.connectedScenes.compactMap({ $0 as? UIWindowScene }).flatMap(\.windows).first(where: \.isKeyWindow), w !== keysWindow { if let k = keys { keysWindow?.removeInteraction(k) }; let k = AVCaptureEventInteraction { e in if e.phase == .began { press() } }; w.addInteraction(k); keys = k; keysWindow = w }
    (keys as? AVCaptureEventInteraction)?.isEnabled = on
  }
}
