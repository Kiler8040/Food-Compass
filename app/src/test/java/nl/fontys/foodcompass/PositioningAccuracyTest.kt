package nl.fontys.foodcompass

import nl.fontys.foodcompass.data.model.Beacon
import nl.fontys.foodcompass.data.model.Connection
import nl.fontys.foodcompass.data.model.MapPoint
import nl.fontys.foodcompass.data.model.PointType
import nl.fontys.foodcompass.data.model.Store
import nl.fontys.foodcompass.data.model.Zone
import nl.fontys.foodcompass.data.source.BackRowLayout
import nl.fontys.foodcompass.domain.navigation.AisleWalkways
import nl.fontys.foodcompass.domain.navigation.RouteOptimizer
import nl.fontys.foodcompass.domain.navigation.StoreGraph
import nl.fontys.foodcompass.domain.validation.StoreDataValidator
import nl.fontys.foodcompass.ui.components.demoBackdropFor
import nl.fontys.foodcompass.domain.navigation.PositionSnapper
import nl.fontys.foodcompass.domain.navigation.RoutePolyline
import nl.fontys.foodcompass.domain.navigation.ZoneMap
import nl.fontys.foodcompass.positioning.BeaconReading
import nl.fontys.foodcompass.positioning.RssiRecorder
import nl.fontys.foodcompass.positioning.ZoneEstimator
import nl.fontys.foodcompass.ui.navigation.live.LiveNavController
import nl.fontys.foodcompass.ui.navigation.live.StoreScene
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

/** Zones for server points, rows between two beacons, late beacon passes and the CSV recorder. */
class PositioningAccuracyTest {

    private val uuid = "F00DC0DE-5A11-4E7B-9C3A-6F6F64436F6D"

    /** Like GET /api/stores/1/data: only the beacon points carry a zone (via zones.start_point_id). */
    private val serverStore: Store = run {
        val points = mutableListOf(
            MapPoint(24, PointType.ENTRANCE, "Entrance", 4.5f, 11.7f, null),
            MapPoint(25, PointType.CHECKOUT, "Exit", 4.5f, 0.3f, null),
        )
        listOf(10.8f, 8.8f, 6.8f, 4.8f, 2.8f).forEachIndexed { i, y ->
            points += MapPoint(3 + i, PointType.BEACON, "Zone B${i + 1}", 4.5f, y, "${11 + i}")
        }
        listOf(
            9.8f to listOf(8 to 6.3f, 9 to 4.8f, 10 to 3.3f, 11 to 1.8f),
            7.8f to listOf(12 to 1.8f, 13 to 3.3f, 14 to 4.8f, 15 to 6.3f),
            5.8f to listOf(16 to 6.3f, 17 to 4.8f, 18 to 3.3f, 19 to 1.8f),
            3.8f to listOf(20 to 1.8f, 21 to 3.3f, 22 to 4.8f, 23 to 6.3f),
        ).forEach { (y, shelves) ->
            shelves.forEach { (id, x) -> points += MapPoint(id, PointType.SHELF, "Pickup point $id", x, y, null) }
        }
        val byId = points.associateBy { it.id }
        val pairs = listOf(
            24 to 3, 3 to 4, 4 to 5, 5 to 6, 6 to 7, 7 to 25,
            3 to 9, 8 to 9, 9 to 10, 10 to 11,
            4 to 14, 12 to 13, 13 to 14, 14 to 15,
            5 to 17, 16 to 17, 17 to 18, 18 to 19,
            6 to 22, 20 to 21, 21 to 22, 22 to 23,
        )
        Store(
            id = 1, name = "Demo Store", address = "", imagePath = null, width = 9f, height = 12f,
            entrancePointId = 24, checkoutPointId = 25, beaconMajor = 1,
            zones = emptyList(), shelfUnits = emptyList(), points = points,
            connections = pairs.mapIndexed { i, (a, b) ->
                Connection(i + 1, a, b, hypot(byId.getValue(a).x - byId.getValue(b).x, byId.getValue(a).y - byId.getValue(b).y))
            },
            products = emptyList(), batches = emptyList(),
            beacons = (0 until 5).map { i -> Beacon(16 + i, uuid, 1, i + 1, "${11 + i}", 3 + i) },
        )
    }

    // --- Zones for every point ------------------------------------------------------------------

    @Test
    fun `every server point gets the zone of the beacon its row is linked to`() {
        val zoned = ZoneMap.assignZones(serverStore)
        assertTrue(zoned.points.all { it.zoneId != null })
        val zone = zoned.pointsById.mapValues { it.value.zoneId }
        assertEquals("11", zone[9]); assertEquals("11", zone[11]) // row 9.8 hangs off beacon B1
        assertEquals("12", zone[12]); assertEquals("12", zone[15]) // row 7.8 hangs off beacon B2
        assertEquals("14", zone[20])
        assertEquals("11", zone[24]) // entrance
        assertEquals("15", zone[25]) // exit
    }

    @Test
    fun `side walkways added later also get a zone`() {
        val completed = ZoneMap.assignZones(AisleWalkways.complete(ZoneMap.assignZones(serverStore)))
        assertTrue(completed.points.all { it.zoneId != null })
    }

