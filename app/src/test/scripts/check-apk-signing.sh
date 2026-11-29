#!/usr/bin/env bash
# Run from the repository root with the build environment from README.md.
set -euo pipefail
scratch=$(mktemp -d)
trap 'rm -rf "$scratch"' EXIT
gradle=(./gradlew --offline "-PbettercalendarKeystoreProperties=$scratch/missing.properties")
"${gradle[@]}" testDebugUnitTest verifyRoborazziDebug
for task in packageDebug assembleDebug packageRelease assembleRelease; do
    if "${gradle[@]}" "$task" >"$scratch/build.log" 2>&1; then
        echo "$task unexpectedly succeeded without the shared key" >&2
        exit 1
    fi
    grep -Fq 'Debug and release APK signing requires' "$scratch/build.log" || {
        cat "$scratch/build.log" >&2
        exit 1
    }
done

# Select a disposable key to exercise certificate validation without using the release key.
export fixture_password
fixture_password=$(openssl rand -hex 16)
keytool -genkeypair -storetype PKCS12 -keystore "$scratch/fixture.p12" -alias fixture \
    -storepass:env fixture_password -keypass:env fixture_password -keyalg RSA -dname CN=Fixture
cat >"$scratch/fixture.properties" <<PROPERTIES
storeFile=fixture.p12
storePassword=$fixture_password
keyAlias=fixture
keyPassword=$fixture_password
PROPERTIES
fixture_gradle=(./gradlew --offline "-PbettercalendarKeystoreProperties=$scratch/fixture.properties")
for task in packageDebug packageRelease; do
    if "${fixture_gradle[@]}" "$task" >"$scratch/build.log" 2>&1; then
        echo "$task accepted a mismatched signing certificate" >&2
        exit 1
    fi
    grep -Fq 'signing certificate does not match msalSignatureHash' "$scratch/build.log"
done
fixture_hash=$(keytool -exportcert -keystore "$scratch/fixture.p12" -alias fixture \
    -storepass:env fixture_password | openssl dgst -sha1 -binary | openssl base64 -A)
"${fixture_gradle[@]}" "-PmsalSignatureHash=$fixture_hash" requireReleaseKey
