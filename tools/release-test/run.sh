#!/usr/bin/env bash
# Regression harness for tools/release.sh.
#
# Builds a throwaway git repo with a bare origin, a prior tag (v0.9.0, code 9), a
# release commit (1.0.0, code 10), fake build/AAB/SDK/gh tooling and release notes
# with TBD checksums. Exercises preflight failures, --dry-run, and --publish end to
# end without touching the real repo or network.
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
SCRIPT="$ROOT/tools/release.sh"
WORK="$(mktemp -d "${TMPDIR:-/tmp}/novelspeak-release-test.XXXXXX")"
trap 'rm -rf "$WORK"' EXIT

pass=0
fail=0
ok() { pass=$((pass + 1)); echo "PASS $1"; }
bad() { fail=$((fail + 1)); echo "FAIL $1"; }
expect_ok() { local name="$1"; shift; if "$@" >"$WORK/out.log" 2>&1; then ok "$name"; else bad "$name"; sed -n '1,6p' "$WORK/out.log"; fi; }
expect_fail() { local name="$1"; shift; if "$@" >"$WORK/out.log" 2>&1; then bad "$name"; else ok "$name"; fi; }

bash -n "$SCRIPT" || { echo "FAIL syntax"; exit 1; }
ok "syntax"
expect_ok "help-lists-publish" bash -c "bash '$SCRIPT' --help | grep -q -- '--publish'"

# ---------------------------------------------------------------- fake toolchain
FAKE="$WORK/fake"
SDK="$FAKE/sdk"
BT="$SDK/build-tools/36.0.0"
mkdir -p "$FAKE/bin" "$FAKE/home" "$BT" "$SDK/platforms/android-36"
: > "$SDK/platforms/android-36/android.jar"
: > "$FAKE/kotlin-stdlib.jar"
: > "$FAKE/keystore.jks"

cat > "$FAKE/bin/kotlinc" <<'EOF'
#!/usr/bin/env bash
exit 0
EOF
cat > "$FAKE/bin/jarsigner" <<'EOF'
#!/usr/bin/env bash
echo "jar verified."
exit 0
EOF
cat > "$BT/apksigner" <<'EOF'
#!/usr/bin/env bash
echo "Signer #1 certificate DN: CN=NovelSpeak, O=NovelSpeak, C=IN"
echo "Signer #1 certificate SHA-256 digest: 0000"
exit 0
EOF
cat > "$BT/aapt2" <<'EOF'
#!/usr/bin/env bash
echo "package: name='app.novelspeak' versionCode='10' versionName='1.0.0'"
echo "minSdkVersion:'24'"
echo "targetSdkVersion:'36'"
echo "native-code: 'arm64-v8a'"
exit 0
EOF
cat > "$BT/zipalign" <<'EOF'
#!/usr/bin/env bash
exit 0
EOF
cat > "$FAKE/bin/gh" <<'EOF'
#!/usr/bin/env bash
printf '%s\n' "$*" >> "${FAKE_GH_LOG:?}"
case "${1:-}" in
    auth) exit 0 ;;
    repo) echo "test/repo" ;;
    api) echo "v1.0.0" ;;
    release)
        case "${2:-}" in
            create) exit 0 ;;
            view) printf 'NovelSpeak-1.0.0-release-arm64-v8a.apk\nNovelSpeak-1.0.0.aab\nSHA256SUMS\n' ;;
        esac
        ;;
esac
exit 0
EOF
chmod +x "$FAKE/bin/kotlinc" "$FAKE/bin/jarsigner" "$FAKE/bin/gh" "$BT/apksigner" "$BT/aapt2" "$BT/zipalign"

# ---------------------------------------------------------------- temp repository
REPO="$WORK/repo"
ORIGIN="$WORK/origin.git"
git init -q --bare "$ORIGIN"
git init -q -b main "$REPO"
git -C "$REPO" config user.name "Release Test"
git -C "$REPO" config user.email "release-test@example.invalid"
mkdir -p "$REPO/app" "$REPO/docs/releases" "$REPO/tools" "$REPO/deps"

cat > "$REPO/tools/release.sh" <<EOF
$(cat "$SCRIPT")
EOF
chmod +x "$REPO/tools/release.sh"

cat > "$REPO/build.sh" <<'EOF'
#!/usr/bin/env bash
set -eu
mkdir -p "$(dirname "$OUT_APK")"
printf 'fake-apk-bytes\n' > "$OUT_APK"
EOF
cat > "$REPO/tools/build-aab.sh" <<'EOF'
#!/usr/bin/env bash
set -eu
mkdir -p "$(dirname "$OUT_AAB")"
printf 'fake-aab-bytes\n' > "$OUT_AAB"
EOF
cat > "$REPO/tools/test-all.sh" <<'EOF'
#!/usr/bin/env bash
echo "fake quick gate passed"
exit 0
EOF
chmod +x "$REPO/build.sh" "$REPO/tools/build-aab.sh" "$REPO/tools/test-all.sh"
printf 'build/\n' > "$REPO/.gitignore"

