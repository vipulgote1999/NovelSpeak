#!/usr/bin/env bash
# NovelSpeak release automation.
#
# Version bump, CHANGELOG section and docs/releases/v<version>.md must already be
# committed on a clean main. The script validates them, runs the quick gate, builds
# and verifies the signed APK/AAB, updates the release-note checksum rows, commits
# that docs change, tags, pushes and publishes the GitHub release as Latest.
#
#   tools/release.sh --check   <version>   # local preflight only (no network/build)
#   tools/release.sh --dry-run <version>   # gate + build + verify + checksums, no mutation
#   tools/release.sh --publish <version>   # full release (tag, push, gh release --latest)
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT" || exit 1

usage() {
    cat <<'EOF'
Usage: tools/release.sh <mode> <version>

Modes:
  --check    Verify local preflight only: clean main, manifest/changelog/notes,
             versionCode and version ordering, tag absence. No network/build.
  --dry-run  Also verify remote sync, run tools/test-all.sh --quick, build and
             verify the APK/AAB, print checksums. Leaves git/notes/tags untouched.
  --publish  Full release: dry-run steps, update checksum rows in the committed
             release notes and commit them, tag v<version>, push main/tag,
             create the GitHub release as Latest, verify assets/latest.

Artifacts: build/NovelSpeak-<version>-release-arm64-v8a.apk
           build/NovelSpeak-<version>.aab
           build/SHA256SUMS
EOF
}

die() {
    echo "ERROR: $*" >&2
    exit 1
}

MODE=""
VERSION=""
while [ "$#" -gt 0 ]; do
    case "$1" in
        --check|--dry-run|--publish)
            [ -z "$MODE" ] || { usage >&2; exit 2; }
            MODE="${1#--}"
            ;;
        -h|--help)
            usage
            exit 0
            ;;
        -*)
            echo "unknown option: $1" >&2
            usage >&2
            exit 2
            ;;
        *)
            [ -z "$VERSION" ] || { usage >&2; exit 2; }
            VERSION="$1"
            ;;
    esac
    shift
done

if [ -z "$MODE" ] || [ -z "$VERSION" ]; then
    usage >&2
    exit 2
