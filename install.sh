#!/usr/bin/env bash
# Giải nén ZIP, tạo repo GitHub và đẩy code lên (cần git + gh đã đăng nhập: gh auth login)
set -e
ZIP="${1:-SubtitleAI.zip}"
NAME="${2:-SubtitleAI}"
unzip -oq "$ZIP" -d .
cd "$NAME"
git init -q -b main
git add -A
git commit -qm "Subtitle AI: initial commit"
if command -v gh >/dev/null; then
  gh repo create "$NAME" --private --source . --push
  echo "Xong! Vào tab Actions của repo để lấy APK (hoặc mục Releases)."
else
  echo "Chưa có gh. Hãy tạo repo trống trên GitHub rồi chạy:"
  echo "  git remote add origin https://github.com/<user>/$NAME.git && git push -u origin main"
fi
