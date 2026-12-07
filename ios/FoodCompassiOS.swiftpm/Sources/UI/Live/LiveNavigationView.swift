import AVFoundation
import SwiftUI
import UIKit

/// Spoken directions (British English, like the Android version).
@MainActor
final class Voice {
    private let synth = AVSpeechSynthesizer()

    func say(_ text: String) {
        synth.stopSpeaking(at: .immediate)
        let utterance = AVSpeechUtterance(string: text)
        utterance.voice = AVSpeechSynthesisVoice(language: "en-GB")
        synth.speak(utterance)
    }

    func stop() { synth.stopSpeaking(at: .immediate) }
}

final class HitBox { var hits: [ShelfHit] = [] }

/**
 * Full-window, satnav-style live navigation through the store: a 3D view that follows the
 * customer (3D / first-person POV / aerial map), a green turn-by-turn banner, voice guidance,
 * an ETA bar and an arrival sheet with Picked / Skip at each shelf.
 */
struct LiveNavigationView: View {
    let model: NavigationModel
    let onExit: () -> Void

    @State private var scene: StoreScene
    @State private var controller: LiveNavController
    @State private var hitBox = HitBox()
    @State private var voice = Voice()
    @State private var selectedShelf: SceneShelf?
    @State private var stepsOpen = false
    @State private var manualArrival = false
    @State private var muted = false
    @State private var dragStart: CGSize = .zero
    @State private var lastMagnification = 1.0
    @State private var lastRotation = 0.0
    @State private var viewWidth = 400.0
    // Compass (heading-up view), aligned once per store
    @State private var compass = Compass()
    @State private var compassOffset: Double?
    @State private var compassOn = false
    @State private var calibrating = false
    @State private var turnHint: ManeuverType?
    // Step tracking: the customer's own steps move the dot, beacon passes correct it
    @State private var stepDetector = StepDetector()
    @State private var stepsOn = true

    init(model: NavigationModel, onExit: @escaping () -> Void) {
        self.model = model
        self.onExit = onExit
        let scene = StoreScene(store: model.store)
        _scene = State(initialValue: scene)
        _controller = State(initialValue: LiveNavController(scene: scene))
    }

    // MARK: Current leg from the planner

    private var next: RouteStop? { model.nextStop }

    private var legKey: String? {
        guard let stop = next else { return nil }
        return "\(model.plan?.start.id ?? -1)>\(stop.point.id):" + stop.pathFromPrevious.map { String($0.id) }.joined(separator: ",")
    }

    private var polyline: RoutePolyline? {
        next.map { RoutePolyline($0.pathFromPrevious.isEmpty ? [$0.point] : $0.pathFromPrevious) }
    }

    private var maneuvers: [Maneuver] { polyline?.maneuvers() ?? [] }

    private var targetShelf: SceneShelf? {
        guard let next, !next.isCheckout else { return nil }
        return scene.shelfFor(next.point)
    }

    private var arriveSide: TargetSide? {
        guard let stop = next else { return nil }
        guard !stop.isCheckout, let shelf = targetShelf else { return .ahead }
        let finalHeading = (controller.compassHeading != nil && controller.arrived) ? controller.heading
            : polyline.flatMap { $0.headingAt($0.length) } ?? controller.heading
        return RoutePolyline.sideOf(stop.point.x, stop.point.y, heading: finalHeading, shelf.centerX, shelf.centerY)
    }

    private var laterStops: [RouteStop] { model.allHandled ? [] : Array((model.plan?.stops ?? []).dropFirst()) }

    private var activeIndex: Int {
        let list = maneuvers
        let i = list.firstIndex { $0.type != .depart && $0.atMetres > controller.progress + 0.25 }
        return i ?? max(0, list.count - 1)
    }

    private var showArrival: Bool { next != nil && (controller.arrived || manualArrival) }

