# Morphe Patcher API Cheatsheet (`morphe-patcher 2.9.2`)

Pinned to the versions in this repository:
- Gradle plugin: `software.morphe.patches` `2.3.1`
- Patcher API: `io.github.morpheapp:morphe-patcher` `2.9.2`
- Minimum Android API verified by AnimalSniffer (`checkAndroidApi`): **API 26** (`gummy-bears-api-26`)
- CLI verification: `morphe-desktop` `v2.9.0` (`morphe-cli`)

## 1. Unified `patch(...)` DSL

```kotlin
package app.pyanpyin.patches.myapp

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.pyanpyin.patches.shared.Constants.COMPATIBILITY_MYAPP

private const val EXTENSION_CLASS = "Lapp/pyanpyin/extension/MyAppPatch;"

@Suppress("unused")
val myFeaturePatch = patch(
    name = "My feature patch",
    description = "Concise user-facing description shown in Morphe Manager.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_MYAPP)

    // Optional: depend on an internal/shared patch (no name -> hidden from Manager UI)
    // dependsOn(internalPatch)

    // Optional: bundle compiled Java/Android code from extensions/extension/
    // extendWith("extensions/extension.mpe")

    execute {
        TargetFingerprint.method.addInstructions(
            0,
            """
                invoke-static {}, $EXTENSION_CLASS->shouldEnable()Z
                move-result t0
                return t0
            """,
        )
    }
}
```

Internal helper patches omit `name` / `description` / `compatibleWith` and are referenced via `dependsOn(...)`.

## 2. `Fingerprint` & `StringComparisonType` Rules

Always declare fingerprints as named `object`s so failure stack traces name the exact fingerprint that broke.

```kotlin
package app.pyanpyin.patches.myapp

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

object TargetFingerprint : Fingerprint(
    definingClass = "Lcom/example/app/ConfigManager;", // omit or use package prefix if obfuscated
    name = "isFeatureEnabled",                         // omit if obfuscated
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL), // or use isStatic = true/false
    returnType = "Z",
    parameters = listOf("Ljava/lang/String;", "I", "L"), // "L" matches any obfuscated object type
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET, definingClass = "this", type = "Ljava/util/Map;"),
        string("feature_flag_key"),
        methodCall(definingClass = "Ljava/lang/String;", name = "equals"),
        opcode(Opcode.MOVE_RESULT, MatchAfterImmediately()),
        literal(1337),
        opcode(Opcode.IF_EQ),
    ),
)
```

Type descriptor matching semantics (`definingClass`, `returnType`, `parameters`, `superclass`, `interfaces`, filter types):

| Pattern | Comparison | Example | Matches |
| --- | --- | --- | --- |
| Primitive (`B C D F I J S V Z`) | Equals | `"I"` | Only `int` |
| Starts with `L`, ends with `;` | Equals | `"Ljava/lang/String;"` | Only `String` |
| Starts with `L` (no `;`) | Starts with | `"L"` / `"Lcom/app/ads/"` | Any object / package prefix |
| Starts with `[`, ends with `;` | Equals | `"[Ljava/lang/String;"` | Only `String[]` |
| Starts with `[` (no `;`) | Starts with | `"["` | Any array |
| Ends with `;` (no leading `L`) | Ends with | `"/AdsLoader;"` | Class named `AdsLoader` in any package |
| Anything else | Contains | `"Ads"` | Any type containing `Ads` |

Tips:
- Use `definingClass = "this"` inside `fieldAccess` / `methodCall` to match the declaring class itself.
- Run `scripts/verify-patch.sh <apk>` (passes `--validate`) to verify every `match()` resolves uniquely to a single method.
- Use `classFingerprint = OtherFingerprint` on secondary `Fingerprint(...)` calls to locate another method inside the same resolved class.

## 3. Patcher 2.7–2.9 Idioms

- **Constant return overrides (no Smali needed):**
  - `method.returnEarly(false)` / `method.returnEarly(...)` — skip the method and return a constant.
  - `method.returnLate(...)` — override return value at method exit.
- **Temporary registers `t0`, `t1`, ... (2.8+):**
  - `addInstructions(...)` and `replaceInstructions(...)` auto-allocate free registers for `t0..tn` (and expand `.registers` without shifting match indices if none are free).
- **High registers `v16+` (2.9+):**
  - Instructions and method calls added via `addInstructions()` / `replaceInstructions()` automatically widen (e.g., `const/16`, range invoke, or scratch copy) when targeting registers above `v15`.
- **External labels (2.8+):**
  - Use `method.addInstructions(index, smali, ExternalLabel("skip", skipIndex))` (`addInstructionsWithLabels()` is deprecated).
- **Adding new methods (2.7+):**
  - Use `addMethod(...)` instead of manual `ImmutableMethod` / `toMutable()` boilerplate.

## 4. Patch Options

```kotlin
val value by stringOption(name = "Custom value")
val custom by option<String>(name = "Generic option")
```

Options are exposed automatically in Morphe Manager and can be overridden with `-O key=value` in `morphe-cli`.

## 5. `Compatibility` & `AppTarget`

```kotlin
val COMPATIBILITY_MYAPP = Compatibility(
    name = "My App",              // Launcher display name
    packageName = "com.example.app",
    apkFileType = ApkFileType.APK, // Must match APKMirror/UpToDown: APK, APKM, XAPK, APKS
    appIconColor = 0x1E88E5,
    targets = listOf(
        AppTarget(version = "1.2.3"),
        // Optional versionCode pin when identical versionName has different builds per ABI:
        // AppTarget(version = "1.2.3", versionCodes = mapOf(SupportedAbi.ARM64_V8A to 12345))
        // Only mark experimental null when fingerprints are truly version-resilient:
        // AppTarget(version = null, isExperimental = true)
    ),
)
```

## 6. Android API 26 Safety

`./gradlew buildAndroid` runs D8 desugaring + AnimalSniffer (`checkAndroidApi`) against Android API 26. Do not call desktop-only JDK APIs inside `patches/` or `extensions/` — stick to API 26-compatible Java/Kotlin standard library calls.
