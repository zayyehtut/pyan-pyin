# <App Name> (`<com.example.app>`)

## App Metadata
- **Package name:** `com.example.app`
- **APK file type:** `APK` | `APKM` | `XAPK` | `APKS`
- **Feasibility triage verdict:** `GREEN` | `YELLOW` — `<brief reason>`
- **Primary framework:** Java/Kotlin DEX | Jetpack Compose | React Native (Hermes) | Hybrid
- **Anti-tamper / integrity notes:** None known / `<Pairip, signature check, etc.>`

## Obfuscation & Structure Notes
- App's own package prefix(es): `<e.g., com.example.app.core>`
- Obfuscation level: Light / Moderate / Aggressive R8
- Notable quirks: `<e.g., resource IDs stripped, Compose UI, split config APKs>`

## Stable Anchors
- `<string literal / resource name / un-obfuscated class or interface>` — `<what it leads to>`

## Patches & Fingerprint Rationale
### `<Patch Name>`
- **Source file:** `patches/src/main/kotlin/app/pyanpyin/patches/<app>/<File>.kt`
- **Hook target:** `<description of method/resource>`
- **Why this fingerprint survives updates:** `<key strings/opcodes/method calls used instead of obfuscated names>`
- **Reachability verified:** `<caller class/method checked via rg>`
- **Extension used:** None / `Lapp/pyanpyin/extension/<Class>;`

## Tested Versions
| Version Name | Version Code | ABI | Result | Notes |
| --- | --- | --- | --- | --- |
| `0.0.0` | `0` | `arm64-v8a` | Dry-run OK / Phone OK | `<notes>` |

## Known Pitfalls & Dead Ends
- `<Document dead code paths, failed hooks, or crash causes so future sessions do not repeat them.>`
