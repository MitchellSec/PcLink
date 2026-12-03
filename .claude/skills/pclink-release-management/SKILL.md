---
name: pclink-release-management
description: Release process for PC Link (SemVer, GitHub Actions, APK/AAB signing, Windows installer, checksums, SBOM, updater metadata, GitHub Releases). Use when cutting releases or editing CI/CD.
---
# Releases
- SemVer `vMAJOR.MINOR.PATCH`; one version for all components; CHANGELOG.md "Keep a Changelog".
- Tag push → workflows build & test everything → sign (if secrets present) → SHA256SUMS.txt + SBOM → draft GitHub Release; publish only when all required jobs pass.
- Updater metadata `latest.json`: `{version, android: {url, sha256, signingCertSha256}, windows: {url, sha256, signer}}`.
- Android: verify the downloaded APK's signing cert equals the installed app's before handing to PackageInstaller.
- Windows: verify SHA-256 from latest.json and Authenticode signature when available; ask consent before running the installer.
- Never commit keystores/certificates; document key backup in docs/installation/signing.md.