write_manifest() {
    cat > "$REPO/app/AndroidManifest.xml" <<EOF
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    package="app.novelspeak"
    android:versionCode="$1"
    android:versionName="$2">
</manifest>
EOF
}

write_manifest 9 0.9.0
cat > "$REPO/CHANGELOG.md" <<'EOF'
# Changelog

## [Unreleased]

## [0.9.0] - 2026-12-01

- old release
EOF
cat > "$REPO/docs/releases/v0.9.0.md" <<'EOF'
# NovelSpeak 0.9.0

| File | SHA-256 |
|---|---|
| `build/NovelSpeak-0.9.0-release-arm64-v8a.apk` | `TBD` |
| `build/NovelSpeak-0.9.0.aab` | `TBD` |
EOF
git -C "$REPO" add .
git -C "$REPO" commit -qm "initial 0.9.0"
git -C "$REPO" tag -a v0.9.0 -m "NovelSpeak 0.9.0"

write_manifest 10 1.0.0
cat > "$REPO/CHANGELOG.md" <<'EOF'
# Changelog

## [Unreleased]

## [1.0.0] - 2026-12-26

### Added

- test release

## [0.9.0] - 2026-12-01

- old release
EOF
cat > "$REPO/docs/releases/v1.0.0.md" <<'EOF'
# NovelSpeak 1.0.0

## Artifacts

| File | SHA-256 |
|---|---|
| `build/NovelSpeak-1.0.0-release-arm64-v8a.apk` | `TBD` |
| `build/NovelSpeak-1.0.0.aab` | `TBD` |
EOF
git -C "$REPO" add .
git -C "$REPO" commit -qm "release: bump NovelSpeak to 1.0.0"
git -C "$REPO" tag -d v0.9.0 >/dev/null
git -C "$REPO" tag -a v0.9.0 -m "NovelSpeak 0.9.0" HEAD~1
git -C "$REPO" remote add origin "$ORIGIN"
git -C "$REPO" push -q origin main --tags
RELEASE_COMMIT="$(git -C "$REPO" rev-parse HEAD)"

run_script() { (cd "$REPO" && bash tools/release.sh "$@"); }

# ---------------------------------------------------------------- preflight cases
expect_ok "check-clean" bash -c "cd '$REPO' && bash tools/release.sh --check 1.0.0"
expect_fail "check-wrong-version" bash -c "cd '$REPO' && bash tools/release.sh --check 1.0.1"

touch "$REPO/dirty.txt"
expect_fail "check-dirty-tree" bash -c "cd '$REPO' && bash tools/release.sh --check 1.0.0"
rm -f "$REPO/dirty.txt"

git -C "$REPO" checkout -q -b feature
expect_fail "check-wrong-branch" bash -c "cd '$REPO' && bash tools/release.sh --check 1.0.0"
git -C "$REPO" checkout -q main

git -C "$REPO" tag v1.0.0 HEAD
expect_fail "check-existing-tag" bash -c "cd '$REPO' && bash tools/release.sh --check 1.0.0"
git -C "$REPO" tag -d v1.0.0 >/dev/null

write_manifest 9 1.0.0
git -C "$REPO" commit -qam "bad code"
expect_fail "check-unbumped-code" bash -c "cd '$REPO' && bash tools/release.sh --check 1.0.0"
git -C "$REPO" reset -q --hard "$RELEASE_COMMIT"

sed -i 's/## \[1.0.0\]/## [1.0.1]/' "$REPO/CHANGELOG.md"
git -C "$REPO" commit -qam "missing changelog section"
expect_fail "check-missing-changelog" bash -c "cd '$REPO' && bash tools/release.sh --check 1.0.0"
git -C "$REPO" reset -q --hard "$RELEASE_COMMIT"

git -C "$REPO" rm -q docs/releases/v1.0.0.md
git -C "$REPO" commit -qm "missing notes"
expect_fail "check-missing-notes" bash -c "cd '$REPO' && bash tools/release.sh --check 1.0.0"
git -C "$REPO" reset -q --hard "$RELEASE_COMMIT"

