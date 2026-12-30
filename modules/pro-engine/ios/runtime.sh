#!/usr/bin/env bash
# The runtime of the depth model for iPhone. Microsoft closed the host of its pods in November 2026, so it is taken from Microsoft's own NuGet package and checked.
set -euo pipefail
cd "$(dirname "$0")"; version=1.30.0; sum=c53828f8fd96588d41aca41bf75f86f18475b3f4851f4ef166e738da47604b623a18b18e00a9cc56116a0a4ee799c7ba2fa6a3868f3001caa2c58022c1f13bf6
[ "$(cat runtime/version 2>/dev/null || true)" = "$version" ] && exit 0
rm -rf runtime; mkdir runtime; box=$(mktemp -d); trap 'rm -rf "$box"' EXIT
curl -fsSL --retry 4 -o "$box/ort.zip" "https://api.nuget.org/v3-flatcontainer/microsoft.ml.onnxruntime/$version/microsoft.ml.onnxruntime.$version.nupkg"
echo "$sum  $box/ort.zip" | shasum -a 512 -c - >&2
unzip -q "$box/ort.zip" runtimes/ios/native/onnxruntime.xcframework.zip LICENSE -d "$box"; unzip -q "$box/runtimes/ios/native/onnxruntime.xcframework.zip" -d runtime; echo "$version" > runtime/version
