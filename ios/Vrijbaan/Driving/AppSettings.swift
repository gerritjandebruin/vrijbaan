import Foundation

/// Instellingen, bewaard in UserDefaults; dezelfde als in de Android-app (Settings.kt).
enum AppSettings {
    private static let defaults = UserDefaults.standard

    /// Of locatievolgen aan staat. Standaard aan: daar is de app voor.
    static var tracking: Bool {
        get { defaults.object(forKey: "tracking") as? Bool ?? true }
        set { defaults.set(newValue, forKey: "tracking") }
    }

    /// Hoe ver vooruit de lijst kijkt, in km.
    static var lookaheadKm: Int {
        get { defaults.object(forKey: "lookahead") as? Int ?? 20 }
        set { defaults.set(newValue, forKey: "lookahead") }
    }

    /// Of de app bij een file of afsluiting vóór je waarschuwt.
    static var alerts: Bool {
        get { defaults.object(forKey: "alerts") as? Bool ?? true }
        set { defaults.set(newValue, forKey: "alerts") }
    }

    /// Of die waarschuwing ook wordt uitgesproken.
    static var speech: Bool {
        get { defaults.object(forKey: "speech") as? Bool ?? true }
        set { defaults.set(newValue, forKey: "speech") }
    }

    /// Of de Live Activity op het vergrendelscherm (en CarPlay) meeloopt.
    static var liveActivity: Bool {
        get { defaults.object(forKey: "liveActivity") as? Bool ?? true }
        set { defaults.set(newValue, forKey: "liveActivity") }
    }

    /// Demo-modus: id van een SimulationRoute, of nil voor echte GPS.
    static var simulationRoute: String? {
        get { defaults.string(forKey: "simulation") }
        set { defaults.set(newValue, forKey: "simulation") }
    }

    static var serverURL: String {
        get {
            let value = defaults.string(forKey: "server")?.trimmingCharacters(in: .whitespaces) ?? ""
            return value.isEmpty ? VrijbaanAPI.defaultBaseURL : value
        }
        set { defaults.set(newValue.trimmingCharacters(in: .whitespaces), forKey: "server") }
    }

    /// "0.2.0 (12)": versie en build, voor in een melding.
    static var appVersion: String {
        let info = Bundle.main.infoDictionary
        let version = info?["CFBundleShortVersionString"] as? String ?? "?"
        let build = info?["CFBundleVersion"] as? String ?? "?"
        return "\(version) (\(build))"
    }
}
