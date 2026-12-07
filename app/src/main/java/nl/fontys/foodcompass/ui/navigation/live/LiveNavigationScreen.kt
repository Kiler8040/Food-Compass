package nl.fontys.foodcompass.ui.navigation.live

import androidx.compose.foundation.layout.height
import android.speech.tts.TextToSpeech
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.mutableFloatStateOf
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import nl.fontys.foodcompass.positioning.Compass
import nl.fontys.foodcompass.positioning.CompassCalibration
import nl.fontys.foodcompass.positioning.StepDetector
import kotlin.math.abs
import nl.fontys.foodcompass.data.model.MapPoint
import nl.fontys.foodcompass.domain.navigation.Maneuver
import nl.fontys.foodcompass.domain.navigation.ManeuverType
import nl.fontys.foodcompass.domain.navigation.RoutePolyline
import nl.fontys.foodcompass.domain.navigation.RouteStop
import nl.fontys.foodcompass.domain.navigation.ShoppingTimeEstimator
import nl.fontys.foodcompass.domain.navigation.TargetSide
import nl.fontys.foodcompass.domain.navigation.instruction
import nl.fontys.foodcompass.domain.navigation.walkingDistanceLabel
import nl.fontys.foodcompass.positioning.PositioningStatus
import nl.fontys.foodcompass.ui.components.ZoneProofPanel
import nl.fontys.foodcompass.ui.components.color
import nl.fontys.foodcompass.ui.components.label
import nl.fontys.foodcompass.ui.components.DealBadge
import nl.fontys.foodcompass.ui.components.euro
import nl.fontys.foodcompass.ui.components.formatDuration
import nl.fontys.foodcompass.ui.navigation.NavigationUiState
import nl.fontys.foodcompass.ui.navigation.NavigationViewModel
import nl.fontys.foodcompass.ui.theme.FcGreen
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private val BannerGreen = FcGreen
private val BannerGreenDark = Color(0xFF0F3F14)

/**
 * Full-screen, Google-Maps-style live navigation through the store: a 3D view that follows the
 * customer (3D / first-person POV / aerial map), a green turn-by-turn banner, voice guidance,
 * an ETA bar and an arrival sheet with Picked / Skip at each shelf.
 */
