// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 vuong2401 (https://github.com/vuong2401/Hook_cam_ximi)

package io.github.camexifspoofer.model

import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Single Source of Truth result shared between Watermark hooks (E0 / v0),
 * EXIF writer (ExifAntiCheckEngine), and UI Live Previews so Watermark and EXIF match 100%.
 */
data class ResolvedOptics(
    val cameraBody: CameraBodySpec?,
    val matchedBand: PhysicalLensBand?,
    val matchedLens: LensSpec?,
    val isCameraPreset: Boolean,
    val isFixedLens: Boolean,
    val skippedForFrontCamera: Boolean,
    val physicalFocalMm: Double?,
    val equivalentFocal35: Int?,
    val watermarkFocalMm: Int?,
    val finalFNumber: Double?,
    val maxAperture: Double?,
    val digitalZoomRatio: Double?,
    val lensMake: String?,
    val lensModel: String?,
    val lensSpecExif: String?,
    val fNumberWasClamped: Boolean,
    val shouldWriteFocalTags: Boolean,
    val shouldWriteFNumberTag: Boolean
)

/**
 * Unified Optics & Auto-Match Flagship Lens Resolver with variable-aperture-safe LRU cache.
 */
object OpticsResolver {

    private const val MAX_CACHE_ENTRIES = 64

