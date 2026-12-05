#!/usr/bin/env bash
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "$0")" && pwd)"
CLEAN_BUILD=0
FAST_MODE=0
INSTALL_APK=0

for arg in "$@"; do
  case "$arg" in
    --clean)   CLEAN_BUILD=1 ;;
    --fast)    FAST_MODE=1 ;;
    --install) INSTALL_APK=1 ;;
    -h|--help)
      echo "Usage: $0 [--clean] [--fast] [--install]"
      echo "  --clean    Wipe build cache and perform a full rebuild"
      echo "  --fast     Skip apksigner verify step"
      echo "  --install  Run 'adb install -r' after signing"
      exit 0
      ;;
    *)
      echo "ERROR: Unknown option: $arg" >&2
      exit 1
      ;;
  esac
done

if ! command -v javac >/dev/null 2>&1 && [[ -x /usr/lib/jvm/java-17-openjdk/bin/javac ]]; then
  export PATH="/usr/lib/jvm/java-17-openjdk/bin:$PATH"
fi

SDK_DIR="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/opt/android-sdk/android-sdk}}"
if [[ ! -d "$SDK_DIR/platforms" ]]; then
  SDK_DIR="/opt/android-sdk/android-sdk"
fi

MANIFEST="$PROJECT_DIR/AndroidManifest.xml"
if [[ ! -f "$MANIFEST" ]]; then
  echo "ERROR: Missing AndroidManifest.xml at $MANIFEST" >&2
  exit 1
fi

