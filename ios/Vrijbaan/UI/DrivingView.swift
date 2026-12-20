import SwiftUI

/// Het hoofdscherm tijdens het rijden: waar je bent, en daaronder als tijdlijn alles wat er aankomt.
struct DrivingView: View {
    @EnvironmentObject private var engine: DrivingEngine

    var body: some View {
        VStack(spacing: 0) {
            if engine.trackingRequested, engine.simulation.route != nil {
                SimulationBar()
            }
            content.frame(maxWidth: .infinity, maxHeight: .infinity)
        }
    }

    @ViewBuilder private var content: some View {
        if !engine.trackingRequested {
            EmptyStateView(
                title: "Locatie staat uit",
                systemImage: "location.slash",
                message: "Zonder locatie weet Vrijbaan niet wat er vóór je ligt. Per weg kijken kan wel onder Overzicht.",
                action: ("Locatie aanzetten", { engine.trackingRequested = true })
            )
        } else if engine.authorization == .denied || engine.authorization == .restricted {
            EmptyStateView(
                title: "Geen toegang tot je locatie",
                systemImage: "location.slash",
                message: "Sta locatie toe voor Vrijbaan in Instellingen › Privacy › Locatievoorzieningen, bij voorkeur \"Bij gebruik van app\" met nauwkeurige locatie.",
                action: ("Open Instellingen", {
                    if let url = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(url) }
                })
            )
        } else {
            switch engine.status {
            case .disabled, .searching:
                EmptyStateView(title: "Positie bepalen…", busy: true)
            case .awaitingData:
                EmptyStateView(title: "Server laadt de verkeersgegevens…", busy: true)
            case .offRoad(let sections):
                if let progress = engine.section, progress.positionLost {
                    ScrollView { SectionProgressCard(progress: progress).padding(.horizontal, 16) }
                } else if let section = sections.first {
                    ScrollView {
                        Group {
                            if section.isHere, let progress = engine.section {
                                SectionProgressCard(progress: progress)
                            } else {
                                SectionControlCard(section: section)
                            }
                        }
                        .padding(.horizontal, 16)
                    }
                } else {
                    EmptyStateView(
                        title: "Geen snelweg in de buurt",
                        systemImage: "mappin.slash",
                        message: "Vrijbaan kijkt vooruit op wegen met meetlussen en matrixborden. Rijd je de snelweg op, dan verschijnt hier wat er aankomt."
                    )
                }
            case .onRoad(let ahead):
                RoadAheadContent(ahead: ahead, progress: engine.section)
            }
        }
    }
}

/// Demo-modus: welke route er gereden wordt, waar je bent, en knoppen om te pauzeren of terug te spoelen.
private struct SimulationBar: View {
    @EnvironmentObject private var engine: DrivingEngine

    var body: some View {
        let sim = engine.simulation
        VStack(alignment: .leading, spacing: 4) {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text("\(sim.route?.road ?? "") · demo").font(.driving(18, .bold))
                    if let km = sim.fix?.km {
                        Text(nl("km %.1f · %ld km/u", km, sim.playing ? sim.speedKmh : 0)).font(.driving(17))
                    } else {
                        Text("Route laden…").font(.driving(17))
                    }
                }
                Spacer()
                Button("Opnieuw") { engine.seekSimulation(0) }.disabled(sim.points.count < 2)
                Button(sim.playing ? "Pauze" : "Rijden") { engine.toggleSimulationPlaying() }
                    .buttonStyle(.bordered)
                    .disabled(sim.points.count < 2)
            }
            if sim.points.count > 1 {
                Slider(
                    value: Binding(get: { sim.travelledKm }, set: { engine.seekSimulation($0) }),
                    in: 0...max(sim.lengthKm, 0.1)
                )
            }
            if let error = sim.error {
                Text(error).font(.driving(17)).foregroundStyle(Traffic.jam)
            }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 8)
        .background(Palette.secondaryCard, in: RoundedRectangle(cornerRadius: 16))
        .padding(.horizontal, 16)
        .padding(.top, 8)
    }
}

private struct RoadAheadContent: View {
    var ahead: RoadAhead
    var progress: SectionProgress?

    var body: some View {
        ScrollView { RoadAheadList(ahead: ahead, progress: progress) }
    }
}

