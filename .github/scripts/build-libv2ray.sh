#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/../../AndroidLibXrayLite"
mkdir -p assets ../V2rayNG/app/libs
bash gen_assets.sh download
cp data/*.dat assets/

mobile_version=$(go list -m -f '{{.Version}}' golang.org/x/mobile)
go install "golang.org/x/mobile/cmd/gomobile@$mobile_version" \
  "golang.org/x/mobile/cmd/gobind@$mobile_version"
gomobile bind -v -androidapi 24 -o ../V2rayNG/app/libs/libv2ray.aar \
  -trimpath -ldflags='-s -w -buildid= -checklinkname=0' ./
