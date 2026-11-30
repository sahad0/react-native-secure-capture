// swift-tools-version:5.9
//
// Test harness only. The library itself ships through CocoaPods
// (SecureCapture.podspec), which compiles these same sources into the pod.
// This package exists so the pure Swift parts (file format, crypto, quality
// math) can run under `swift test` on a Mac or in CI without a simulator.

import PackageDescription

let package = Package(
  name: "SecureCaptureCore",
  platforms: [.macOS(.v12), .iOS(.v15)],
  targets: [
    .target(name: "SecureCaptureCore", path: "Sources/SecureCaptureCore"),
    .testTarget(
      name: "SecureCaptureCoreTests",
      dependencies: ["SecureCaptureCore"],
      path: "Tests/SecureCaptureCoreTests"
    ),
  ]
)