/// De inhoud van Onderweg op de snelweg, los van de ScrollView zodat de tests er een afbeelding van kunnen maken.
struct RoadAheadList: View {
    var ahead: RoadAhead
    var progress: SectionProgress?

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            PositionHeader(ahead: ahead)
            if !ahead.directionKnown {
                Text("Rijrichting nog onbekend. Na een paar honderd meter rijden verschijnt hier wat er vóór je ligt.")
                    .font(.driving(21))
                    .foregroundStyle(Palette.muted)
                    .padding(.top, 20)
                    .padding(.horizontal, 4)
            } else {
                if let progress, progress.positionLost {
                    SectionProgressCard(progress: progress)
                } else if let section = ahead.sectionControls.first {
                    if section.isHere, let progress {
                        SectionProgressCard(progress: progress)
                    } else {
                        SectionControlCard(section: section)
                    }
                }
                if ahead.signHereKmh != nil || ahead.legalSpeedKmh != nil {
                    SpeedHere(ahead: ahead)
                }
                ProfileSection(ahead: ahead)
                let timeline = ahead.timeline
                if timeline.isEmpty {
                    ClearRoad(lookaheadKm: ahead.lookaheadKm)
                }
                ForEach(Array(timeline.enumerated()), id: \.offset) { index, item in
                    TimelineRow(item: item, first: index == 0, last: index == timeline.count - 1)
                }
            }
        }
        .padding(.horizontal, 16)
        .padding(.top, 8)
        .padding(.bottom, 24)
    }
}

/// Bovenaan: wegschild, richting en waar je bent ("tussen afrit 6 Maarssen en afrit 5 Breukelen").
private struct PositionHeader: View {
    var ahead: RoadAhead

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 10) {
                RoadShield(road: ahead.position.road, large: true)
                if let towards = ahead.place.towards {
                    Text("→ \(towards)").font(.driving(21, .semibold)).lineLimit(2).minimumScaleFactor(0.8)
                }
                Spacer(minLength: 0)
                Text(nl("km %.1f", ahead.position.km)).font(.driving(17)).foregroundStyle(Palette.muted)
            }
            if let label = ahead.place.label {
                PlaceLine(text: label)
            }
        }
        .padding(.top, 8)
    }
}

/// Hoe hard je hier mag: het matrixbord als dat een snelheid toont, anders het verkeersbord langs de weg.
private struct SpeedHere: View {
    var ahead: RoadAhead

    var body: some View {
        if let kmh = ahead.signHereKmh ?? ahead.legalSpeedKmh {
            HStack(spacing: 14) {
                SpeedSign(speed: kmh, size: 56)
                VStack(alignment: .leading) {
                    Text(ahead.signHereKmh != nil ? "Matrixbord" : "Maximumsnelheid").font(.driving(23, .semibold))
                    if ahead.signHereKmh == nil, let note = ahead.legalSpeedNote {
                        Text(note).font(.driving(20)).foregroundStyle(Palette.muted)
                    }
                }
            }
            .padding(.top, 12)
        }
    }
}

private struct ProfileSection: View {
    @EnvironmentObject private var engine: DrivingEngine
    var ahead: RoadAhead

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(alignment: .firstTextBaseline, spacing: 10) {
                Text("Vooruit").font(.driving(23, .semibold)).lineLimit(1).fixedSize()
                // Wat alle files samen kosten: het getal waarmee je kiest tussen doorrijden en afslaan.
                if let delay = delayText(ahead.delayMinutes) {
                    Text(delay).font(.number(timelineNumberSize)).foregroundStyle(Traffic.jam).lineLimit(1).fixedSize()
                }
                Spacer(minLength: 8)
                Picker("Vooruit", selection: $engine.lookaheadKm) {
                    ForEach([10, 20, 30], id: \.self) { Text("\($0)").tag($0) }
                }
                .pickerStyle(.segmented)
                .frame(width: 120)
                Text("km").font(.driving(17)).foregroundStyle(Palette.muted)
            }
            SpeedProfileBar(profile: ahead.profile, lookaheadKm: ahead.lookaheadKm, points: ahead.speedPoints)
        }
        .padding(.top, 16)
        .padding(.bottom, 4)
    }
}

/// Trajectcontrole vóór je (of hier, zonder meting): hoe ver nog, en het maximum.
struct SectionControlCard: View {
    var section: SectionControl