    @Test
    fun `a pickup row halfway between two beacons fits both zones, a beacon only its own`() {
        val map = ZoneMap(serverStore)
        assertEquals(setOf("11", "12"), map.zonesAt(4.8f, 9.8f))
        assertEquals(setOf("11", "12"), map.zonesAt(1.8f, 9.8f))
        assertEquals(setOf("11"), map.zonesAt(4.5f, 10.8f))
        assertEquals(setOf("11"), map.zonesAt(3.0f, 10.8f))
        assertTrue(map.fits(4.8f, 9.8f, "12"))
        assertFalse(map.fits(4.8f, 9.8f, "13"))
    }

    @Test
    fun `the neighbouring zone does not pull the dot out of the row it is in`() {
        val store = ZoneMap.assignZones(serverStore)
        // Customer stands in row 9.8 (zone 11 by link), the phone reports zone 12: route stays.
        val snap = PositionSnapper.snap(store, beaconPointId = 4, routePath = listOf(9, 10, 11), zoneMap = ZoneMap(store))
        assertTrue(snap.snappedToRoute)
        val withoutMap = PositionSnapper.snap(store, beaconPointId = 4, routePath = listOf(9, 10, 11))
        assertFalse(withoutMap.snappedToRoute)
    }

    // --- Between two zones ----------------------------------------------------------------------

    private var now = 0L
    private val twoBeacons = listOf(Beacon(1, uuid, 1, 1, "Z1", 1), Beacon(2, uuid, 1, 2, "Z2", 2))

    private fun ZoneEstimator.window(rssi1: Int, rssi2: Int) = run {
        repeat(3) {
            now += 300
            add(BeaconReading(uuid, 1, 1, rssi1, now))
            add(BeaconReading(uuid, 1, 2, rssi2, now))
        }
        evaluate(now)
    }

    @Test
    fun `two zones that stay equally strong report the customer between them`() {
        val estimator = ZoneEstimator(twoBeacons)
        assertNull(estimator.window(-70, -71).between) // one window is not enough
        assertEquals(setOf("Z1", "Z2"), estimator.window(-71, -70).between)
        assertNull(estimator.window(-60, -80).between) // clear winner again
    }

    // --- Live view corrections ------------------------------------------------------------------

    private fun p(id: Int, x: Float, y: Float) = MapPoint(id, PointType.JUNCTION, "P$id", x, y, null)

    @Test
    fun `a confirmed zone moves the dot to the near edge of that zone, not to its beacon`() {
        val store = ZoneMap.assignZones(serverStore)
        val map = ZoneMap(store)
        val controller = LiveNavController(StoreScene(store))
        // Down the centre walkway from beacon B1 (y 10.8) to beacon B4 (y 4.8).
        controller.setLeg("a", RoutePolyline(listOf(p(1, 4.5f, 10.8f), p(2, 4.5f, 4.8f))))
        assertTrue(controller.onAreaConfirmed { x, y -> map.fits(x, y, "13") })
        // Zone 13's beacon is at y 6.8 (4 m along); its near edge is about 1 m before it.
        assertTrue("progress ${controller.progress}", controller.progress in 2.6f..3.6f)
        // Already inside: no move.
        assertFalse(controller.onAreaConfirmed { x, y -> map.fits(x, y, "13") })
    }

    @Test
    fun `a late beacon pass keeps the steps taken after it`() {
        val controller = LiveNavController(StoreScene(serverStore))
        controller.setLeg("a", RoutePolyline(listOf(p(1, 0f, 0f), p(2, 10f, 0f))))
        (1..8).forEach { controller.onStep(nowMillis = it * 600L) }
        // The beacon at 4 m was passed at 3.0 s; the steps at 3.6, 4.2 and 4.8 s came after it.
        controller.onBeaconPass(4f, 0f, atMillis = 3_000L)
        assertEquals(4f + 3 * 0.65f, controller.progress, 0.01f)
    }

    // --- Beacons moved into the rows (tools/move_beacons_into_aisles.sql) ------------------------

