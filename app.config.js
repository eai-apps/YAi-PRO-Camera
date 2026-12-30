// The version code grows with every build on GitHub, so a new APK installs over the old one.
module.exports = ({ config }) => ({ ...config, android: { ...config.android, versionCode: Number(process.env.ANDROID_VERSION_CODE || config.android.versionCode) } });