@Composable
fun LiveNavigationScreen(state: NavigationUiState, viewModel: NavigationViewModel, onExit: () -> Unit) {
    val scene = remember(state.store) { StoreScene(state.store) }
    val controller = remember(scene) { LiveNavController(scene) }
    val text = rememberTextMeasurer()
    val hits = remember { mutableListOf<ShelfHit>() }
    var selectedShelf by remember { mutableStateOf<SceneShelf?>(null) }
    var stepsOpen by remember { mutableStateOf(false) }
    var manualArrival by remember { mutableStateOf(false) }
    var muted by remember { mutableStateOf(false) }
    val voice = rememberVoice()
    val haptics = LocalHapticFeedback.current

    // --- Compass (heading-up view) ---------------------------------------------------------------
    val context = LocalContext.current
    val compass = remember { Compass(context) }
    val calibration = remember { CompassCalibration(context) }
    var compassOffset by remember { mutableStateOf(calibration.offsetFor(state.store.id)) }
    // On by default once this store was calibrated on this phone.
    var compassOn by remember { mutableStateOf(compass.available && compassOffset != null) }
    var calibrating by remember { mutableStateOf(false) }
    var lastAzimuth by remember { mutableFloatStateOf(0f) }
    var compassReliable by remember { mutableStateOf(true) }
    LaunchedEffect(compassOn, calibrating, compassOffset) {
        if (!compassOn && !calibrating) {
            controller.compassHeading = null
            return@LaunchedEffect
        }
        try {
            compass.readings().collect { reading ->
                lastAzimuth = reading.azimuth
                compassReliable = reading.reliable
                val offset = compassOffset
                // While calibrating the view follows the route, so the blue line points straight ahead.
                controller.compassHeading =
                    if (compassOn && !calibrating && offset != null) CompassCalibration.mapHeading(reading.azimuth, offset) else null
            }
        } finally {
            controller.compassHeading = null
        }
    }

    // --- Step tracking: the customer's own steps move the dot, beacon passes correct it -----------
    val stepDetector = remember { StepDetector(context) }
    var stepsOn by remember { mutableStateOf(stepDetector.available) }
    LaunchedEffect(stepsOn) {
        viewModel.setStepTracking(stepsOn)
        if (!stepsOn) return@LaunchedEffect
        coroutineScope {
            launch { stepDetector.steps().collect { controller.onStep() } }
            launch { viewModel.nearBeaconPoints.collect { (point, at) -> controller.onBeaconPass(point.x, point.y, at) } }
        }
    }
    DisposableEffect(viewModel) { onDispose { viewModel.setStepTracking(false) } }
    // A zone change on the same leg moves the dot into that zone (coarse correction between
    // passes). Two zones that stay equally strong put the customer between their beacons, e.g. in
    // the pickup row between them. Spots between two beacons fit both zones (ZoneMap).
    val zoneMap = viewModel.zoneMap
    val confirmedZone = state.positioning.zoneId
        ?.takeIf { state.positioning.status == PositioningStatus.CONFIRMED && !state.simulate }
    LaunchedEffect(confirmedZone, stepsOn) {
        val zone = confirmedZone ?: return@LaunchedEffect
        if (!stepsOn) return@LaunchedEffect
        controller.onAreaConfirmed { x, y -> zoneMap.fits(x, y, zone) }
    }
    val betweenZones = state.positioning.between?.takeIf { !state.simulate }
    LaunchedEffect(betweenZones, stepsOn) {
        val pair = betweenZones ?: return@LaunchedEffect
        if (!stepsOn) return@LaunchedEffect
        controller.onAreaConfirmed { x, y -> pair.all { zoneMap.fits(x, y, it) } }
    }

    BackHandler(onBack = onExit)
    KeepScreenOn()

    // --- Current leg from the planner ----------------------------------------------------------
    val plan = state.plan
    val next: RouteStop? = state.nextStop
    val legKey = next?.let { stop -> "${plan?.start?.id}>${stop.point.id}:" + stop.pathFromPrevious.joinToString(",") { it.id.toString() } }
    val polyline = remember(legKey) { next?.let { stop -> RoutePolyline(stop.pathFromPrevious.ifEmpty { listOf(stop.point) }) } }
    LaunchedEffect(legKey) {
        if (legKey != null && polyline != null) controller.setLeg(legKey, polyline) else controller.clearLeg()
        manualArrival = false
        selectedShelf = null
    }
    val maneuvers = remember(polyline) { polyline?.maneuvers().orEmpty() }
    val targetShelf = remember(next) { next?.takeIf { !it.isCheckout }?.let { scene.shelfFor(it.point) } }
    val arriveSide: TargetSide? by remember(polyline, targetShelf) {
        derivedStateOf {
            val stop = next ?: return@derivedStateOf null
            if (stop.isCheckout || targetShelf == null) return@derivedStateOf TargetSide.AHEAD
            // With the compass on: the side as seen from where the phone points now.
            val finalHeading = if (controller.compassHeading != null && controller.arrived) controller.heading
                else polyline?.headingAt(polyline.length) ?: controller.heading
            RoutePolyline.sideOf(stop.point.x, stop.point.y, finalHeading, targetShelf.centerX, targetShelf.centerY)
        }
    }
    // "Turn around" hint when the phone points away from the route (with hysteresis, no flicker).
    // Read through derivedStateOf: the heading changes every frame, the bucket only now and then.
    val hasNext = next != null
    val turnBucket by remember(hasNext) {
        derivedStateOf {
            val degrees = controller.turnToRoute?.let { Math.toDegrees(it.toDouble()).toFloat() }
            when {
                degrees == null || !hasNext || controller.arrived -> TurnBucket.NONE
                abs(degrees) > 135f -> TurnBucket.AROUND
                abs(degrees) > 45f -> if (degrees < 0) TurnBucket.LEFT else TurnBucket.RIGHT
                abs(degrees) < 30f -> TurnBucket.NONE
                else -> TurnBucket.BETWEEN
            }
        }
    }
    var turnHint by remember { mutableStateOf<ManeuverType?>(null) }
    LaunchedEffect(turnBucket) {
        turnHint = when (turnBucket) {
            TurnBucket.NONE -> null
            TurnBucket.BETWEEN -> turnHint // hysteresis: keep what is shown
            TurnBucket.LEFT -> ManeuverType.LEFT
            TurnBucket.RIGHT -> ManeuverType.RIGHT
            TurnBucket.AROUND -> ManeuverType.U_TURN
        }
    }
    val laterStops = if (state.allHandled) emptyList() else plan?.stops.orEmpty().drop(1)

    val activeIndex by remember(maneuvers) {
        derivedStateOf {
            maneuvers.indexOfFirst { it.type != ManeuverType.DEPART && it.atMetres > controller.progress + 0.25f }
                .let { if (it < 0) maneuvers.lastIndex else it }
        }
    }
    val arrived by remember { derivedStateOf { controller.arrived } }
    val showArrival = next != null && (arrived || manualArrival)

    // --- Frame loop ---------------------------------------------------------------------------
    LaunchedEffect(controller) {
        var last = 0L
        while (isActive) {
            androidx.compose.runtime.withFrameNanos { now ->
                if (last != 0L) controller.step(((now - last) / 1e9f).coerceIn(0f, 0.05f))
                last = now
            }
        }
    }

    // --- Voice guidance -------------------------------------------------------------------------
    val destinationName = next?.let { if (it.isCheckout) "the checkout" else it.point.name }
    LaunchedEffect(legKey, activeIndex, muted) {
        if (muted || next == null || maneuvers.isEmpty()) return@LaunchedEffect
        val m = maneuvers.getOrNull(activeIndex) ?: return@LaunchedEffect
        val distance = (m.atMetres - controller.progress).coerceAtLeast(0f)
        val phrase = if (m.type == ManeuverType.ARRIVE) {
            "$destinationName is ${arriveSide?.phrase ?: "ahead"}"
        } else m.instruction(m.towardsZoneId?.let { state.store.zonesById[it]?.name })
        if (distance < 0.5f && m.type == ManeuverType.ARRIVE) return@LaunchedEffect // arrival speaks below
        voice.say(if (distance < 0.8f) phrase else "In ${distance.roundToInt().coerceAtLeast(1)} metres, ${phrase.replaceFirstChar { it.lowercase() }}")
    }
    LaunchedEffect(showArrival, legKey) {
        if (showArrival && next != null) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            if (!muted) {
                voice.say(
                    if (next.isCheckout) "You have reached the checkout."
                    else "You have arrived. ${next.point.name} is ${arriveSide?.phrase ?: "here"}. Pick up ${next.items.joinToString { it.product.name }}.",
                )
            }
        }
    }
    LaunchedEffect(muted) { if (muted) voice.stop() }
    LaunchedEffect(turnHint, muted) {
        val hint = turnHint ?: return@LaunchedEffect
        if (muted) return@LaunchedEffect
        delay(1_200) // only when the customer really faces the wrong way
        voice.say(if (hint == ManeuverType.U_TURN) "Turn around to face your route" else "Turn ${if (hint == ManeuverType.LEFT) "left" else "right"} to face your route")
    }

    if (calibrating) {
        CompassCalibrationDialog(
            reliable = compassReliable,
            hasSaved = compassOffset != null,
            onAligned = {
                compassOffset = calibration.calibrate(state.store.id, lastAzimuth, controller.routeHeading)
                calibrating = false
                compassOn = true
            },
            onUseSaved = { calibrating = false; compassOn = true },
            onCancel = { calibrating = false },
        )
    }

    Box(Modifier.fillMaxSize()) {
        // --- 3D scene --------------------------------------------------------------------------
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .semantics { contentDescription = "3D view of the store with your route" }
                .pointerInput(controller) {
                    detectTransformGestures { _, pan, zoomChange, rotation ->
                        controller.onGesture(pan.x, pan.y, zoomChange, rotation, size.width.toFloat())
                    }
                }
                .pointerInput(controller) {
                    detectTapGestures(
                        onDoubleTap = { controller.zoomIn() },
                        onTap = { tap ->
                            val hit = hits.filter { it.bounds.contains(tap) }.minByOrNull { it.depth }?.shelf
                            selectedShelf = if (hit == null || hit === selectedShelf) null else hit
                        },
                    )
                },
        ) {
            val pose = controller.pose ?: return@Canvas
            drawStoreScene(
                scene,
                SceneFrame(
                    pose = pose,
                    leg = controller.leg,
                    progress = controller.progress,
                    laterLegs = laterStops.map { RoutePolyline(it.pathFromPrevious) },
                    nextManeuver = maneuvers.getOrNull(activeIndex),
                    destination = next?.point,
                    destinationLabel = next?.let { if (it.isCheckout) "€" else shortLabel(it.point) },
                    destinationIsCheckout = next?.isCheckout == true,
                    laterStops = laterStops.mapIndexed { i, s -> s.point to if (s.isCheckout) "€" else "${i + 2}" },
                    targetShelf = targetShelf,
                    selectedShelf = selectedShelf,
                    userX = controller.userX,
                    userY = controller.userY,
                    userHeading = controller.heading,
                    showPuck = controller.mode != ViewMode.POV,
                    puckConfident = state.positionConfident || controller.previewing || controller.tracking || controller.customerProgress > 0f,
                    seconds = controller.seconds,
                ),
                text,
                hits,
            )
        }

        // --- Top: turn-by-turn banner ---------------------------------------------------------------
        Column(
            Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(horizontal = 10.dp, vertical = 6.dp)
                .fillMaxWidth(),
        ) {
            when {
                next == null -> InfoBanner(
                    when {
                        plan == null -> "Calculating route…"
                        state.allHandled -> "Calculating your route to checkout…"
                        else -> "No walkable route to the next shelf"
                    },
                )
                else -> {
                    val m = maneuvers.getOrNull(activeIndex)
                    if (m != null) {
                        ManeuverBanner(
                            maneuver = m,
                            distance = (m.atMetres - controller.progress).coerceAtLeast(0f),
                            destination = next,
                            arriveSide = arriveSide,
                            zoneName = m.towardsZoneId?.let { state.store.zonesById[it]?.name },
                            then = maneuvers.getOrNull(activeIndex + 1)?.takeIf { m.metresAfter < 6f && m.type != ManeuverType.ARRIVE },
                            expanded = stepsOpen,
                            onToggle = { stepsOpen = !stepsOpen },
                        )
                        AnimatedVisibility(stepsOpen) {
                            StepList(
                                maneuvers.drop(activeIndex),
                                controller.progress,
                                next,
                                arriveSide,
                                zoneName = { id -> id?.let { state.store.zonesById[it]?.name } },
                            )
                        }
                    }
                }
            }
            turnHint?.let { hint ->
                Spacer(Modifier.size(8.dp))
                TurnToRouteBanner(hint)
            }
            Spacer(Modifier.size(8.dp))
            PositionChip(state, controller, compassOn = controller.compassHeading != null, compassReliable = compassReliable, stepsOn = stepsOn)
        }

        // --- Right: view controls -------------------------------------------------------------------
        Column(
            Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            RoundControl(
                icon = NavIcons.Layers,
                label = controller.mode.label,
                description = "Switch view, now ${controller.mode.label}",
            ) { controller.changeMode() }
            if (compass.available) {
                RoundControl(
                    icon = NavIcons.Explore,
                    label = if (compassOn) "On" else "Off",
                    description = if (compassOn) "Compass on: the view turns with your phone. Tap to turn off"
                        else "Turn on the compass: the view turns with your phone",
                    highlighted = compassOn,
                ) {
                    if (compassOn) compassOn = false else calibrating = true
                }
            }
            if (stepDetector.available) {
                RoundControl(
                    icon = NavIcons.DirectionsWalk,
                    label = if (stepsOn) "On" else "Off",
                    description = if (stepsOn) "Step tracking on: your steps move the dot. Tap to turn off"
                        else "Turn on step tracking: your steps move the dot",
                    highlighted = stepsOn,
                ) { stepsOn = !stepsOn }
            }
            RoundControl(
                icon = if (muted) NavIcons.VolumeOff else NavIcons.VolumeUp,
                description = if (muted) "Unmute voice guidance" else "Mute voice guidance",
            ) { muted = !muted }
        }

        // --- Bottom: re-centre, shelf info, ETA bar / arrival sheet ---------------------------------
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth(),
        ) {
            AnimatedVisibility(controller.freeLook, enter = fadeIn(), exit = fadeOut()) {
                Surface(
                    onClick = controller::recenter,
                    shape = RoundedCornerShape(50),
                    color = Color.White,
                    shadowElevation = 6.dp,
                    modifier = Modifier.padding(start = 14.dp, bottom = 10.dp),
                ) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(NavIcons.Navigation, contentDescription = null, tint = RouteBlue, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Re-centre", color = RouteBlue, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            selectedShelf?.let { shelf ->
                ShelfInfoCard(shelf, state, onClose = { selectedShelf = null })
            }
            AnimatedVisibility(
                visible = showArrival,
                enter = slideInVertically { it } + fadeIn(),
                exit = slideOutVertically { it } + fadeOut(),
            ) {
                next?.let { stop ->
                    ArrivalSheet(
                        stop = stop,
                        side = arriveSide,
                        state = state,
                        onPicked = viewModel::pick,
                        onSkip = viewModel::skip,
                        onSubstitute = viewModel::substitute,
                        onCheckout = viewModel::confirmCheckout,
                        onBackToRoute = { manualArrival = false },
                        early = !arrived,
                    )
                }
            }
            if (!showArrival) {
                EtaBar(
                    state = state,
                    controller = controller,
                    next = next,
                    onExit = onExit,
                    onImHere = { manualArrival = true },
                )
            }
        }
    }
}

