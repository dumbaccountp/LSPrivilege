package org.lsposed.lsprivilege.data.profile

import org.lsposed.lsprivilege.data.asValueMap
import org.lsposed.lsprivilege.data.valueMapOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileMergerTest {
    @Test
    fun `sparse route group is filled field-wise from the preset`() {
        val profile = valueMapOf(
            "execution" to valueMapOf(
                "routes" to valueMapOf(
                    "select_stack" to valueMapOf("enter_delay_us" to 1L),
                ),
            ),
        )
        val preset = valueMapOf("enter_delay_us" to 50000L, "timeout_us" to 200000L)
        ProfileMerger.fillRouteExecutionDefaults(profile, mapOf("select_stack" to preset))

        val group = profile["execution"].asValueMap()!!["routes"].asValueMap()!!
            .get("select_stack").asValueMap()!!
        assertEquals(1L, group["enter_delay_us"])   // explicit value preserved
        assertEquals(200000L, group["timeout_us"])  // missing field filled from preset
    }

    @Test
    fun `kernel 4 is accepted alongside 5 and 6`() {
        for (major in listOf(4L, 5L, 6L)) {
            val builtin = valueMapOf(
                "release" to "r",
                "kernel_major" to major,
                "execution" to valueMapOf(),
            )
            ProfileMerger.resolveMerged(
                deviceRelease = "r",
                builtin = builtin,
                imported = null,
                overrides = null,
                tuningExecution = null,
                pair = CpuPairView(0, 1),
                routePresets = emptyMap(),
            )
        }
    }

    @Test
    fun `kernel 3 and 7 are rejected by the structural validator`() {
        for (major in listOf(3L, 7L)) {
            val builtin = valueMapOf(
                "release" to "r",
                "kernel_major" to major,
                "execution" to valueMapOf(),
            )
            /* The resolver must not hard-fail (the advanced editor stays usable);
             * the fail-closed structural rejection lives in validateMerged, which
             * the exporter turns into a hard error and the app into invalidPaths. */
            val resolved = ProfileMerger.resolveMerged(
                deviceRelease = "r",
                builtin = builtin,
                imported = null,
                overrides = null,
                tuningExecution = null,
                pair = CpuPairView(0, 1),
                routePresets = emptyMap(),
            )
            assertTrue(
                "kernel_major $major was not rejected",
                ProfileResolver.validateMerged(resolved, route = null, fallbackTo = null)
                    .any { it.fieldPath == "kernel_major" },
            )
        }
    }

    @Test
    fun `shared tuning is deep-copied so one profile cannot leak into the next`() {
        /* One tuning instance is shared by every resolve in the run (the Gradle
         * exporter hands the same map to all profiles). A builtin that overrides
         * execution must not mutate it; otherwise every subsequently exported
         * release silently inherits the override. */
        val sharedTuning = valueMapOf(
            "stages" to valueMapOf("w1_attempts" to 15L),
            "recommended_cpus" to valueMapOf("main" to 0L, "consumer" to 1L),
        )
        val routes = mapOf(
            "tcp_zerocopy" to valueMapOf("attempts" to 2000L, "arm_sequence" to 16L),
        )
        val first = ProfileMerger.resolveMerged(
            deviceRelease = "first",
            builtin = valueMapOf(
                "release" to "first",
                "kernel_major" to 6L,
                "execution" to valueMapOf(
                    "stages" to valueMapOf("w1_attempts" to 25L),
                    "recommended_cpus" to valueMapOf("main" to 4L, "consumer" to 5L),
                ),
            ),
            imported = null,
            overrides = null,
            tuningExecution = sharedTuning,
            pair = CpuPairView(0, 1),
            routePresets = routes,
        )
        assertEquals(
            25L,
            first["execution"].asValueMap()!!["stages"].asValueMap()!!["w1_attempts"],
        )
        val second = ProfileMerger.resolveMerged(
            deviceRelease = "second",
            builtin = valueMapOf(
                "release" to "second",
                "kernel_major" to 6L,
                "execution" to valueMapOf(),
            ),
            imported = null,
            overrides = null,
            tuningExecution = sharedTuning,
            pair = CpuPairView(0, 1),
            routePresets = routes,
        )
        val secondStages = second["execution"].asValueMap()!!["stages"].asValueMap()!!
        val secondCpus = second["execution"].asValueMap()!!["recommended_cpus"].asValueMap()!!
        assertEquals("shared tuning leaked into the next profile", 15L, secondStages["w1_attempts"])
        assertEquals("shared tuning leaked into the next profile", 0L, secondCpus["main"])
        assertEquals("shared tuning leaked into the next profile", 1L, secondCpus["consumer"])
        /* The caller's shared map must be untouched by the merge. */
        assertEquals(15L, sharedTuning["stages"].asValueMap()!!["w1_attempts"])
        /* Shared route presets must not alias into (or be mutated by) the fill. */
        assertEquals(
            2000L,
            routes["tcp_zerocopy"].asValueMap()!!["attempts"],
        )
        val secondRoute = second["execution"].asValueMap()!!["routes"].asValueMap()!!
            .getValue("tcp_zerocopy").asValueMap()!!
        assertEquals(16L, secondRoute["arm_sequence"])
    }

    @Test
    fun `cpu pair outranks an imported selected_cpus`() {
        val imported = valueMapOf(
            "execution" to valueMapOf(
                "selected_cpus" to valueMapOf("main" to 7L, "consumer" to 8L),
            ),
        )
        val builtin = valueMapOf(
            "release" to "r",
            "kernel_major" to 6L,
            "execution" to valueMapOf(),
        )
        val resolved = ProfileMerger.resolveMerged(
            deviceRelease = "r",
            builtin = builtin,
            imported = imported,
            overrides = null,
            tuningExecution = null,
            pair = CpuPairView(3, 4),
            routePresets = emptyMap(),
        )
        val selected = resolved["execution"].asValueMap()!!["selected_cpus"].asValueMap()!!
        assertEquals(3L, selected["main"])
        assertEquals(4L, selected["consumer"])
    }
}
