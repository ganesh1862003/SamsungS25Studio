package com.s25studio.engine.director

import com.s25studio.core.model.*
import org.junit.Assert.*
import org.junit.Test

/**
 * Regression cases from real photos taken with the app on the user's Galaxy S25. Each photo's EXIF
 * comment recorded the labels the on-device models saw and the camera's actual exposure; the
 * expected scene is what the photo actually shows.
 */
class RealS25PhotosTest {
    private fun stats(mean: Float, p95: Float = 0.9f) = FrameStats(
        meanLuma = mean, histogram = List(64) { 1f / 64 }, highlightClipFraction = 0f, shadowClipFraction = 0f,
        p05 = 0.05f, p50 = mean, p95 = p95, sharpness = 0.4f, noiseSigma = 0.01f, meanR = mean, meanG = mean, meanB = mean,
        surroundToCenterRatio = 1f, topToBottomRatio = 1f, frameDifference = 0f,
    )

    /** Parses "Sky 93%, Sunset 69%, restaurant 23%" (lower-case = the ImageNet model, as the app records it). */
    private fun labels(s: String) = s.split(", ").map { part ->
        val name = part.substringBeforeLast(' '); val pct = part.substringAfterLast(' ').trimEnd('%').toFloat() / 100f
        SceneLabel(name, pct, if (name.first().isLowerCase()) "EfficientNet-Lite2 ImageNet" else "ML Kit labeling")
    }

    private fun subject(l: String, iso: Int, shutterS: Double, f: Float, mean: Float, faces: Int = 0, p95: Float = 0.9f): SubjectType {
        val face = List(faces) { i -> FaceBox(0.1f + i * 0.4f, 0.3f, 0.25f + i * 0.4f, 0.45f) }
        val o = SceneObservation(0, labels(l), emptyList(), face, stats(mean, p95), SensorReadout(iso = iso, exposureNs = (shutterS * 1e9).toLong(), apertureF = f), null, TestDevices.flagshipWide)
        return SceneClassifier.subject(o).value
    }

    @Test fun moonAtNight() = assertEquals(SubjectType.NIGHT_SKY,
        subject("Sky 97%, Event 86%, Moon 82%, Monochrome 80%, Space 70%, Star 64%", 4512, 1 / 25.0, 1.8f, 0.15f, p95 = 0.5f))

    @Test fun sunriseThroughAWindow() = assertEquals(SubjectType.SKY,
        subject("Sky 93%, Sunset 69%, Wing 62%", 76, 1 / 895.0, 1.8f, 0.35f))

    // Two people at a table of food: either name is true of the photo.
    @Test fun restaurantTableWithTwoPeople() = assertTrue(setOf(SubjectType.FOOD, SubjectType.PERSON).contains(
        subject("Fun 76%, Fast food 69%, Tableware 67%, Food 65%, Meal 59%, Metal 59%, Monochrome 57%, restaurant 23%", 7227, 1 / 25.0, 1.8f, 0.3f, faces = 2)))

    @Test fun dimRestaurantIsNotAVehicle() = assertNotEquals(SubjectType.VEHICLE,
        subject("Vehicle 80%, Chair 68%, Car 63%, Monochrome 61%, Musical instrument 57%, Wheel 56%", 3156, 1 / 25.0, 1.8f, 0.3f))

    @Test fun dimRoundCakeIsNotAVehicle() {
        // S25, 25 Dec: a dark chocolate cake on a plate at 3x came out Vehicle. In dim light the wheel
        // labels alone must not name it, and any food label settles it.
        val parts = "Wheel 89%, Vehicle 88%, Tire 80%, Car 74%, Bumper 63%"
        assertNotEquals(SubjectType.VEHICLE, subject(parts, 1361, 1 / 33.0, 2.4f, 0.3f))
        assertEquals(SubjectType.FOOD, subject("$parts, Food 70%", 1361, 1 / 33.0, 2.4f, 0.3f))
    }

    @Test fun livingRoomWithTv() = assertEquals(SubjectType.INTERIOR,
        subject("Room 81%, Chair 77%, Desk 75%, Television 69%, Shelf 68%, Building 64%", 333, 1 / 50.0, 2.2f, 0.5f))

    @Test fun segmentationSkyRescuesASunriseWithWeakLabels() {
        // Sunrise photo: the sky model measured 44% sky on this frame (checked on the photo itself).
        val o = SceneObservation(0, labels("Wing 62%, Vehicle 58%"), emptyList(), emptyList(), stats(0.35f),
            SensorReadout(iso = 76, exposureNs = 1_117_000L, apertureF = 1.8f), null, TestDevices.flagshipWide, regions = SceneRegions(0.44f, 0f, 0f))
        assertEquals(SubjectType.SKY, SceneClassifier.subject(o).value)
        assertEquals(EnvironmentProfile.OUTDOOR, SceneClassifier.environment(o).value)
    }