    var body: some View {
        let maneuvers = self.maneuvers
        let activeIndex = self.activeIndex
        let next = self.next
        let arriveSide = self.arriveSide

        ZStack {
            canvas(maneuvers: maneuvers, activeIndex: activeIndex)

            // Top: turn-by-turn banner
            VStack(alignment: .leading, spacing: 8) {
                if let next {
                    if let m = maneuvers[safe: activeIndex] {
                        ManeuverBanner(
                            maneuver: m, distance: max(0, m.atMetres - controller.progress), destination: next,
                            arriveSide: arriveSide, zoneName: m.towardsZoneId.flatMap { model.store.zonesById[$0]?.name },
                            then: (m.metresAfter < 6 && m.type != .arrive) ? maneuvers[safe: activeIndex + 1] : nil,
                            expanded: stepsOpen, onToggle: { withAnimation { stepsOpen.toggle() } })
                        if stepsOpen {
                            StepList(steps: Array(maneuvers.dropFirst(activeIndex)), progress: controller.progress, destination: next,
                                     side: arriveSide, zoneName: { $0.flatMap { model.store.zonesById[$0]?.name } })
                                .transition(.move(edge: .top).combined(with: .opacity))
                        }
                    }
                } else {
                    InfoBanner(message: model.plan == nil ? "Calculating route…"
                               : model.allHandled ? "Calculating your route to checkout…" : "No walkable route to the next shelf")
                }
                if let hint = turnHint { TurnToRouteBanner(hint: hint) }
                PositionChip(model: model, controller: controller,
                             compassOn: controller.compassHeading != nil, compassReliable: compass.reliable,
                             stepsOn: stepsOn)
            }
            .frame(maxWidth: 560)
            .padding(14)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)

            // Right: view controls
            VStack(spacing: 10) {
                if compass.available {
                    RoundControl(systemImage: "safari", label: compassOn ? "On" : "Off",
                                 help: compassOn ? "Compass on: the view turns with your phone" : "Turn on the compass",
                                 highlighted: compassOn) {
                        if compassOn { compassOn = false } else { calibrating = true }
                    }
                }
                if stepDetector.available {
                    RoundControl(systemImage: "figure.walk", label: stepsOn ? "On" : "Off",
                                 help: stepsOn ? "Step tracking on: your steps move the dot" : "Turn on step tracking",
                                 highlighted: stepsOn) { stepsOn.toggle() }
                }
                RoundControl(systemImage: "square.3.layers.3d", label: controller.mode.label,
                             help: "Switch view, now \(controller.mode.label)") { controller.changeMode() }
                RoundControl(systemImage: muted ? "speaker.slash.fill" : "speaker.wave.2.fill",
                             help: muted ? "Unmute voice guidance" : "Mute voice guidance") { muted.toggle() }
                RoundControl(systemImage: "plus.magnifyingglass", help: "Zoom in") { controller.onZoom(1 / 0.8) }
                RoundControl(systemImage: "minus.magnifyingglass", help: "Zoom out") { controller.onZoom(0.8) }
            }
            .padding(.trailing, 14)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .trailing)