fi
[[ "$VERSION" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || die "version must be X.Y.Z (got: $VERSION)"

APK_NAME="NovelSpeak-$VERSION-release-arm64-v8a.apk"
AAB_NAME="NovelSpeak-$VERSION.aab"
APK="build/$APK_NAME"
AAB="build/$AAB_NAME"
NOTES="docs/releases/v$VERSION.md"
TAG="v$VERSION"

MANIFEST_NAME=""
MANIFEST_CODE=""
PREV_TAG=""

preflight_local() {
    git rev-parse --is-inside-work-tree >/dev/null 2>&1 || die "not a git repository"
    [ -z "$(git status --porcelain)" ] || die "working tree is not clean; commit or stash changes first"

    local branch
    branch="$(git symbolic-ref --quiet --short HEAD 2>/dev/null || true)"
    [ "$branch" = "main" ] || die "must be on main (currently ${branch:-detached HEAD})"

    [ -f app/AndroidManifest.xml ] || die "missing app/AndroidManifest.xml"
    MANIFEST_NAME="$(sed -n 's/.*android:versionName="\([^"]*\)".*/\1/p' app/AndroidManifest.xml | head -1)"
    MANIFEST_CODE="$(sed -n 's/.*android:versionCode="\([0-9][0-9]*\)".*/\1/p' app/AndroidManifest.xml | head -1)"
    [ "$MANIFEST_NAME" = "$VERSION" ] || die "manifest versionName=$MANIFEST_NAME, expected $VERSION"
    [[ "$MANIFEST_CODE" =~ ^[0-9]+$ ]] || die "manifest versionCode missing or invalid"

    if git rev-parse -q --verify "refs/tags/$TAG" >/dev/null; then
        die "tag $TAG already exists"
    fi

    PREV_TAG="$(git tag --list 'v*' --sort=-v:refname | grep -vx "$TAG" | head -1 || true)"
    if [ -n "$PREV_TAG" ]; then
        local prev_code prev_version highest
        prev_code="$(git show "$PREV_TAG:app/AndroidManifest.xml" 2>/dev/null |
            sed -n 's/.*android:versionCode="\([0-9][0-9]*\)".*/\1/p' | head -1 || true)"
        if [[ "$prev_code" =~ ^[0-9]+$ ]] && [ "$MANIFEST_CODE" -le "$prev_code" ]; then
            die "versionCode $MANIFEST_CODE must be greater than $PREV_TAG ($prev_code)"
        fi
        prev_version="${PREV_TAG#v}"
        highest="$(printf '%s\n%s\n' "$prev_version" "$VERSION" | sort -V | tail -1)"
        if [ "$highest" != "$VERSION" ] || [ "$VERSION" = "$prev_version" ]; then
            die "version $VERSION must be greater than $PREV_TAG"
        fi
    fi

    [ -f CHANGELOG.md ] || die "missing CHANGELOG.md"
    grep -Fq "## [$VERSION]" CHANGELOG.md || die "CHANGELOG.md has no '## [$VERSION]' section"

    [ -s "$NOTES" ] || die "missing or empty $NOTES"
    grep -Fq "$APK_NAME" "$NOTES" || die "$NOTES does not name the APK artifact ($APK_NAME)"
    grep -Fq "$AAB_NAME" "$NOTES" || die "$NOTES does not name the AAB artifact ($AAB_NAME)"
}

preflight_remote() {
    git fetch --quiet origin main || die "could not fetch origin/main"
    local local_head remote_head
    local_head="$(git rev-parse HEAD)"
    remote_head="$(git rev-parse origin/main)"
    [ "$local_head" = "$remote_head" ] || die "main ($local_head) is not synced with origin/main ($remote_head); pull or push first"
    if git ls-remote --exit-code --tags origin "refs/tags/$TAG" >/dev/null 2>&1; then
        die "remote tag $TAG already exists"
    fi
}

preflight_gh() {
    command -v gh >/dev/null 2>&1 || die "gh CLI not found"
    gh auth status >/dev/null 2>&1 || die "gh is not authenticated"
}

setup_toolchain() {
    if [ -f "$HOME/.keys/novelspeak-release.env" ]; then
        set -a
        # shellcheck disable=SC1090
        . "$HOME/.keys/novelspeak-release.env"
        set +a
    fi
    KEYSTORE="${KEYSTORE:-$HOME/.keys/novelspeak-release.jks}"
    KS_ALIAS="${KS_ALIAS:-novelspeak}"
    [ -f "$KEYSTORE" ] || die "release keystore not found: $KEYSTORE"
    : "${NOVELSPEAK_KS_PASS:?NOVELSPEAK_KS_PASS is not set (source ~/.keys/novelspeak-release.env)}"
    : "${NOVELSPEAK_KEY_PASS:?NOVELSPEAK_KEY_PASS is not set (source ~/.keys/novelspeak-release.env)}"

    ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
    BUILD_TOOLS="${BUILD_TOOLS:-$ANDROID_HOME/build-tools/36.0.0}"
    if [ -d "$HOME/.local/share/kotlin-2.2.20/bin" ] && ! command -v kotlinc >/dev/null 2>&1; then
        PATH="$HOME/.local/share/kotlin-2.2.20/bin:$PATH"
    fi
    command -v kotlinc >/dev/null 2>&1 || die "kotlinc not found on PATH"
    KOTLIN_STDLIB="${KOTLIN_STDLIB:-$HOME/.local/share/kotlin-2.2.20/lib/kotlin-stdlib.jar}"
    [ -f "$KOTLIN_STDLIB" ] || die "kotlin stdlib not found: $KOTLIN_STDLIB"
    ANDROID_JAR="${ANDROID_JAR:-$ANDROID_HOME/platforms/android-36/android.jar}"
    [ -f "$ANDROID_JAR" ] || die "android.jar not found: $ANDROID_JAR"
    [ -x "$BUILD_TOOLS/apksigner" ] || die "apksigner not found in $BUILD_TOOLS"
    [ -x "$BUILD_TOOLS/aapt2" ] || die "aapt2 not found in $BUILD_TOOLS"
    [ -x "$BUILD_TOOLS/zipalign" ] || die "zipalign not found in $BUILD_TOOLS"
    [ -d "$ROOT/deps" ] || die "deps directory missing: $ROOT/deps"
    command -v python3 >/dev/null 2>&1 || die "python3 is required for release-note checksum updates"
    command -v sha256sum >/dev/null 2>&1 || die "sha256sum is required"

    export ANDROID_HOME BUILD_TOOLS PATH KOTLIN_STDLIB ANDROID_JAR
    export TARGET_SDK="${TARGET_SDK:-36}"
    export DEPS="$ROOT/deps"
    export KEYSTORE KS_ALIAS
    export KS_PASS="$NOVELSPEAK_KS_PASS"
    export KEY_PASS="$NOVELSPEAK_KEY_PASS"
    echo "==> Toolchain ready (build-tools ${BUILD_TOOLS##*/}, targetSdk $TARGET_SDK)"
}

APK_SHA=""
AAB_SHA=""

build_and_verify() {
    mkdir -p build
    echo "==> Building signed APK: $APK"
    OUT_APK="$APK" ZIPALIGN="$BUILD_TOOLS/zipalign" ./build.sh
    echo "==> Building signed AAB: $AAB"
    OUT_AAB="$AAB" tools/build-aab.sh

    [ -s "$APK" ] || die "APK was not produced: $APK"
    [ -s "$AAB" ] || die "AAB was not produced: $AAB"

    local cert badge jar
    cert="$("$BUILD_TOOLS/apksigner" verify --print-certs "$APK" 2>&1)" || die "apksigner verify failed"
    printf '%s\n' "$cert" | grep -Fq "CN=NovelSpeak" || die "APK signer is not CN=NovelSpeak"
    badge="$("$BUILD_TOOLS/aapt2" dump badging "$APK" 2>/dev/null)" || die "aapt2 dump badging failed"
    printf '%s\n' "$badge" | grep -Fq "versionCode='$MANIFEST_CODE' versionName='$VERSION'" ||
        die "APK badging does not match versionCode=$MANIFEST_CODE versionName=$VERSION"
    printf '%s\n' "$badge" | grep -Fq "minSdkVersion:'24'" || die "APK minSdkVersion is not 24"
    printf '%s\n' "$badge" | grep -Fq "targetSdkVersion:'36'" || die "APK targetSdkVersion is not 36"
    printf '%s\n' "$badge" | grep -Fq "native-code: 'arm64-v8a'" || die "APK is not arm64-v8a"
    "$BUILD_TOOLS/zipalign" -c -P 16 -v 4 "$APK" >/dev/null 2>&1 || die "zipalign -P 16 verification failed"
    jar="$(jarsigner -verify "$AAB" 2>&1)" || die "jarsigner verification failed"
    printf '%s\n' "$jar" | grep -Fq "jar verified" || die "AAB signature is not verified"

    APK_SHA="$(sha256sum "$APK" | awk '{print $1}')"
    AAB_SHA="$(sha256sum "$AAB" | awk '{print $1}')"
    [[ "$APK_SHA" =~ ^[0-9a-f]{64}$ ]] || die "could not compute APK SHA-256"
    [[ "$AAB_SHA" =~ ^[0-9a-f]{64}$ ]] || die "could not compute AAB SHA-256"
    sha256sum "$APK" "$AAB" > build/SHA256SUMS
    echo "APK SHA-256: $APK_SHA"
    echo "AAB SHA-256: $AAB_SHA"
}

update_notes_checksums() {
    python3 - "$NOTES" "$APK_NAME" "$APK_SHA" "$AAB_NAME" "$AAB_SHA" <<'PY'
import re
import sys

path, apk_name, apk_sha, aab_name, aab_sha = sys.argv[1:6]
try:
    lines = open(path, encoding="utf-8").read().splitlines(keepends=True)
except OSError as exc:
    sys.exit(f"cannot read {path}: {exc}")

for name, sha in ((apk_name, apk_sha), (aab_name, aab_sha)):
    found = False
    for i, line in enumerate(lines):
        if name not in line:
            continue
        found = True
        if re.search(r"[0-9a-f]{64}", line):
            new = re.sub(r"[0-9a-f]{64}", sha, line)
        elif "TBD" in line:
            new = line.replace("TBD", sha)
        else:
            sys.exit(f"no 64-hex or TBD checksum on the release-notes row for {name}")
        lines[i] = new
        break
    if not found:
        sys.exit(f"release notes missing artifact row for {name}")

with open(path, "w", encoding="utf-8") as out:
    out.write("".join(lines))
PY
}

preflight_local

if [ "$MODE" = "check" ]; then
    echo "Preflight OK: version $VERSION (versionCode $MANIFEST_CODE), previous ${PREV_TAG:-none}"
    exit 0
fi

preflight_remote
if [ "$MODE" = "publish" ]; then
    preflight_gh
fi

setup_toolchain

echo "==> Running quick gate"
tools/test-all.sh --quick

if [ -n "$(git status --porcelain)" ]; then
    die "working tree changed during the gate; commit or clean before releasing"
fi

build_and_verify

if [ "$MODE" = "dry-run" ]; then
    if grep -Fq "$APK_SHA" "$NOTES" && grep -Fq "$AAB_SHA" "$NOTES"; then
        echo "==> Release notes already contain both built checksums"
    else
        echo "==> Dry run: --publish will update the checksum rows in $NOTES and commit them"
    fi
    [ -z "$(git status --porcelain)" ] || die "dry run left the working tree dirty"
    echo "Dry run complete: artifacts verified; nothing tagged or pushed."
    exit 0
fi

# Publish mode
echo "==> Recording checksums in $NOTES"
update_notes_checksums
grep -Fq "$APK_SHA" "$NOTES" || die "$NOTES does not contain the built APK checksum"
grep -Fq "$AAB_SHA" "$NOTES" || die "$NOTES does not contain the built AAB checksum"
if ! git diff --quiet -- "$NOTES"; then
    git add -- "$NOTES"
    git commit -m "docs: record v$VERSION checksums" \
        -m "Pin the built APK and AAB SHA-256 values in the release notes."
fi
[ -z "$(git status --porcelain)" ] || die "working tree is not clean after checksum update"

echo "==> Tagging $TAG"
git tag -a "$TAG" -m "NovelSpeak $VERSION"
echo "==> Pushing main and $TAG"
git push origin main
git push origin "$TAG"

echo "==> Publishing GitHub release $TAG"
gh release create "$TAG" "$APK" "$AAB" build/SHA256SUMS \
    --title "NovelSpeak $VERSION" \
    --notes-file "$NOTES" \
    --latest

REPO="$(gh repo view --json nameWithOwner -q .nameWithOwner)" || die "could not resolve GitHub repository"
LATEST="$(gh api "repos/$REPO/releases/latest" --jq .tag_name)" || die "could not query latest release"
[ "$LATEST" = "$TAG" ] || die "GitHub latest release is $LATEST, expected $TAG"
ASSETS="$(gh release view "$TAG" --json assets --jq '.assets[].name')" || die "could not query release assets"
for asset in "$APK_NAME" "$AAB_NAME" SHA256SUMS; do
    printf '%s\n' "$ASSETS" | grep -Fqx "$asset" || die "release asset missing: $asset"
done
echo "Release $TAG published as Latest with APK, AAB and SHA256SUMS."
