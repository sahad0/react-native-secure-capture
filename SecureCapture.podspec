require "json"

package = JSON.parse(File.read(File.join(__dir__, "package.json")))

Pod::Spec.new do |s|
  s.name         = "SecureCapture"
  s.version      = package["version"]
  s.summary      = package["description"]
  s.homepage     = package["homepage"]
  s.license      = package["license"]
  s.authors      = package["author"]

  s.platforms    = { :ios => min_ios_version_supported }
  s.source       = { :git => "https://github.com/sahad0/react-native-secure-capture.git", :tag => "v#{s.version}" }

  s.source_files = "ios/**/*.{h,m,mm,swift}"
  # ios/Core is also a Swift package used only to run the unit tests.
  s.exclude_files = ["ios/Core/Package.swift", "ios/Core/Tests/**/*"]
  s.private_header_files = "ios/**/*.h"
  s.swift_version = "5.0"
  s.frameworks = "VisionKit", "AVFoundation", "LocalAuthentication", "Security", "CryptoKit", "ImageIO"

  s.pod_target_xcconfig = {
    "DEFINES_MODULE" => "YES"
  }

  install_modules_dependencies(s)
end
