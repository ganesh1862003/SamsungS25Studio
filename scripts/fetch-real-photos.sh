#!/usr/bin/env bash
# Downloads the openly licensed test photos listed in the manifest (HDR+ dataset, CC-BY-SA 4.0) into $1.
# They are used by RealPhotoSuiteTest and are never committed to this repository.
set -euo pipefail
dir="${1:?usage: fetch-real-photos.sh <dir>}"
mkdir -p "$dir"
grep -v '^#' "$(dirname "$0")/../engine/imaging/src/test/resources/realphotos/manifest.txt" | cut -d'|' -f1 | while read -r id; do
  [ -s "$dir/$id.jpg" ] && continue
  curl -sSfL --retry 4 -o "$dir/$id.jpg" "https://storage.googleapis.com/hdrplusdata/20171106_subset/results_20171023/$id/final.jpg"
done
ls "$dir" | wc -l
