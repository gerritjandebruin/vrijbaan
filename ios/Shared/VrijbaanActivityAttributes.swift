import ActivityKit
import Foundation

/**
 * De Live Activity op het vergrendelscherm, in het Dynamic Island en (vanaf iOS 26) op CarPlay: wat er
 * nu het eerst vóór je ligt. De app werkt hem bij na elk antwoord van de server; push is niet nodig.
 * Gedeeld door de app en de widget-extensie.
 */
struct VrijbaanActivityAttributes: ActivityAttributes {
    struct ContentState: Codable, Hashable {
        /// Bijv. "A2"; nil buiten de snelweg.
        var road: String?
        /// Bijv. "Amsterdam".
        var towards: String?
        /// Kort en groot: "File over 4,1 km", "Vrije baan", "Trajectcontrole".
        var headline: String
        /// Kleiner eronder: "31 km/u · +6 min · ongeval".
        var detail: String?
        /// 0 = niets aan de hand, 1 = langzaam of let op, 2 = file of dicht.
        var severity: Int
        /// Maximumsnelheid hier (matrixbord of verkeersbord), voor het rondje rechts.
        var speedLimitKmh: Int?
        /// Demo-modus: dan staat er "demo" bij, zodat niemand denkt dat het echt is.
        var demo: Bool
    }

    /// Wanneer het meerijden begon.
    var startedAt: Date
}