            // Bottom: re-centre, shelf info, ETA bar / arrival sheet
            VStack(alignment: .leading, spacing: 8) {
                if controller.freeLook {
                    Button { controller.recenter() } label: {
                        Label("Re-centre", systemImage: "location.north.fill")
                            .font(.headline).foregroundStyle(Color.routeBlue)
                            .padding(.horizontal, 16).padding(.vertical, 10)
                            .background(.white, in: Capsule()).shadow(radius: 4)
                    }
                    .buttonStyle(.plain)
                    .transition(.opacity)
                }
                if let shelf = selectedShelf {
                    ShelfInfoCard(shelf: shelf, model: model) { selectedShelf = nil }
                }
                if showArrival, let next {
                    ArrivalSheet(stop: next, side: arriveSide, model: model, early: !controller.arrived,
                                 onBackToRoute: { manualArrival = false })
                        .transition(.move(edge: .bottom).combined(with: .opacity))
                } else {
                    EtaBar(model: model, controller: controller, next: next, onExit: onExit, onImHere: { manualArrival = true })
                }
            }
            .frame(maxWidth: 640)
            .padding(14)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottom)
        }
        .animation(.easeInOut(duration: 0.25), value: showArrival)
        .alert("Align the compass", isPresented: $calibrating) {
            Button("Aligned") {
                if let azimuth = compass.azimuth {
                    compassOffset = CompassCalibration.calibrate(storeId: model.store.id, azimuth: azimuth,
                                                                 mapHeading: controller.routeHeading)
                    compassOn = true
                }
            }
            if compassOffset != nil { Button("Use saved") { compassOn = true } }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("Hold the phone the way you walk with it and turn until you face the way the blue route goes – straight ahead on the screen. Then tap Aligned. This is saved for this store."
                 + (compass.reliable ? "" : "\n\nThe compass is not accurate yet: move the phone in a figure 8 a few times."))
        }
        .onAppear {
            UIApplication.shared.isIdleTimerDisabled = true // like a satnav
            compassOffset = CompassCalibration.offset(for: model.store.id)
            compassOn = compass.available && compassOffset != nil
            compass.start()
            stepsOn = stepDetector.available
            updateStepTracking()
            model.engine.onNearBeacon = { [controller, model] pass in
                guard let p = model.store.pointsById[pass.beacon.pointId] else { return }
                controller.onBeaconPass(p.x, p.y, at: pass.atMillis)
            }
        }
        .onDisappear {
            UIApplication.shared.isIdleTimerDisabled = false
            compass.stop()
            controller.compassHeading = nil
            stepDetector.stop()
            model.stepTracking = false
            model.engine.onNearBeacon = nil
        }
        .onChange(of: stepsOn) { updateStepTracking() }
        // A zone change on the same leg moves the dot into that zone (coarse correction between
        // passes). Two zones that stay equally strong put the customer between their beacons, e.g.
        // in the pickup row between them. Spots between two beacons fit both zones (ZoneMap).
        .onChange(of: confirmedZone) {
            guard stepsOn, let zone = confirmedZone else { return }
            let zoneMap = model.zoneMap
            controller.onAreaConfirmed { x, y in zoneMap.fits(x, y, zone) }
        }
        .onChange(of: betweenZones) {
            guard stepsOn, let pair = betweenZones else { return }
            let zoneMap = model.zoneMap
            controller.onAreaConfirmed { x, y in pair.allSatisfy { zoneMap.fits(x, y, $0) } }
        }
        // While calibrating the view follows the route, so the blue line points straight ahead.
        .onChange(of: compass.azimuth) { updateCompassHeading() }
        .onChange(of: compassOn) { updateCompassHeading() }
        .onChange(of: calibrating) { updateCompassHeading() }
        .onChange(of: turnBucket) { updateTurnHint() }
        .task(id: turnHint) {
            guard let hint = turnHint, !muted else { return }
            try? await Task.sleep(for: .milliseconds(1200)) // only when really facing the wrong way
            guard !Task.isCancelled else { return }
            voice.say(hint == .uTurn ? "Turn around to face your route" : "Turn \(hint == .left ? "left" : "right") to face your route")
        }
        // Frame loop
        .task {
            var last = Date()
            while !Task.isCancelled {
                let now = Date()
                controller.step(min(max(now.timeIntervalSince(last), 0), 0.05))
                last = now
                try? await Task.sleep(for: .milliseconds(16))
            }
        }
        .task(id: legKey) {
            if let key = legKey, let polyline { controller.setLeg(key, polyline) } else { controller.clearLeg() }
            manualArrival = false
            selectedShelf = nil
        }
        // Voice guidance
        .task(id: "\(legKey ?? "")#\(activeIndex)#\(muted)") { speakManeuver(maneuvers, activeIndex) }
        .task(id: "\(showArrival)#\(legKey ?? "")") {
            guard showArrival, let next, !muted else { return }
            UINotificationFeedbackGenerator().notificationOccurred(.success)
            voice.say(next.isCheckout ? "You have reached the checkout."
                      : "You have arrived. \(next.point.name) is \(arriveSide?.phrase ?? "here"). Pick up \(next.items.map(\.product.name).joined(separator: ", ")).")
        }
        .onChange(of: muted) { if muted { voice.stop() } }
        .onDisappear { voice.stop() }
    }

    private enum TurnBucket { case none, between, left, right, around }

    /// Coarse "facing the wrong way" state; the hint uses hysteresis (show > 45°, hide < 30°).
    private var turnBucket: TurnBucket {
        guard let turn = controller.turnToRoute, next != nil, !controller.arrived else { return .none }
        let degrees = turn * 180 / .pi
        if abs(degrees) > 135 { return .around }
        if abs(degrees) > 45 { return degrees < 0 ? .left : .right }
        if abs(degrees) < 30 { return .none }
        return .between
    }

    private func updateTurnHint() {
        switch turnBucket {
        case .none: turnHint = nil
        case .between: break
        case .left: turnHint = .left
        case .right: turnHint = .right
        case .around: turnHint = .uTurn
        }
    }

    private var confirmedZone: String? {
        model.positioning.status == .confirmed && !model.simulate ? model.positioning.zoneId : nil
    }

    private var betweenZones: Set<String>? { model.simulate ? nil : model.positioning.between }

    private func updateStepTracking() {
        model.stepTracking = stepsOn
        if stepsOn { stepDetector.start { controller.onStep() } } else { stepDetector.stop() }
    }

    private func updateCompassHeading() {
        if compassOn, !calibrating, let azimuth = compass.azimuth, let offset = compassOffset {
            controller.compassHeading = CompassCalibration.mapHeading(azimuth: azimuth, offset: offset)
        } else {
            controller.compassHeading = nil
        }
    }

    private func speakManeuver(_ maneuvers: [Maneuver], _ activeIndex: Int) {
        guard !muted, let next, let m = maneuvers[safe: activeIndex] else { return }
        let distance = max(0, m.atMetres - controller.progress)
        let destination = next.isCheckout ? "the checkout" : next.point.name
        let phrase = m.type == .arrive ? "\(destination) is \(arriveSide?.phrase ?? "ahead")"
            : m.instruction(m.towardsZoneId.flatMap { model.store.zonesById[$0]?.name })
        if distance < 0.5 && m.type == .arrive { return } // the arrival message speaks instead
        if distance < 0.8 { voice.say(phrase) }
        else { voice.say("In \(max(1, Int(distance.rounded()))) metres, " + phrase.prefix(1).lowercased() + phrase.dropFirst()) }
    }

    private func canvas(maneuvers: [Maneuver], activeIndex: Int) -> some View {
        let laterStops = self.laterStops
        let frameData: SceneFrame? = controller.pose.map { pose in
            SceneFrame(
                pose: pose, leg: controller.leg, progress: controller.progress,
                laterLegs: laterStops.map { RoutePolyline($0.pathFromPrevious) },
                nextManeuver: maneuvers[safe: activeIndex],
                destination: next?.point,
                destinationLabel: next.map { $0.isCheckout ? "€" : StoreScene.shortName($0.point) },
                destinationIsCheckout: next?.isCheckout == true,
                laterStops: laterStops.enumerated().map { ($1.point, $1.isCheckout ? "€" : "\($0 + 2)") },
                targetShelf: targetShelf, selectedShelf: selectedShelf,
                userX: controller.userX, userY: controller.userY, userHeading: controller.heading,
                showPuck: controller.mode != .pov,
                puckConfident: model.positionConfident || controller.previewing || controller.tracking || controller.customerProgress > 0,
                seconds: controller.seconds)
        }
        let hitBox = self.hitBox
        let scene = self.scene
        return GeometryReader { geo in
            Canvas { ctx, size in
                guard let frameData else { return }
                var renderer = SceneRenderer(scene: scene, frame: frameData, size: size)
                renderer.draw(&ctx)
                hitBox.hits = renderer.hits
            }
            .onAppear { viewWidth = geo.size.width }
            .onChange(of: geo.size.width) { viewWidth = geo.size.width }
        }
        .ignoresSafeArea()
        .gesture(
            DragGesture(minimumDistance: 3)
                .onChanged { value in
                    controller.onDrag(dx: value.translation.width - dragStart.width, dy: value.translation.height - dragStart.height, width: viewWidth)
                    dragStart = value.translation
                }
                .onEnded { _ in dragStart = .zero }
        )
        .simultaneousGesture(
            MagnifyGesture()
                .onChanged { value in
                    controller.onZoom(value.magnification / lastMagnification)
                    lastMagnification = value.magnification
                }
                .onEnded { _ in lastMagnification = 1 }
        )
        .simultaneousGesture(
            RotateGesture()
                .onChanged { value in
                    controller.onRotate(radians: value.rotation.radians - lastRotation)
                    lastRotation = value.rotation.radians
                }
                .onEnded { _ in lastRotation = 0 }
        )
        .onTapGesture(count: 2) { controller.zoomIn() }
        .gesture(SpatialTapGesture().onEnded { value in
            let hit = hitBox.hits.filter { $0.bounds.contains(value.location) }.min { $0.depth < $1.depth }?.shelf
            selectedShelf = (hit == nil || hit === selectedShelf) ? nil : hit
        })
        .accessibilityLabel("3D view of the store with your route")
    }
}

