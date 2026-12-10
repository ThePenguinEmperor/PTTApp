#!/bin/sh
set -e
# Builds the APK and publishes it as GitHub release v<versionName>; phones then update over the air.
# Usage: sh tools/release.sh   (bump versionCode and versionName in app/build.gradle.kts first)
cd "$(dirname "$0")/.."
export JAVA_HOME=/e/DevTools/JDK17 GRADLE_USER_HOME=/e/DevTools/gradle ANDROID_HOME=/e/Android/Sdk
version="$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' app/build.gradle.kts)"
./gradlew -q assembleDebug
mkdir -p build
cp app/build/outputs/apk/debug/app-debug.apk "build/PTTApp-$version.apk"
gh release create "v$version" "build/PTTApp-$version.apk" --title "PTTApp $version" --notes "PTTApp $version"
