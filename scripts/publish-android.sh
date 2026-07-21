#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
LOG_DIR="$ROOT_DIR/tmp"
LOG_OUTPUT="$LOG_DIR/publish-android.txt"
POM="$ROOT_DIR/pom.xml"
METADATA_URL="https://repo1.maven.org/maven2/io/ionic/libs/ionnativeislands-android/maven-metadata.xml"

: "${ANDROID_CENTRAL_USERNAME:?ANDROID_CENTRAL_USERNAME is required}"
: "${ANDROID_CENTRAL_PASSWORD:?ANDROID_CENTRAL_PASSWORD is required}"
: "${ANDROID_SONATYPE_STAGING_PROFILE_ID:?ANDROID_SONATYPE_STAGING_PROFILE_ID is required}"
: "${ANDROID_SIGNING_KEY_ID:?ANDROID_SIGNING_KEY_ID is required}"
: "${ANDROID_SIGNING_PASSWORD:?ANDROID_SIGNING_PASSWORD is required}"
: "${ANDROID_SIGNING_KEY:?ANDROID_SIGNING_KEY is required}"

THE_VERSION="$(
    sed -n 's/.*<version>\(.*\)<\/version>.*/\1/p' "$POM" |
        head -n 1
)"
if [[ -z "$THE_VERSION" ]]; then
    echo "Unable to read the release version from $POM" >&2
    exit 1
fi

PUBLISHED_VERSION=""
if PUBLISHED_DATA="$(curl --fail --silent --show-error --location "$METADATA_URL" 2>/dev/null)"; then
    PUBLISHED_VERSION="$(
        sed -n 's:.*<latest>\(.*\)</latest>.*:\1:p' <<<"$PUBLISHED_DATA" |
            head -n 1
    )"
fi

if [[ "$THE_VERSION" == "$PUBLISHED_VERSION" ]]; then
    echo "Version $THE_VERSION is already published; nothing to do."
    exit 0
fi

mkdir -p "$LOG_DIR"
export THE_VERSION
export SHOULD_PUBLISH=true

echo "Building and publishing version $THE_VERSION"
"$ROOT_DIR/gradlew" \
    clean \
    build \
    publishReleasePublicationToSonatypeRepository \
    closeAndReleaseSonatypeStagingRepository \
    --no-daemon \
    --max-workers 1 \
    -b "$ROOT_DIR/build.gradle" \
    -Pandroid.useAndroidX=true 2>&1 |
    tee "$LOG_OUTPUT"

echo "Published version $THE_VERSION to Maven Central."
