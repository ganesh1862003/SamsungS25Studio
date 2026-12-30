package com.s25studio.engine.preset

import com.s25studio.core.model.CameraMode
import com.s25studio.core.model.DriveMode
import com.s25studio.core.model.EnvironmentProfile
import com.s25studio.core.model.FocusStrategy
import com.s25studio.core.model.ImageFormat
import com.s25studio.core.model.LensRole
import com.s25studio.core.model.LightingProfile
import com.s25studio.core.model.LookId
import com.s25studio.core.model.MeteringMode
import com.s25studio.core.model.Requirement
import com.s25studio.core.model.SubjectType
import com.s25studio.engine.color.GlobalGrade
import com.s25studio.engine.color.GradeWheel
import com.s25studio.engine.color.HslAdjust
import com.s25studio.engine.color.HueBand
import com.s25studio.engine.imaging.Detail
import com.s25studio.engine.imaging.Effects
import com.s25studio.engine.imaging.ExportFormat
import com.s25studio.engine.imaging.ExportOptions
import com.s25studio.engine.imaging.SocialTarget

/**
 * Built-in adaptive preset library: 12 genres, 5 presets each. Capture values are policies that the
 * Exposure Engine resolves against the live scene and the actual lens limits.
 */
object PresetLibrary {
    private val n = GlobalGrade.NEUTRAL

    // Lens shortcuts (35mm-equivalent ranges).
    private val uw = LensRecommendation(LensRole.ULTRA_WIDE, 12f, 16f, "Ultra-wide for expansive scenes and interiors.")
    private val wide = LensRecommendation(LensRole.WIDE, 23f, 28f, "Main sensor: best light gathering and dynamic range.")
    private val normal = LensRecommendation(LensRole.WIDE, 35f, 50f, "Natural perspective via main-sensor crop.")
    private val portrait = LensRecommendation(LensRole.TELEPHOTO, 50f, 85f, "Flattering facial proportions, compressed background.")
    private val tele = LensRecommendation(LensRole.TELEPHOTO, 70f, 300f, "Maximum optical reach before digital zoom.")
    /** The telephoto at its own optical zoom (3x on the S25): the 70-300 mm range opened these at about 8x, which is digital zoom. */
    private val tele3 = LensRecommendation(LensRole.TELEPHOTO, 70f, 75f, "Telephoto lens at its own optical zoom; zoom in further if needed.")

    private fun preset(
        id: String, name: String, cat: PresetCategory, subject: SubjectType, light: LightingProfile, env: EnvironmentProfile,
        mode: CameraMode, lens: LensRecommendation, capture: CapturePolicy, look: LookId, lookIntensity: Float = 1f,
        colour: GlobalGrade = n, dev: Development = Development(), out: OutputRecommendation = OutputRecommendation(),
        req: Set<Requirement> = emptySet(), overrides: Map<LightingProfile, Adaptation> = emptyMap(), desc: String, tags: List<String> = emptyList(),
    ) = Preset(
        id = id, name = name, category = cat, subject = subject, lighting = light, environment = env, mode = mode, lens = lens,
        capture = capture, look = look, lookIntensity = lookIntensity, colour = colour, development = dev, output = out,
        requirements = req + mode.requirements, adaptations = Adaptations.forCategory(cat) + overrides, description = desc, tags = tags,
    )

    private val hq = OutputRecommendation(ExportOptions(ExportFormat.JPEG, 95), "Full resolution JPEG, quality 95.")
    private val social = OutputRecommendation(ExportOptions(ExportFormat.JPEG, 92, social = SocialTarget.INSTAGRAM_PORTRAIT), "4:5 at 1080x1350 for feeds.")
    private val rawOut = OutputRecommendation(ExportOptions(ExportFormat.JPEG, 97, keepRawAlongside = true), "Keep the DNG; deliver a 97-quality JPEG.")
    private val print = OutputRecommendation(ExportOptions(ExportFormat.PNG), "Lossless PNG for print/retouching hand-off.")

