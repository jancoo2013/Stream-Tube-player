// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HomeSaturationFeedTest {
    @Test fun qualifiedChannelHistoryReachesBothHomeRankersAndRespectsPolicyAndExclusions() {
        val context = RuntimeEnvironment.getApplication()
        val now = 300 * DAY_MS
        val hot = "UC" + "a".repeat(22)
        val other = "UC" + "b".repeat(22)
        fun hit(id: Int, channel: String, title: String) = LabProvider.Hit(
            id.toString().padStart(11, '0'), title, "Studio", null, 300, -1, null, channel, now)
        val compared = hit(1, hot, "Quantum resonance photon interference")
        val unrelated = hit(2, other, "Sourdough rye starter fermentation")
        val tracker = HomeImpressions()
        for (engine2 in listOf(false, true)) {
            val name = "home-saturation-$engine2.db"
            context.deleteDatabase(name)
            LibraryDb(context, name, requireCurrentEngine = engine2).use { db ->
                db.writeCache("public:overview", listOf(compared, unrelated), now)
                val policy = db.policy()
                assertEquals(engine2, policy.engine2Active())
                tracker.setScope(policy)
                val cards = (3..12).map {
                    VisibleHomeCard(hit(it, hot, "Optical telescope mirror alignment").id(), hot,
                        "Optical telescope mirror alignment")
                }
                repeat(9) { tracker.sample(0, it * 100L, cards) }
                val qualified = checkNotNull(tracker.saturationInput(policy, 800))
                fun rows(input: HomeSaturationInput? = qualified) =
                    db.recommendations(now = now, saturationInput = input).rows.associateBy { it.hit.id() }
                assertFalse(rows(null).getValue(compared.id()).score.parts().containsKey("saturation"))
                assertTrue(rows().getValue(compared.id()).score.parts().getValue("saturation") < 0.0)
                assertFalse(rows().getValue(unrelated.id()).score.parts().containsKey("saturation"))

                db.recSetting("learning", "false")
                assertFalse(rows().getValue(compared.id()).score.parts().containsKey("saturation"))
                db.recSetting("learning", "true")
                assertNull(tracker.saturationInput(db.policy(), 800))
                db.exclude("channel", hot, "Blocked")
                assertFalse(rows().containsKey(compared.id()))
                db.exclude("video", unrelated.id(), "Hidden")
                assertTrue(rows().isEmpty())
            }
        }
    }
}
