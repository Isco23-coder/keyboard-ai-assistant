#!/usr/bin/env bash
# Build a key-free release APK, publish it to release/ and push. Usage: scripts/release.sh "what changed"
set -euo pipefail
cd "$(dirname "$0")/.."
NOTES="${1:-Bug fixes and improvements}"
CUR=$(grep -oE 'versionCode = [0-9]+' app/build.gradle.kts | grep -oE '[0-9]+')
NEW=$((CUR+1))
sed -i '' "s/versionCode = $CUR/versionCode = $NEW/; s/versionName = \"[^\"]*\"/versionName = \"0.$NEW\"/" app/build.gradle.kts
./gradlew assembleRelease -PnoKey --console=plain -q
APK=app/build/outputs/apk/release/app-release.apk
cp "$APK" release/ss-keyboard.apk
SHA=$(shasum -a 256 release/ss-keyboard.apk | cut -d' ' -f1)
printf '{"versionCode":%s,"versionName":"0.%s","sha256":"%s","notes":"%s"}\n' "$NEW" "$NEW" "$SHA" "$NOTES" > release/version.json
git add -A && git commit -q -m "Release 0.$NEW: $NOTES" && git push -q origin main
echo "Published build $NEW. Open SS Keyboard on your phone and tap Update."
