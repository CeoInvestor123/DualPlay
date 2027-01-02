#!/usr/bin/env bash
# Robolectric 4.14.1 DefaultSdkProvider: API 34 test SDK and API 35 compile/resource SDK.
# Keep these aligned with the pinned Robolectric version and @Config SDKs.
set -euo pipefail
dir=${1:?Specify absolute SDK cache directory}
mkdir -p "$dir"
artifact=android-all-instrumented
for version in 14-robolectric-10818077-i7 15-robolectric-12650502-i7; do
  name="$artifact-$version.jar"
  path="org/robolectric/$artifact/$version/$name"
  file="$dir/$name"
  if [[ -s "$file" && -s "$file.sha1" ]] &&
     (cd "$dir" && sha1sum -c --status "$name.sha1") &&
     unzip -tq "$file" >/dev/null; then
    echo "Cached, checked Robolectric SDK: $name"
    continue
  fi
  rm -f "$file" "$file.sha1" "$file.part"
  success=false
  for base in https://repo.maven.apache.org/maven2 https://maven-central.storage-download.googleapis.com/maven2 https://repo1.maven.org/maven2; do
    echo "Fetching pinned SDK $name from $base"
    if ! raw=$(curl --fail --silent --show-error --location --retry 2 --connect-timeout 15 --max-time 45 "$base/$path.sha1"); then
      continue
    fi
    checksum=$(printf '%s' "$raw" | awk 'NR == 1 {print $1}')
    if [[ ! "$checksum" =~ ^[a-fA-F0-9]{40}$ ]]; then
      echo "Invalid/missing published checksum for $name"; continue
    fi
    if curl --fail --silent --show-error --location --retry 2 --connect-timeout 15 --max-time 240 "$base/$path" -o "$file.part" &&
       printf '%s  %s\n' "$checksum" "$file.part" | sha1sum -c --status &&
       unzip -tq "$file.part" >/dev/null; then
      mv "$file.part" "$file"
      printf '%s  %s\n' "$checksum" "$name" > "$file.sha1"
      success=true
      break
    fi
    rm -f "$file.part"
  done
  if [[ "$success" != true ]]; then
    echo "::error::Could not download and validate pinned Robolectric SDK $name from any Maven Central endpoint."
    exit 1
  fi
done
