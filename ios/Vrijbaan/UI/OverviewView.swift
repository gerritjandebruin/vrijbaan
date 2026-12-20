import SwiftUI

/// Het landelijke overzicht: files, afsluitingen en geplande afsluitingen, te filteren op weg.
@MainActor
final class OverviewModel: ObservableObject {
    enum State {
        case loading
        case failed(String)
        case loaded(Overview, Health?)
    }

    @Published private(set) var state: State = .loading
    @Published private(set) var updatedAt: Date?
    /// Fout van de laatste stille verversing; de bestaande gegevens blijven dan staan.
    @Published private(set) var refreshError: String?
    @Published private(set) var isRefreshing = false
    @Published var roadFilter = ""

    func refresh(using api: VrijbaanAPI, silent: Bool = false) async {
        guard !isRefreshing else { return }
        isRefreshing = true
        defer { isRefreshing = false }
        if !silent { state = .loading }
        do {
            async let overview = api.overview()
            async let health = try? api.health()
            let (o, h) = try await (overview, health)
            state = .loaded(o, h)
            updatedAt = o.updatedAt.map { Date(timeIntervalSince1970: $0) }
            refreshError = nil
        } catch {
            if silent, case .loaded = state {
                refreshError = error.localizedDescription
            } else {
                state = .failed(error.localizedDescription)
            }
        }
    }
}

struct OverviewView: View {
    @EnvironmentObject private var model: OverviewModel

    var body: some View {
        VStack(spacing: 0) {
            HStack {
                Image(systemName: "magnifyingglass").foregroundStyle(Palette.muted)
                TextField("Zoek een weg, bijv. A2", text: $model.roadFilter)
                    .textInputAutocapitalization(.characters)
                    .autocorrectionDisabled()
            }
            .padding(14)
            .background(Palette.card, in: RoundedRectangle(cornerRadius: 16))
            .padding(.horizontal, 16)
            .padding(.vertical, 8)

            switch model.state {
            case .loading:
                EmptyStateView(title: "Verkeersgegevens ophalen…", busy: true)
            case .failed(let message):
                EmptyStateView(title: "Ophalen mislukt", systemImage: "exclamationmark.triangle", message: message)
            case .loaded(let overview, let health):
                ResultList(overview: overview, health: health, filter: model.roadFilter)
            }
        }
    }
}

private struct ResultList: View {
    var overview: Overview
    var health: Health?
    var filter: String

    var body: some View {
        let road = filter.trimmingCharacters(in: .whitespaces)
        let matches: (String?) -> Bool = { road.isEmpty || $0?.caseInsensitiveCompare(road) == .orderedSame }
        let jams = overview.jams.filter { matches($0.road) }
        let planned = overview.planned.filter { matches($0.road) }
        // Afsluitingen op hetzelfde portaal horen bij elkaar: één kaart per portaal.
        let closures = overview.closures.filter { matches($0.road) }
        var groups: [[Closure]] = []
        var index: [String: Int] = [:]
        for closure in closures {
            let key = "\(closure.road ?? "")|\(closure.carriageway)|\(closure.km.map { Int(($0 * 20).rounded()) } ?? -1)"
            if let i = index[key] { groups[i].append(closure) } else { index[key] = groups.count; groups.append([closure]) }
        }
        let gantries = groups.map { $0.sorted { ($0.lane ?? Int.max) < ($1.lane ?? Int.max) } }

        return ScrollView {
            LazyVStack(alignment: .leading, spacing: 10) {
                HStack(spacing: 10) {
                    countTile(jams.count, "Files", Traffic.jam)
                    countTile(gantries.count, "Afsluitingen", Traffic.slow)
                }
                header("Files")
                if jams.isEmpty { quiet("Geen files gemeten.") }
                ForEach(Array(jams.enumerated()), id: \.offset) { _, jam in JamCard(jam: jam) }
                header("Afsluitingen")
                if gantries.isEmpty { quiet("Geen afgesloten rijstroken.") }
                ForEach(gantries, id: \.first!.signId) { lanes in ClosureCard(lanes: lanes) }
                header("Gepland")
                if planned.isEmpty { quiet("Geen rijkswegen die binnen een etmaal dichtgaan.") }
                ForEach(Array(planned.enumerated()), id: \.offset) { _, closure in PlannedCard(closure: closure) }
                if let health {
                    Text("\(thousands(health.measurements)) meetpunten · \(thousands(health.signals)) matrixborden · bron: NDW")
                        .font(.caption)
                        .foregroundStyle(Palette.muted)
                        .padding(.top, 12)
                }
            }
            .padding(.horizontal, 16)
            .padding(.bottom, 24)
        }
    }

