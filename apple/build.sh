#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"

export DEVELOPER_DIR="${DEVELOPER_DIR:-/Applications/Xcode.app/Contents/Developer}"
MODE="${1:-all}"

build_macos() {
  echo "==> Building Todo.app (macOS arm64)..."
  xcodebuild -project TodoApp.xcodeproj \
    -scheme TodoApp \
    -configuration Release \
    -destination 'platform=macOS' \
    -derivedDataPath build/macos \
    CODE_SIGNING_ALLOWED=NO \
    build
  echo "Built: $(pwd)/build/macos/Build/Products/Release/Todo.app"
}

build_ios_sim() {
  echo "==> Building Todo.app (iOS/iPadOS Simulator)..."
  xcodebuild -project TodoApp.xcodeproj \
    -scheme TodoApp \
    -configuration Debug \
    -destination 'generic/platform=iOS Simulator' \
    -derivedDataPath build/ios-sim \
    CODE_SIGNING_ALLOWED=NO \
    build
  echo "Built: $(pwd)/build/ios-sim/Build/Products/Debug-iphonesimulator/Todo.app"
}

build_ios_device() {
  echo "==> Building Todo.app (iOS/iPadOS device — unsigned; open Xcode to sign & deploy)..."
  xcodebuild -project TodoApp.xcodeproj \
    -scheme TodoApp \
    -configuration Release \
    -destination 'generic/platform=iOS' \
    -derivedDataPath build/ios-device \
    CODE_SIGNING_ALLOWED=NO \
    build
  echo "Built: $(pwd)/build/ios-device/Build/Products/Release-iphoneos/Todo.app"
}

case "$MODE" in
  macos) build_macos ;;
  ios-sim) build_ios_sim ;;
  ios) build_ios_device ;;
  all)
    build_macos
    build_ios_sim
    build_ios_device
    ;;
  *)
    echo "Usage: $0 [macos|ios-sim|ios|all]" >&2
    exit 1
    ;;
esac
