require 'fileutils'
# One model for both systems: it lives with the Android engine and is copied here while the pods are installed.
FileUtils.mkdir_p(File.join(__dir__, 'model')); FileUtils.cp(File.join(__dir__, '../android/src/main/assets/depth.onnx'), File.join(__dir__, 'model/depth.onnx')); FileUtils.cp(Dir[File.join(__dir__, '../android/src/main/assets/music/*.m4a')], File.join(__dir__, 'model'))
system(File.join(__dir__, 'runtime.sh')) || raise('The runtime of the depth model did not come')
Pod::Spec.new do |s|
  s.name           = 'ProEngine'
  s.version        = '0.1.0'
  s.summary        = 'YAi Pro Camera: camera engine'
  s.author         = 'YAi'
  s.homepage       = 'https://yaicam.pages.dev'
  s.license        = { :type => 'Proprietary' }
  s.platforms      = { :ios => '16.4' }
  s.source         = { :git => '' }
  s.static_framework = true
  s.dependency 'ExpoModulesCore'
  s.vendored_frameworks = 'runtime/onnxruntime.xcframework'
  s.libraries = 'c++'
  s.weak_frameworks = 'CoreML'
  s.resource_bundles = { 'ProEngineModel' => ['model/depth.onnx', 'model/*.m4a'] }
  s.frameworks     = 'AVFoundation', 'AVKit', 'Metal', 'MetalKit', 'QuartzCore', 'Photos', 'QuickLook', 'Vision', 'CoreMotion', 'CoreLocation', 'ImageIO'
  s.swift_version  = '5.9'
  s.pod_target_xcconfig = { 'DEFINES_MODULE' => 'YES', 'SWIFT_COMPILATION_MODE' => 'wholemodule', 'SWIFT_ACTIVE_COMPILATION_CONDITIONS' => '$(inherited) PRO_BRAIN' }
  s.source_files   = '*.{h,m,swift}'
end