// MARK: - Overlays

private struct InfoBanner: View {
    let message: String
    var body: some View {
        Text(message).font(.title3).foregroundStyle(.white)
            .padding(18).frame(maxWidth: .infinity, alignment: .leading)
            .background(Color.bannerGreen, in: RoundedRectangle(cornerRadius: 16)).shadow(radius: 8)
    }
}

private struct ManeuverBanner: View {
    let maneuver: Maneuver
    let distance: Double
    let destination: RouteStop
    let arriveSide: TargetSide?
    let zoneName: String?
    let then: Maneuver?
    let expanded: Bool
    let onToggle: () -> Void

    var body: some View {
        let (title, subtitle): (String, String) = maneuver.type == .arrive
            ? (destination.isCheckout ? "Checkout" : destination.point.name,
               destination.isCheckout ? "Pay and exit the store" : (arriveSide.map { $0.phrase.prefix(1).uppercased() + $0.phrase.dropFirst() } ?? ""))
            : (maneuver.instruction(nil), zoneName.map { "towards \($0)" } ?? "then \(walkingDistanceLabel(maneuver.metresAfter)) straight")
        VStack(spacing: 0) {
            HStack(spacing: 12) {
                VStack(spacing: 2) {
                    ManeuverGlyph(type: maneuver.type, side: arriveSide, size: 46)
                    Text(walkingDistanceLabel(distance)).font(.headline).foregroundStyle(.white)
                }
                .frame(width: 70)
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).font(.title.bold()).foregroundStyle(.white).lineLimit(2)
                    if !subtitle.isEmpty { Text(subtitle).font(.title3).foregroundStyle(.white.opacity(0.85)).lineLimit(1) }
                }
                Spacer()
                Image(systemName: expanded ? "chevron.up" : "chevron.down").foregroundStyle(.white)
                    .accessibilityLabel(expanded ? "Hide steps" : "Show all steps")
            }
            .padding(.horizontal, 14).padding(.vertical, 12)
            if let then {
                HStack(spacing: 8) {
                    Text("Then").font(.callout.weight(.semibold)).foregroundStyle(.white)
                    ManeuverGlyph(type: then.type, side: arriveSide, size: 22)
                    if then.type == .arrive { Text("arrive").font(.callout).foregroundStyle(.white) }
                    Spacer()
                }
                .padding(.horizontal, 16).padding(.vertical, 6)
                .background(Color.bannerGreenDark)
            }
        }
        .background(Color.bannerGreen)
        .clipShape(RoundedRectangle(cornerRadius: 16))
        .shadow(radius: 8)
        .contentShape(Rectangle())
        .onTapGesture(perform: onToggle)
    }
}

