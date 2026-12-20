import SwiftUI

/// Wegnummer zoals op de bewegwijzering: rood schild met witte letters (A), geel met zwart (N).
struct RoadShield: View {
    var road: String
    var large = false

    var body: some View {
        let motorway = road.uppercased().hasPrefix("A")
        let foreground = motorway ? Color.white : Palette.ink
        let radius: CGFloat = large ? 10 : 6
        Text(road.uppercased())
            .font(.system(size: large ? 30 : 15, weight: .black))
            .foregroundStyle(foreground)
            .padding(.horizontal, large ? 12 : 7)
            .padding(.vertical, large ? 4 : 1)
            .background(motorway ? Palette.signRed : Palette.shieldYellow, in: RoundedRectangle(cornerRadius: radius))
            .overlay(RoundedRectangle(cornerRadius: radius).stroke(foreground.opacity(0.9), lineWidth: large ? 2 : 1.5))
    }
}

/// Rond verkeersbord met rode rand en de maximumsnelheid.
struct SpeedSign: View {
    var speed: Int
    var size: CGFloat

    var body: some View {
        ZStack {
            Circle().fill(.white)
            Circle().strokeBorder(Palette.signRed, lineWidth: size * 0.11)
            Text("\(speed)")
                .font(.number(size * (speed >= 100 ? 0.3 : 0.36)))
                .foregroundStyle(Palette.ink)
                .minimumScaleFactor(0.5)
                .lineLimit(1)
                .padding(size * 0.12)
        }
        .frame(width: size, height: size)
        .accessibilityLabel("Maximaal \(speed)")
    }
}

/**
 * Eén matrixbord zoals het boven de strook hangt: zwart vlak, met een rood kruis, een witte invoegpijl,
 * een snelheid in rode ring of de grijze "einde"-schijf. Getekend, zodat het overal scherp is.
 */
struct LaneBoard: View {
    var sign: LaneSign
    var size: CGFloat = 44

    var body: some View {
        ZStack {
            RoundedRectangle(cornerRadius: size * 0.14).fill(Traffic.board)
            RoundedRectangle(cornerRadius: size * 0.14).stroke(Traffic.boardEdge, lineWidth: 1)
            symbol
        }
        .frame(width: size, height: size)
    }

    @ViewBuilder private var symbol: some View {
        let inner = size * 0.62
        switch sign.aspect {
        case .speedLimit:
            if let speed = sign.speedLimitKmh {
                ZStack {
                    Circle().strokeBorder(Palette.boardRed, lineWidth: size * 0.082)
                    Text("\(speed)").font(.number(size * 0.33)).foregroundStyle(.white).minimumScaleFactor(0.5).lineLimit(1)
                }
                .frame(width: size * 0.82, height: size * 0.82)
            }
        case .redCross:
            BoardShape { rect, path in
                path.move(to: .zero); path.addLine(to: CGPoint(x: rect.maxX, y: rect.maxY))
                path.move(to: CGPoint(x: rect.maxX, y: 0)); path.addLine(to: CGPoint(x: 0, y: rect.maxY))
            }
            .stroke(Palette.boardRed, style: StrokeStyle(lineWidth: inner * 0.16, lineCap: .round))
            .frame(width: inner, height: inner)
        case .mergeLeft, .mergeRight:
            let left = sign.aspect == .mergeLeft
            BoardShape { rect, path in
                let start = left ? CGPoint(x: rect.maxX, y: 0) : .zero
                let tip = CGPoint(x: left ? rect.width * 0.12 : rect.width * 0.88, y: rect.height * 0.88)
                let head = rect.width * 0.42
                path.move(to: start); path.addLine(to: tip)
                path.addLine(to: CGPoint(x: left ? tip.x + head : tip.x - head, y: tip.y))
                path.move(to: tip); path.addLine(to: CGPoint(x: tip.x, y: tip.y - head))
            }
            .stroke(.white, style: StrokeStyle(lineWidth: inner * 0.16, lineCap: .round, lineJoin: .round))
            .frame(width: inner, height: inner)
        case .closedAhead:
            ZStack {
                BoardShape { rect, path in
                    path.move(to: CGPoint(x: rect.midX, y: 0)); path.addLine(to: CGPoint(x: rect.midX, y: rect.height * 0.62))
                }
                .stroke(Palette.boardAmber, style: StrokeStyle(lineWidth: inner * 0.16, lineCap: .round))
                Circle().fill(Palette.boardAmber).frame(width: inner * 0.2, height: inner * 0.2).offset(y: inner * 0.42)
            }
            .frame(width: inner, height: inner)
        case .laneOpen:
            BoardShape { rect, path in
                let tip = CGPoint(x: rect.midX, y: rect.maxY)
                path.move(to: CGPoint(x: rect.midX, y: 0)); path.addLine(to: tip)
                path.move(to: CGPoint(x: rect.width * 0.15, y: rect.height * 0.62)); path.addLine(to: tip)
                path.addLine(to: CGPoint(x: rect.width * 0.85, y: rect.height * 0.62))
            }
            .stroke(Palette.boardGreen, style: StrokeStyle(lineWidth: inner * 0.16, lineCap: .round, lineJoin: .round))
            .frame(width: inner, height: inner)
        case .endOfRestrictions:
            ZStack {
                Circle().stroke(Palette.boardGrey, lineWidth: inner * 0.09)
                BoardShape { rect, path in
                    let r = rect.width / 2, c = CGPoint(x: rect.midX, y: rect.midY)
                    for shift in [-0.35, 0, 0.35] {
                        let d = shift * r
                        path.move(to: CGPoint(x: c.x - r * 0.55 + d, y: c.y + r * 0.55 + d))
                        path.addLine(to: CGPoint(x: c.x + r * 0.55 + d, y: c.y - r * 0.55 + d))
                    }
                }
                .stroke(Palette.boardGrey, style: StrokeStyle(lineWidth: inner * 0.09, lineCap: .round))
            }
            .frame(width: inner, height: inner)
        case .blank:
            EmptyView()
        case .unknown:
            Text("?").font(.system(size: size * 0.4, weight: .bold)).foregroundStyle(.white)
        }
    }
}