    @Test fun noSkyMeansTheRestaurantStaysIndoors() {
        // Restaurant photo: 0% sky in the model's output.
        val o = SceneObservation(0, labels("Fun 76%, Fast food 69%, Tableware 67%, Food 65%"), emptyList(), emptyList(), stats(0.3f),
            SensorReadout(iso = 7227, exposureNs = 40_000_000L, apertureF = 1.8f), null, TestDevices.flagshipWide, regions = SceneRegions(0f, 0f, 0.12f))
        assertEquals(SubjectType.FOOD, SceneClassifier.subject(o).value)
    }

    @Test fun dimLivingRoomWithTvIsAnInteriorNotAProduct() = assertEquals(SubjectType.INTERIOR,
        // S25, preview.29, 10:58 pm: TV on the wall, trolley table, laptop, blanket on the floor.
        subject("Room 84%, Monochrome 76%, Metal 72%, Chair 71%, Television 63%, television 25%", 3200, 1 / 50.0, 1.8f, 0.35f))

    @Test fun figureOnTheDashboardIsNotAVehicleScene() = assertNotEquals(SubjectType.VEHICLE,
        // S25 at 10x through the windscreen, 25 Dec 10:21: the subject was a figure on the dashboard.
        subject("Motorcycle 88%, Vehicle 87%, Wheel 72%, Road 68%, Asphalt 67%, Windshield 63%, Tire 60%", 25, 1 / 212.0, 2.4f, 0.45f))

    @Test fun carCloseUpInDaylightIsStillAVehicle() = assertEquals(SubjectType.VEHICLE,
        // Parts only, no road in the labels, but bright daylight: real cars must keep their name.
        subject("Wheel 90%, Vehicle 88%, Tire 82%, Car 80%, Bumper 70%", 50, 1 / 1000.0, 1.8f, 0.5f))

    @Test fun motorcycleInTheOpenIsStillAVehicle() = assertEquals(SubjectType.VEHICLE,
        subject("Motorcycle 88%, Vehicle 87%, Wheel 72%, Road 68%, Asphalt 67%, Tire 60%", 25, 1 / 500.0, 1.8f, 0.45f))

    private fun cinema(labels: String, faces: Int, hint: SceneAiHint? = null): SceneObservation {
        // S25, preview.34, in a cinema: an advert with a woman on the big screen, the hall dark around it.
        val st = stats(0.18f, 0.85f).copy(p05 = 0.02f, surroundToCenterRatio = 0.3f)
        val face = List(faces) { FaceBox(0.45f, 0.3f, 0.52f, 0.4f) }
        return SceneObservation(0, labels(labels), emptyList(), face, st, SensorReadout(iso = 361, exposureNs = 20_000_000L, apertureF = 1.8f), null,
            TestDevices.flagshipWide, aiHint = hint)
    }

    @Test fun advertOnACinemaScreenIsAScreenNotAPerson() =
        assertEquals(SubjectType.SCREEN, SceneClassifier.subject(cinema("Dress 88%, Gown 66%, Poster 55%", faces = 1)).value)

    @Test fun onPhoneAiNamesTheScreenWhenTheLabelsMissIt() {
        val hint = SceneAiHint(SubjectType.SCREEN, 0.8f, "a film projected in a dark cinema", "test model")
        assertEquals(SubjectType.SCREEN, SceneClassifier.subject(cinema("Dress 70%", faces = 1, hint = hint)).value)
        // Without the hint the same frame is a person, as it was on the phone.
        assertEquals(SubjectType.PERSON, SceneClassifier.subject(cinema("Dress 70%", faces = 1)).value)
    }

    @Test fun screenSceneOffersNoNightModeAndNoPreset() {
        val dev = TestDevices.flagship
        val d = SmartDirector({ com.s25studio.engine.preset.PresetLibrary.all }, com.s25studio.engine.preset.PresetEngine(dev, ModeCompatibility(dev, true)), stabilityFrames = 3)
        val o = cinema("Dress 88%, Gown 66%, Poster 55%", faces = 1).copy(motion = MotionReadout(0.3f, false, 0f, 0f))
        var r = d.analyze(o, CaptureSettings(), ManualLocks())
        repeat(4) { r = d.analyze(o.copy(timestampMs = (it + 1) * 500L), CaptureSettings(), ManualLocks()) }
        assertEquals(SubjectType.SCREEN, r.subject.value)
        assertNull(r.preset)
        assertTrue(r.warnings.toString(), r.warnings.none { it.action == QuickFix.NIGHT_MODE })
    }
}
