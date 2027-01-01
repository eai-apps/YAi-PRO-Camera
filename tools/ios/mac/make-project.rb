# A tiny Xcode project that signs the app finished on GitHub. The MacBook then needs only Xcode: no Node, no CocoaPods, no compiling.
# usage: ruby make-project.rb <folder with app/YAiProCamera.app and Stub.swift> <version> <lowest iOS>
require 'xcodeproj'
folder, version, lowest = ARGV
project = Xcodeproj::Project.new(File.join(folder, 'YAi.xcodeproj'))
phone = project.new_target(:application, 'YAiProCamera', :ios, lowest, nil, :swift)
phone.frameworks_build_phase.clear
phone.source_build_phase.add_file_reference(project.new_file('Stub.swift'))
phone.build_configurations.each { |c| c.build_settings.merge!('MARKETING_VERSION' => version, 'CURRENT_PROJECT_VERSION' => '1', 'CODE_SIGN_STYLE' => 'Automatic', 'SWIFT_VERSION' => '5.0', 'ENABLE_USER_SCRIPT_SANDBOXING' => 'NO', 'ENABLE_DEBUG_DYLIB' => 'NO',
  'PRODUCT_NAME' => '$(TARGET_NAME)', 'PRODUCT_BUNDLE_IDENTIFIER' => 'com.yai.procamera', 'TARGETED_DEVICE_FAMILY' => '1,2', 'SDKROOT' => 'iphoneos', 'GENERATE_INFOPLIST_FILE' => 'NO', 'INFOPLIST_FILE' => 'app/YAiProCamera.app/Info.plist') }
swap = phone.new_shell_script_build_phase('Take the finished app')
swap.always_out_of_date = '1'
swap.shell_script = <<~SH
  set -e
  out="$TARGET_BUILD_DIR/$WRAPPER_NAME"
  rsync -a --exclude /Info.plist --exclude /embedded.mobileprovision --exclude /_CodeSignature "$SRCROOT/app/YAiProCamera.app/" "$out/"
  if [ -n "$EXPANDED_CODE_SIGN_IDENTITY" ] && [ -d "$out/Frameworks" ]; then
    for f in "$out"/Frameworks/*; do codesign --force --sign "$EXPANDED_CODE_SIGN_IDENTITY" --timestamp=none "$f"; done
  fi
SH
scheme = Xcodeproj::XCScheme.new
scheme.add_build_target(phone); scheme.set_launch_target(phone)
scheme.save_as(project.path, 'iPhone')
project.save
puts "signing project ready, #{version}, iOS #{lowest}"
