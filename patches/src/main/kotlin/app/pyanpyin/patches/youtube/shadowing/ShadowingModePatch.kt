package app.pyanpyin.patches.youtube.shadowing

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.pyanpyin.patches.shared.Constants.COMPATIBILITY_YOUTUBE
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

private const val CONTROLLER_CLASS =
    "Lapp/pyanpyin/extension/youtube/shadowing/ShadowingController;"
private const val PLAYER_BRIDGE_INTERFACE =
    $$"Lapp/pyanpyin/extension/youtube/shadowing/ShadowingController$PlayerBridge;"
private const val TIMELINE_BRIDGE_INTERFACE =
    $$"Lapp/pyanpyin/extension/youtube/shadowing/ShadowingController$TimelineBridge;"
private const val CUE_BRIDGE_INTERFACE =
    $$"Lapp/pyanpyin/extension/youtube/shadowing/ShadowingController$CueBridge;"

@Suppress("unused")
val shadowingModePatch = patch(
    name = "Shadowing Mode",
    description = "Adds a hands-free pause-and-repeat English shadowing overlay (smart sentence chunking, proportional auto-pause, prev/repeat/next sentence jumps, and blind-listening peek). Auto-OFF on every new video.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_YOUTUBE)

    extendWith("extensions/extension.mpe")

    execute {
        // 1. Hook LocalDirector (player controller): getVideoTime, seekTo, getVideoId, play.
        val localDirectorClass = LocalDirectorFingerprint.classDef
        val getTimeMethodRef = LocalDirectorGetTimeCallerFingerprint.instructionMatches.first().methodReference
        val seekMethod = LocalDirectorSeekFingerprint.method
        val seekSourceUnknown = findSeekSourceUnknownField(seekMethod.parameterTypes[1].toString())
        val playMethod = LocalDirectorPlayFingerprint.method
        val videoIdMethod = LocalDirectorVideoIdFingerprint.method

        val constructor = localDirectorClass.methods.firstOrNull { it.name == "<init>" }
            ?: throw PatchException("Shadowing Mode: LocalDirector constructor not found")
        val ctorReturnIndices = constructor.implementation?.instructions
            ?.withIndex()
            ?.filter { it.value.opcode == Opcode.RETURN_VOID }
            ?.map { it.index }
            ?.reversed()
            ?: throw PatchException("Shadowing Mode: LocalDirector constructor has no body")
        ctorReturnIndices.forEach { idx ->
            constructor.addInstruction(
                idx,
                "invoke-static/range { p0 .. p0 }, $CONTROLLER_CLASS->onPlayerCreated(Ljava/lang/Object;)V",
            )
        }

        localDirectorClass.apply {
            addPatchInterface(
                PLAYER_BRIDGE_INTERFACE,
                "pyanpyin_getVideoTime",
                """
                    invoke-virtual/range { p0 .. p0 }, $getTimeMethodRef
                    move-result-wide v0
                    return-wide v0
                """,
            )
            addPatchInterface(
                PLAYER_BRIDGE_INTERFACE,
                "pyanpyin_seekTo",
                """
                    sget-object v0, $seekSourceUnknown
                    invoke-virtual { p0, p1, p2, v0 }, $type->${seekMethod.name}(J${seekMethod.parameterTypes[1]})Z
                    move-result v0
                    return v0
                """,
                listOf("J"),
            )
            addPatchInterface(
                PLAYER_BRIDGE_INTERFACE,
                "pyanpyin_getVideoId",
                """
                    invoke-virtual/range { p0 .. p0 }, $videoIdMethod
                    move-result-object v0
                    return-object v0
                """,
            )
            addPatchInterface(
                PLAYER_BRIDGE_INTERFACE,
                "pyanpyin_play",
                """
                    invoke-virtual/range { p0 .. p0 }, $playMethod
                    return-void
                """,
            )
        }

        // 2. Hook inset_overlay_view_layout (FrameLayout) + canonical PlayerType callback.
        val checkCastMatch = InsetOverlayViewLayoutFingerprint.instructionMatches.last()
        val castType = (checkCastMatch.instruction as? ReferenceInstruction)?.reference as? TypeReference
        if (castType?.type != "Landroid/widget/FrameLayout;") {
            throw PatchException(
                "Shadowing Mode: expected FrameLayout check-cast for inset_overlay_view_layout, found ${castType?.type}"
            )
        }
        val frameReg = (checkCastMatch.instruction as OneRegisterInstruction).registerA
        InsetOverlayViewLayoutFingerprint.method.addInstruction(
            checkCastMatch.index + 1,
            "invoke-static/range { v$frameReg .. v$frameReg }, $CONTROLLER_CLASS->attachOverlayRoot(Landroid/view/View;)V",
        )

        PlayerViewPlayerTypeFingerprint.method.addInstruction(
            0,
            "invoke-static/range { p1 .. p1 }, $CONTROLLER_CLASS->onPlayerTypeChanged(Ljava/lang/Enum;)V",
        )

        // 3. Hook SubtitleWindowView: track instances for Blind Mode / Peek alpha toggle.
        SubtitleWindowViewCueFingerprint.method.addInstruction(
            0,
            "invoke-static/range { p0 .. p0 }, $CONTROLLER_CLASS->registerSubtitleView(Landroid/view/View;)V",
        )
    }

    finalize {
        // Runs after Official Morphe's StableCaptionBlocksPatch when stacked in Expert mode.
        val cueClassType = SubtitleWindowViewCueFingerprint.method.parameterTypes.first().toString()
        val cueClass = mutableClassDefBy(cueClassType)
        val cueInfo = resolveCueClassInfo(cueClass)
        val hasMorpheCueVisible = cueClass.methods.any { it.name == "patch_isCaptionVisible" }

        cueClass.apply {
            addPatchInterface(
                CUE_BRIDGE_INTERFACE,
                "pyanpyin_getFullText",
                cueInfo.fullTextField,
            )
            if (hasMorpheCueVisible) {
                addPatchInterface(
                    CUE_BRIDGE_INTERFACE,
                    "pyanpyin_isVisible",
                    """
                        invoke-virtual/range { p0 .. p0 }, $cueClassType->patch_isCaptionVisible()Z
                        move-result v0
                        return v0
                    """,
                )
            } else {
                addPatchInterface(
                    CUE_BRIDGE_INTERFACE,
                    "pyanpyin_isVisible",
                    """
                        const/4 v0, 0x1
                        return v0
                    """,
                )
            }
        }

        val timelineInfo = findTimelineClassInfo(cueClassType)
        val timelineClass = mutableClassDefBy(timelineInfo.classDef.type)
        val queryMethod = timelineClass.methods.first {
            it.name == timelineInfo.queryCuesMethod.name &&
                it.parameterTypes == timelineInfo.queryCuesMethod.parameterTypes &&
                it.returnType == timelineInfo.queryCuesMethod.returnType
        }

        // Notify controller whenever YouTube queries the caption timeline (fast identity check).
        // NOTE: queryMethod can have 20+ locals, so invoke-static/range is required.
        queryMethod.addInstructions(
            0,
            """
                invoke-static/range { p0 .. p0 }, $CONTROLLER_CLASS->onTimelineQueried(Ljava/lang/Object;)V
            """,
        )

        val hasMorpheOriginalCaptions = timelineClass.methods.any {
            it.name == "patch_getOriginalCaptions" &&
                it.parameterTypes == listOf("J") &&
                it.returnType == "Ljava/util/List;"
        }
        val delegateTarget = if (hasMorpheOriginalCaptions) {
            "${timelineClass.type}->patch_getOriginalCaptions(J)Ljava/util/List;"
        } else {
            "${timelineClass.type}->${queryMethod.name}(J)Ljava/util/List;"
        }

        timelineClass.apply {
            addPatchInterface(
                TIMELINE_BRIDGE_INTERFACE,
                "pyanpyin_getEventTimes",
                timelineInfo.eventTimesField,
            )
            addPatchInterface(
                TIMELINE_BRIDGE_INTERFACE,
                "pyanpyin_getCuesAt",
                """
                    invoke-virtual { p0, p1, p2 }, $delegateTarget
                    move-result-object v0
                    return-object v0
                """,
                listOf("J"),
            )
        }
    }
}
