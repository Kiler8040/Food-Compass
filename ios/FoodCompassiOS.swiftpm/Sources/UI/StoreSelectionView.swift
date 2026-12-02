import UIKit
import SwiftUI

enum DetectionState { case searching, detected, notFound, blockedPermission, blockedBluetooth, unsupported }

/**
 * Design step "Confirm supermarket – automatic or manual": a short Bluetooth scan looks for the
 * Food Compass beacons; the iBeacon major number identifies the store. The customer always
 * confirms (or picks manually) before the route starts.
 */
struct StoreSelectionView: View {
    let store: Store
    let onConfirm: () -> Void
    @State private var detection: DetectionState = .searching
    @State private var detected = false
    @State private var selected = true
    @State private var scanner: BleBeaconScanner?
    @State private var attempt = 0

    var body: some View {
        VStack(spacing: 0) {
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    DetectionBanner(detection: detection, onRetry: { attempt += 1 })
                    Button { selected = true } label: {
                        HStack(spacing: 12) {
                            Image(systemName: selected ? "largecircle.fill.circle" : "circle")
                                .font(.title2).foregroundStyle(Color.fcPrimary)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(store.name).font(.title3.weight(.semibold))
                                if !store.address.isEmpty { Text(store.address).font(.caption).foregroundStyle(.secondary) }
                                Text("\(store.products.count) products · \(store.zones.count) zones · \(store.beacons.count) beacons")
                                    .font(.caption).foregroundStyle(.secondary)
                            }
                            Spacer()
                            if detected {
                                Label("Detected nearby", systemImage: "mappin.and.ellipse").foregroundStyle(Color.fcPrimary)
                            }
                        }
                        .contentShape(Rectangle())
                        .card(selected ? Color.fcPrimaryContainer : Color.fcCard)
                    }
                    .buttonStyle(.plain)
                }
                .padding(16)
                .frame(maxWidth: 820)
                .frame(maxWidth: .infinity)
            }
            HStack {
                Spacer()
                Button("Start shopping route", action: onConfirm)
                    .buttonStyle(.borderedProminent).controlSize(.large)
                    .disabled(!selected)
                    .keyboardShortcut(.defaultAction)
            }
            .padding(.horizontal, 24).padding(.vertical, 12)
            .background(.bar)
            .overlay(alignment: .top) { Divider() }
        }
        .navigationTitle("Confirm supermarket")
        .task(id: attempt) { await detect() }
        .onDisappear { scanner?.stop() }
    }

    private func detect() async {
        scanner?.stop()
        detection = .searching
        let scanner = BleBeaconScanner(uuid: store.beacons.first?.uuid)
        self.scanner = scanner
        scanner.prepare()
        // Give the radio a moment to report its state (and macOS to ask for permission).
        for _ in 0..<30 where scanner.availability == .starting {
            try? await Task.sleep(for: .milliseconds(100))
        }
        switch scanner.availability {
        case .missingPermission: detection = .blockedPermission; return
        case .bluetoothOff: detection = .blockedBluetooth; return
        case .unsupported: detection = .unsupported; return
        default: break
        }
        var found = false
        scanner.start { reading in
            if reading.major == store.beaconMajor { found = true }
        }
        for _ in 0..<60 where !found {
            try? await Task.sleep(for: .milliseconds(100))
            if Task.isCancelled { scanner.stop(); return }
        }
        scanner.stop()
        detected = found
        detection = found ? .detected : .notFound
    }
}

private struct DetectionBanner: View {
    let detection: DetectionState
    let onRetry: () -> Void

    var body: some View {
        HStack(spacing: 10) {
            if detection == .searching { ProgressView().controlSize(.small) }
            Text(text)
            Spacer()
            switch detection {
            case .notFound, .blockedBluetooth: Button("Retry", action: onRetry)
            case .blockedPermission:
                Button("Settings") {
                    UIApplication.shared.open(URL(string: UIApplication.openSettingsURLString)!)
                }
            default: EmptyView()
            }
        }
        .card(.fcSecondaryContainer)
    }

    private var text: String {
        switch detection {
        case .searching: return "Looking for Food Compass beacons nearby…"
        case .detected: return "Store detected automatically. Please confirm."
        case .notFound: return "No store beacons found. Choose your supermarket manually."
        case .blockedPermission: return "Allow location for Food Compass to detect the store beacons automatically, or choose manually."
        case .blockedBluetooth: return "Bluetooth is off. Choose your supermarket manually."
        case .unsupported: return "This iPhone cannot detect beacons. Choose your supermarket manually."
        }
    }
}
