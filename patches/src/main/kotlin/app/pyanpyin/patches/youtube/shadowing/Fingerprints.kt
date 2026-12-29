package app.pyanpyin.patches.youtube.shadowing

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Field
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

internal const val SUBTITLE_WINDOW_VIEW_CLASS =
    "Lcom/google/android/libraries/youtube/player/subtitles/ui/SubtitleWindowView;"
internal const val SIZE_ADJUSTABLE_OVERLAY_CLASS =
    "Lcom/google/android/apps/youtube/app/player/overlay/SizeAdjustableOverlayWrapperLayout;"
internal const val PLAYER_VIEW_CLASS =
    "Lcom/google/android/apps/youtube/app/player/YouTubePlayerViewNotForReflection;"

internal object LocalDirectorFingerprint : Fingerprint(
    filters = listOf(
        string("playVideo called on player response with no videoStreamingData."),
    ),
)

internal object LocalDirectorGetTimeCallerFingerprint : Fingerprint(
    classFingerprint = LocalDirectorFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = emptyList(),
    filters = listOf(
        methodCall(
            definingClass = "this",
            returnType = "J",
            parameters = emptyList(),
        ),
        literal(69, location = MatchAfterWithin(5)),
    ),
)

internal object LocalDirectorSeekFingerprint : Fingerprint(
    classFingerprint = LocalDirectorFingerprint,
    filters = listOf(
        string("currentPositionMs."),
    ),
)

internal object LocalDirectorPlayFingerprint : Fingerprint(
    classFingerprint = LocalDirectorFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = emptyList(),
    filters = listOf(
        string("play() called when the player wasn't loaded."),
    ),
)

internal object LocalDirectorVideoIdFingerprint : Fingerprint(
    classFingerprint = LocalDirectorFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Ljava/lang/String;",
    parameters = emptyList(),
    filters = listOf(
        methodCall(opcode = Opcode.INVOKE_VIRTUAL, definingClass = "this", parameters = emptyList()),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        methodCall(opcode = Opcode.INVOKE_INTERFACE, parameters = emptyList()),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        opcode(Opcode.IF_EQZ, location = MatchAfterImmediately()),
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = emptyList(),
            returnType = "Ljava/lang/String;",
            location = MatchAfterImmediately(),
        ),
    ),
)

internal object SubtitleWindowViewCueFingerprint : Fingerprint(
    definingClass = SUBTITLE_WINDOW_VIEW_CLASS,
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        methodCall(smali = "Ljava/util/List;->clear()V"),
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = "Ljava/lang/CharSequence;"),
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = "Ljava/lang/CharSequence;"),
    ),
)

internal object PlayerTypeEnumFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.STATIC, AccessFlags.CONSTRUCTOR),
    strings = listOf(
        "NONE",
        "HIDDEN",
        "WATCH_WHILE_MINIMIZED",
        "WATCH_WHILE_MAXIMIZED",
        "WATCH_WHILE_FULLSCREEN",
    ),
    custom = { _, classDef ->
        !classDef.type.startsWith("Lapp/morphe/") &&
            !classDef.type.startsWith("Lapp/pyanpyin/")
    },
)

internal object InsetOverlayViewLayoutFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = emptyList(),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = SIZE_ADJUSTABLE_OVERLAY_CLASS,
            returnType = "V",
            parameters = emptyList(),
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = SIZE_ADJUSTABLE_OVERLAY_CLASS,
            name = "setClipChildren",
            parameters = listOf("Z"),
            location = MatchAfterImmediately(),
        ),
        opcode(Opcode.CONST, location = MatchAfterImmediately()),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = SIZE_ADJUSTABLE_OVERLAY_CLASS,
            name = "findViewById",
            parameters = listOf("I"),
            returnType = "Landroid/view/View;",
            location = MatchAfterImmediately(),
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        opcode(Opcode.CHECK_CAST, location = MatchAfterImmediately()),
    ),
)

internal object PlayerViewPlayerTypeFingerprint : Fingerprint(
    definingClass = PLAYER_VIEW_CLASS,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = { listOf(PlayerTypeEnumFingerprint.originalClassDef.type) },
)

internal data class CueClassInfo(
    val classDef: ClassDef,
    val fullTextField: Field,
)

internal data class TimelineClassInfo(
    val classDef: ClassDef,
    val eventTimesField: Field,
    val queryCuesMethod: Method,
)