VERSION_NAME="$(sed -n 's/.*android:versionName="\([^"]*\)".*/\1/p' "$MANIFEST" | head -n 1)"
VERSION_NAME="${VERSION_NAME:-4.0.0}"
MIN_SDK="$(sed -n 's/.*android:minSdkVersion="\([0-9]*\)".*/\1/p' "$MANIFEST" | head -n 1)"
MIN_SDK="${MIN_SDK:-26}"
TARGET_SDK="$(sed -n 's/.*android:targetSdkVersion="\([0-9]*\)".*/\1/p' "$MANIFEST" | head -n 1)"
TARGET_SDK="${TARGET_SDK:-34}"

ANDROID_JAR="$SDK_DIR/platforms/android-${TARGET_SDK}/android.jar"
if [[ ! -f "$ANDROID_JAR" ]]; then
  ANDROID_JAR="$SDK_DIR/platforms/android-34/android.jar"
fi
BUILD_TOOLS="$(ls -d "$SDK_DIR/build-tools/"* 2>/dev/null | sort -V | tail -n 1 || true)"

for req_bin in javac zip keytool; do
  if ! command -v "$req_bin" >/dev/null 2>&1; then
    echo "ERROR: Required tool not found in PATH: $req_bin" >&2
    exit 1
  fi
done
if [[ ! -f "$ANDROID_JAR" ]]; then
  echo "ERROR: Missing Android SDK platform jar: $ANDROID_JAR" >&2
  exit 1
fi
if [[ -z "$BUILD_TOOLS" || ! -x "$BUILD_TOOLS/aapt2" ]]; then
  echo "ERROR: Missing Android SDK build-tools under: $SDK_DIR/build-tools" >&2
  exit 1
fi

AAPT2="$BUILD_TOOLS/aapt2"
D8="$BUILD_TOOLS/d8"
ZIPALIGN="$BUILD_TOOLS/zipalign"
APKSIGNER="$BUILD_TOOLS/apksigner"

for sdk_tool in "$AAPT2" "$D8" "$ZIPALIGN" "$APKSIGNER"; do
  if [[ ! -x "$sdk_tool" ]]; then
    echo "ERROR: Missing executable build-tool: $sdk_tool" >&2
    exit 1
  fi
done

BUILD_DIR="$PROJECT_DIR/build"
DIST_DIR="$PROJECT_DIR/dist"
KEYSTORE="$PROJECT_DIR/redline-release.keystore"
OUT_APK="$DIST_DIR/RedlineKeyboard.apk"

if [[ "$CLEAN_BUILD" -eq 1 ]]; then
  echo "==> Clean build requested — wiping $BUILD_DIR"
  rm -rf "$BUILD_DIR"
fi

mkdir -p "$BUILD_DIR/res_flat" "$BUILD_DIR/gen" "$BUILD_DIR/classes" "$BUILD_DIR/dex" "$DIST_DIR"

# -----------------------------------------------------------------------------
# [1/6] Incremental per-file aapt2 resource compilation
# -----------------------------------------------------------------------------
RES_LIST_NOW="$BUILD_DIR/.res_files.now"
RES_LIST_PREV="$BUILD_DIR/.res_files.prev"
find "$PROJECT_DIR/res" -type f | LC_ALL=C sort > "$RES_LIST_NOW"

RES_CHANGED=0
if [[ ! -f "$RES_LIST_PREV" ]] || ! cmp -s "$RES_LIST_NOW" "$RES_LIST_PREV"; then
  rm -rf "$BUILD_DIR/res_flat"
  mkdir -p "$BUILD_DIR/res_flat"
  RES_CHANGED=1
fi

COMPILED_RES_COUNT=0
while IFS= read -r res_file; do
  [[ -z "$res_file" ]] && continue
  rel_path="${res_file#"$PROJECT_DIR/res/"}"
  slot_dir="$BUILD_DIR/res_flat/${rel_path//\//__}"
  existing_flat="$(find "$slot_dir" -maxdepth 1 -name '*.flat' 2>/dev/null | head -n 1 || true)"
  if [[ -z "$existing_flat" || "$res_file" -nt "$existing_flat" ]]; then
    rm -rf "$slot_dir"
    mkdir -p "$slot_dir"
    "$AAPT2" compile "$res_file" -o "$slot_dir"
    RES_CHANGED=1
    COMPILED_RES_COUNT=$((COMPILED_RES_COUNT + 1))
  fi
done < "$RES_LIST_NOW"
mv -f "$RES_LIST_NOW" "$RES_LIST_PREV"

if [[ "$COMPILED_RES_COUNT" -gt 0 ]]; then
  echo "==> [1/6] Compiled $COMPILED_RES_COUNT updated resource file(s) with aapt2."
else
  echo "==> [1/6] Resources up to date (cached)."
fi

# -----------------------------------------------------------------------------
# [2/6] Incremental aapt2 link (resources, assets & manifest)
# -----------------------------------------------------------------------------
RES_APK="$BUILD_DIR/resources.apk"
ASSETS_LIST_NOW="$BUILD_DIR/.assets_files.now"
ASSETS_LIST_PREV="$BUILD_DIR/.assets_files.prev"
if [[ -d "$PROJECT_DIR/assets" ]]; then
  find "$PROJECT_DIR/assets" -type f | LC_ALL=C sort > "$ASSETS_LIST_NOW"
else
  : > "$ASSETS_LIST_NOW"
fi

NEED_LINK=0
if [[ "$RES_CHANGED" -eq 1 || ! -f "$RES_APK" || "$MANIFEST" -nt "$RES_APK" ]]; then
  NEED_LINK=1
elif [[ ! -f "$ASSETS_LIST_PREV" ]] || ! cmp -s "$ASSETS_LIST_NOW" "$ASSETS_LIST_PREV"; then
  NEED_LINK=1
elif [[ -d "$PROJECT_DIR/assets" ]]; then
  if [[ -n "$(find "$PROJECT_DIR/assets" -type f -newer "$RES_APK" 2>/dev/null | head -n 1 || true)" ]]; then
    NEED_LINK=1
  fi
fi

if [[ "$NEED_LINK" -eq 1 ]]; then
  echo "==> [2/6] Linking resources, assets & manifest (v${VERSION_NAME})..."
  mapfile -t FLAT_FILES < <(find "$BUILD_DIR/res_flat" -name '*.flat' | LC_ALL=C sort)
  if [[ ${#FLAT_FILES[@]} -eq 0 ]]; then
    echo "ERROR: No compiled .flat resource files found." >&2
    exit 1
  fi
  rm -rf "$BUILD_DIR/gen_tmp"
  mkdir -p "$BUILD_DIR/gen_tmp"
  "$AAPT2" link \
    -o "$RES_APK" \
    -I "$ANDROID_JAR" \
    --manifest "$MANIFEST" \
    -A "$PROJECT_DIR/assets" \
    --java "$BUILD_DIR/gen_tmp" \
    --auto-add-overlay \
    "${FLAT_FILES[@]}"

  # Only overwrite generated R.java when contents actually changed
  while IFS= read -r gen_file; do
    [[ -z "$gen_file" ]] && continue
    rel_gen="${gen_file#"$BUILD_DIR/gen_tmp/"}"
    dest_gen="$BUILD_DIR/gen/$rel_gen"
    mkdir -p "$(dirname "$dest_gen")"
    if [[ ! -f "$dest_gen" ]] || ! cmp -s "$gen_file" "$dest_gen"; then
      cp -f "$gen_file" "$dest_gen"
    fi
  done < <(find "$BUILD_DIR/gen_tmp" -name '*.java' | LC_ALL=C sort)
  rm -rf "$BUILD_DIR/gen_tmp"
  mv -f "$ASSETS_LIST_NOW" "$ASSETS_LIST_PREV"
else
  rm -f "$ASSETS_LIST_NOW"
  echo "==> [2/6] Linked resources up to date (cached)."
fi

# -----------------------------------------------------------------------------
# [3/6] Timestamp-checked Java compilation (JDK -> bytecode 11, UTF-8)
# -----------------------------------------------------------------------------
JAVA_LIST_NOW="$BUILD_DIR/.java_files.now"
JAVA_LIST_PREV="$BUILD_DIR/.java_files.prev"
find "$PROJECT_DIR/src" "$BUILD_DIR/gen" -name '*.java' | LC_ALL=C sort > "$JAVA_LIST_NOW"
mapfile -t JAVA_FILES < "$JAVA_LIST_NOW"
if [[ ${#JAVA_FILES[@]} -eq 0 ]]; then
  echo "ERROR: No Java source files found." >&2
  exit 1
fi

JAVAC_STAMP="$BUILD_DIR/.javac.stamp"
NEED_JAVAC=0
if [[ ! -f "$JAVAC_STAMP" || ! -f "$JAVA_LIST_PREV" ]] || ! cmp -s "$JAVA_LIST_NOW" "$JAVA_LIST_PREV"; then
  NEED_JAVAC=1
elif [[ -z "$(find "$BUILD_DIR/classes" -name '*.class' 2>/dev/null | head -n 1 || true)" ]]; then
  NEED_JAVAC=1
else
  for jf in "${JAVA_FILES[@]}"; do
    if [[ "$jf" -nt "$JAVAC_STAMP" ]]; then
      NEED_JAVAC=1
      break
    fi
  done
fi

if [[ "$NEED_JAVAC" -eq 1 ]]; then
  echo "==> [3/6] Compiling ${#JAVA_FILES[@]} Java source(s) (--release 11, UTF-8)..."
  rm -rf "$BUILD_DIR/classes"
  mkdir -p "$BUILD_DIR/classes"
  javac \
    -encoding UTF-8 \
    --release 11 \
    -Xlint:all,-serial,-processing \
    -cp "$ANDROID_JAR" \
    -d "$BUILD_DIR/classes" \
    "${JAVA_FILES[@]}"
  touch "$JAVAC_STAMP"
  mv -f "$JAVA_LIST_NOW" "$JAVA_LIST_PREV"
else
  rm -f "$JAVA_LIST_NOW"
  echo "==> [3/6] Java classes up to date (cached)."
fi

# -----------------------------------------------------------------------------
# [4/6] Timestamp-checked DEX conversion with d8
# -----------------------------------------------------------------------------
D8_STAMP="$BUILD_DIR/.d8.stamp"
NEED_D8=0
if [[ "$NEED_JAVAC" -eq 1 || ! -f "$D8_STAMP" || ! -f "$BUILD_DIR/dex/classes.dex" || "$JAVAC_STAMP" -nt "$D8_STAMP" ]]; then
  NEED_D8=1
fi

if [[ "$NEED_D8" -eq 1 ]]; then
  echo "==> [4/6] Converting bytecode to DEX with d8 (min-api ${MIN_SDK})..."
  rm -rf "$BUILD_DIR/dex"
  mkdir -p "$BUILD_DIR/dex"
  mapfile -t CLASS_FILES < <(find "$BUILD_DIR/classes" -name '*.class' | LC_ALL=C sort)
  "$D8" \
    --release \
    --min-api "$MIN_SDK" \
    --lib "$ANDROID_JAR" \
    --output "$BUILD_DIR/dex" \
    "${CLASS_FILES[@]}"
  touch "$D8_STAMP"
else
  echo "==> [4/6] DEX bytecode up to date (cached)."
fi

# -----------------------------------------------------------------------------
# [5/6] Packaging (uncompressed DEX for API 28+ mmap cold start) & zipalign
# -----------------------------------------------------------------------------
echo "==> [5/6] Packaging uncompressed DEX & zipaligning APK..."
cp -f "$RES_APK" "$BUILD_DIR/unaligned.apk"
TZ=UTC touch -t 202601010000 "$BUILD_DIR/dex"/classes*.dex
(cd "$BUILD_DIR/dex" && TZ=UTC zip -q -0 -u "$BUILD_DIR/unaligned.apk" classes*.dex)
"$ZIPALIGN" -f -p 4 "$BUILD_DIR/unaligned.apk" "$BUILD_DIR/aligned.apk"
"$ZIPALIGN" -c -p 4 "$BUILD_DIR/aligned.apk"

# -----------------------------------------------------------------------------
# [6/6] Signing APK (v1 + v2 + v3) & verification
# -----------------------------------------------------------------------------
echo "==> [6/6] Signing APK (v1 + v2 + v3)..."
REDLINE_KS_PASS_EFF="${REDLINE_KS_PASS:-redline2026}"
REDLINE_KEY_PASS_EFF="${REDLINE_KEY_PASS:-$REDLINE_KS_PASS_EFF}"
export REDLINE_KS_PASS_EFF REDLINE_KEY_PASS_EFF

if [[ ! -f "$KEYSTORE" ]]; then
  echo "!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!" >&2
  echo "WARNING: Signing keystore not found at $KEYSTORE" >&2
  echo "WARNING: Generating a new RSA-2048 keystore (alias: redline)." >&2
  echo "WARNING: Existing device installs signed with a different key will fail" >&2
  echo "WARNING: with INSTALL_FAILED_UPDATE_INCOMPATIBLE until uninstalled." >&2
  echo "!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!" >&2
  keytool -genkeypair \
    -keystore "$KEYSTORE" \
    -storepass:env REDLINE_KS_PASS_EFF \
    -keypass:env REDLINE_KEY_PASS_EFF \
    -alias redline \
    -keyalg RSA \
    -keysize 2048 \
    -validity 10000 \
    -dname "CN=Redline Keyboard, O=Redline, C=US" >/dev/null
fi

"$APKSIGNER" sign \
  --ks "$KEYSTORE" \
  --ks-key-alias redline \
  --ks-pass env:REDLINE_KS_PASS_EFF \
  --key-pass env:REDLINE_KEY_PASS_EFF \
  --out "$OUT_APK" \
  "$BUILD_DIR/aligned.apk"

unset REDLINE_KS_PASS_EFF REDLINE_KEY_PASS_EFF

if [[ "$FAST_MODE" -eq 0 ]]; then
  "$APKSIGNER" verify --verbose "$OUT_APK"
else
  echo "==> Fast mode: skipped apksigner verify."
fi

if [[ -d /sdcard/Download && -w /sdcard/Download ]]; then
  cp -f "$OUT_APK" /sdcard/Download/RedlineKeyboard.apk
  cp -f "$OUT_APK" "/sdcard/Download/RedlineKeyboard-v${VERSION_NAME}.apk"
  echo "==> Mirrored to /sdcard/Download/RedlineKeyboard.apk and RedlineKeyboard-v${VERSION_NAME}.apk"
fi

if [[ "$INSTALL_APK" -eq 1 ]]; then
  if command -v adb >/dev/null 2>&1; then
    echo "==> Installing APK via adb..."
    adb install -r "$OUT_APK"
  else
    echo "WARNING: --install requested but 'adb' was not found in PATH." >&2
  fi
fi

ls -lh "$OUT_APK"
echo "==> BUILD SUCCEEDED (v${VERSION_NAME})!"