    var body: some View {
        Card(color: Palette.secondaryCard) {
            HStack(spacing: 14) {
                Image(systemName: "info.circle.fill").font(.system(size: 28))
                VStack(alignment: .leading, spacing: 2) {
                    Text(section.isHere
                         ? "Trajectcontrole, nog \(formatDistance(section.untilDistanceKm))"
                         : "Trajectcontrole over \(formatDistance(section.distanceKm))")
                        .font(.driving(23, .semibold))
                    if !section.matrixSpeedsKmh.isEmpty {
                        Text("Bord \(section.matrixSpeedsKmh.map(String.init).joined(separator: " en ")) km/u: controle waarschijnlijk uit")
                            .font(.driving(20, .semibold))
                    }
                }
                Spacer(minLength: 0)
                if let max = section.maxSpeedKmh { SpeedSign(speed: max, size: 64) }
            }
        }
        .padding(.top, 12)
    }
}

/**
 * In een trajectcontrole, zonder leeswerk: hoe hard je gemiddeld nog mag, je gemiddelde en hoe lang je
 * minstens nog onderweg moet zijn. Twee balken voor afstand en tijd: groen zolang de tijd vóór de afstand
 * loopt, anders rood. De tijd telt per seconde door.
 */
struct SectionProgressCard: View {
    var progress: SectionProgress

    var body: some View {
        TimelineView(.periodic(from: .now, by: 1)) { context in
            card(now: context.date.timeIntervalSince1970)
        }
        .padding(.top, 12)
    }

    private func card(now: Double) -> some View {
        let dim = progress.positionLost ? 0.45 : 1.0
        let limit = progress.limitKmh.map(Double.init)
        let average = progress.averageKmh
        let averageColor: Color = {
            guard let average, let limit else { return Palette.muted }
            if average > limit { return Traffic.jam }
            if average > limit - 3 { return Traffic.slow }
            return Traffic.free
        }()
        let allowed = progress.allowedKmh
        let allowedColor: Color = {
            if progress.unlimited { return Traffic.free }
            guard let allowed, let limit else { return Palette.muted }
            if allowed < limit - 10 { return Traffic.jam }
            if allowed < limit { return Traffic.slow }
            return Traffic.free
        }()
        let timeFraction = progress.timeFraction(at: now)
        let onTrack = timeFraction.map { $0 + 0.005 >= progress.distanceFraction } ?? true
        let barColor = (onTrack ? Traffic.free : Traffic.jam).opacity(dim)
        let warning: String? = progress.positionLost
            ? "GPS kwijt – laatste stand"
            : (progress.matrixSpeedsKmh.isEmpty ? nil
               : "Bord \(progress.matrixSpeedsKmh.map(String.init).joined(separator: " en ")) km/u: controle waarschijnlijk uit")

        return Card(color: Palette.cardHigh, radius: 24) {
            VStack(alignment: .leading, spacing: 0) {
                HStack(alignment: .top) {
                    stat("Mag nog", progress.unlimited ? "vrij" : (allowed.map { nl("%.0f", $0) } ?? "–"),
                         progress.unlimited ? "" : "km/u", allowedColor.opacity(dim), size: 64)
                    Spacer(minLength: 0)
                    if let limit = progress.limitKmh { SpeedSign(speed: limit, size: 76) }
                }
                HStack(alignment: .top) {
                    stat("Gemiddeld", average.map { nl("%.0f", $0) } ?? "–", "km/u", averageColor.opacity(dim))
                        .frame(maxWidth: .infinity, alignment: .leading)
                    stat("Minimaal nog", progress.minRemainingSeconds(at: now).map(formatDuration) ?? "–", "", Palette.text.opacity(dim))
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                .padding(.top, 10)
                VStack(spacing: 12) {
                    barRow("arrow.left.and.right", "Afstand", progress.distanceFraction, barColor)
                    if let timeFraction { barRow("stopwatch", "Tijd", timeFraction, barColor) }
                }
                .padding(.top, 16)
                if let warning {
                    Text(warning).font(.driving(23, .bold)).foregroundStyle(Traffic.slow).padding(.top, 12)
                }
            }
        }
    }

    private func stat(_ label: String, _ value: String, _ unit: String, _ color: Color, size: CGFloat = 40) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            Text(label.uppercased()).font(.driving(17)).tracking(1).foregroundStyle(Palette.muted)
            HStack(alignment: .lastTextBaseline, spacing: 4) {
                Text(value).font(.number(size)).foregroundStyle(color).lineLimit(1).minimumScaleFactor(0.6)
                if !unit.isEmpty { Text(unit).font(.driving(17)).foregroundStyle(Palette.muted) }
            }
        }
    }

    private func barRow(_ icon: String, _ label: String, _ fraction: Double, _ color: Color) -> some View {
        HStack(spacing: 12) {
            Image(systemName: icon).font(.system(size: 24)).foregroundStyle(Palette.muted).frame(width: 30)
                .accessibilityLabel(label)
            GeometryReader { geo in
                ZStack(alignment: .leading) {
                    RoundedRectangle(cornerRadius: 11).fill(Palette.track)
                    RoundedRectangle(cornerRadius: 11).fill(color)
                        .frame(width: geo.size.width * min(max(fraction, 0.02), 1))
                    // Rand om de hele baan: zo zie je waar de balk eindigt.
                    RoundedRectangle(cornerRadius: 11).stroke(Palette.muted.opacity(0.7), lineWidth: 2)
                }
            }
            .frame(height: 22)
        }
    }
}

