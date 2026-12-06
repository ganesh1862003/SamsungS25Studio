package com.s25studio.camera

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.s25studio.camera.camera.CapabilityProbe
import com.s25studio.camera.data.AppDatabase
import com.s25studio.camera.data.PhotoEntity
import com.s25studio.camera.data.RoomPresetStore
import com.s25studio.core.model.CompatibilityReport
import com.s25studio.core.model.ModeCompatibility
import com.s25studio.engine.imaging.EditRecipe
import com.s25studio.engine.preset.PresetLibrary
import com.s25studio.engine.preset.PresetManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Runs on the CI emulator (emulated cameras). Not a substitute for testing on a Galaxy S25. */
@RunWith(AndroidJUnit4::class)
class DeviceIntegrationTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun capabilityProbeReadsRealCharacteristics() {
        val d = CapabilityProbe(ctx).probe()
        assertTrue("no cameras reported", d.lenses.isNotEmpty())
        d.lenses.forEach { assertTrue("camera ${it.cameraId} has no JPEG sizes", it.jpegSizes.isNotEmpty()) }
        val report = CompatibilityReport.render(d, ModeCompatibility(d, false), false)
        assertTrue(report.contains("Camera ${d.lenses.first().cameraId}"))
    }

    @Test fun roomPresetStoreRoundTrip() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java).build()
        val pm = PresetManager(RoomPresetStore(db.presets()))
        val base = PresetLibrary.all.first()
        val dup = pm.duplicate(base.id, "My copy")
        pm.setFavourite(dup.id, true)
        val again = pm.get(dup.id)!!
        assertEquals("My copy", again.name)
        assertTrue(again.favourite)
        pm.restoreDefaults()
        assertEquals(PresetLibrary.all.size, pm.all().size)
        db.close()
    }

    @Test fun photoRecipePersists() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java).build()
        val recipe = EditRecipe(lookIntensity = 0.6f)
        val id = db.photos().insert(PhotoEntity(displayUri = "content://x", originalPath = null, createdAt = 1, width = 4, height = 3,
            mode = "AUTO_SCENE", look = "NAT", recipeJson = recipe.toJson()))
        val p = db.photos().get(id)!!
        assertEquals(recipe, EditRecipe.fromJson(p.recipeJson))
        assertEquals(1, db.photos().observeAll().first().size)
        db.close()
    }
}