    private func countTile(_ count: Int, _ label: String, _ color: Color) -> some View {
        Card(color: Palette.cardHigh) {
            VStack(alignment: .leading) {
                Text("\(count)").font(.number(34)).foregroundStyle(color)
                Text(label).font(.subheadline.weight(.semibold)).foregroundStyle(Palette.muted)
            }
        }
    }

    private func header(_ title: String) -> some View {
        Text(title).font(.title2.bold()).padding(.top, 14).padding(.leading, 4)
    }

    private func quiet(_ text: String) -> some View {
        Text(text).foregroundStyle(Palette.muted).padding(.leading, 4)
    }
}

/// Kaart met een gekleurde rand links in de kleur van de doorstroming.
private struct AccentCard<Content: View>: View {
    var accent: Color
    @ViewBuilder var content: Content

    var body: some View {
        HStack(spacing: 0) {
            accent.frame(width: 5)
            content.padding(16).frame(maxWidth: .infinity, alignment: .leading)
        }
        .background(Palette.card)
        .clipShape(RoundedRectangle(cornerRadius: 20))
    }
}

private struct RoadTitle: View {
    var road: String
    var towards: String?

    var body: some View {
        HStack(spacing: 10) {
            RoadShield(road: road)
            if let towards { Text("→ \(towards)").font(.headline).lineLimit(1) }
        }
    }
}

private struct JamCard: View {
    var jam: Jam

    var body: some View {
        let color = speedColor(jam.averageSpeedKmh)
        AccentCard(accent: color) {
            VStack(alignment: .leading, spacing: 6) {
                HStack(alignment: .firstTextBaseline) {
                    RoadTitle(road: jam.road, towards: jam.towards)
                    Spacer()
                    Text(nl("%.0f", jam.averageSpeedKmh)).font(.number(26)).foregroundStyle(color)
                    Text("km/u").font(.caption).foregroundStyle(Palette.muted)
                }
                if let label = jam.label { PlaceLine(text: label).font(.subheadline) }
                Text("\(formatDistance(jam.lengthKm)) lang · km \(nl("%.1f", jam.kmFrom))–\(nl("%.1f", jam.kmTo)) · laagste \(nl("%.0f", jam.minSpeedKmh)) km/u")
                    .font(.footnote)
                    .foregroundStyle(Palette.muted)
                if !jam.closures.isEmpty {
                    let lanes = Array(Set(jam.closures.compactMap(\.lane))).sorted()
                    Label("\(laneList(lanes)) dicht in of na deze file", systemImage: "exclamationmark.triangle.fill")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(Traffic.jam)
                }
            }
        }
    }
}

private struct ClosureCard: View {
    var lanes: [Closure]

    var body: some View {
        let closure = lanes[0]
        AccentCard(accent: lanes.contains { $0.hard } ? Traffic.jam : Traffic.slow) {
            HStack {
                VStack(alignment: .leading, spacing: 6) {
                    RoadTitle(road: closure.road ?? "?", towards: closure.towards)
                    if let near = closure.near { PlaceLine(text: "bij \(near.label)") }
                    let numbers = lanes.compactMap(\.lane)
                    Text((closure.km.map { nl("km %.1f", $0) } ?? "") + (numbers.isEmpty ? "" : " · strook \(numbers.map(String.init).joined(separator: ", "))"))
                        .font(.footnote)
                        .foregroundStyle(Palette.muted)
                }
                Spacer(minLength: 10)
                HStack(spacing: 4) {
                    ForEach(Array(lanes.prefix(4).enumerated()), id: \.offset) { _, lane in
                        LaneBoard(sign: LaneSign(lane: lane.lane, aspect: lane.aspect), size: 34)
                    }
                }
            }
        }
    }
}

private struct PlannedCard: View {
    var closure: PlannedClosure

    var body: some View {
        let color = closure.active ? Traffic.jam : Traffic.slow
        AccentCard(accent: color) {
            VStack(alignment: .leading, spacing: 6) {
                RoadTitle(road: closure.road, towards: closure.towards)
                if let between = closure.between { PlaceLine(text: between) }
                Text(plannedText(label: closure.label, active: closure.active, start: closure.start, end: closure.end))
                    .font(.subheadline.bold())
                    .foregroundStyle(color)
                Text(nl("km %.1f – %.1f", closure.kmFrom, closure.kmTo)).font(.footnote).foregroundStyle(Palette.muted)
            }
        }
    }
}