private struct ClearRoad: View {
    var lookaheadKm: Double

    var body: some View {
        Card {
            HStack(spacing: 14) {
                Image(systemName: "checkmark.circle.fill").font(.system(size: 32)).foregroundStyle(Traffic.free)
                VStack(alignment: .leading) {
                    Text("Vrije baan").font(.driving(23, .semibold))
                    Text("Geen borden of langzaam verkeer binnen \(nl("%.0f", lookaheadKm)) km.")
                        .font(.driving(20))
                        .foregroundStyle(Palette.muted)
                }
            }
        }
        .padding(.top, 12)
    }
}

// MARK: Tijdlijn

/// Eén regel van de tijdlijn: afstand links, de "weg" in het midden, inhoud rechts.
private struct TimelineRow: View {
    var item: AheadItem
    var first: Bool
    var last: Bool

    var body: some View {
        HStack(alignment: .top, spacing: 0) {
            DistanceLabel(km: item.distanceKm).frame(width: 76, alignment: .trailing).padding(.top, 12)
            Rail(color: dotColor, first: first, last: last).padding(.leading, 6).padding(.trailing, 12)
            content.frame(maxWidth: .infinity, alignment: .leading).padding(.top, 10).padding(.bottom, 14)
        }
        .fixedSize(horizontal: false, vertical: true)
    }

    private var dotColor: Color {
        switch item {
        case .gantry(let g):
            if g.hasClosure { return Traffic.jam }
            if g.lanes.allSatisfy({ $0.aspect == .endOfRestrictions || $0.aspect == .blank }) { return Traffic.free }
            return Palette.accent
        case .slow(let s): return s.level == .jam ? Traffic.jam : Traffic.slow
        case .incident(let i): return i.isHazard ? Traffic.slow : Palette.muted
        case .bridge(let b): return b.isOpen ? Traffic.jam : Traffic.slow
        case .planned(let p): return p.active ? Traffic.jam : Traffic.slow
        }
    }

    @ViewBuilder private var content: some View {
        switch item {
        case .gantry(let g): GantryContent(gantry: g)
        case .slow(let s): StretchContent(stretch: s)
        case .incident(let i):
            let color = i.isHazard ? Traffic.slow : Palette.muted
            HStack(spacing: 10) {
                Image(systemName: "exclamationmark.triangle.fill").font(.system(size: 24)).foregroundStyle(color)
                Text(i.label.capitalizedFirst)
                    .font(.driving(23, i.isHazard ? .bold : .regular))
                    .foregroundStyle(i.isHazard ? color : Palette.text)
            }
        case .bridge(let b):
            VStack(alignment: .leading, spacing: 2) {
                Text(b.isOpen ? "Brug open tot \(clockTime(b.closesAt))" : "Brug open \(clockTime(b.opensAt))–\(clockTime(b.closesAt))")
                    .font(.driving(23, .bold))
                    .foregroundStyle(b.isOpen ? Traffic.jam : Traffic.slow)
                if let near = b.near { PlaceLine(text: near.label) }
            }
        case .planned(let p):
            VStack(alignment: .leading, spacing: 2) {
                Text(plannedText(label: p.label, active: p.active, start: p.start, end: p.end))
                    .font(.driving(23, .bold))
                    .foregroundStyle(p.active ? Traffic.jam : Traffic.slow)
                Text("\(formatDistance(p.untilDistanceKm - p.distanceKm)), volgens de planning van Rijkswaterstaat")
                    .font(.driving(20))
                    .foregroundStyle(Palette.muted)
            }
        }
    }
}