internal fun findSeekSourceUnknownField(seekEnumType: String): FieldReference {
    val enumClass = classDefBy(seekEnumType)
    val clinit = enumClass.methods.firstOrNull { it.name == "<clinit>" }
        ?: throw PatchException("Shadowing Mode: seek enum $seekEnumType has no <clinit>")
    val instructions = clinit.implementation?.instructions?.toList()
        ?: throw PatchException("Shadowing Mode: seek enum $seekEnumType <clinit> has no body")
    for (i in instructions.indices) {
        val insn = instructions[i]
        if (insn.opcode == Opcode.CONST_STRING) {
            val ref = (insn as? ReferenceInstruction)?.reference?.toString()
            if (ref == "SEEK_SOURCE_UNKNOWN") {
                val targetReg = (insn as OneRegisterInstruction).registerA
                // Walk forward to matching sput-object into seekEnumType.
                for (j in i + 1 until minOf(instructions.size, i + 8)) {
                    val next = instructions[j]
                    if (next.opcode == Opcode.SPUT_OBJECT) {
                        val fieldRef = (next as ReferenceInstruction).reference as? FieldReference
                        if (fieldRef != null && fieldRef.definingClass == seekEnumType && fieldRef.type == seekEnumType) {
                            return fieldRef
                        }
                    } else if (next.opcode == Opcode.CONST_STRING &&
                        (next as? OneRegisterInstruction)?.registerA == targetReg
                    ) {
                        break
                    }
                }
            }
        }
    }
    throw PatchException("Shadowing Mode: could not find SEEK_SOURCE_UNKNOWN field in $seekEnumType")
}

internal fun resolveCueClassInfo(cueClass: ClassDef): CueClassInfo {
    val ctor = cueClass.methods.firstOrNull { method ->
        method.name == "<init>" &&
            method.parameterTypes.size == 5 &&
            method.parameterTypes[0] == "I" &&
            method.parameterTypes[1] == "J" &&
            method.parameterTypes[2] == "Ljava/lang/CharSequence;" &&
            method.parameterTypes[3] == "Ljava/lang/CharSequence;"
    } ?: throw PatchException("Shadowing Mode: unexpected Cue constructor on ${cueClass.type}")

    val impl = ctor.implementation
        ?: throw PatchException("Shadowing Mode: Cue constructor has no implementation")
    // Parameter registers: p0=this, p1=I(1), p2..p3=J(2), p4=visible CharSequence, p5=full CharSequence.
    val p5Reg = impl.registerCount - 2
    val fullFieldRef = impl.instructions
        .filter { it.opcode == Opcode.IPUT_OBJECT }
        .firstOrNull { insn ->
            val ref = (insn as? ReferenceInstruction)?.reference as? FieldReference
            ref != null && ref.definingClass == cueClass.type &&
                ref.type == "Ljava/lang/CharSequence;" &&
                (insn as? com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction)?.registerA == p5Reg
        }?.let { (it as ReferenceInstruction).reference as FieldReference }
        ?: throw PatchException("Shadowing Mode: could not locate fullTextField on ${cueClass.type}")

    val fullField = cueClass.instanceFields.firstOrNull { it.name == fullFieldRef.name && it.type == fullFieldRef.type }
        ?: throw PatchException("Shadowing Mode: fullTextField ${fullFieldRef.name} missing on ${cueClass.type}")

    return CueClassInfo(cueClass, fullField)
}

internal fun findTimelineClassInfo(cueClassType: String): TimelineClassInfo {
    val matches = mutableListOf<TimelineClassInfo>()
    classDefForEach { classDef ->
        if (classDef.type.startsWith("Lapp/morphe/") || classDef.type.startsWith("Lapp/pyanpyin/")) {
            return@classDefForEach
        }
        if (!AccessFlags.FINAL.isSet(classDef.accessFlags)) return@classDefForEach
        if (classDef.superclass != "Ljava/lang/Object;") return@classDefForEach
        val hasListCtor = classDef.methods.any {
            it.name == "<init>" && it.parameterTypes.size == 1 && it.parameterTypes[0] == "Ljava/util/List;"
        }
        if (!hasListCtor) return@classDefForEach
        val transientLists = classDef.instanceFields.filter {
            it.type == "Ljava/util/List;" && AccessFlags.TRANSIENT.isSet(it.accessFlags)
        }
        if (transientLists.size != 1) return@classDefForEach
        val queryMethods = classDef.methods.filter { method ->
            !method.name.startsWith("patch_") &&
                !method.name.startsWith("pyanpyin_") &&
                AccessFlags.PUBLIC.isSet(method.accessFlags) &&
                AccessFlags.FINAL.isSet(method.accessFlags) &&
                method.returnType == "Ljava/util/List;" &&
                method.parameterTypes.size == 1 &&
                method.parameterTypes[0] == "J" &&
                (method.implementation?.instructions?.any { insn ->
                    val ref = (insn as? ReferenceInstruction)?.reference
                    (ref is TypeReference && ref.type == cueClassType) ||
                        (ref is MethodReference && ref.definingClass == cueClassType && ref.name == "<init>")
                } == true)
        }
        if (queryMethods.size == 1) {
            matches += TimelineClassInfo(classDef, transientLists.single(), queryMethods.single())
        }
    }
    if (matches.size != 1) {
        throw PatchException(
            "Shadowing Mode: expected exactly 1 Timeline class referencing $cueClassType, found ${matches.size}"
        )
    }
    return matches.single()
}
