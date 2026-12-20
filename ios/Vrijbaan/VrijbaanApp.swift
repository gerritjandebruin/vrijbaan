import SwiftUI

@main
struct VrijbaanApp: App {
    @StateObject private var engine = DrivingEngine()
    @StateObject private var overview = OverviewModel()

    var body: some Scene {
        WindowGroup {
            ContentView()
                .environmentObject(engine)
                .environmentObject(overview)
                .tint(Palette.accent)
        }
    }
}

enum AppTab: Hashable { case driving, overview, settings }

/// Schil rond de schermen: kop met hoe vers de gegevens zijn, feedback en verversen, en de tabbladen.
struct ContentView: View {
    @EnvironmentObject private var engine: DrivingEngine
    @EnvironmentObject private var overview: OverviewModel
    @Environment(\.scenePhase) private var scenePhase
    @State private var tab: AppTab = .driving
    @State private var feedbackOpen = false

    var body: some View {
        VStack(spacing: 0) {
            header
            TabView(selection: $tab) {
                DrivingView()
                    .tabItem { Label("Onderweg", systemImage: "location.fill") }
                    .tag(AppTab.driving)
                OverviewView()
                    .tabItem { Label("Overzicht", systemImage: "list.bullet") }
                    .tag(AppTab.overview)
                SettingsView()
                    .tabItem { Label("Instellingen", systemImage: "gearshape.fill") }
                    .tag(AppTab.settings)
            }
        }
        .background(Palette.background.ignoresSafeArea())
        .sheet(isPresented: $feedbackOpen) { FeedbackSheet() }
        .onChange(of: scenePhase) { phase in
            if phase == .active { engine.appBecameActive() }
        }
        .onAppear { engine.appBecameActive() }
        // Het overzicht ververst elke minuut zolang de app in beeld is; een aanvraag is een paar kB.
        .task(id: scenePhase) {
            guard scenePhase == .active else { return }
            while !Task.isCancelled {
                let age = overview.updatedAt.map { Date().timeIntervalSince($0) }
                if age == nil || age! >= 60 { await overview.refresh(using: engine.api, silent: overview.updatedAt != nil) }
                try? await Task.sleep(nanoseconds: 60_000_000_000)
            }
        }
    }

    private var header: some View {
        let onDriving = tab == .driving
        let updatedAt = onDriving ? (engine.updatedAt ?? overview.updatedAt) : overview.updatedAt
        let error = onDriving ? engine.error : overview.refreshError
        return VStack(spacing: 4) {
            HStack(spacing: 4) {
                Text("Vrijbaan").font(.title2.weight(.black))
                Spacer()
                FreshnessPill(updatedAt: updatedAt)
                Button { feedbackOpen = true } label: {
                    Image(systemName: "square.and.pencil").font(.system(size: 20)).frame(width: 44, height: 44)
                }
                .accessibilityLabel("Feedback")
                Button {
                    Task {
                        engine.requestAhead(force: true)
                        await overview.refresh(using: engine.api, silent: overview.updatedAt != nil)
                    }
                } label: {
                    Group {
                        if overview.isRefreshing { ProgressView() } else { Image(systemName: "arrow.clockwise").font(.system(size: 20)) }
                    }
                    .frame(width: 44, height: 44)
                }
                .disabled(overview.isRefreshing)
                .accessibilityLabel("Ververs")
            }
            .padding(.leading, 20)
            .padding(.trailing, 8)
            if let error {
                Label("Verversen mislukt, je ziet oudere gegevens: \(error)", systemImage: "exclamationmark.triangle.fill")
                    .font(.footnote)
                    .lineLimit(2)
                    .foregroundStyle(Palette.onErrorContainer)
                    .padding(12)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(Palette.errorContainer, in: RoundedRectangle(cornerRadius: 14))
                    .padding(.horizontal, 16)
            }
        }
        .padding(.bottom, 2)
    }
}

/// "● 14:32 · 1 min": groen als vers, oranje als het oud wordt, grijs als er nog niets is.
private struct FreshnessPill: View {
    var updatedAt: Date?

    var body: some View {
        TimelineView(.periodic(from: .now, by: 10)) { context in
            let age = updatedAt.map { max(context.date.timeIntervalSince($0), 0) }
            let color: Color = {
                guard let age else { return Traffic.noData }
                if age < 180 { return Traffic.free }
                if age < 600 { return Traffic.slow }
                return Traffic.jam
            }()
            HStack(spacing: 8) {
                Circle().fill(color).frame(width: 8, height: 8)
                Text(text(age: age)).font(.subheadline.weight(.semibold)).monospacedDigit()
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 6)
            .background(Palette.cardHigh, in: Capsule())
        }
    }

    private func text(age: Double?) -> String {
        guard let updatedAt, let age else { return "Nog niet opgehaald" }
        let clock = clockTime(updatedAt.timeIntervalSince1970)
        if age < 60 { return "\(clock) · zojuist" }
        if age < 3600 { return "\(clock) · \(Int(age / 60)) min" }
        return "\(clock) · \(Int(age / 3600)) uur"
    }
}
