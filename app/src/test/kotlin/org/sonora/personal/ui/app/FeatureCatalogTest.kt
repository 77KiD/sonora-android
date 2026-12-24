package org.sonora.personal.ui.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** Every page, overlay and slot has exactly one package that draws it, so the window never meets an empty place. */
class FeatureCatalogTest {
    @Test fun nineteenFeaturesEachOnce() {
        assertEquals(19, FeatureCatalog.all.size)
        assertEquals(19, FeatureCatalog.all.toSet().size)
    }

    @Test fun everyPageHasOneFeature() {
        for (d in EveryPlace.destinations) {
            assertEquals(d.toString(), 1, FeatureCatalog.all.count { d::class in it.pages })
        }
    }

    @Test fun everyOverlayButTheDrawersHasOneFeature() {
        for (o in EveryPlace.featureOverlays) {
            assertEquals(o.toString(), 1, FeatureCatalog.all.count { o::class in it.overlays })
        }
        for (o in EveryPlace.shellOverlays) assertNull(o.toString(), FeatureCatalog.overlay(o))
    }

    @Test fun everySlotHasOneFeature() {
        for (s in EveryPlace.slots) {
            assertNotNull(s.name, FeatureCatalog.slot(s))
            assertEquals(s.name, 1, FeatureCatalog.all.count { s in it.slots })
        }
    }
}