private fun shortLabel(point: MapPoint): String = StoreScene.shortName(point)

@Composable
private fun InfoBanner(message: String) {
    Surface(color = BannerGreen, shape = RoundedCornerShape(16.dp), shadowElevation = 8.dp, modifier = Modifier.fillMaxWidth()) {
        Text(message, color = Color.White, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(18.dp))
    }
}

@Composable
private fun ManeuverBanner(
    maneuver: Maneuver,
    distance: Float,
    destination: RouteStop,
    arriveSide: TargetSide?,
    zoneName: String?,
    then: Maneuver?,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    Surface(
        color = BannerGreen,
        shape = RoundedCornerShape(16.dp),
        shadowElevation = 8.dp,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onToggle),
    ) {
        Column {
            Row(Modifier.padding(start = 14.dp, end = 10.dp, top = 14.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(64.dp)) {
                    ManeuverGlyph(maneuver.type, arriveSide, size = 46.dp)
                    Text(
                        walkingDistanceLabel(distance),
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    val (title, subtitle) = if (maneuver.type == ManeuverType.ARRIVE) {
                        (if (destination.isCheckout) "Checkout" else destination.point.name) to
                            (if (destination.isCheckout) "Pay and exit the store" else (arriveSide?.phrase?.replaceFirstChar { it.uppercase() } ?: ""))
                    } else {
                        maneuver.instruction(null) to (zoneName?.let { "towards $it" } ?: "then ${walkingDistanceLabel(maneuver.metresAfter)} straight")
                    }
                    Text(title, color = Color.White, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, maxLines = 2)
                    if (subtitle.isNotEmpty()) {
                        Text(subtitle, color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Icon(
                    if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = if (expanded) "Hide steps" else "Show all steps",
                    tint = Color.White,
                )
            }
            if (then != null) {
                Surface(color = BannerGreenDark, shape = RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp)) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Then", color = Color.White, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.width(8.dp))
                        ManeuverGlyph(then.type, arriveSide, size = 22.dp)
                        if (then.type == ManeuverType.ARRIVE) {
                            Spacer(Modifier.width(6.dp))
                            Text("arrive", color = Color.White, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StepList(
    steps: List<Maneuver>,
    progress: Float,
    destination: RouteStop,
    side: TargetSide?,
    zoneName: (String?) -> String?,
) {
    Surface(
        color = Color.White,
        shape = RoundedCornerShape(16.dp),
        shadowElevation = 6.dp,
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
    ) {
        Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState()).padding(vertical = 6.dp)) {
            steps.forEachIndexed { i, m ->
                Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    ManeuverGlyph(m.type, side, size = 26.dp, color = BannerGreen)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (m.type == ManeuverType.ARRIVE) {
                                if (destination.isCheckout) "Arrive at the checkout" else "${destination.point.name} ${side?.phrase ?: ""}"
                            } else m.instruction(zoneName(m.towardsZoneId)),
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = if (i == 0) FontWeight.Bold else FontWeight.Normal,
                        )
                        if (m.type != ManeuverType.ARRIVE) {
                            Text(
                                "then ${walkingDistanceLabel(m.metresAfter)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Text(
                        walkingDistanceLabel((m.atMetres - progress).coerceAtLeast(0f)),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (i < steps.lastIndex) HorizontalDivider(Modifier.padding(start = 52.dp))
            }
        }
    }
}

@Composable
private fun PositionChip(
    state: NavigationUiState,
    controller: LiveNavController,
    compassOn: Boolean,
    compassReliable: Boolean,
    stepsOn: Boolean,
) {
    val estimate = state.positioning
    val zone = state.positioningZone?.name
    // Without a signal the dot still moves with the steps; without steps the customer taps "I'm here".
    val fallback = if (stepsOn) "walk to move the dot" else "tap I'm here at each stop"
    val (dot, label) = when {
        controller.previewing -> RouteBlue to "Route preview · not your position"
        estimate.status == PositioningStatus.CONFIRMED -> RouteBlue to "${zone ?: "In store"} · " + if (state.simulate) "simulated beacons" else "live beacons"
        estimate.status == PositioningStatus.MANUAL -> RouteBlue to "${zone ?: "Zone"} · picked by you"
        estimate.status == PositioningStatus.UNCERTAIN -> Color(0xFFF9AB00) to "Position uncertain · $fallback"
        else -> Color(0xFF9AA0A6) to "No beacon signal · $fallback"
    }.let { (dot, text) ->
        val withSteps = if (stepsOn && !controller.previewing) "$text · ${controller.steps} steps" else text
        dot to when {
            !compassOn -> withSteps
            compassReliable -> "$withSteps · compass"
            else -> "$withSteps · compass: move phone in a figure 8"
        }
    }
    // Tap the chip to see the beacon signals behind the zone ("proof" that the customer is there).
    var showProof by remember { mutableStateOf(false) }
    val proof = state.proof?.takeIf { !controller.previewing }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Surface(
            onClick = { if (proof != null) showProof = !showProof },
            color = Color.White.copy(alpha = 0.94f),
            shape = RoundedCornerShape(50),
            shadowElevation = 3.dp,
        ) {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(color = proof?.level?.color() ?: dot, shape = CircleShape, modifier = Modifier.size(8.dp)) {}
                Spacer(Modifier.width(6.dp))
                Text(label, style = MaterialTheme.typography.labelMedium, color = Color(0xFF3C4043))
                if (proof != null) {
                    Text(
                        " · ${proof.level.label().lowercase()}",
                        style = MaterialTheme.typography.labelMedium,
                        color = proof.level.color(),
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
        if (showProof && proof != null) {
            Spacer(Modifier.size(6.dp))
            Surface(
                color = Color.White.copy(alpha = 0.97f),
                shape = RoundedCornerShape(16.dp),
                shadowElevation = 4.dp,
                modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth(),
            ) {
                ZoneProofPanel(proof, state.store.zonesById, simulated = state.simulate, modifier = Modifier.padding(12.dp))
            }
        }
    }
}

@Composable
private fun RoundControl(
    icon: ImageVector,
    description: String,
    label: String? = null,
    highlighted: Boolean = false,
    onClick: () -> Unit,
) {
    Surface(onClick = onClick, shape = CircleShape, color = Color.White, shadowElevation = 6.dp, modifier = Modifier.size(52.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(icon, contentDescription = description, tint = if (highlighted) RouteBlue else Color(0xFF3C4043), modifier = Modifier.size(if (label == null) 24.dp else 20.dp))
            if (label != null) Text(label, style = MaterialTheme.typography.labelSmall, color = Color(0xFF3C4043), fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun EtaBar(
    state: NavigationUiState,
    controller: LiveNavController,
    next: RouteStop?,
    onExit: () -> Unit,
    onImHere: () -> Unit,
) {
    val plan = state.plan
    val legLength = controller.leg?.length ?: 0f
    val laterMetres = if (state.allHandled) 0f else plan?.stops.orEmpty().drop(1).sumOf { it.distanceFromPrevious.toDouble() }.toFloat()
    val remaining = (legLength - controller.customerProgress).coerceAtLeast(0f) + laterMetres
    val items = plan?.stops.orEmpty().flatMap { s -> s.items.map { it.item } }
    val seconds = ShoppingTimeEstimator.estimateSeconds(remaining, items, state.pace)
    val arrival = LocalTime.now().plusSeconds(seconds.toLong()).format(DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault()))
    val stopsLeft = plan?.stops.orEmpty().count { !it.isCheckout }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
        shadowElevation = 16.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.navigationBarsPadding().padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    onClick = onExit,
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.size(46.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.Close, contentDescription = "Exit navigation") }
                }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        formatDuration(seconds),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF188038),
                    )
                    Text(
                        "${remaining.roundToInt()} m · " +
                            (if (stopsLeft == 0) "checkout" else "$stopsLeft ${if (stopsLeft == 1) "stop" else "stops"}") + " · $arrival",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val canPreview = controller.leg != null && (controller.previewing || !controller.arrived)
                Surface(
                    onClick = controller::togglePreview,
                    enabled = canPreview,
                    shape = RoundedCornerShape(50),
                    color = if (canPreview) RouteBlue else RouteBlue.copy(alpha = 0.4f),
                    modifier = Modifier.height(46.dp),
                ) {
                    Row(
                        Modifier.padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            if (controller.previewing) NavIcons.Stop else NavIcons.Visibility,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            if (controller.previewing) "Stop" else "Preview",
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.semantics {
                                contentDescription = if (controller.previewing) "Stop route preview" else "Preview the route to the next stop"
                            },
                        )
                    }
                }
            }
            if (next != null) {
                HorizontalDivider(Modifier.padding(vertical = 10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (next.isCheckout) "Final stop: checkout"
                            else "Next: " + next.items.joinToString { "${it.item.quantity} × ${it.product.name}" },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            listOfNotNull(next.point.name.takeIf { !next.isCheckout }, next.zone?.name).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = onImHere) { Text("I'm here") }
                }
            }
        }
    }
}

@Composable
private fun ArrivalSheet(
    stop: RouteStop,
    side: TargetSide?,
    state: NavigationUiState,
    onPicked: (Int) -> Unit,
    onSkip: (Int) -> Unit,
    onSubstitute: (nl.fontys.foodcompass.domain.deals.Alternative) -> Unit,
    onCheckout: () -> Unit,
    onBackToRoute: () -> Unit,
    early: Boolean,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
        shadowElevation = 16.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier
                .navigationBarsPadding()
                .heightIn(max = 440.dp)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(color = Color(0xFF188038), shape = CircleShape, modifier = Modifier.size(38.dp)) {
                    Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.Check, contentDescription = null, tint = Color.White) }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        if (stop.isCheckout) "You've reached the checkout" else "You've arrived",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        if (stop.isCheckout) {
                            if (state.skipped.isEmpty()) "All products collected" else "All products handled · ${state.skipped.size} skipped"
                        } else "${stop.point.name} is ${side?.phrase ?: "here"}" + (stop.zone?.let { " · ${it.name}" } ?: ""),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (early) TextButton(onClick = onBackToRoute) { Text("Route") }
            }
            if (stop.isCheckout) {
                Button(onClick = onCheckout, modifier = Modifier.fillMaxWidth()) { Text("Finish shopping") }
            } else {
                val alternatives = state.plan?.alternatives.orEmpty()
                stop.items.forEach { stopItem ->
                    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = RoundedCornerShape(14.dp)) {
                        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    stopItem.product.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    "${stopItem.item.quantity} ×" + if (stopItem.product.unit.isNotBlank()) " ${stopItem.product.unit}" else "",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                            stopItem.item.recipeAmountLabel?.let {
                                Text("Recipe: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            stopItem.deal?.let { DealBadge(it) }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                                Button(
                                    onClick = { onPicked(stopItem.product.id) },
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF188038)),
                                ) { Text("Picked") }
                                OutlinedButton(onClick = { onSkip(stopItem.product.id) }, modifier = Modifier.weight(1f)) { Text("Skip") }
                            }
                            alternatives.firstOrNull { it.original.id == stopItem.product.id }?.let { alt ->
                                TextButton(onClick = { onSubstitute(alt) }) {
                                    Text("Substitute: ${alt.deal.product.name} −${alt.deal.discountPercent}%")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShelfInfoCard(shelf: SceneShelf, state: NavigationUiState, onClose: () -> Unit) {
    val onList = state.plan?.stops.orEmpty().flatMap { it.items }.map { it.product.id }.toSet()
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(16.dp),
        shadowElevation = 8.dp,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(color = shelf.color, shape = RoundedCornerShape(6.dp), modifier = Modifier.size(14.dp)) {}
                Spacer(Modifier.width(8.dp))
                Text(
                    shelf.point?.name ?: "Shelf ${shelf.label}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    Icons.Default.Close,
                    contentDescription = "Close",
                    modifier = Modifier.clickable(onClick = onClose).padding(4.dp),
                )
            }
            val zone = shelf.point?.zoneId?.let { state.store.zonesById[it]?.name }
            zone?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Spacer(Modifier.size(6.dp))
            if (shelf.products.isEmpty()) {
                Text("No products listed for this shelf.", style = MaterialTheme.typography.bodyMedium)
            } else {
                shelf.products.take(6).forEach { p ->
                    Row(Modifier.padding(vertical = 2.dp)) {
                        Text(
                            (if (p.id in onList) "● " else "") + p.name,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (p.id in onList) FontWeight.Bold else FontWeight.Normal,
                            color = if (p.id in onList) RouteBlue else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                        Text(euro(p.price), style = MaterialTheme.typography.bodyMedium)
                    }
                }
                if (shelf.products.size > 6) {
                    Text("+${shelf.products.size - 6} more", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

/** Keeps the display on while navigating, like a satnav. */
@Composable
private fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}

/** Android text-to-speech for spoken directions; silently does nothing without a TTS engine. */
private class Voice(context: android.content.Context) {
    private var ready = false
    private lateinit var tts: TextToSpeech

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                runCatching { tts.language = Locale.UK }
                ready = true
            }
        }
    }

    fun say(text: String) {
        if (ready) runCatching { tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "fc-nav") }
    }

    fun stop() {
        runCatching { tts.stop() }
    }

    fun shutdown() {
        runCatching { tts.stop(); tts.shutdown() }
    }
}

@Composable
private fun rememberVoice(): Voice {
    val context = LocalContext.current
    val voice = remember { Voice(context) }
    DisposableEffect(voice) { onDispose { voice.shutdown() } }
    return voice
}

private enum class TurnBucket { NONE, BETWEEN, LEFT, RIGHT, AROUND }

/** Shown when the phone points away from the route: which way to turn to face it. */
@Composable
private fun TurnToRouteBanner(hint: ManeuverType) {
    Surface(color = Color(0xFFF9AB00), shape = RoundedCornerShape(14.dp), shadowElevation = 6.dp, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            ManeuverGlyph(hint, null, size = 30.dp, color = Color(0xFF3C2A00))
            Spacer(Modifier.width(10.dp))
            Text(
                when (hint) {
                    ManeuverType.U_TURN -> "Turn around to face your route"
                    ManeuverType.LEFT -> "Turn left to face your route"
                    else -> "Turn right to face your route"
                },
                color = Color(0xFF3C2A00),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

/**
 * One-time alignment of the compass with the store map: while this dialog is open the 3D view
 * follows the route, so the blue line points straight ahead on screen.
 */
@Composable
private fun CompassCalibrationDialog(
    reliable: Boolean,
    hasSaved: Boolean,
    onAligned: () -> Unit,
    onUseSaved: () -> Unit,
    onCancel: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Align the compass") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Hold the phone the way you walk with it and turn your body until you face the way " +
                        "the blue route goes – straight ahead on the screen. Then tap Aligned.",
                )
                Text(
                    "This is saved for this store, so you only do it once.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!reliable) {
                    Text(
                        "The compass is not accurate yet: move the phone in a figure 8 a few times.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onAligned) { Text("Aligned") } },
        dismissButton = {
            Row {
                if (hasSaved) TextButton(onClick = onUseSaved) { Text("Use saved") }
                TextButton(onClick = onCancel) { Text("Cancel") }
            }
        },
    )
}
