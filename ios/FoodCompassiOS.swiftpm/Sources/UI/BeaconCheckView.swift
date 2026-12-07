import SwiftUI

/// Live figures for one store beacon on the beacon check screen.
struct BeaconSignalRow: Identifiable {
    let beacon: Beacon
    var medianRssi: Int?
    var lastRssi: Int?
    var minRssi: Int?
    var maxRssi: Int?
    var perSecond: Double
    var id: String { beacon.key }
}

/**
 * Beacon check (calibration) for the team, like the Android app's screen: live RSSI of every store
 * beacon, the zone the real ZoneEstimator decides, and a recording of every reading (plus tape
 * marks) to a CSV file for the accuracy tests.
 */
@MainActor
@Observable
final class BeaconCheckModel {
    private(set) var rows: [BeaconSignalRow] = []
    private(set) var estimate: ZoneEstimate?
    private(set) var availability: ScannerAvailability = .starting
    private(set) var recording = false
    private(set) var recordedReadings = 0
    private(set) var marks = 0
    private(set) var csvFile: URL?
    var label = "" { didSet { recorder.label = label } }
    /// Simulated beacons (Simulator / demo without hardware); these do not test the real beacons.
    private(set) var simulated = false
    private(set) var proof: ZoneProofResult?
    // Zone test (#155 / #191)
    var zoneTestCondition = "clear"
    private(set) var zoneTestExpected: String?
    private(set) var zoneTestProgress = 0.0
    private(set) var zoneTestResults: [ZoneTestResult] = []
    private(set) var zoneTestFile: URL?

    @ObservationIgnored private let store: Store
    @ObservationIgnored private let scanner: BleBeaconScanner
    @ObservationIgnored private let simulatedScanner: SimulatedBeaconScanner
    @ObservationIgnored private let zoneProof = ZoneProof()
    @ObservationIgnored private let tester = ZoneTester()
    @ObservationIgnored private let estimator: ZoneEstimator
    @ObservationIgnored private var recorder = RssiRecorder()
    @ObservationIgnored private var history: [String: [BeaconReading]] = [:]
    @ObservationIgnored private var timer: Timer?
    @ObservationIgnored private var tick = 0
    @ObservationIgnored private let zoneByKey: [String: String]

    init(store: Store) {
        self.store = store
        scanner = BleBeaconScanner(uuid: store.beacons.first?.uuid)
        estimator = ZoneEstimator(beacons: store.beacons)
        simulatedScanner = SimulatedBeaconScanner(store: store)
        zoneByKey = Dictionary(store.beacons.map { ($0.key, $0.zoneId) }, uniquingKeysWith: { a, _ in a })
        scanner.onAvailabilityChange = { [weak self] in self?.availability = self?.scanner.availability ?? .starting }
    }

    func start(simulate: Bool? = nil) {
        stop()
        if let simulate { simulated = simulate }
        estimator.reset(); zoneProof.reset(); tester.cancel(); history.removeAll()
        estimate = nil; proof = nil; zoneTestExpected = nil; zoneTestProgress = 0
        let source: BeaconScanner = simulated ? simulatedScanner : scanner
        source.start { [weak self] reading in
            guard let self else { return }
            let key = beaconKey(reading.uuid, reading.major, reading.minor)
            self.history[key, default: []].append(reading)
            self.estimator.add(reading)
            self.recorder.add(reading, zoneId: self.zoneByKey[key])
        }
        availability = source.availability
        timer = Timer.scheduledTimer(withTimeInterval: 0.5, repeats: true) { [weak self] _ in
            MainActor.assumeIsolated { self?.onTick() }
        }
        onTick()
    }

    func stop() {
        timer?.invalidate(); timer = nil
        scanner.stop()
        simulatedScanner.stop()
    }

    // MARK: Zone test