/// Een vorm uit een tekenfunctie, voor de symbolen op de matrixborden.
private struct BoardShape: Shape {
    var draw: (CGRect, inout Path) -> Void
    func path(in rect: CGRect) -> Path {
        var path = Path()
        draw(rect, &path)
        return path
    }
}

/**
 * Gemeten snelheid vóór je als één doorlopende balk, met de afstanden eronder. Met losse meetpunten zijn
 * het blokken per kleur op schaal, met een getal als het past; zonder (oudere server) de vakken uit profile.
 */
struct SpeedProfileBar: View {
    var profile: [SpeedBucket]
    var lookaheadKm: Double
    var points: [SpeedPoint]

    private let height: CGFloat = 48

    var body: some View {
        VStack(spacing: 6) {
            let blocks = speedBlocks(points, lookaheadKm: lookaheadKm)
            GeometryReader { geo in
                HStack(spacing: 2) {
                    if !blocks.isEmpty {
                        ForEach(Array(blocks.enumerated()), id: \.offset) { _, block in
                            let width = max(geo.size.width * block.lengthKm / lookaheadKm - 2, 1)
                            cell(color(for: block.band), block.speedKmh, width: width)
                        }
                    } else {
                        let count = max(profile.count, 1)
                        ForEach(Array(profile.enumerated()), id: \.offset) { _, bucket in
                            cell(speedColor(bucket.averageSpeedKmh), bucket.averageSpeedKmh,
                                 width: (geo.size.width - CGFloat(count - 1) * 2) / CGFloat(count))
                        }
                    }
                }
            }
            .frame(height: height)
            .clipShape(RoundedRectangle(cornerRadius: 8))
            HStack {
                Text(nl("%.0f km", 0.0)).frame(maxWidth: .infinity, alignment: .leading)
                Text(nl("%.0f km", lookaheadKm / 2)).frame(maxWidth: .infinity, alignment: .center)
                Text(nl("%.0f km", lookaheadKm)).frame(maxWidth: .infinity, alignment: .trailing)
            }
            .font(.driving(17))
            .foregroundStyle(Palette.muted)
        }
    }

    private func cell(_ color: Color, _ speed: Double?, width: CGFloat) -> some View {
        ZStack {
            color
            // Het getal alleen als het in het blok past.
            if let speed, width >= 44 {
                Text(nl("%.0f", speed)).font(.number(19)).foregroundStyle(.black.opacity(0.78)).lineLimit(1)
            }
        }
        .frame(width: width)
    }
}

/// Snelheid per rijstrook naast elkaar, links de linkerstrook, zoals je de weg voor je ziet.
struct LaneSpeeds: View {
    var lanes: [LaneSpeed]
    var height: CGFloat = 26

    var body: some View {
        if lanes.count >= 2 {
            HStack(spacing: 4) {
                ForEach(lanes, id: \.lane) { lane in
                    Text(nl("%.0f", lane.averageSpeedKmh))
                        .font(.number(height * 0.46))
                        .foregroundStyle(.black.opacity(0.78))
                        .frame(width: height * 1.45, height: height)
                        .background(speedColor(lane.averageSpeedKmh), in: RoundedRectangle(cornerRadius: 6))
                }
            }
        }
    }
}

/// Plaatsnaam met een speldje ervoor.
struct PlaceLine: View {
    var text: String

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 4) {
            Image(systemName: "mappin").font(.system(size: 14))
            Text(text).lineLimit(2)
        }
        .font(.driving(17))
        .foregroundStyle(Palette.muted)
    }
}

/// Lege of wachtende toestand: groot icoon of spinner, korte uitleg, eventueel een knop.
struct EmptyStateView: View {
    var title: String
    var systemImage: String?
    var message: String?
    var busy = false
    var action: (label: String, run: () -> Void)?

    var body: some View {
        VStack(spacing: 0) {
            if busy {
                ProgressView().controlSize(.large)
            } else if let systemImage {
                Image(systemName: systemImage)
                    .font(.system(size: 36))
                    .foregroundStyle(Palette.accent)
                    .padding(20)
                    .background(Palette.cardHigh, in: RoundedRectangle(cornerRadius: 28))
            }
            Text(title)
                .font(.driving(27, .bold))
                .multilineTextAlignment(.center)
                .padding(.top, 20)
            if let message {
                Text(message)
                    .font(.driving(20))
                    .foregroundStyle(Palette.muted)
                    .multilineTextAlignment(.center)
                    .padding(.top, 8)
            }
            if let action {
                Button(action.label, action: action.run)
                    .buttonStyle(.borderedProminent)
                    .tint(Palette.accent)
                    .padding(.top, 20)
            }
        }
        .padding(32)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }
}

/// Kaart met een afgeronde achtergrond.
struct Card<Content: View>: View {
    var color: Color = Palette.card
    var radius: CGFloat = 20
    var padding: CGFloat = 16
    @ViewBuilder var content: Content

    var body: some View {
        content
            .padding(padding)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(color, in: RoundedRectangle(cornerRadius: radius))
    }
}