private struct StepList: View {
    let steps: [Maneuver]
    let progress: Double
    let destination: RouteStop
    let side: TargetSide?
    let zoneName: (String?) -> String?

    var body: some View {
        ScrollView {
            VStack(spacing: 0) {
                ForEach(Array(steps.enumerated()), id: \.offset) { i, m in
                    HStack(spacing: 12) {
                        ManeuverGlyph(type: m.type, side: side, size: 26, color: .bannerGreen)
                        VStack(alignment: .leading, spacing: 1) {
                            Text(m.type == .arrive
                                 ? (destination.isCheckout ? "Arrive at the checkout" : "\(destination.point.name) \(side?.phrase ?? "")")
                                 : m.instruction(zoneName(m.towardsZoneId)))
                                .fontWeight(i == 0 ? .bold : .regular)
                            if m.type != .arrive {
                                Text("then \(walkingDistanceLabel(m.metresAfter))").font(.caption).foregroundStyle(.secondary)
                            }
                        }
                        Spacer()
                        Text(walkingDistanceLabel(max(0, m.atMetres - progress))).font(.callout).foregroundStyle(.secondary)
                    }
                    .padding(.horizontal, 14).padding(.vertical, 8)
                    if i < steps.count - 1 { Divider().padding(.leading, 52) }
                }
            }
        }
        .frame(maxHeight: 280)
        .fixedSize(horizontal: false, vertical: true)
        .background(Color.fcSurface, in: RoundedRectangle(cornerRadius: 16))
        .shadow(radius: 6)
    }
}