    /// The tester stands on the tape mark of [zoneId]; the next 15 windows are scored.
    func startZoneTest(_ zoneId: String) {
        let now = nowMillis()
        tester.start(expectedZone: zoneId, condition: zoneTestCondition, now: now)
        recorder.note(now: now, "zone test \(tester.results.count + 1) start · expected \(zoneId) · \(zoneTestCondition)")
        zoneTestExpected = zoneId
        zoneTestProgress = 0
        // Simulation: put the simulated customer on that zone's beacon.
        if simulated, let point = store.beacons.first(where: { $0.zoneId == zoneId }).flatMap({ store.pointsById[$0.pointId] }) {
            simulatedScanner.position = (point.x, point.y)
        }
    }

    func cancelZoneTest() {
        tester.cancel()
        zoneTestExpected = nil
        zoneTestProgress = 0
    }

    func clearZoneTests() {
        tester.clearResults()
        zoneTestResults = []
        zoneTestFile = nil
    }

    private func writeZoneTests() -> URL? {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.dateFormat = "yyyyMMdd-HHmm"
        let url = FileManager.default.temporaryDirectory
            .appendingPathComponent("zone-tests-\(formatter.string(from: Date())).csv")
        return (try? ZoneTester.csv(tester.results).write(to: url, atomically: true, encoding: .utf8)) == nil ? nil : url
    }

    func startRecording() {
        recorder.start(now: nowMillis())
        recording = true; recordedReadings = 0; marks = 0; csvFile = nil
    }

    func stopRecording() {
        recorder.stop()
        recording = false
        recordedReadings = recorder.readings
        csvFile = recorder.isEmpty ? nil : writeCsv()
    }

    /// Tapped at every tape mark on the floor during the walk test.
    func mark() { marks = recorder.mark(now: nowMillis()) }

    private func writeCsv() -> URL? {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.dateFormat = "yyyyMMdd-HHmmss"
        let url = FileManager.default.temporaryDirectory
            .appendingPathComponent("foodcompass-rssi-\(formatter.string(from: Date())).csv")
        do {
            try recorder.csv().write(to: url, atomically: true, encoding: .utf8)
            return url
        } catch {
            return nil
        }
    }

    private func onTick() {
        tick += 1
        let now = nowMillis()
        availability = simulated ? .ready : scanner.availability
        if tick % 2 == 0 { // same 1 s window as navigation
            let e = estimator.evaluate(now: now)
            estimate = e
            proof = zoneProof.add(e)
            if let result = tester.add(e, now: now) {
                recorder.note(now: now, "zone test \(result.number) end · \(result.passed ? "PASS" : "FAIL") · \(result.accuracyPercent) %")
                zoneTestResults = tester.results
                zoneTestFile = writeZoneTests()
            }
        }
        zoneTestExpected = tester.running ? zoneTestExpected : nil
        zoneTestProgress = tester.progress(now: now)
        if recording { recordedReadings = recorder.readings }
        for key in history.keys { history[key]?.removeAll { now - $0.timestampMillis > 12_000 } }
        rows = store.beacons.sorted { $0.minor < $1.minor }.map { beacon in
            let values = (history[beacon.key] ?? []).map(\.rssi)
            let recent = Array(values.suffix(3)).sorted()
            let median = recent.isEmpty ? nil
                : (recent.count % 2 == 1 ? recent[recent.count / 2] : (recent[recent.count / 2 - 1] + recent[recent.count / 2]) / 2)
            return BeaconSignalRow(beacon: beacon, medianRssi: median, lastRssi: values.last, minRssi: values.min(),
                                   maxRssi: values.max(), perSecond: Double(values.count) / 12)
        }
    }
}

struct BeaconCheckView: View {
    let store: Store
    @State private var model: BeaconCheckModel

    init(store: Store) {
        self.store = store
        _model = State(initialValue: BeaconCheckModel(store: store))
    }

