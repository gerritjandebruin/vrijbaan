import SwiftUI

/// Instellingen en herkomst van de gegevens.
struct SettingsView: View {
    @EnvironmentObject private var engine: DrivingEngine
    @State private var serverDraft = ""

    var body: some View {
        Form {
            Section {
                Toggle(isOn: $engine.trackingRequested) {
                    titled("Gebruik mijn locatie", "Nodig om te zien wat er op jouw weg vóór je ligt.")
                }
            }

            Section {
                Picker(selection: $engine.simulationRouteId) {
                    Text("Uit: echte GPS").tag(String?.none)
                    ForEach(SimulationRoute.all) { route in
                        Text(route.label).tag(String?.some(route.id))
                    }
                } label: {
                    EmptyView()
                }
                .pickerStyle(.inline)
                .labelsHidden()
            } header: {
                Text("Demo-modus")
            } footer: {
                Text("Rijdt een echte route af met live borden, snelheden en waarschuwingen, zonder dat je rijdt. Locatie moet aan staan.")
            }

            Section {
                Toggle(isOn: $engine.alertsEnabled) {
                    titled("Waarschuwen", "Melding bij een file of afgesloten rijstrook binnen 2 km, ook als een navigatie-app in beeld is.")
                }
                Toggle(isOn: $engine.speechEnabled) {
                    titled("Hardop", "De waarschuwing ook uitspreken; muziek gaat dan even zachter.")
                }
                .disabled(!engine.alertsEnabled)
                Toggle(isOn: $engine.liveActivityEnabled) {
                    titled("Op het vergrendelscherm", "Live Activity met wat er het eerst vóór je ligt, ook in het Dynamic Island en (iOS 26) op CarPlay.")
                }
            }

            Section {
                TextField("Serveradres", text: $serverDraft)
                    .keyboardType(.URL)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .submitLabel(.done)
                    .onSubmit { engine.serverURL = serverDraft }
            } header: {
                Text("Server")
            } footer: {
                Text("De Vrijbaan-server haalt de NDW-gegevens op en rekent uit wat er vóór je ligt. Een aanvraag kost ongeveer 1 kB, een uur rijden minder dan 1 MB. Deze sessie: \(formatBytes(engine.bytesThisSession)).")
            }

            Section("Over de gegevens") {
                Text("Matrixborden, snelheden en meetlocaties komen live van het Nationaal Dataportaal Wegverkeer (NDW), via de Vrijbaan-server. Plaatsnamen langs de weg komen uit de VILD, de locatietabel van de Nederlandse verkeersinformatie. Trajectcontroles komen uit OpenStreetMap (© OpenStreetMap-bijdragers, ODbL); of een controle aan staat, is niet bekend.")
                    .font(.callout)
                    .foregroundStyle(Palette.muted)
                Text("Versie \(AppSettings.appVersion)").font(.callout).foregroundStyle(Palette.muted)
            }
        }
        .onAppear { serverDraft = engine.serverURL }
    }

    private func titled(_ title: String, _ detail: String) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(title).font(.headline)
            Text(detail).font(.subheadline).foregroundStyle(Palette.muted)
        }
    }
}

/// Een korte melding: een snelle keuze en/of een tekst. Positie en het laatste antwoord gaan vanzelf mee.
struct FeedbackSheet: View {
    @EnvironmentObject private var engine: DrivingEngine
    @Environment(\.dismiss) private var dismiss
    @State private var text = ""
    @State private var category: String?
    @State private var sending = false
    @State private var error: String?
    @State private var sent = false

    private let categories: [(String, String)] = [
        ("sign", "Bord"), ("jam", "File"), ("position", "Positie"), ("alert", "Waarschuwing"), ("other", "Anders"),
    ]

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Text("Wat klopte er niet? Je laatste positie en wat de app toonde gaan mee, zodat het na te lopen is.")
                        .font(.callout)
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            ForEach(categories, id: \.0) { code, label in
                                Button(label) { category = category == code ? nil : code }
                                    .buttonStyle(.bordered)
                                    .tint(category == code ? Palette.accent : .secondary)
                            }
                        }
                    }
                    TextField("Bijvoorbeeld: bord toonde 50, er stond niets", text: $text, axis: .vertical)
                        .lineLimit(3...8)
                        .onChange(of: text) { value in if value.count > 1000 { text = String(value.prefix(1000)) } }
                }
                if let error {
                    Text("Versturen lukte niet: \(error)").foregroundStyle(Traffic.jam)
                }
                if sent {
                    Label("Bedankt, verstuurd", systemImage: "checkmark.circle.fill").foregroundStyle(Traffic.free)
                }
            }
            .navigationTitle("Feedback")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Annuleren") { dismiss() }.disabled(sending)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Versturen") { send() }
                        .disabled(sending || sent || (text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && category == nil))
                }
            }
        }
        .interactiveDismissDisabled(sending)
    }

    private func send() {
        sending = true
        error = nil
        Task {
            do {
                _ = try await engine.sendFeedback(text: text, category: category)
                sent = true
                try? await Task.sleep(nanoseconds: 900_000_000)
                dismiss()
            } catch {
                self.error = error.localizedDescription
            }
            sending = false
        }
    }
}
