import UIKit
import VisionKit

/// Wraps VNDocumentCameraViewController: the system document camera with edge
/// detection, perspective correction and multi-page support.
final class DocumentScanner: NSObject, VNDocumentCameraViewControllerDelegate {
  typealias Completion = (Result<[UIImage], SCError>) -> Void

  private let maxPages: Int
  private var completion: Completion?

  init(maxPages: Int) {
    self.maxPages = max(1, maxPages)
  }

  static var isSupported: Bool {
    VNDocumentCameraViewController.isSupported
  }

  /// Call on the main thread.
  func present(from presenter: UIViewController, completion: @escaping Completion) {
    self.completion = completion
    let controller = VNDocumentCameraViewController()
    controller.delegate = self
    controller.modalPresentationStyle = .fullScreen
    presenter.present(controller, animated: true)
  }

  func documentCameraViewController(
    _ controller: VNDocumentCameraViewController,
    didFinishWith scan: VNDocumentCameraScan
  ) {
    let count = min(scan.pageCount, maxPages)
    let images = (0..<count).map { scan.imageOfPage(at: $0) }
    controller.dismiss(animated: true) { self.finish(.success(images)) }
  }

  func documentCameraViewControllerDidCancel(_ controller: VNDocumentCameraViewController) {
    controller.dismiss(animated: true) {
      self.finish(.failure(SCError(ErrorCode.cancelled, "Capture was cancelled")))
    }
  }

  func documentCameraViewController(
    _ controller: VNDocumentCameraViewController,
    didFailWithError error: Error
  ) {
    controller.dismiss(animated: true) {
      self.finish(.failure(SCError(ErrorCode.cameraUnavailable, error.localizedDescription)))
    }
  }

  private func finish(_ result: Result<[UIImage], SCError>) {
    let done = completion
    completion = nil
    done?(result)
  }
}
