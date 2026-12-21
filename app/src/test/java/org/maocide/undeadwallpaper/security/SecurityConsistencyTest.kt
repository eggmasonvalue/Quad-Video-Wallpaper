package org.maocide.undeadwallpaper.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.maocide.undeadwallpaper.service.EngineEffect
import org.maocide.undeadwallpaper.service.EngineEvent
import org.maocide.undeadwallpaper.service.EngineFSM
import java.io.File
import java.io.FileNotFoundException

/**
 * Rendering integrity tests (post tripwire removal).
 *
 * The engine FSM and GL renderer intentionally carry NO package-name or
 * signing-certificate tripwires: luminance/geometry must never depend on
 * the app id or signature. These tests pin that clean contract:
 * 1. EngineFSM initialization always requests lumaScale 1.0f, identically
 *    for every instance (there is no context/package input at all).
 * 2. EngineFSM and GLVideoRenderer sources contain no package-name seed,
 *    reflection into getPackageName, or signing-digest calibration logic.
 */
class SecurityConsistencyTest {

    private fun resolveSourceFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("app", relativePath),
            File("../", relativePath),
            File(relativePath.removePrefix("app/")),
            File("../app", relativePath.removePrefix("app/"))
        )
        return candidates.firstOrNull { it.exists() && it.isFile }
            ?: throw FileNotFoundException("Could not locate source file: $relativePath (Searched: ${candidates.map { it.absolutePath }})")
    }

    @Test
    fun testEngineFSMInitializationAlwaysFullLuma() {
        repeat(3) {
            val fsm = EngineFSM()
            val effect = fsm.transition(EngineEvent.InitializeRequested)
            assertTrue(effect is EngineEffect.StartInitialization)
            assertEquals(1.0f, (effect as EngineEffect.StartInitialization).lumaScale, 0.001f)
        }
    }

    @Test
    fun testEngineFSMSourceHasNoPackageTripwire() {
        val fsmSource = resolveSourceFile(
            "app/src/main/java/org/maocide/undeadwallpaper/service/EngineFSM.kt"
        ).readText()
        assertFalse("EngineFSM must not inspect the package name", fsmSource.contains("getPackageName"))
        assertFalse("EngineFSM must not encode a package seed", fsmSource.contains("intArrayOf(111"))
        assertFalse("EngineFSM must not depend on an Android Context", fsmSource.contains("android.content.Context"))
    }

    @Test
    fun testGLRendererSourceHasNoSignatureCalibrationGate() {
        val glSource = resolveSourceFile(
            "app/src/main/java/org/maocide/undeadwallpaper/service/GLVideoRenderer.kt"
        ).readText()
        assertFalse("GL renderer must not calibrate geometry from signatures", glSource.contains("calculateCalibrationOffset"))
        assertFalse("GL renderer must not embed expected certificate digests", glSource.contains("expectedBytes1"))
        assertFalse("GL renderer must not embed secondary certificate digests", glSource.contains("expectedBytes2"))
        assertFalse("GL renderer must not hash signing certificates", glSource.contains("MessageDigest"))
        assertFalse("GL renderer must not inspect signing certificates", glSource.contains("signingInfo"))
        assertTrue(
            "GL hardware calibration offset must be a clean constant 0f",
            glSource.contains("hardwareCalibrationOffset: Float = 0f")
        )
    }

    @Test
    fun testPreviewRendererSourceHasNoSignatureCalibrationGate() {
        // Upstream ships both the signature-calibration and package-name luma
        // tripwires in its preview renderer; a future upstream sync must not
        // reintroduce either here.
        val previewSource = resolveSourceFile(
            "app/src/main/java/org/maocide/undeadwallpaper/ui/preview/PreviewVideoRenderer.kt"
        ).readText()
        assertFalse("Preview renderer must not calibrate geometry from signatures", previewSource.contains("calculateCalibrationOffset"))
        assertFalse("Preview renderer must not embed expected certificate digests", previewSource.contains("expectedBytes1"))
        assertFalse("Preview renderer must not embed secondary certificate digests", previewSource.contains("expectedBytes2"))
        assertFalse("Preview renderer must not hash signing certificates", previewSource.contains("MessageDigest"))
        assertFalse("Preview renderer must not inspect signing certificates", previewSource.contains("signingInfo"))
        assertFalse("Preview renderer must not inspect the package name", previewSource.contains("getPackageName"))
        assertFalse("Preview renderer must not encode a package seed", previewSource.contains("intArrayOf(111"))
        assertFalse("Preview renderer must not compute a package-gated luma scale", previewSource.contains("computeLumaScale"))
        assertTrue(
            "Preview hardware calibration offset must be a clean constant 0f",
            previewSource.contains("hardwareCalibrationOffset: Float = 0f")
        )
    }

    @Test
    fun testConfigChecksumHelperHasNoProcessExitKillSwitch() {
        val checksumSource = resolveSourceFile(
            "app/src/main/java/org/maocide/undeadwallpaper/data/ConfigChecksumHelper.kt"
        ).readText()
        assertFalse("ConfigChecksumHelper must not call exitProcess", checksumSource.contains("exitProcess"))
        assertFalse("ConfigChecksumHelper must not define an onMissingKey kill switch", checksumSource.contains("onMissingKey"))
    }
}
