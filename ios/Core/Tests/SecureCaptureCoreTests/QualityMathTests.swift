import XCTest

@testable import SecureCaptureCore

final class QualityMathTests: XCTestCase {
  private let w = 64
  private let h = 64

  private func checkerboard(_ cell: Int) -> [Int] {
    (0..<(w * h)).map { i in ((i % w) / cell + (i / w) / cell) % 2 == 0 ? 0 : 255 }
  }

  private func blur(_ src: [Int], passes: Int) -> [Int] {
    var cur = src
    for _ in 0..<passes {
      var out = cur
      for y in 1..<(h - 1) {
        for x in 1..<(w - 1) {
          var s = 0
          for dy in -1...1 {
            for dx in -1...1 { s += cur[(y + dy) * w + x + dx] }
          }
          out[y * w + x] = s / 9
        }
      }
      cur = out
    }
    return cur
  }

  func testFlatImageHasZeroVariance() {
    XCTAssertEqual(QualityMath.laplacianVariance([Int](repeating: 128, count: w * h), width: w, height: h), 0, accuracy: 1e-9)
  }

  func testSharpScoresHigherThanBlurred() {
    let sharp = checkerboard(4)
    let sharpScore = QualityMath.laplacianVariance(sharp, width: w, height: h)
    let softScore = QualityMath.laplacianVariance(blur(sharp, passes: 3), width: w, height: h)
    XCTAssertGreaterThan(sharpScore, softScore * 4)
  }

  func testMoreBlurMeansLowerScore() {
    let base = checkerboard(8)
    let one = QualityMath.laplacianVariance(blur(base, passes: 1), width: w, height: h)
    let four = QualityMath.laplacianVariance(blur(base, passes: 4), width: w, height: h)
    XCTAssertGreaterThan(one, four)
  }

  func testBrightnessIsTheMean() {
    XCTAssertEqual(QualityMath.meanBrightness([Int](repeating: 0, count: 10)), 0)
    XCTAssertEqual(QualityMath.meanBrightness(checkerboard(4)), 127.5)
    XCTAssertEqual(QualityMath.meanBrightness([]), 0)
  }

  func testLumaWeights() {
    XCTAssertEqual(QualityMath.luma(255, 255, 255), 255)
    XCTAssertEqual(QualityMath.luma(0, 0, 0), 0)
    XCTAssertEqual(QualityMath.luma(0, 255, 0), 149)
  }

  func testScaledSizeKeepsAspectAndNeverUpscales() {
    XCTAssertTrue(QualityMath.scaledSize(width: 4000, height: 3000) == (640, 480))
    XCTAssertTrue(QualityMath.scaledSize(width: 1080, height: 1920) == (360, 640))
    XCTAssertTrue(QualityMath.scaledSize(width: 300, height: 200) == (300, 200))
  }

  func testTinyImagesScoreZero() {
    XCTAssertEqual(QualityMath.laplacianVariance([255, 255, 255, 255], width: 2, height: 2), 0)
  }
}