    val all: List<Preset> = listOf(
        // ---------------- 1. Portrait & People ----------------
        preset("portrait.classic", "Classic Portrait", PresetCategory.PORTRAIT, SubjectType.PERSON, LightingProfile.OVERCAST, EnvironmentProfile.OUTDOOR, CameraMode.PORTRAIT, portrait,
            CapturePolicy(maxShutterS = 1.0 / 125, maxIso = 800, focus = FocusStrategy.SubjectTracking, metering = MeteringMode.CENTER_WEIGHTED),
            LookId.NAT, colour = n.copy(contrast = -0.04f), dev = Development(detail = Detail(texture = -0.05f, sharpening = 0.1f), notes = "Soft texture, keep pores visible; no skin smoothing."),
            out = hq, desc = "Natural, flattering portrait rendering with skin-first exposure."),
        preset("portrait.golden", "Golden Hour Glow", PresetCategory.PORTRAIT, SubjectType.PERSON, LightingProfile.GOLDEN_HOUR, EnvironmentProfile.OUTDOOR, CameraMode.PORTRAIT, portrait,
            CapturePolicy(maxShutterS = 1.0 / 160, maxIso = 800, evBias = 0.3f, focus = FocusStrategy.SubjectTracking),
            LookId.CIN, 0.7f, colour = n.copy(highlightsWheel = GradeWheel(60f, 0.25f), temperature = 6f),
            dev = Development(effects = Effects(vignette = -0.15f)), out = social, desc = "Warm rim-lit portraits with cinematic roll-off."),
        preset("portrait.window", "Window Light", PresetCategory.PORTRAIT, SubjectType.PERSON, LightingProfile.INDOOR_COOL, EnvironmentProfile.INDOOR, CameraMode.PORTRAIT, normal,
            // 1/125 s keeps a talking, moving face sharp; 1/60 s was the review's weakest people setting.
            CapturePolicy(maxShutterS = 1.0 / 125, maxIso = 1600, metering = MeteringMode.SPOT, focus = FocusStrategy.SubjectTracking),
            LookId.LUX, 0.8f, out = hq, desc = "Soft directional indoor light with editorial tonality."),
        preset("portrait.environmental", "Environmental Portrait", PresetCategory.PORTRAIT, SubjectType.PERSON, LightingProfile.BRIGHT_SUN, EnvironmentProfile.OUTDOOR, CameraMode.PORTRAIT, wide,
            CapturePolicy(maxShutterS = 1.0 / 250, maxIso = 400, focus = FocusStrategy.SubjectTracking),
            LookId.NAT, out = hq, desc = "Subject in context: wider lens, deep focus, protected highlights."),
        preset("portrait.group", "Group & Family", PresetCategory.PORTRAIT, SubjectType.GROUP, LightingProfile.OVERCAST, EnvironmentProfile.OUTDOOR, CameraMode.PORTRAIT, wide,
            CapturePolicy(maxShutterS = 1.0 / 250, maxIso = 1600, drive = DriveMode.BURST, focus = FocusStrategy.Continuous),
            LookId.NAT, out = hq, desc = "Faster shutter and burst so everyone's eyes are open in one frame."),

        // ---------------- 2. Wedding & Events ----------------
        preset("wedding.ceremony", "Ceremony", PresetCategory.WEDDING, SubjectType.EVENT, LightingProfile.MIXED, EnvironmentProfile.INDOOR, CameraMode.WEDDING, portrait,
            CapturePolicy(maxShutterS = 1.0 / 125, maxIso = 3200, evBias = -0.3f, metering = MeteringMode.CENTER_WEIGHTED),
            LookId.LUX, 0.8f, colour = n.copy(highlights = -0.25f), out = rawOut, req = setOf(Requirement.RAW),
            desc = "Protects white dresses, natural skin under mixed venue lighting."),
        preset("wedding.reception", "Reception & Party", PresetCategory.WEDDING, SubjectType.EVENT, LightingProfile.LOW_LIGHT, EnvironmentProfile.INDOOR, CameraMode.WEDDING, wide,
            CapturePolicy(maxShutterS = 1.0 / 60, maxIso = 3200, focus = FocusStrategy.Continuous),
            LookId.CIN, 0.6f, dev = Development(detail = Detail(noiseReduction = 0.3f)), out = hq, desc = "Atmospheric low-light moments without killing the mood."),
        preset("wedding.details", "Rings & Details", PresetCategory.WEDDING, SubjectType.PRODUCT, LightingProfile.INDOOR_WARM, EnvironmentProfile.INDOOR, CameraMode.MACRO, normal,
            CapturePolicy(maxIso = 800, metering = MeteringMode.SPOT),
            LookId.LUX, req = setOf(Requirement.CLOSE_FOCUS), out = hq, desc = "Close-up details with creamy highlights."),
        preset("wedding.firstdance", "First Dance", PresetCategory.WEDDING, SubjectType.EVENT, LightingProfile.LOW_LIGHT, EnvironmentProfile.INDOOR, CameraMode.WEDDING, portrait,
            CapturePolicy(maxShutterS = 1.0 / 200, maxIso = 6400, drive = DriveMode.BURST, focus = FocusStrategy.SubjectTracking),
            LookId.CIN, 0.8f, out = hq, desc = "Motion-freezing burst in dim spotlight."),
        preset("event.stage", "Stage & Concert", PresetCategory.WEDDING, SubjectType.EVENT, LightingProfile.MIXED, EnvironmentProfile.INDOOR, CameraMode.SPORTS, tele3,
            CapturePolicy(maxShutterS = 1.0 / 250, maxIso = 6400, evBias = -0.7f, metering = MeteringMode.SPOT, drive = DriveMode.BURST),
            LookId.VIB, 0.7f, colour = n.copy(highlights = -0.4f), out = social, desc = "Spot-metered performers under coloured stage light."),

        // ---------------- 3. Fashion & Beauty ----------------
        preset("fashion.editorial", "Editorial", PresetCategory.FASHION, SubjectType.PERSON, LightingProfile.STUDIO, EnvironmentProfile.STUDIO, CameraMode.FASHION, portrait,
            CapturePolicy(maxShutterS = 1.0 / 160, maxIso = 200, format = ImageFormat.RAW_PLUS_JPEG, metering = MeteringMode.CENTER_WEIGHTED),
            LookId.LUX, colour = n.copy(contrast = 0.05f), out = rawOut, req = setOf(Requirement.RAW), desc = "Magazine-style rendering, refined tones, true skin texture."),
        preset("fashion.street", "Street Style", PresetCategory.FASHION, SubjectType.PERSON, LightingProfile.BRIGHT_SUN, EnvironmentProfile.OUTDOOR, CameraMode.FASHION, normal,
            CapturePolicy(maxShutterS = 1.0 / 500, maxIso = 400, drive = DriveMode.BURST),
            LookId.VIB, 0.8f, out = social, desc = "Punchy outfits, crisp detail, caught mid-stride."),
        preset("fashion.beauty", "Beauty Close-up", PresetCategory.FASHION, SubjectType.PERSON, LightingProfile.STUDIO, EnvironmentProfile.STUDIO, CameraMode.PORTRAIT, portrait,
            CapturePolicy(maxShutterS = 1.0 / 125, maxIso = 200, metering = MeteringMode.SPOT),
            LookId.LUX, 0.9f, dev = Development(detail = Detail(texture = -0.1f, clarity = -0.1f), notes = "Gentle texture reduction only; no reshaping."),
            out = print, desc = "Even, luminous skin with retained texture."),
        preset("fashion.lookbook", "Lookbook", PresetCategory.FASHION, SubjectType.PERSON, LightingProfile.OVERCAST, EnvironmentProfile.OUTDOOR, CameraMode.FASHION, normal,
            CapturePolicy(maxShutterS = 1.0 / 250, maxIso = 400), LookId.NAT, colour = n.copy(saturation = -0.05f),
            out = hq, desc = "Accurate garment colours for catalogues."),
        preset("fashion.moody", "Moody Fashion", PresetCategory.FASHION, SubjectType.PERSON, LightingProfile.LOW_LIGHT, EnvironmentProfile.INDOOR, CameraMode.FASHION, portrait,
            CapturePolicy(maxShutterS = 1.0 / 100, maxIso = 1600, evBias = -0.5f), LookId.CIN,
            colour = n.copy(blackLift = 0.03f, contrast = 0.1f), dev = Development(effects = Effects(grain = 0.15f, vignette = -0.2f)),
            out = social, desc = "Low-key cinematic fashion with film grain."),

        // ---------------- 4. Food & Beverage ----------------
        preset("food.restaurant", "Restaurant Table", PresetCategory.FOOD, SubjectType.FOOD, LightingProfile.INDOOR_WARM, EnvironmentProfile.INDOOR, CameraMode.FOOD, normal,
            CapturePolicy(maxShutterS = 1.0 / 30, maxIso = 1600, evBias = 0.3f),
            LookId.VIB, 0.7f, colour = n.copy(temperature = 4f, hsl = mapOf(HueBand.GREEN to HslAdjust(saturation = 0.1f))),
            out = social, desc = "Appetising warmth with neutral plates."),
        preset("food.flatlay", "Flat Lay", PresetCategory.FOOD, SubjectType.FOOD, LightingProfile.OVERCAST, EnvironmentProfile.INDOOR, CameraMode.FOOD, wide,
            CapturePolicy(maxIso = 800), LookId.NAT, colour = n.copy(vibrance = 0.15f),
            out = OutputRecommendation(ExportOptions(social = SocialTarget.INSTAGRAM_SQUARE)), desc = "Overhead compositions, even light, accurate colour."),
        preset("food.drinks", "Drinks & Cocktails", PresetCategory.FOOD, SubjectType.DRINK, LightingProfile.LOW_LIGHT, EnvironmentProfile.INDOOR, CameraMode.FOOD, normal,
            CapturePolicy(maxIso = 1600, evBias = -0.3f, metering = MeteringMode.SPOT), LookId.CIN, 0.6f,
            colour = n.copy(highlights = -0.3f), out = social, desc = "Glowing glassware, controlled reflections."),
        preset("food.bakery", "Bakery & Desserts", PresetCategory.FOOD, SubjectType.FOOD, LightingProfile.GOLDEN_HOUR, EnvironmentProfile.INDOOR, CameraMode.FOOD, normal,
            CapturePolicy(maxIso = 800, evBias = 0.5f), LookId.LUX, colour = n.copy(temperature = 6f, shadows = 0.15f),
            out = social, desc = "Bright, airy, soft pastel rendering."),
        preset("food.street", "Street Food", PresetCategory.FOOD, SubjectType.FOOD, LightingProfile.MIXED, EnvironmentProfile.OUTDOOR, CameraMode.FOOD, normal,
            CapturePolicy(maxShutterS = 1.0 / 125, maxIso = 3200), LookId.VIB, colour = n.copy(contrast = 0.05f),
            out = social, desc = "Steam, texture and colour in the market."),

        // ---------------- 5. Product & Commercial ----------------
        preset("product.ecommerce", "E-commerce White", PresetCategory.PRODUCT, SubjectType.PRODUCT, LightingProfile.STUDIO, EnvironmentProfile.STUDIO, CameraMode.PRODUCT, normal,
            CapturePolicy(maxIso = 100, evBias = 0.7f, tripod = true, metering = MeteringMode.MATRIX, format = ImageFormat.RAW_PLUS_JPEG),
            LookId.NAT, colour = n.copy(whites = 0.3f, saturation = -0.03f), out = print, req = setOf(Requirement.MANUAL_SENSOR),
            desc = "Clean white background, accurate colour for listings."),
        preset("product.lifestyle", "Lifestyle Product", PresetCategory.PRODUCT, SubjectType.PRODUCT, LightingProfile.GOLDEN_HOUR, EnvironmentProfile.INDOOR, CameraMode.PRODUCT, normal,
            CapturePolicy(maxIso = 400), LookId.LUX, out = hq, desc = "Premium in-context product scenes."),
        preset("product.jewellery", "Jewellery", PresetCategory.PRODUCT, SubjectType.PRODUCT, LightingProfile.STUDIO, EnvironmentProfile.STUDIO, CameraMode.MACRO, normal,
            CapturePolicy(maxIso = 100, tripod = true, metering = MeteringMode.SPOT, focus = FocusStrategy.Manual(10f)),
            LookId.LUX, colour = n.copy(highlights = -0.2f, contrast = 0.05f), req = setOf(Requirement.CLOSE_FOCUS, Requirement.MANUAL_FOCUS),
            out = print, desc = "Sparkle without blown highlights, manual focus."),
        preset("product.tech", "Tech & Gadgets", PresetCategory.PRODUCT, SubjectType.PRODUCT, LightingProfile.STUDIO, EnvironmentProfile.STUDIO, CameraMode.PRODUCT, normal,
            CapturePolicy(maxIso = 200, evBias = -0.3f), LookId.CIN, 0.5f, colour = n.copy(contrast = 0.15f), out = hq,
            desc = "Dark, sleek commercial rendering."),
        preset("product.realestate", "Real Estate Exterior", PresetCategory.PRODUCT, SubjectType.BUILDING, LightingProfile.BRIGHT_SUN, EnvironmentProfile.OUTDOOR, CameraMode.HDR, uw,
            CapturePolicy(maxIso = 200, drive = DriveMode.HDR_STACK), LookId.NAT, colour = n.copy(shadows = 0.2f, highlights = -0.3f),
            out = hq, desc = "Even exposure from sky to shadows for listings."),

        // ---------------- 6. Travel & Landscape ----------------
        preset("landscape.grand", "Grand Landscape", PresetCategory.TRAVEL_LANDSCAPE, SubjectType.LANDSCAPE, LightingProfile.GOLDEN_HOUR, EnvironmentProfile.OUTDOOR, CameraMode.LANDSCAPE, uw,
            CapturePolicy(maxIso = 200, evBias = -0.3f, focus = FocusStrategy.Hyperfocal, format = ImageFormat.RAW_PLUS_JPEG),
            LookId.VIB, 0.8f, out = rawOut, desc = "Deep focus, protected skies, rich colour."),
        preset("landscape.mountains", "Mountains & Valleys", PresetCategory.TRAVEL_LANDSCAPE, SubjectType.LANDSCAPE, LightingProfile.BRIGHT_SUN, EnvironmentProfile.OUTDOOR, CameraMode.LANDSCAPE, tele3,
            // The bright-sun adjustment already darkens by 0.3 EV for the sky; a second 0.3 made snow grey.
            CapturePolicy(maxIso = 200, focus = FocusStrategy.Infinity), LookId.NAT,
            colour = n.copy(contrast = 0.05f, hsl = mapOf(HueBand.BLUE to HslAdjust(luminance = -0.1f))),
            dev = Development(effects = Effects(dehaze = 0.25f)), out = hq, desc = "Compressed layers with haze cut."),
        preset("landscape.sky", "Sky & Clouds", PresetCategory.TRAVEL_LANDSCAPE, SubjectType.SKY, LightingProfile.BRIGHT_SUN, EnvironmentProfile.OUTDOOR, CameraMode.LANDSCAPE, wide,
            CapturePolicy(maxIso = 200, evBias = -0.3f, focus = FocusStrategy.Infinity), LookId.NAT,
            colour = n.copy(highlights = -0.2f, hsl = mapOf(HueBand.BLUE to HslAdjust(luminance = -0.08f))), out = hq, desc = "Cloud detail and a deeper blue, focused far away."),
        preset("travel.city", "City Travel", PresetCategory.TRAVEL_LANDSCAPE, SubjectType.CITYSCAPE, LightingProfile.OVERCAST, EnvironmentProfile.OUTDOOR, CameraMode.AUTO_SCENE, wide,
            CapturePolicy(maxShutterS = 1.0 / 125, maxIso = 800), LookId.VIB, 0.7f, out = social, desc = "Lively travel snaps that work anywhere."),
        preset("travel.beach", "Beach & Coast", PresetCategory.TRAVEL_LANDSCAPE, SubjectType.WATER, LightingProfile.BRIGHT_SUN, EnvironmentProfile.OUTDOOR, CameraMode.LANDSCAPE, wide,
            CapturePolicy(maxIso = 100, evBias = -0.3f), LookId.VIB, colour = n.copy(hsl = mapOf(HueBand.AQUA to HslAdjust(saturation = 0.15f))),
            out = social, desc = "Turquoise water and bright sand without clipping."),
        preset("landscape.seascape", "Silky Seascape", PresetCategory.TRAVEL_LANDSCAPE, SubjectType.WATER, LightingProfile.BLUE_HOUR, EnvironmentProfile.OUTDOOR, CameraMode.LONG_EXPOSURE, wide,
            CapturePolicy(minShutterS = 4.0, maxIso = 100, tripod = true, drive = DriveMode.LONG_EXPOSURE_STACK, focus = FocusStrategy.Infinity),
            LookId.CIN, 0.6f, req = setOf(Requirement.MANUAL_SENSOR), out = hq, desc = "Long exposure water (native or frame-averaged)."),

        // ---------------- 7. Wildlife & Nature ----------------
        preset("wildlife.mammals", "Wildlife", PresetCategory.WILDLIFE, SubjectType.ANIMAL, LightingProfile.OVERCAST, EnvironmentProfile.OUTDOOR, CameraMode.WILDLIFE, tele,
            CapturePolicy(maxShutterS = 1.0 / 800, maxIso = 3200, drive = DriveMode.BURST, focus = FocusStrategy.SubjectTracking),
            LookId.NAT, out = hq, req = setOf(Requirement.TELEPHOTO), desc = "Fast shutter, maximum optical reach."),
        preset("wildlife.birds.flight", "Birds in Flight", PresetCategory.WILDLIFE, SubjectType.BIRD, LightingProfile.BRIGHT_SUN, EnvironmentProfile.OUTDOOR, CameraMode.BIRDS, tele,
            CapturePolicy(maxShutterS = 1.0 / 2000, maxIso = 3200, drive = DriveMode.BURST, focus = FocusStrategy.SubjectTracking, metering = MeteringMode.CENTER_WEIGHTED),
            LookId.NAT, req = setOf(Requirement.TELEPHOTO), out = hq, desc = "1/2000 s and burst to freeze wings."),
        preset("wildlife.birds.perched", "Perched Birds", PresetCategory.WILDLIFE, SubjectType.BIRD, LightingProfile.OVERCAST, EnvironmentProfile.OUTDOOR, CameraMode.BIRDS, tele,
            CapturePolicy(maxShutterS = 1.0 / 500, maxIso = 1600, metering = MeteringMode.SPOT),
            LookId.VIB, 0.6f, out = hq, desc = "Feather detail, spot-metered."),
        preset("wildlife.pets", "Pets", PresetCategory.WILDLIFE, SubjectType.PET, LightingProfile.INDOOR_WARM, EnvironmentProfile.INDOOR, CameraMode.PORTRAIT, normal,
            CapturePolicy(maxShutterS = 1.0 / 500, maxIso = 3200, drive = DriveMode.BURST, focus = FocusStrategy.SubjectTracking),
            LookId.NAT, out = social, desc = "Fast enough for wagging tails, eye-level framing."),
        preset("nature.flowers", "Flowers & Gardens", PresetCategory.WILDLIFE, SubjectType.PLANT, LightingProfile.OVERCAST, EnvironmentProfile.OUTDOOR, CameraMode.MACRO, normal,
            CapturePolicy(maxShutterS = 1.0 / 250, maxIso = 400), LookId.VIB, 0.7f,
            out = social, desc = "Saturated petals with controlled reds."),

        // ---------------- 8. Sports & Action ----------------
        preset("sports.field", "Field Sports", PresetCategory.SPORTS, SubjectType.SPORT, LightingProfile.BRIGHT_SUN, EnvironmentProfile.OUTDOOR, CameraMode.SPORTS, tele3,
            CapturePolicy(maxShutterS = 1.0 / 2000, maxIso = 3200, drive = DriveMode.BURST, focus = FocusStrategy.SubjectTracking),
            LookId.VIB, 0.7f, out = social, desc = "Freeze the peak moment."),
        preset("sports.indoor", "Indoor Court", PresetCategory.SPORTS, SubjectType.SPORT, LightingProfile.INDOOR_COOL, EnvironmentProfile.INDOOR, CameraMode.SPORTS, normal,
            CapturePolicy(maxShutterS = 1.0 / 800, maxIso = 6400, drive = DriveMode.BURST, focus = FocusStrategy.SubjectTracking),
            LookId.NAT, dev = Development(detail = Detail(noiseReduction = 0.35f)), out = hq, desc = "High ISO accepted for sharp action."),
        preset("sports.panning", "Motion Panning", PresetCategory.SPORTS, SubjectType.VEHICLE, LightingProfile.OVERCAST, EnvironmentProfile.OUTDOOR, CameraMode.SPORTS, normal,
            CapturePolicy(minShutterS = 1.0 / 30, maxShutterS = 1.0 / 15, maxIso = 100, drive = DriveMode.BURST, focus = FocusStrategy.SubjectTracking),
            LookId.CIN, 0.6f, req = setOf(Requirement.MANUAL_SENSOR), out = hq, desc = "Slow shutter: pan with the subject for blurred backgrounds."),
        preset("sports.kids", "Kids at Play", PresetCategory.SPORTS, SubjectType.PERSON, LightingProfile.BRIGHT_SUN, EnvironmentProfile.OUTDOOR, CameraMode.SPORTS, normal,
            CapturePolicy(maxShutterS = 1.0 / 1000, maxIso = 1600, drive = DriveMode.BURST, focus = FocusStrategy.SubjectTracking),
            LookId.NAT, out = social, desc = "Fast shutter, burst, natural colour."),
        preset("sports.water", "Water Sports", PresetCategory.SPORTS, SubjectType.WATER, LightingProfile.BRIGHT_SUN, EnvironmentProfile.OUTDOOR, CameraMode.SPORTS, tele,
            CapturePolicy(maxShutterS = 1.0 / 2000, maxIso = 800, evBias = -0.3f, drive = DriveMode.BURST),
            LookId.VIB, out = social, desc = "Frozen spray, protected specular highlights."),

        // ---------------- 9. Street & Documentary ----------------
        preset("street.classic", "Classic Street", PresetCategory.STREET, SubjectType.STREET, LightingProfile.OVERCAST, EnvironmentProfile.OUTDOOR, CameraMode.STREET, normal,
            CapturePolicy(maxShutterS = 1.0 / 250, maxIso = 3200, focus = FocusStrategy.Hyperfocal), LookId.CIN, 0.7f,
            dev = Development(effects = Effects(grain = 0.2f)), out = hq, desc = "Zone-focused, fast reactions, filmic tone."),
        preset("street.mono", "Monochrome Street", PresetCategory.STREET, SubjectType.STREET, LightingProfile.BRIGHT_SUN, EnvironmentProfile.OUTDOOR, CameraMode.STREET, normal,
            CapturePolicy(maxShutterS = 1.0 / 500, maxIso = 1600, focus = FocusStrategy.Hyperfocal), LookId.NAT,
            colour = n.copy(saturation = -1f, contrast = 0.3f), dev = Development(effects = Effects(grain = 0.25f)),
            out = hq, desc = "High-contrast black and white."),
        preset("street.night", "Neon Night Street", PresetCategory.STREET, SubjectType.CITYSCAPE, LightingProfile.NIGHT, EnvironmentProfile.OUTDOOR, CameraMode.STREET, wide,
            CapturePolicy(maxShutterS = 1.0 / 30, maxIso = 3200), LookId.CIN, // the night adjustment takes 0.7 EV off; a second 0.7 made it 1.4 dark
            colour = n.copy(hsl = mapOf(HueBand.MAGENTA to HslAdjust(saturation = 0.15f), HueBand.AQUA to HslAdjust(saturation = 0.15f))),
            out = social, desc = "Neon colours, deep blacks, no blown signs."),
        preset("doc.reportage", "Reportage", PresetCategory.STREET, SubjectType.PERSON, LightingProfile.MIXED, EnvironmentProfile.UNKNOWN, CameraMode.STREET, wide,
            CapturePolicy(maxShutterS = 1.0 / 250, maxIso = 6400), LookId.NAT, out = hq, desc = "Faithful documentary rendering."),
        preset("street.candid", "Candid Moments", PresetCategory.STREET, SubjectType.PERSON, LightingProfile.OVERCAST, EnvironmentProfile.OUTDOOR, CameraMode.STREET, portrait,
            CapturePolicy(maxShutterS = 1.0 / 320, maxIso = 1600, drive = DriveMode.BURST), LookId.LUX, 0.7f,
            out = social, desc = "Discreet telephoto candids."),

        // ---------------- 10. Architecture & Interiors ----------------
        preset("arch.exterior", "Architecture", PresetCategory.ARCHITECTURE, SubjectType.BUILDING, LightingProfile.BRIGHT_SUN, EnvironmentProfile.OUTDOOR, CameraMode.ARCHITECTURE, wide,
            CapturePolicy(maxIso = 200, evBias = -0.3f, focus = FocusStrategy.Hyperfocal), LookId.NAT,
            colour = n.copy(contrast = 0.05f), dev = Development(notes = "Use Perspective > Vertical to correct converging lines."),
            out = hq, desc = "Straight verticals, crisp lines."),
        preset("arch.interior", "Interior", PresetCategory.ARCHITECTURE, SubjectType.INTERIOR, LightingProfile.MIXED, EnvironmentProfile.INDOOR, CameraMode.HDR, uw,
            CapturePolicy(maxIso = 800, drive = DriveMode.HDR_STACK, tripod = false), LookId.NAT,
            colour = n.copy(shadows = 0.25f, highlights = -0.35f), out = hq, desc = "Windows and room balanced by HDR fusion."),
        preset("arch.minimal", "Minimal Architecture", PresetCategory.ARCHITECTURE, SubjectType.BUILDING, LightingProfile.BRIGHT_SUN, EnvironmentProfile.OUTDOOR, CameraMode.ARCHITECTURE, tele3,
            CapturePolicy(maxIso = 100), LookId.LUX, colour = n.copy(contrast = 0.1f, saturation = -0.2f),
            out = social, desc = "Graphic shapes, clean skies."),
        preset("arch.cityscape", "Skyline", PresetCategory.ARCHITECTURE, SubjectType.CITYSCAPE, LightingProfile.BLUE_HOUR, EnvironmentProfile.OUTDOOR, CameraMode.NIGHT, wide,
            CapturePolicy(maxIso = 800, drive = DriveMode.NIGHT_STACK, focus = FocusStrategy.Infinity), LookId.CIN, 0.6f,
            out = hq, desc = "Blue-hour skyline with stacked noise reduction."),
        preset("arch.heritage", "Heritage & Temples", PresetCategory.ARCHITECTURE, SubjectType.BUILDING, LightingProfile.GOLDEN_HOUR, EnvironmentProfile.OUTDOOR, CameraMode.ARCHITECTURE, wide,
            CapturePolicy(maxIso = 400, evBias = -0.3f), LookId.LUX, colour = n.copy(temperature = 5f), out = hq,
            desc = "Warm stone, rich detail, calm palette."),

        // ---------------- 11. Night & Astrophotography ----------------
        preset("night.handheld", "Handheld Night", PresetCategory.NIGHT_ASTRO, SubjectType.CITYSCAPE, LightingProfile.NIGHT, EnvironmentProfile.OUTDOOR, CameraMode.NIGHT, wide,
            CapturePolicy(maxIso = 3200, drive = DriveMode.NIGHT_STACK), LookId.NAT, // the night adjustment alone takes 0.7 EV off
            dev = Development(detail = Detail(noiseReduction = 0.2f)), out = hq, desc = "Aligned 8-frame stack, no tripod needed."),
        preset("night.tripod", "Tripod Night", PresetCategory.NIGHT_ASTRO, SubjectType.CITYSCAPE, LightingProfile.NIGHT, EnvironmentProfile.OUTDOOR, CameraMode.NIGHT, wide,
            CapturePolicy(maxIso = 200, tripod = true, evBias = -0.3f, drive = DriveMode.NIGHT_STACK, format = ImageFormat.RAW_PLUS_JPEG),
            LookId.CIN, 0.5f, req = setOf(Requirement.MANUAL_SENSOR), out = rawOut, desc = "Low ISO long exposures on a support."),
        preset("astro.milkyway", "Milky Way", PresetCategory.NIGHT_ASTRO, SubjectType.NIGHT_SKY, LightingProfile.NIGHT, EnvironmentProfile.OUTDOOR, CameraMode.ASTRO, wide,
            CapturePolicy(maxIso = 3200, tripod = true, drive = DriveMode.LONG_EXPOSURE_STACK, focus = FocusStrategy.Infinity, whiteBalanceK = 4000, format = ImageFormat.RAW_PLUS_JPEG),
            LookId.NAT, colour = n.copy(contrast = 0.15f, blacks = -0.1f), req = setOf(Requirement.MANUAL_SENSOR, Requirement.MANUAL_FOCUS),
            out = rawOut, desc = "Stacked star exposures within the trailing limit (NPF rule)."),
        preset("astro.startrails", "Star Trails", PresetCategory.NIGHT_ASTRO, SubjectType.NIGHT_SKY, LightingProfile.NIGHT, EnvironmentProfile.OUTDOOR, CameraMode.INTERVAL, uw,
            CapturePolicy(maxIso = 800, tripod = true, drive = DriveMode.INTERVAL, focus = FocusStrategy.Infinity),
            LookId.CIN, 0.5f, req = setOf(Requirement.MANUAL_SENSOR), out = hq, desc = "Interval frames merged with Lighten blending."),
        preset("night.fireworks", "Fireworks", PresetCategory.NIGHT_ASTRO, SubjectType.FIREWORKS, LightingProfile.NIGHT, EnvironmentProfile.OUTDOOR, CameraMode.LONG_EXPOSURE, wide,
            CapturePolicy(minShutterS = 5.0, maxIso = 100, tripod = true, focus = FocusStrategy.Infinity, drive = DriveMode.LONG_EXPOSURE_STACK),
            LookId.VIB, 0.6f, out = social, desc = "Light trails with dark skies."),

        // ---------------- 12. Macro & Creative ----------------
        preset("macro.insects", "Insects & Tiny Worlds", PresetCategory.MACRO_CREATIVE, SubjectType.ANIMAL, LightingProfile.OVERCAST, EnvironmentProfile.OUTDOOR, CameraMode.MACRO, normal,
            CapturePolicy(maxShutterS = 1.0 / 250, maxIso = 800, drive = DriveMode.BURST),
            LookId.VIB, 0.7f, req = setOf(Requirement.CLOSE_FOCUS), out = hq, desc = "Close focus with peaking; burst to beat focus wobble."),
        preset("macro.textures", "Textures & Details", PresetCategory.MACRO_CREATIVE, SubjectType.GENERAL, LightingProfile.OVERCAST, EnvironmentProfile.OUTDOOR, CameraMode.MACRO, normal,
            CapturePolicy(maxIso = 400), LookId.NAT, colour = n.copy(contrast = 0.05f),
            dev = Development(detail = Detail(texture = 0.3f)), out = hq, desc = "Micro-contrast and surface detail."),
        preset("creative.lowkey", "Low Key", PresetCategory.MACRO_CREATIVE, SubjectType.GENERAL, LightingProfile.STUDIO, EnvironmentProfile.INDOOR, CameraMode.PRO_MANUAL, normal,
            CapturePolicy(maxIso = 200, evBias = -1.3f, metering = MeteringMode.SPOT), LookId.CIN,
            colour = n.copy(blacks = -0.3f, contrast = 0.2f), req = setOf(Requirement.MANUAL_SENSOR), out = hq, desc = "Dramatic dark backgrounds."),
        preset("creative.highkey", "High Key", PresetCategory.MACRO_CREATIVE, SubjectType.GENERAL, LightingProfile.STUDIO, EnvironmentProfile.INDOOR, CameraMode.AUTO_SCENE, normal,
            CapturePolicy(maxIso = 400, evBias = 1.3f), LookId.LUX, colour = n.copy(whites = 0.3f, contrast = -0.15f),
            out = social, desc = "Bright, airy, minimal shadows."),
        preset("creative.social", "Social Pop", PresetCategory.MACRO_CREATIVE, SubjectType.GENERAL, LightingProfile.OVERCAST, EnvironmentProfile.UNKNOWN, CameraMode.SOCIAL, wide,
            CapturePolicy(maxShutterS = 1.0 / 125, maxIso = 1600), LookId.VIB, colour = n.copy(contrast = 0.05f),
            out = OutputRecommendation(ExportOptions(social = SocialTarget.INSTAGRAM_STORY)), desc = "Platform-ready punchy colour, 9:16 export."),
    )

    fun byId(id: String): Preset? = all.firstOrNull { it.id == id }
    fun byCategory(cat: PresetCategory): List<Preset> = all.filter { it.category == cat }
}
