const { withGradleProperties } = require('expo/config-plugins');
/** Android 10 is the oldest system the engine supports. */
module.exports = config => withGradleProperties(config, c => {
  for (const [key, value] of Object.entries({ 'android.minSdkVersion': '29', 'org.gradle.jvmargs': '-Xmx4g -XX:MaxMetaspaceSize=1g' })) {
    c.modResults = c.modResults.filter(i => i.key !== key);
    c.modResults.push({ type: 'property', key, value });
  }
  return c;
});