    var body: some View {
        List {
            Section("Zone decision") { zoneDecision }
            Section("Signal proof (what the customer sees)") {
                ZoneProofPanel(proof: model.proof, zones: store.zonesById, simulated: model.simulated)
            }
            zoneTestSection
            Section {
                TextField("Label (distance, phone position…)", text: $model.label)
                HStack {
                    if model.recording {
                        Button("Mark \(model.marks + 1)") { model.mark() }.buttonStyle(.borderedProminent)
                        Spacer()
                        Button("Stop") { model.stopRecording() }.buttonStyle(.bordered)
                    } else {
                        Button(model.csvFile == nil ? "Start recording" : "New recording") { model.startRecording() }
                            .buttonStyle(.borderedProminent)
                            .disabled(model.availability != .ready)
                        Spacer()
                        if let file = model.csvFile {
                            ShareLink(item: file) { Label("Save CSV", systemImage: "square.and.arrow.up") }
                        }
                    }
                }
                if model.recording || model.csvFile != nil {
                    Text("\(model.recording ? "Recording…" : "Recorded:") \(model.recordedReadings) readings · \(model.marks) marks")
                        .font(.subheadline)
                }
            } header: {
                Text("Accuracy test recording")
            } footer: {
                Text("Static test: type the distance (e.g. “2 m”) and record ~30 s per distance. Walk test: tape a mark on the floor every metre and tap Mark at each one. iOS gives one averaged value per beacon per second.")
            }
            Section("Store beacons") {
                ForEach(model.rows) { row in beaconRow(row) }
            }
        }
        .navigationTitle("Beacon check")
        .navigationBarTitleDisplayMode(.inline)
        .onAppear {
            UIApplication.shared.isIdleTimerDisabled = true
            model.start()
        }
        .onDisappear {
            UIApplication.shared.isIdleTimerDisabled = false
            model.stop()
        }
    }

    /// Zone test: stand on a zone's tape mark, tap the zone, stay 15 s.
    @ViewBuilder private var zoneTestSection: some View {
        let conditions = ["clear", "person in between", "behind shelf", "phone in pocket", "walking"]
        Section {
            if let expected = model.zoneTestExpected {
                Text("Testing \(store.zonesById[expected]?.name ?? expected) · \(model.zoneTestCondition) – stay still")
                ProgressView(value: model.zoneTestProgress)
                Button("Cancel", role: .cancel) { model.cancelZoneTest() }
            } else {
                Picker("Condition", selection: $model.zoneTestCondition) {
                    ForEach(conditions, id: \.self) { Text($0).tag($0) }
                }
                ForEach(store.zones.map(\.id).sorted(), id: \.self) { id in
                    Button("I'm in \(store.zonesById[id]?.name ?? id)") { model.startZoneTest(id) }
                        .disabled(!(model.availability == .ready || model.simulated))
                }
            }
            let results = model.zoneTestResults
            if !results.isEmpty {
                Text("\(results.filter(\.passed).count) of \(results.count) passed · overall \(ZoneTester.overallAccuracy(results)) % of seconds correct")
                    .font(.subheadline.bold())
                ForEach(results.reversed()) { r in zoneTestRow(r) }
                HStack {
                    if let file = model.zoneTestFile {
                        ShareLink(item: file) { Label("Save CSV", systemImage: "square.and.arrow.up") }
                    }
                    Spacer()
                    Button("Clear", role: .destructive) { model.clearZoneTests() }
                }
            }
        } header: {
            Text("Zone test")
        } footer: {
            Text("Stand on a zone's tape mark, pick the condition, tap the zone and stay 15 s. PASS: that zone confirmed in ≥ 80 % of the seconds and ≥ 4 dB ahead.")
        }
    }