    /** The server data after back_row_zone_b5.sql, link_rows_to_both_aisles.sql and move_beacons_into_aisles.sql. */
    private val movedStore: Store = run {
        fun pt(id: Int, type: PointType, x: Float, y: Float, zone: String? = null) = MapPoint(id, type, "P$id", x, y, zone)
        val points = serverStore.points.map {
            if (it.id in 3..7) it.copy(type = PointType.JUNCTION, name = "Walkway", zoneId = null) else it
        } + listOf(26 to 6.3f, 27 to 4.8f, 28 to 3.3f, 29 to 1.8f).map { (id, x) -> pt(id, PointType.SHELF, x, 1.8f) } +
            listOf(9.8f, 7.8f, 5.8f, 3.8f, 1.8f).mapIndexed { i, y -> pt(30 + i, PointType.BEACON, 4.05f, y, "${11 + i}") }
        val byId = points.associateBy { it.id }
        val removed = setOf(setOf(9, 10), setOf(13, 14), setOf(17, 18), setOf(21, 22))
        val pairs = serverStore.connections.map { it.from to it.to }.filter { setOf(it.first, it.second) !in removed } + listOf(
            7 to 27, 26 to 27, 28 to 29, // back row (27-28 is split below)
            9 to 4, 14 to 5, 17 to 6, 22 to 7, // rows joined to both aisles
            9 to 30, 30 to 10, 13 to 31, 31 to 14, 17 to 32, 32 to 18, 21 to 33, 33 to 22, 27 to 34, 34 to 28,
        )
        serverStore.copy(
            points = points,
            connections = pairs.mapIndexed { i, (a, b) ->
                Connection(i + 1, a, b, hypot(byId.getValue(a).x - byId.getValue(b).x, byId.getValue(a).y - byId.getValue(b).y))
            },
            beacons = serverStore.beacons.mapIndexed { i, b -> b.copy(pointId = 30 + i) },
            // Zone anchors as RemoteStoreDto maps them: x/y of the zone's (new) start point.
            zones = listOf(9.8f, 7.8f, 5.8f, 3.8f, 1.8f).mapIndexed { i, y ->
                Zone("${11 + i}", "Zone B${i + 1}", 0xFF64748BL, 4.05f, y, 0f, 0f, 4.05f, y)
            },
        )
    }

    private fun prepared(store: Store) =
        ZoneMap.assignZones(AisleWalkways.complete(ZoneMap.assignZones(BackRowLayout.extend(store))))

    @Test
    fun `after moving the beacons the app still adds the side walkways and every shelf is reachable`() {
        val store = prepared(movedStore)
        val side = store.points.filter { it.type == PointType.JUNCTION && (it.x < 1f || it.x > 8f) }
        assertTrue("side walkways: ${side.size}", side.size >= 10)
        assertTrue(StoreDataValidator.navigationIssues(store).toString(), StoreDataValidator.navigationIssues(store).isEmpty())
        val optimizer = RouteOptimizer(StoreGraph(store.connections))
        store.points.filter { it.type == PointType.SHELF }.forEach { shelf ->
            assertTrue("shelf ${shelf.id}", optimizer.distance(store.entrancePointId, shelf.id).isFinite())
        }
    }

    @Test
    fun `after moving the beacons every row is the centre of its own zone`() {
        val store = prepared(movedStore)
        val zone = store.pointsById.mapValues { it.value.zoneId }
        listOf(8, 9, 10, 11).forEach { assertEquals("shelf $it", "11", zone[it]) }
        listOf(12, 13, 14, 15).forEach { assertEquals("shelf $it", "12", zone[it]) }
        listOf(26, 27, 28, 29).forEach { assertEquals("shelf $it", "15", zone[it]) }
        val map = ZoneMap(store)
        assertEquals(setOf("11"), map.zonesAt(3.3f, 9.8f)) // in the row: only its own zone
        assertEquals(setOf("11", "12"), map.zonesAt(4.5f, 8.8f)) // centre walkway between two rows: both
        assertTrue("backdrop", demoBackdropFor(store) != null) // the drawn map still recognises the layout
    }

    @Test
    fun `the route preview shows the way and returns to the customer, whose steps still count`() {
        val controller = LiveNavController(StoreScene(serverStore))
        controller.setLeg("a", RoutePolyline(listOf(p(1, 0f, 0f), p(2, 5f, 0f))))
        controller.onStep(nowMillis = 100) // the customer really walked one step
        controller.togglePreview()
        assertTrue(controller.previewing)
        repeat(60) { controller.step(0.05f) } // 3 s: the preview runs ahead
        assertTrue("preview at ${controller.progress}", controller.progress > 3f)
        controller.onStep(nowMillis = 200) // a real step during the preview
        assertEquals(2 * 0.65f, controller.customerProgress, 0.01f)
        assertFalse(controller.arrived) // the preview reaching the stop is not an arrival
        repeat(80) { controller.step(0.05f) } // reaches the stop, holds, comes back
        assertFalse(controller.previewing)
        assertEquals(controller.customerProgress, controller.progress, 0.001f)
    }

    // --- CSV recorder ---------------------------------------------------------------------------

    @Test
    fun `recorder writes readings and tape marks as CSV`() {
        val recorder = RssiRecorder()
        recorder.add(BeaconReading(uuid, 1, 1, -60, 500), "11") // not recording yet
        recorder.start(1_000)
        recorder.label = "2 m"
        recorder.add(BeaconReading(uuid.lowercase(), 1, 1, -61, 1_250), "11")
        assertEquals(1, recorder.mark(2_000))
        recorder.stop()
        recorder.add(BeaconReading(uuid, 1, 1, -62, 2_500), "11")
        val lines = recorder.csv().trim().lines()
        assertEquals(RssiRecorder.HEADER, lines[0])
        assertEquals("1250,0.250,reading,$uuid,1,1,11,-61,2 m", lines[1])
        assertEquals("2000,1.000,mark,,,,,,mark 1 · 2 m", lines[2])
        assertEquals(3, lines.size)
    }
}