    private val cacheLock = Any()
    private val cache = object : LinkedHashMap<String, ResolvedOptics>(MAX_CACHE_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ResolvedOptics>?): Boolean {
            return size > MAX_CACHE_ENTRIES
        }
    }

    fun clearCache() {
        synchronized(cacheLock) {
            cache.clear()
        }
    }

    /**
     * Resolves synchronized optical metadata (focal length, aperture, lens identity, digital zoom,
     * and watermark focal value) from live frame telemetry, device hardware profile, and SpoofConfig.
     *
     * Key invariants:
     * 1. Always prioritizes [liveFocal35] over [livePhysicalFocalMm] * cropFactor so In-Sensor Zoom
     *    (ISZ 2x/4x on 50MP/200MP sensors) resolves to the real framed 35mm focal length.
     * 2. Skips flagship lens auto-matching on front-facing selfie cameras unless extApplyFrontCamera=true.
     * 3. Cache key always includes rounded liveFNumber (x100) so variable-aperture phones
     *    (e.g. Xiaomi 14 Ultra f/1.42-f/4.0) and Portrait Mode shots never collide.
     */
    fun resolve(
        cfg: SpoofConfig,
        profile: DeviceCameraProfile?,
        isFrontCamera: Boolean,
        liveFocal35: Int?,
        livePhysicalFocalMm: Double?,
        liveFNumber: Double?,
        userForcedFocal35: Int? = null,
        userForcedFNumber: Double? = null
    ): ResolvedOptics {
        // 1. Determine base 35mm-equivalent focal length (ISZ-safe: always prefer liveFocal35)
        val effectiveLive35 = liveFocal35?.takeIf { it > 0 } ?: run {
            val phys = livePhysicalFocalMm?.takeIf { it > 0.0 }
            if (phys != null) {
                val band = profile?.findBandForPhysical(phys, liveFNumber)
                if (band != null && band.nativeCropFactor > 0.0) {
                    (phys * band.nativeCropFactor).roundToInt().coerceAtLeast(1)
                } else {
                    null
                }
            } else {
                null
            }
        }

        val targetFocal35 = userForcedFocal35?.takeIf { it > 0 } ?: effectiveLive35
        val targetFNumber = userForcedFNumber?.takeIf { it > 0.0 } ?: liveFNumber?.takeIf { it > 0.0 }

        val cleanMake = if (cfg.deviceSpoofEnabled) cfg.make.trim() else ""
        val cleanModel = if (cfg.deviceSpoofEnabled) cfg.model.trim() else ""
        val hasManualLensOverride = cfg.extLensMake.isNotBlank() || cfg.extLensModel.isNotBlank()
        val wmFocalMode = cfg.resolvedWatermarkFocalMode()

        // Variable-aperture-safe cache key (never keyed solely on cameraId)
        val roundedF100 = targetFNumber?.let { (it * 100.0).roundToLong() } ?: -1L
        val roundedOrigPhys100 = livePhysicalFocalMm?.takeIf { it > 0.0 }?.let { (it * 100.0).roundToLong() } ?: -1L
        val profileSig = profile?.let { "${it.fingerprint.hashCode()}:${it.rearBands.size}" } ?: "none"
        val cacheKey = buildString(128) {
            append(cfg.deviceSpoofEnabled).append('|')
            append(cleanMake).append('|')
            append(cleanModel).append('|')
            append(isFrontCamera).append('|')
            append(cfg.extApplyFrontCamera).append('|')
            append(cfg.extAutoFlagshipLens).append('|')
            append(hasManualLensOverride).append('|')
            append(wmFocalMode.key).append('|')
            append(cfg.extSyncAperture).append('|')
            append(cfg.extSyncFocal).append('|')
            append(cfg.extSyncDigitalZoomReset).append('|')
            append(cfg.focalCalcMode.key).append('|')
            append(targetFocal35 ?: -1).append('|')
            append(roundedF100).append('|')
            append(userForcedFocal35 != null).append('|')
            append(userForcedFNumber != null).append('|')
            append(roundedOrigPhys100).append('|')
            append(effectiveLive35 ?: -1).append('|')
            append(profileSig)
        }

        synchronized(cacheLock) {
            cache[cacheKey]?.let { return it }
        }

        val computed = computeOptics(
            cfg = cfg,
            profile = profile,
            cleanMake = cleanMake,
            cleanModel = cleanModel,
            isFrontCamera = isFrontCamera,
            hasManualLensOverride = hasManualLensOverride,
            wmFocalMode = wmFocalMode,
            effectiveLive35 = effectiveLive35,
            livePhysicalFocalMm = livePhysicalFocalMm,
            targetFocal35 = targetFocal35,
            targetFNumber = targetFNumber,
            userForcedFocal35 = userForcedFocal35,
            userForcedFNumber = userForcedFNumber
        )

        synchronized(cacheLock) {
            cache[cacheKey] = computed
        }
        return computed
    }

    private fun computeOptics(
        cfg: SpoofConfig,
        profile: DeviceCameraProfile?,
        cleanMake: String,
        cleanModel: String,
        isFrontCamera: Boolean,
        hasManualLensOverride: Boolean,
        wmFocalMode: WatermarkFocalMode,
        effectiveLive35: Int?,
        livePhysicalFocalMm: Double?,
        targetFocal35: Int?,
        targetFNumber: Double?,
        userForcedFocal35: Int?,
        userForcedFNumber: Double?
    ): ResolvedOptics {
        val matchedBand = if (!isFrontCamera && targetFocal35 != null) {
            profile?.findBandForFocal35(targetFocal35.toDouble())
        } else {
            null
        }

        val cameraBody = if (cfg.deviceSpoofEnabled) {
            LensCatalogRepository.resolveCameraBody(cleanMake, cleanModel)
        } else {
            null
        }
        val skippedForFront = isFrontCamera && !cfg.extApplyFrontCamera

        // Branch A: Smartphone preset, Device Spoof OFF, or Front Camera skipped
        if (cameraBody == null || skippedForFront) {
            val physicalMm = if (userForcedFocal35 != null) {
                FocalLengthCalculator.computePhysicalFocalMm(
                    focal35mm = userForcedFocal35,
                    mode = cfg.focalCalcMode,
                    origPhysicalMm = livePhysicalFocalMm,
                    origFocal35mm = effectiveLive35,
                    profile = if (isFrontCamera) null else profile
                )
            } else {
                livePhysicalFocalMm
            }
            return ResolvedOptics(
                cameraBody = cameraBody,
                matchedBand = matchedBand,
                matchedLens = null,
                isCameraPreset = cameraBody != null,
                isFixedLens = false,
                skippedForFrontCamera = skippedForFront && cameraBody != null,
                physicalFocalMm = physicalMm,
                equivalentFocal35 = targetFocal35,
                watermarkFocalMm = targetFocal35,
                finalFNumber = targetFNumber,
                maxAperture = null,
                digitalZoomRatio = null,
                lensMake = null,
                lensModel = null,
                lensSpecExif = null,
                fNumberWasClamped = false,
                shouldWriteFocalTags = userForcedFocal35 != null,
                shouldWriteFNumberTag = userForcedFNumber != null
            )
        }

        val isFixedLens = cameraBody.mount == CameraMount.FIXED_LENS && cameraBody.fixedLens != null

        // Branch B: Dedicated Camera Body with Auto-Match Flagship Lens active
        val matched = if (cfg.extAutoFlagshipLens && !hasManualLensOverride && targetFocal35 != null) {
            LensCatalogRepository.resolveFlagshipLens(
                make = cleanMake,
                model = cleanModel,
                targetFocal35 = targetFocal35,
                targetFNumber = targetFNumber,
                clampFNumberWhenSlower = (userForcedFNumber == null && cfg.extSyncAperture)
            )
        } else {
            null
        }

        if (matched != null) {
            val finalPhysicalMm = if (cfg.extSyncFocal || userForcedFocal35 != null || isFixedLens) {
                matched.physicalFocalMm
            } else {
                livePhysicalFocalMm
            }
            val finalEq35 = if (cfg.extSyncFocal || userForcedFocal35 != null || isFixedLens) {
                matched.focal35mm
            } else {
                targetFocal35
            }
            val finalF = if (userForcedFNumber != null) {
                userForcedFNumber
            } else if (cfg.extSyncAperture && matched.clampedFNumber != null) {
                matched.clampedFNumber
            } else {
                targetFNumber
            }

            // Anti-Check DigitalZoomRatio:
            // - Fixed-lens cameras compute real digital crop (1.0 or targetFocal35 / baseFocal35)
            // - Interchangeable-lens cameras reset DigitalZoomRatio = 1.0 when extSyncDigitalZoomReset=true
            val resolvedDigitalZoom = when {
                isFixedLens -> matched.digitalCropRatio ?: 1.0
                cfg.extSyncDigitalZoomReset -> 1.0
                else -> null
            }

            // Watermark focal length synchronization
            val wmFocal = when (wmFocalMode) {
                WatermarkFocalMode.PHYSICAL -> {
                    finalPhysicalMm?.roundToInt()?.coerceAtLeast(1) ?: finalEq35
                }
                WatermarkFocalMode.EQUIVALENT_35MM -> finalEq35
            }

            return ResolvedOptics(
                cameraBody = cameraBody,
                matchedBand = matchedBand,
                matchedLens = matched.lens,
                isCameraPreset = true,
                isFixedLens = isFixedLens,
                skippedForFrontCamera = false,
                physicalFocalMm = finalPhysicalMm,
                equivalentFocal35 = finalEq35,
                watermarkFocalMm = wmFocal,
                finalFNumber = finalF,
                maxAperture = matched.effectiveMaxAperture,
                digitalZoomRatio = resolvedDigitalZoom,
                lensMake = matched.lens.lensMake,
                lensModel = matched.lens.lensModel,
                lensSpecExif = matched.lens.toExifLensSpecification(),
                fNumberWasClamped = matched.fNumberWasClamped && userForcedFNumber == null && cfg.extSyncAperture,
                shouldWriteFocalTags = true,
                shouldWriteFNumberTag = userForcedFNumber != null ||
                    (matched.fNumberWasClamped && cfg.extSyncAperture)
            )
        }

        // Branch C: Dedicated Camera Body with Auto-Lens OFF or Manual Lens Override
        val finalPhysicalMm = when {
            userForcedFocal35 != null -> {
                if (cfg.focalCalcMode == FocalCalcMode.AUTO_PHONE && cfg.extSyncFocal) {
                    FocalLengthCalculator.computePhysicalFocalForCrop(
                        userForcedFocal35,
                        cameraBody.sensorFormat.cropFactor
                    )
                } else {
                    FocalLengthCalculator.computePhysicalFocalMm(
                        focal35mm = userForcedFocal35,
                        mode = cfg.focalCalcMode,
                        origPhysicalMm = livePhysicalFocalMm,
                        origFocal35mm = effectiveLive35,
                        profile = profile
                    )
                }
            }
            cfg.extSyncFocal && targetFocal35 != null -> {
                FocalLengthCalculator.computePhysicalFocalForCrop(
                    targetFocal35,
                    cameraBody.sensorFormat.cropFactor
                )
            }
            else -> livePhysicalFocalMm
        }

        val wmFocal = when (wmFocalMode) {
            WatermarkFocalMode.PHYSICAL -> {
                finalPhysicalMm?.roundToInt()?.coerceAtLeast(1) ?: targetFocal35
            }
            WatermarkFocalMode.EQUIVALENT_35MM -> targetFocal35
        }

        val resolvedDigitalZoom = if (!isFixedLens && cfg.extSyncDigitalZoomReset) 1.0 else null

        return ResolvedOptics(
            cameraBody = cameraBody,
            matchedBand = matchedBand,
            matchedLens = null,
            isCameraPreset = true,
            isFixedLens = isFixedLens,
            skippedForFrontCamera = false,
            physicalFocalMm = finalPhysicalMm,
            equivalentFocal35 = targetFocal35,
            watermarkFocalMm = wmFocal,
            finalFNumber = targetFNumber,
            maxAperture = null,
            digitalZoomRatio = resolvedDigitalZoom,
            lensMake = null,
            lensModel = null,
            lensSpecExif = null,
            fNumberWasClamped = false,
            shouldWriteFocalTags = userForcedFocal35 != null || (cfg.extSyncFocal && targetFocal35 != null),
            shouldWriteFNumberTag = userForcedFNumber != null
        )
    }
}