private struct PositionChip: View {
    let model: NavigationModel
    let controller: LiveNavController
    let compassOn: Bool
    let compassReliable: Bool
    let stepsOn: Bool
    /// Tap the chip to see the beacon signals behind the zone ("proof" that the customer is there).
    @State private var showProof = false

    var body: some View {
        let estimate = model.positioning
        // Without a signal the dot still moves with the steps; without steps the customer taps "I'm here".
        let fallback = stepsOn ? "walk to move the dot" : "tap I'm here at each stop"
        let zone = model.positioningZone?.name
        let (dot, label): (Color, String) = {
            if controller.previewing { return (.routeBlue, "Route preview · not your position") }
            switch estimate.status {
            case .confirmed: return (.routeBlue, "\(zone ?? "In store") · " + (model.simulate ? "simulated beacons" : "live beacons"))
            case .manual: return (.routeBlue, "\(zone ?? "Zone") · picked by you")
            case .uncertain: return (Color(hex: 0xF9AB00), "Position uncertain · \(fallback)")
            default: return (Color(hex: 0x9AA0A6), "No beacon signal · \(fallback)")
            }
        }()
        let withSteps = stepsOn && !controller.previewing ? label + " · \(controller.steps) steps" : label
        let text = !compassOn ? withSteps : withSteps + (compassReliable ? " · compass" : " · compass: move phone in a figure 8")
        let proof = controller.previewing ? nil : model.engine.proof
        VStack(spacing: 6) {
            HStack(spacing: 6) {
                Circle().fill(proof?.level.color ?? dot).frame(width: 8, height: 8)
                Text(text).font(.callout).foregroundStyle(Color(hex: 0x3C4043))
                if let proof {
                    Text("· \(proof.level.label.lowercased())").font(.callout.bold()).foregroundStyle(proof.level.color)
                }
            }
            .padding(.horizontal, 12).padding(.vertical, 6)
            .background(Color.white.opacity(0.94), in: Capsule())
            .shadow(radius: 2)
            .onTapGesture { if proof != nil { showProof.toggle() } }
            if showProof, let proof {
                ZoneProofPanel(proof: proof, zones: model.store.zonesById, simulated: model.simulate)
                    .environment(\.colorScheme, .light)
                    .padding(12)
                    .frame(maxWidth: 420)
                    .background(Color.white.opacity(0.97), in: RoundedRectangle(cornerRadius: 16))
                    .shadow(radius: 3)
            }
        }
    }
}

private struct RoundControl: View {
    let systemImage: String
    var label: String? = nil
    let help: String
    var highlighted = false
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            VStack(spacing: 1) {
                Image(systemName: systemImage).font(.system(size: label == nil ? 18 : 15))
                if let label { Text(label).font(.caption2.bold()) }
            }
            .foregroundStyle(highlighted ? Color.routeBlue : Color(hex: 0x3C4043))
            .frame(width: 50, height: 50)
            .background(.white, in: Circle())
            .shadow(radius: 4)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(help)
    }
}

