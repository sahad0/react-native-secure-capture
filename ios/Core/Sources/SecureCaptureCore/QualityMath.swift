import Foundation

/// Plain math on a grayscale buffer. Mirrors QualityMath.kt on Android step for
/// step, so the same photo gets roughly the same scores on both platforms.
enum QualityMath {
  /// Images are scaled so the long side is this many pixels before scoring.
  static let analysisSize = 640

  /// Rec. 601 luma, 0...255.
  static func luma(_ r: Int, _ g: Int, _ b: Int) -> Int {
    (299 * r + 587 * g + 114 * b) / 1000
  }

  /// Mean of the buffer, 0...255.
  static func meanBrightness(_ gray: [Int]) -> Double {
    guard !gray.isEmpty else { return 0 }
    var sum = 0
    for v in gray { sum += v }
    return Double(sum) / Double(gray.count)
  }

  /// Variance of the 4-neighbour Laplacian over interior pixels.
  /// Sharp edges give large responses; a blurred image gives small ones.
  static func laplacianVariance(_ gray: [Int], width: Int, height: Int) -> Double {
    precondition(gray.count == width * height, "buffer size does not match dimensions")
    guard width >= 3, height >= 3 else { return 0 }
    var sum = 0.0
    var sumSq = 0.0
    var n = 0.0
    gray.withUnsafeBufferPointer { g in
      for y in 1..<(height - 1) {
        let row = y * width
        for x in 1..<(width - 1) {
          let i = row + x
          let lap = Double(g[i - width] + g[i + width] + g[i - 1] + g[i + 1] - 4 * g[i])
          sum += lap
          sumSq += lap * lap
          n += 1
        }
      }
    }
    let mean = sum / n
    return sumSq / n - mean * mean
  }

  /// Target size for analysis, keeping aspect ratio. Never upscales.
  static func scaledSize(width: Int, height: Int, maxSide: Int = analysisSize) -> (width: Int, height: Int) {
    let longSide = max(width, height)
    guard longSide > maxSide else { return (width, height) }
    let scale = Double(maxSide) / Double(longSide)
    return (
      max(1, Int((Double(width) * scale).rounded())),
      max(1, Int((Double(height) * scale).rounded()))
    )
  }
}
