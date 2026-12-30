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
  s.frameworks     = 'AVFoundation', 'AVKit', 'Metal', 'MetalKit', 'QuartzCore', 'Photos', 'QuickLook', 'Vision', 'CoreMotion', 'ImageIO'
  s.swift_version  = '5.9'
  s.pod_target_xcconfig = { 'DEFINES_MODULE' => 'YES', 'SWIFT_COMPILATION_MODE' => 'wholemodule' }
  s.source_files   = '**/*.swift'
end