/// Shown when the phone points away from the route: which way to turn to face it.
private struct TurnToRouteBanner: View {
    let hint: ManeuverType
    var body: some View {
        HStack(spacing: 10) {
            ManeuverGlyph(type: hint, side: nil, size: 30, color: Color(hex: 0x3C2A00))
            Text(hint == .uTurn ? "Turn around to face your route" : "Turn \(hint == .left ? "left" : "right") to face your route")
                .font(.headline).foregroundStyle(Color(hex: 0x3C2A00))
            Spacer()
        }
        .padding(.horizontal, 14).padding(.vertical, 10)
        .background(Color(hex: 0xF9AB00), in: RoundedRectangle(cornerRadius: 14))
        .shadow(radius: 4)
    }
}

private struct EtaBar: View {
    let model: NavigationModel
    let controller: LiveNavController
    let next: RouteStop?
    let onExit: () -> Void
    let onImHere: () -> Void

    var body: some View {
        let plan = model.plan
        let legLength = controller.leg?.length ?? 0
        let laterMetres = model.allHandled ? 0 : (plan?.stops ?? []).dropFirst().reduce(0) { $0 + $1.distanceFromPrevious }
        let remaining = max(0, legLength - controller.customerProgress) + laterMetres
        let items = (plan?.stops ?? []).flatMap { $0.items.map(\.item) }
        let seconds = ShoppingTimeEstimator.estimateSeconds(remaining, items, model.pace)
        let arrival = Date().addingTimeInterval(Double(seconds)).formatted(date: .omitted, time: .shortened)
        let stopsLeft = (plan?.stops ?? []).filter { !$0.isCheckout }.count

        VStack(spacing: 10) {
            HStack {
                Button(action: onExit) {
                    Image(systemName: "xmark").font(.title3).frame(width: 46, height: 46)
                        .background(Color.fcSurfaceVariant, in: Circle())
                }
                .buttonStyle(.plain).accessibilityLabel("Exit navigation")
                Spacer()
                VStack(spacing: 2) {
                    Text(formatDuration(seconds)).font(.title.bold()).foregroundStyle(Color.etaGreen)
                    Text("\(Int(remaining.rounded())) m · " + (stopsLeft == 0 ? "checkout" : "\(stopsLeft) \(stopsLeft == 1 ? "stop" : "stops")") + " · \(arrival)")
                        .foregroundStyle(.secondary)
                }
                Spacer()
                Button(action: controller.togglePreview) {
                    Label(controller.previewing ? "Stop" : "Preview", systemImage: controller.previewing ? "stop.fill" : "eye")
                        .font(.subheadline.weight(.semibold)).foregroundStyle(.white)
                        .padding(.horizontal, 14).frame(height: 46)
                        .background(Color.routeBlue, in: Capsule())
                }
                .buttonStyle(.plain)
                .disabled(controller.leg == nil || (controller.arrived && !controller.previewing))
                .accessibilityLabel(controller.previewing ? "Stop route preview" : "Preview the route to the next stop")
            }
            if let next {
                Divider()
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(next.isCheckout ? "Final stop: checkout" : "Next: " + next.items.map { "\($0.item.quantity) × \($0.product.name)" }.joined(separator: ", "))
                            .font(.headline).lineLimit(1)
                        Text([next.isCheckout ? nil : next.point.name, next.zone?.name].compactMap { $0 }.joined(separator: " · "))
                            .font(.caption).foregroundStyle(.secondary)
                    }
                    Spacer()
                    Button("I'm here", action: onImHere)
                }
            }
        }
        .padding(14)
        .background(Color.fcSurface, in: RoundedRectangle(cornerRadius: 22))
        .shadow(radius: 12)
    }
}

