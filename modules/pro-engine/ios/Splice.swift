import AVFoundation
import Metal

/// The last and first third of a second around a splice: "white", "whip", "spin" and "glitch".
/// The picture and the numbers are those of Cut.kt: change both.
final class Splice: NSObject, AVVideoCompositing, @unchecked Sendable {
  /// In the order of the numbers in the shader.
  static let kinds = ["black", "white", "zoom", "whip", "spin", "glitch"]
  /// One film of the row: where it lies in time and how it is turned and fitted into the picture.
  final class Step: NSObject, AVVideoCompositionInstructionProtocol, @unchecked Sendable {
    let timeRange: CMTimeRange, track: CMPersistentTrackID, move: CGAffineTransform, natural: CGSize, kind: Int, enters: Bool, leaves: Bool
    let enablePostProcessing = false, containsTweening = true, passthroughTrackID = kCMPersistentTrackID_Invalid
    var requiredSourceTrackIDs: [NSValue]? { [NSNumber(value: track)] }
    init(_ range: CMTimeRange, track: CMPersistentTrackID, move: CGAffineTransform, natural: CGSize, kind: Int, enters: Bool, leaves: Bool) { timeRange = range; self.track = track; self.move = move; self.natural = natural; self.kind = kind; self.enters = enters; self.leaves = leaves }
  }
  private var painter: Painter?
  var sourcePixelBufferAttributes: [String: any Sendable]? { [kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA, kCVPixelBufferMetalCompatibilityKey as String: true] }
  var requiredPixelBufferAttributesForRenderContext: [String: any Sendable] { [kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA, kCVPixelBufferMetalCompatibilityKey as String: true] }
  func renderContextChanged(_ newRenderContext: AVVideoCompositionRenderContext) {}
  func startRequest(_ request: AVAsynchronousVideoCompositionRequest) {
    autoreleasepool {
      do {
        let p = try painter ?? Painter(); painter = p
        guard let step = request.videoCompositionInstruction as? Step, let from = request.sourceFrame(byTrackID: step.track), let into = request.renderContext.newPixelBuffer(), let a = p.texture(from, 0, .bgra8Unorm), let b = p.texture(into, 0, .bgra8Unorm), let c = p.queue.makeCommandBuffer() else { throw Trouble("Склейка не удалась") }
        let t = (request.compositionTime - step.timeRange.start).seconds, length = step.timeRange.duration.seconds, room = min(0.33, length / 3)
        let come = step.enters ? min(1, max(0, 1 - t / room)) : 0, go = step.leaves ? min(1, max(0, 1 - (length - t) / room)) : 0
        p.splice(c, a, move: step.move, natural: step.natural, kind: step.kind, part: Float(max(come, go)), way: go > come ? 1 : -1, on: b)
        c.commit(); c.waitUntilCompleted(); withExtendedLifetime(from) {}
        request.finish(withComposedVideoFrame: into)
      } catch { request.finish(with: error) }
    }
  }
}
