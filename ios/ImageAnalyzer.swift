import CoreGraphics
import Foundation
import ImageIO

struct QualityScores {
  let blurScore: Double
  let brightness: Double
}

/// Turns an image into the grayscale buffer QualityMath expects.
enum ImageAnalyzer {
  static func analyze(_ image: CGImage) -> QualityScores {
    let size = QualityMath.scaledSize(width: image.width, height: image.height)
    let w = size.width
    let h = size.height
    var pixels = [UInt8](repeating: 0, count: w * h * 4)
    let drawn: Bool = pixels.withUnsafeMutableBytes { buffer in
      guard let ctx = CGContext(
        data: buffer.baseAddress,
        width: w,
        height: h,
        bitsPerComponent: 8,
        bytesPerRow: w * 4,
        space: CGColorSpaceCreateDeviceRGB(),
        bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue
      ) else { return false }
      ctx.interpolationQuality = .medium
      ctx.draw(image, in: CGRect(x: 0, y: 0, width: w, height: h))
      return true
    }
    guard drawn else { return QualityScores(blurScore: 0, brightness: 0) }

    var gray = [Int](repeating: 0, count: w * h)
    for i in 0..<(w * h) {
      let p = i * 4
      gray[i] = QualityMath.luma(Int(pixels[p]), Int(pixels[p + 1]), Int(pixels[p + 2]))
    }
    return QualityScores(
      blurScore: QualityMath.laplacianVariance(gray, width: w, height: h),
      brightness: QualityMath.meanBrightness(gray)
    )
  }

  /// Reads a downsampled copy with ImageIO so large photos are not fully decoded.
  static func analyzeFile(_ url: URL) -> (width: Int, height: Int, scores: QualityScores)? {
    guard
      let source = CGImageSourceCreateWithURL(url as CFURL, nil),
      let props = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
      let width = props[kCGImagePropertyPixelWidth] as? Int,
      let height = props[kCGImagePropertyPixelHeight] as? Int
    else { return nil }

    let options: [CFString: Any] = [
      kCGImageSourceCreateThumbnailFromImageAlways: true,
      kCGImageSourceThumbnailMaxPixelSize: QualityMath.analysisSize * 2,
      kCGImageSourceShouldCacheImmediately: true,
    ]
    guard let thumb = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary) else {
      return nil
    }
    return (width, height, analyze(thumb))
  }
}