private struct ArrivalSheet: View {
    let stop: RouteStop
    let side: TargetSide?
    let model: NavigationModel
    let early: Bool
    let onBackToRoute: () -> Void

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                HStack(spacing: 12) {
                    Image(systemName: "checkmark").foregroundStyle(.white).frame(width: 38, height: 38).background(Color.etaGreen, in: Circle())
                    VStack(alignment: .leading, spacing: 2) {
                        Text(stop.isCheckout ? "You've reached the checkout" : "You've arrived").font(.title2.bold())
                        Text(stop.isCheckout
                             ? (model.skippedItems.isEmpty ? "All products collected" : "All products handled · \(model.skippedItems.count) skipped")
                             : "\(stop.point.name) is \(side?.phrase ?? "here")" + (stop.zone.map { " · \($0.name)" } ?? ""))
                            .foregroundStyle(.secondary)
                    }
                    Spacer()
                    if early { Button("Route", action: onBackToRoute) }
                }
                if stop.isCheckout {
                    Button { model.confirmCheckout() } label: { Text("Finish shopping").frame(maxWidth: .infinity) }
                        .buttonStyle(.borderedProminent).controlSize(.large)
                } else {
                    let alternatives = model.plan?.alternatives ?? []
                    ForEach(stop.items, id: \.product.id) { stopItem in
                        VStack(alignment: .leading, spacing: 4) {
                            HStack {
                                Text(stopItem.product.name).font(.title3.bold())
                                Spacer()
                                Text("\(stopItem.item.quantity) ×" + (stopItem.product.unit.isEmpty ? "" : " \(stopItem.product.unit)"))
                            }
                            if let amount = stopItem.item.recipeAmountLabel { Text("Recipe: \(amount)").font(.caption).foregroundStyle(.secondary) }
                            if let deal = stopItem.deal { DealBadge(deal: deal) }
                            HStack(spacing: 8) {
                                Button { model.pick(stopItem.product.id) } label: { Text("Picked").frame(maxWidth: .infinity) }
                                    .buttonStyle(.borderedProminent).tint(.etaGreen)
                                Button { model.skip(stopItem.product.id) } label: { Text("Skip").frame(maxWidth: .infinity) }
                                    .buttonStyle(.bordered)
                            }
                            .controlSize(.large)
                            if let alt = alternatives.first(where: { $0.original.id == stopItem.product.id }) {
                                Button("Substitute: \(alt.deal.product.name) −\(alt.deal.discountPercent)%") { model.substitute(alt) }
                                    .buttonStyle(.borderless)
                            }
                        }
                        .card()
                    }
                }
            }
            .padding(16)
        }
        .frame(maxHeight: 440)
        .fixedSize(horizontal: false, vertical: true)
        .background(Color.fcSurface, in: RoundedRectangle(cornerRadius: 22))
        .shadow(radius: 12)
    }
}

private struct ShelfInfoCard: View {
    let shelf: SceneShelf
    let model: NavigationModel
    let onClose: () -> Void

    var body: some View {
        let onList = Set((model.plan?.stops ?? []).flatMap { $0.items.map(\.product.id) })
        VStack(alignment: .leading, spacing: 4) {
            HStack {
                RoundedRectangle(cornerRadius: 4).fill(shelf.color).frame(width: 14, height: 14)
                Text(shelf.point?.name ?? "Shelf \(shelf.label)").font(.headline)
                Spacer()
                Button(action: onClose) { Image(systemName: "xmark") }.buttonStyle(.borderless).accessibilityLabel("Close")
            }
            if let zone = shelf.point?.zoneId.flatMap({ model.store.zonesById[$0]?.name }) {
                Text(zone).font(.caption).foregroundStyle(.secondary)
            }
            if shelf.products.isEmpty {
                Text("No products listed for this shelf.")
            } else {
                ForEach(shelf.products.prefix(6)) { p in
                    HStack {
                        Text((onList.contains(p.id) ? "● " : "") + p.name)
                            .fontWeight(onList.contains(p.id) ? .bold : .regular)
                            .foregroundStyle(onList.contains(p.id) ? Color.routeBlue : .primary)
                        Spacer()
                        Text(euro(p.price))
                    }
                }
                if shelf.products.count > 6 { Text("+\(shelf.products.count - 6) more").font(.caption) }
            }
        }
        .padding(14)
        .frame(maxWidth: 380)
        .background(Color.fcSurface, in: RoundedRectangle(cornerRadius: 16))
        .shadow(radius: 8)
    }
}
