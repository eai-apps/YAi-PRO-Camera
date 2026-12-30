const { withGradleProperties, withPodfile } = require('expo/config-plugins');
/** Swift can only see the depth model's runtime as a module. */
const pods = config => withPodfile(config, c => { if (!c.modResults.contents.includes('onnxruntime-objc')) c.modResults.contents = c.modResults.contents.replace(/^(\s*)use_expo_modules!.*$/m, m => `${m}\n  pod 'onnxruntime-c', :modular_headers => true\n  pod 'onnxruntime-objc', :modular_headers => true`); return c; });
/** Android 10 is the oldest system the engine supports. */
module.exports = config => withGradleProperties(pods(config), c => {
  for (const [key, value] of Object.entries({ 'android.minSdkVersion': '29', 'org.gradle.jvmargs': '-Xmx4g -XX:MaxMetaspaceSize=1g' })) {
    c.modResults = c.modResults.filter(i => i.key !== key);
    c.modResults.push({ type: 'property', key, value });
  }
  return c;
});