# ---------------------------------------------------------------- release env
SECRET_KS="unit-ks-secret-9831"
SECRET_KEY="unit-key-secret-4721"
export FAKE_GH_LOG="$FAKE/gh.log"
release_env=(
    env "HOME=$FAKE/home" "PATH=$FAKE/bin:$PATH"
    "KEYSTORE=$FAKE/keystore.jks" "NOVELSPEAK_KS_PASS=$SECRET_KS" "NOVELSPEAK_KEY_PASS=$SECRET_KEY"
    "ANDROID_HOME=$SDK" "BUILD_TOOLS=$BT"
    "ANDROID_JAR=$SDK/platforms/android-36/android.jar" "KOTLIN_STDLIB=$FAKE/kotlin-stdlib.jar"
    "FAKE_GH_LOG=$FAKE/gh.log"
)

# ---------------------------------------------------------------- dry run
: > "$FAKE/gh.log"
if (cd "$REPO" && "${release_env[@]}" bash tools/release.sh --dry-run 1.0.0) >"$WORK/dry.log" 2>&1; then
    ok "dry-run-exit"
else
    bad "dry-run-exit"; tail -1 "$WORK/dry.log"
fi
if grep -q "Dry run complete" "$WORK/dry.log" && grep -q "APK SHA-256:" "$WORK/dry.log"; then
    ok "dry-run-output"
else
    bad "dry-run-output"
fi
if [ -z "$(git -C "$REPO" status --porcelain)" ] && [ -z "$(git -C "$REPO" tag --list v1.0.0)" ] && [ ! -s "$FAKE/gh.log" ]; then
    ok "dry-run-no-mutation"
else
    bad "dry-run-no-mutation"
fi
if grep -q "TBD" "$REPO/docs/releases/v1.0.0.md"; then ok "dry-run-notes-untouched"; else bad "dry-run-notes-untouched"; fi
if ! grep -q "$SECRET_KS\|$SECRET_KEY" "$WORK/dry.log"; then ok "dry-run-no-secret-leak"; else bad "dry-run-no-secret-leak"; fi

# ---------------------------------------------------------------- publish
: > "$FAKE/gh.log"
if (cd "$REPO" && "${release_env[@]}" bash tools/release.sh --publish 1.0.0) >"$WORK/publish.log" 2>&1; then
    ok "publish-exit"
else
    bad "publish-exit"; tail -3 "$WORK/publish.log"
fi
if grep -q "Release v1.0.0 published as Latest" "$WORK/publish.log"; then ok "publish-output"; else bad "publish-output"; fi

APK_HASH="$(sha256sum "$REPO/build/NovelSpeak-1.0.0-release-arm64-v8a.apk" | awk '{print $1}')"
AAB_HASH="$(sha256sum "$REPO/build/NovelSpeak-1.0.0.aab" | awk '{print $1}')"
if grep -Fq "$APK_HASH" "$REPO/docs/releases/v1.0.0.md" && grep -Fq "$AAB_HASH" "$REPO/docs/releases/v1.0.0.md"; then
    ok "publish-notes-checksums"
else
    bad "publish-notes-checksums"
fi
if grep -Fq "$APK_HASH" "$REPO/build/SHA256SUMS" && grep -Fq "$AAB_HASH" "$REPO/build/SHA256SUMS"; then
    ok "publish-sha256sums"
else
    bad "publish-sha256sums"
fi
if [ "$(git -C "$REPO" log -1 --format=%s)" = "docs: record v1.0.0 checksums" ]; then
    ok "publish-checksum-commit"
else
    bad "publish-checksum-commit"
fi
if [ "$(git -C "$REPO" describe --tags --exact-match 2>/dev/null)" = "v1.0.0" ]; then
    ok "publish-tag-on-checksum-commit"
else
    bad "publish-tag-on-checksum-commit"
fi
if [ "$(git --git-dir="$ORIGIN" rev-parse refs/heads/main)" = "$(git -C "$REPO" rev-parse HEAD)" ] &&
   [ "$(git --git-dir="$ORIGIN" rev-parse refs/tags/v1.0.0^{commit})" = "$(git -C "$REPO" rev-parse HEAD)" ]; then
    ok "publish-pushed-main-and-tag"
else
    bad "publish-pushed-main-and-tag"
fi
if grep -q "release create v1.0.0" "$FAKE/gh.log" && grep -q -- "--latest" "$FAKE/gh.log"; then
    ok "publish-gh-release"
else
    bad "publish-gh-release"
fi
if [ -z "$(git -C "$REPO" status --porcelain)" ]; then ok "publish-clean-tree"; else bad "publish-clean-tree"; fi
if ! grep -q "$SECRET_KS\|$SECRET_KEY" "$WORK/publish.log"; then ok "publish-no-secret-leak"; else bad "publish-no-secret-leak"; fi

echo
echo "release-test: $pass passed, $fail failed"
if [ "$fail" -ne 0 ]; then exit 1; fi
echo "ALL PASS"