private struct DistanceLabel: View {
    var km: Double

    var body: some View {
        let (number, unit): (String, String) = {
            if km <= 0.05 { return ("Hier", "") }
            if km < 1.0 { return (nl("%.0f", Double(Int(km * 1000 / 50)) * 50), "m") }
            return (nl("%.1f", km), "km")
        }()
        VStack(alignment: .trailing, spacing: 0) {
            Text(number).font(.number(timelineNumberSize)).lineLimit(1).minimumScaleFactor(0.6)
            if !unit.isEmpty { Text(unit).font(.driving(17)).foregroundStyle(Palette.muted) }
        }
    }
}

/// Verticale lijn met een stip: de "weg" van de tijdlijn.
private struct Rail: View {
    var color: Color
    var first: Bool
    var last: Bool

    var body: some View {
        ZStack(alignment: .top) {
            VStack(spacing: 0) {
                Rectangle().fill(first ? .clear : Traffic.rail).frame(width: 3, height: 22)
                Spacer().frame(height: 14)
                Rectangle().fill(last ? .clear : Traffic.rail).frame(width: 3).frame(maxHeight: .infinity)
            }
            Circle()
                .fill(color)
                .frame(width: 12, height: 12)
                .padding(3)
                .background(Circle().fill(Palette.background))
                .padding(.top, 20)
        }
        .frame(width: 20)
        .frame(maxHeight: .infinity)
    }
}

private struct GantryContent: View {
    var gantry: GantryAhead

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            // Bij veel stroken worden de borden kleiner, zodat ook op een smal toestel alles past.
            ViewThatFits(in: .horizontal) {
                boards(size: 58)
                boards(size: 46)
                boards(size: 36)
                boards(size: 28)
            }
            if gantry.gantryCount > 1 {
                Text("t/m \(formatDistance(gantry.untilDistanceKm))").font(.driving(20)).foregroundStyle(Palette.muted)
            }
            if let cause = gantry.causeLabel {
                Text(cause.capitalizedFirst).font(.driving(23, .bold))
            }
        }
    }

    private func boards(size: CGFloat) -> some View {
        HStack(spacing: 5) {
            ForEach(Array(gantry.lanes.enumerated()), id: \.offset) { _, lane in LaneBoard(sign: lane, size: size) }
        }
    }
}

private struct StretchContent: View {
    var stretch: SlowStretch

    var body: some View {
        let color = stretch.level == .jam ? Traffic.jam : Traffic.slow
        VStack(alignment: .leading, spacing: 6) {
            // "File 10 km/u · 2,5 km · ongeval · +6 min": wat, hoe hard en hoe lang, zonder zinnen.
            title(color: color).font(.driving(23, .semibold))
            LaneSpeeds(lanes: stretch.lanes, height: 40)
        }
    }

    private func title(color: Color) -> Text {
        var text = Text(stretch.level == .jam ? "File" : "Langzaam").foregroundColor(color)
            + Text("  ")
            + Text(nl("%.0f", stretch.averageSpeedKmh) + "\u{00A0}km/u").font(.number(timelineNumberSize)).foregroundColor(color)
            + Text(" · " + formatDistance(stretch.lengthKm).replacingOccurrences(of: " ", with: "\u{00A0}")).foregroundColor(Palette.muted)
        if let cause = stretch.causeLabel {
            text = text + Text(" · ").foregroundColor(Palette.muted) + Text(cause).bold()
        }
        if let delay = delayText(stretch.delayMinutes) {
            text = text + Text(" · ").foregroundColor(Palette.muted) + Text(delay.replacingOccurrences(of: " ", with: "\u{00A0}")).bold().foregroundColor(color)
        }
        return text
    }
}
