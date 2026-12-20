import ActivityKit
import SwiftUI
import WidgetKit

@main
struct VrijbaanWidgetBundle: WidgetBundle {
    var body: some Widget {
        VrijbaanLiveActivity()
    }
}

private extension VrijbaanActivityAttributes.ContentState {
    var color: Color {
        switch severity {
        case 2: Color(red: 1.0, green: 0.35, blue: 0.32)
        case 1: Color(red: 1.0, green: 0.69, blue: 0.13)
        default: Color(red: 0.24, green: 0.84, blue: 0.55)
        }
    }
}

/**
 * Vergrendelscherm, Dynamic Island en (vanaf iOS 26 vanzelf) CarPlay: wat er het eerst vóór je ligt.
 */
struct VrijbaanLiveActivity: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: VrijbaanActivityAttributes.self) { context in
            LockScreenView(state: context.state)
                .padding(16)
                .activityBackgroundTint(Color(red: 0.055, green: 0.067, blue: 0.086))
                .activitySystemActionForegroundColor(.white)
        } dynamicIsland: { context in
            let state = context.state
            return DynamicIsland {
                DynamicIslandExpandedRegion(.leading) {
                    if let road = state.road { Shield(road: road) }
                }
                DynamicIslandExpandedRegion(.trailing) {
                    if let limit = state.speedLimitKmh { Limit(speed: limit, size: 34) }
                }
                DynamicIslandExpandedRegion(.center) {
                    Text(state.towards.map { "→ \($0)" } ?? "Vrijbaan").font(.headline).lineLimit(1)
                }
                DynamicIslandExpandedRegion(.bottom) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(state.headline).font(.title3.weight(.bold)).foregroundStyle(state.color).lineLimit(1)
                        if let detail = state.detail { Text(detail).font(.subheadline).foregroundStyle(.secondary).lineLimit(1) }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
            } compactLeading: {
                if let road = state.road { Text(road).font(.caption.weight(.black)) } else { Image(systemName: "car.fill") }
            } compactTrailing: {
                Circle().fill(state.color).frame(width: 10, height: 10)
            } minimal: {
                Circle().fill(state.color).frame(width: 10, height: 10)
            }
        }
    }
}

private struct LockScreenView: View {
    var state: VrijbaanActivityAttributes.ContentState

    var body: some View {
        HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 6) {
                HStack(spacing: 8) {
                    if let road = state.road { Shield(road: road) }
                    Text(state.towards.map { "→ \($0)" } ?? "Vrijbaan")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.white.opacity(0.85))
                        .lineLimit(1)
                    if state.demo {
                        Text("demo").font(.caption2.weight(.bold)).padding(.horizontal, 6).padding(.vertical, 2)
                            .background(.white.opacity(0.2), in: Capsule()).foregroundStyle(.white)
                    }
                }
                Text(state.headline)
                    .font(.title2.weight(.bold))
                    .foregroundStyle(state.color)
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
                if let detail = state.detail {
                    Text(detail).font(.subheadline).foregroundStyle(.white.opacity(0.75)).lineLimit(1)
                }
            }
            Spacer(minLength: 0)
            if let limit = state.speedLimitKmh { Limit(speed: limit, size: 52) }
        }
    }
}

private struct Shield: View {
    var road: String

    var body: some View {
        let motorway = road.uppercased().hasPrefix("A")
        Text(road.uppercased())
            .font(.system(size: 14, weight: .black))
            .foregroundStyle(motorway ? .white : .black)
            .padding(.horizontal, 6)
            .padding(.vertical, 1)
            .background(motorway ? Color(red: 0.84, green: 0.13, blue: 0.16) : Color(red: 1, green: 0.8, blue: 0),
                        in: RoundedRectangle(cornerRadius: 5))
    }
}

private struct Limit: View {
    var speed: Int
    var size: CGFloat

    var body: some View {
        ZStack {
            Circle().fill(.white)
            Circle().strokeBorder(Color(red: 0.84, green: 0.13, blue: 0.16), lineWidth: size * 0.11)
            Text("\(speed)").font(.system(size: size * 0.36, weight: .black)).foregroundStyle(.black).minimumScaleFactor(0.5)
        }
        .frame(width: size, height: size)
    }
}