    private func zoneTestRow(_ r: ZoneTestResult) -> some View {
        let wrong = r.answers.filter { $0.key != r.expectedZone }.sorted { $0.value > $1.value }
            .map { "\(store.zonesById[$0.key]?.name ?? $0.key) \($0.value) s" }.joined(separator: ", ")
        let facts = [
            r.medianOwnRssi.map { "\($0) dBm" },
            r.medianMarginDb.map { "lead \($0) dB" },
            r.firstCorrectAfterMillis.map { String(format: "found after %.1f s", Double($0) / 1000) } ?? "never found",
            wrong.isEmpty ? nil : "other: \(wrong)",
        ].compactMap { $0 }.joined(separator: " · ")
        return HStack(alignment: .top, spacing: 8) {
            Text(r.passed ? "PASS" : "FAIL").font(.caption2.bold()).foregroundStyle(.white)
                .padding(.horizontal, 6).padding(.vertical, 2)
                .background(r.passed ? Color(hex: 0x1E8E3E) : Color(hex: 0xD93025), in: RoundedRectangle(cornerRadius: 6))
            VStack(alignment: .leading, spacing: 2) {
                Text("#\(r.number) \(store.zonesById[r.expectedZone]?.name ?? r.expectedZone) · \(r.condition) · \(r.accuracyPercent) %")
                    .font(.subheadline)
                Text(facts).font(.caption).foregroundStyle(.secondary)
            }
        }
    }

    @ViewBuilder private var zoneDecision: some View {
        if model.simulated {
            HStack {
                Text("Simulated beacons – these do not test the real hardware.").font(.caption).foregroundStyle(.secondary)
                Spacer()
                Button("Use real") { model.start(simulate: false) }.font(.caption)
            }
        }
        switch model.simulated ? .ready : model.availability {
        case .missingPermission:
            Text("Allow location access for Food Compass in Settings: iOS needs it to range beacons.").foregroundStyle(.red)
        case .unsupported:
            HStack {
                Text("This device cannot range beacons (e.g. the Simulator).").foregroundStyle(.secondary)
                Spacer()
                Button("Simulate") { model.start(simulate: true) }
            }
        case .bluetoothOff:
            Text("Bluetooth is off.").foregroundStyle(.red)
        case .ready, .starting:
            if let e = model.estimate {
                VStack(alignment: .leading, spacing: 4) {
                    HStack {
                        Text(e.zoneId.map { store.zonesById[$0]?.name ?? $0 } ?? "No zone yet").font(.title3.weight(.semibold))
                        Spacer()
                        Text(e.status.rawValue.capitalized).font(.caption.weight(.medium))
                            .padding(.horizontal, 8).padding(.vertical, 3)
                            .background(Capsule().fill(Color.secondary.opacity(0.15)))
                    }
                    let figures = [e.strongestRssi.map { "strongest \($0) dBm" }, e.marginDb.map { "lead \($0) dB" }]
                        .compactMap { $0 }.joined(separator: " · ")
                    if !figures.isEmpty { Text(figures).font(.subheadline) }
                    if let reason = e.reason { Text(reason).font(.caption).foregroundStyle(.secondary) }
                    if let pair = e.between {
                        Text("Between " + pair.sorted().map { store.zonesById[$0]?.name ?? $0 }.joined(separator: " and "))
                            .font(.subheadline)
                    }
                    Text("Confirmed needs ≥ −90 dBm, a 4 dB lead and 2 windows in a row.")
                        .font(.caption).foregroundStyle(.secondary)
                }
            } else {
                Text("First window in 1 s…")
            }
        }
    }

    private func beaconRow(_ row: BeaconSignalRow) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack {
                VStack(alignment: .leading) {
                    Text(store.zonesById[row.beacon.zoneId]?.name ?? "Zone \(row.beacon.zoneId)").font(.headline)
                    Text("major \(row.beacon.major) · minor \(row.beacon.minor)").font(.caption).foregroundStyle(.secondary)
                }
                Spacer()
                Text(row.medianRssi.map { "\($0) dBm" } ?? "—").font(.title3.weight(.bold))
                    .foregroundStyle((row.medianRssi ?? 0) < -90 ? .red : .primary)
            }
            if let last = row.lastRssi, let lo = row.minRssi, let hi = row.maxRssi {
                Text("last \(last) · range \(lo)…\(hi) dBm · \(String(format: "%.1f", row.perSecond)) values/s")
                    .font(.caption).foregroundStyle(.secondary)
            } else {
                Text("Not heard. Check the battery, the UUID / major / minor, or move closer.")
                    .font(.caption).foregroundStyle(.red)
            }
        }
    }
}
